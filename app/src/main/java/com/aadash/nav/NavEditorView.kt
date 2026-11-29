package com.aadash.nav

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.View
import com.aadash.obd.MazdaPids
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Предпросмотр раскладки на телефоне с управлением касанием: тянуть элемент - переместить,
 * кружок в правом нижнем углу выбранного элемента - изменить размер. Положения хранятся долями области.
 */
class NavEditorView(context: Context) : View(context) {
    /** Элементы по формам; список меняется на месте. */
    var forms: HashMap<String, ArrayList<NavItem>> = HashMap()
    var formKey: String = NavLayoutStore.WIDE
    var aspect: Float = NavAspects.DEFAULT
        set(value) {
            field = value
            invalidate()
        }
    var selectedId: String? = null
    var onSelectionChanged: (() -> Unit)? = null

    /** Удержание пальца на элементе: Activity показывает меню элемента. */
    var onLongPressItem: ((NavItem) -> Unit)? = null

    var gridOn: Boolean = true
    var snapToGrid: Boolean = true
    var previewGraph: GraphDef? = null
    var gridCols: Int = 12
    var gridRows: Int = 8
    /** Уведомление о прожиге: в предпросмотре показывается всегда, чтобы были видны место и цвета. */
    var regen: RegenBanner = RegenBanner.DEFAULT
        set(value) {
            field = value
            invalidate()
        }

    /** Сдвиг плашки пальцем: Activity сохраняет новое положение в раскладку. */
    var onRegenChanged: ((RegenBanner) -> Unit)? = null

    private val painter = NavPainter().apply { appContext = context.applicationContext }
    private val area = RectF()
    private val tmp = RectF()
    private val bannerBand = RectF()
    private val bannerRect = RectF()
    private val density = resources.displayMetrics.density
    private val fillPaint = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
    private val linePaint = Paint().apply { style = Paint.Style.STROKE; isAntiAlias = true; strokeWidth = 1.5f * density }
    private val textPaint = Paint().apply { isAntiAlias = true }
    private var mode = MODE_NONE
    private var lastX = 0f
    private var lastY = 0f
    private val pressHandler = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private val longPress = Runnable {
        val sel = selectedItem()
        if (sel != null && mode == MODE_MOVE && !moved) {
            mode = MODE_NONE
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLongPressItem?.invoke(sel)
        }
    }

    /** Тема предпросмотра (null - плоский вид) и деления. */
    fun setThemeRes(res: NavThemeRes?, ticks: Boolean) {
        painter.theme = res
        painter.ticksOn = ticks
        invalidate()
    }

    fun setFont(typeface: Typeface?) {
        painter.typeface = typeface
        invalidate()
    }

    /** Множитель размера текста приборов и графиков (как на экране машины). */
    fun setTextScale(scale: Float) {
        painter.textScale = scale
        invalidate()
    }

    fun selectedItem(): NavItem? {
        val id = selectedId ?: return null
        return forms[formKey]?.firstOrNull { it.id == id }
    }

    /** Заменить выбранный элемент (например, после смены датчика). */
    fun replaceSelected(item: NavItem) {
        val list = forms[formKey] ?: return
        val idx = list.indexOfFirst { it.id == item.id }
        if (idx >= 0) {
            list[idx] = item
            invalidate()
            onSelectionChanged?.invoke()
        }
    }

    private fun computeArea() {
        val pad = 12f * density
        // Плашка прожига рисуется поверх холста и не отнимает под себя полосу: полоса уменьшала
        // высоту, а вместе с ней по пропорции и ширину холста — предпросмотр становился крошечным.
        layoutArea(pad)
    }

    /** Пропорционально вписать полотно в вид. */
    private fun layoutArea(pad: Float) {
        val availW = max(1f, width - 2f * pad)
        val availH = max(1f, height - 2f * pad)
        val w: Float
        val h: Float
        if (availW / availH > aspect) {
            h = availH
            w = h * aspect
        } else {
            w = availW
            h = w / aspect
        }
        val l = (width - w) / 2f
        val t = (height - h) / 2f
        area.set(l, t, l + w, t + h)
    }

    /** Масштаб плашки — от полотна приборов, как на экране машины: предпросмотр — уменьшенный экран. */
    private fun bannerScale(): Float = NavPainter.scaleFor(area.width(), area.height())

    private fun bannerHeight(): Float = RegenBannerPainter.height(regen, bannerScale())

    /** Полоса, где рисуется и ловится пальцем плашка: шапка над полотном или первая строка. */
    private fun headerBand(): RectF {
        val h = bannerHeight()
        val scale = bannerScale()
        if (regen.placement == RegenBanner.PLACEMENT_FIRST_ROW) {
            bannerBand.set(area.left, area.top, area.right, area.top + h + 4f * scale)
            return bannerBand
        }
        val top = (area.top - h - 4f * scale).coerceAtLeast(0f)
        bannerBand.set(area.left, top, area.right, area.top)
        return bannerBand
    }

    /** В предпросмотре живого статуса нет — показываем как пример. */
    private fun bannerLabel(): String =
        context.getString(com.aadash.stats.R.string.regen_banner_text) + " (2)"

    private fun drawItemCircleBorder(canvas: Canvas, rect: RectF, item: NavItem) {
        val r = min(rect.width(), rect.height()) / 2f
        val cx = rect.centerX()
        val cy = rect.centerY()
        when (item.dialStyle) {
            NavItem.DIAL_HALF_LEFT -> {
                bannerRect.set(cx - r, cy - r, cx + r, cy + r)
                canvas.drawArc(bannerRect, 90f, 180f, false, linePaint)
            }
            NavItem.DIAL_HALF_RIGHT -> {
                bannerRect.set(cx - r, cy - r, cx + r, cy + r)
                canvas.drawArc(bannerRect, -90f, 180f, false, linePaint)
            }
            else -> canvas.drawCircle(cx, cy, r, linePaint)
        }
    }

    private fun itemRect(item: NavItem, out: RectF) {
        out.set(
            area.left + item.x * area.width(),
            area.top + item.y * area.height(),
            area.left + (item.x + item.w) * area.width(),
            area.top + (item.y + item.h) * area.height()
        )
    }

    private fun sampleInfo(item: NavItem): String {
        val pd = MazdaPids.byId(item.pid)
        val mid = if (pd != null) (pd.min + pd.max) / 2.0 else 0.0
        return painter.formatValue(mid * item.scale, item.decimals) + " " + item.unit
    }

    override fun onDraw(canvas: Canvas) {
        computeArea()
        canvas.drawColor(Color.rgb(32, 32, 36))
        painter.background(canvas, area)
        val pg = previewGraph
        if (pg != null) {
            painter.graph(canvas, area, pg)
            linePaint.color = Color.GRAY
            canvas.drawRect(area, linePaint)
            return
        }
        // сетка
        if (gridOn) {
            linePaint.color = Color.argb(50, 120, 140, 200)
            linePaint.strokeWidth = 1f * density
            for (i in 1 until gridCols) {
                val x = area.left + area.width() * i / gridCols
                canvas.drawLine(x, area.top, x, area.bottom, linePaint)
            }
            for (i in 1 until gridRows) {
                val y = area.top + area.height() * i / gridRows
                canvas.drawLine(area.left, y, area.right, y, linePaint)
            }
        }
        val items = forms[formKey] ?: return
        for (item in items) {
            if (item.kind == NavItem.GAUGE) {
                val shown = item.min + (item.max - item.min) * 0.45f
                val shown2 = item.min2 + (item.max2 - item.min2) * 0.60f
                painter.gauge(
                    canvas, area, item, shown, painter.gaugeText(shown, item.max),
                    shown2, painter.gaugeText(shown2, item.max2)
                )
            } else if (item.kind == NavItem.MEDIA) {
                painter.media(canvas, area, item, "Artist — Title")
            } else {
                painter.info(canvas, area, item, sampleInfo(item))
            }
            // рамка ячейки
            itemRect(item, tmp)
            val border = item.border.ifEmpty { if (item.kind == NavItem.GAUGE) "circle" else "square" }
            linePaint.color = Color.argb(80, 170, 185, 220)
            linePaint.strokeWidth = 1.5f * density
            when (border) {
                "circle" -> drawItemCircleBorder(canvas, tmp, item)
                "none" -> {}
                else -> canvas.drawRect(tmp, linePaint)
            }
        }
        if (regen.enabled) {
            val label = bannerLabel()
            val scale = bannerScale()
            val band = headerBand()
            RegenBannerPainter.bounds(band, regen, scale, label, textPaint, bannerRect)
            RegenBannerPainter.draw(canvas, bannerRect, regen, scale, label, fillPaint, linePaint, textPaint)
        }
        val sel = selectedItem()
        if (sel != null) {
            linePaint.color = Color.rgb(255, 190, 60)
            itemRect(sel, tmp)
            val border = sel.border.ifEmpty { if (sel.kind == NavItem.GAUGE) "circle" else "square" }
            if (border == "circle") {
                drawItemCircleBorder(canvas, tmp, sel)
            } else if (border != "none") {
                canvas.drawRect(tmp, linePaint)
            }
            fillPaint.color = Color.rgb(255, 190, 60)
            canvas.drawCircle(tmp.right, tmp.bottom, HANDLE_DP * density, fillPaint)
        }
        linePaint.color = Color.GRAY
        canvas.drawRect(area, linePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val items = forms[formKey] ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mode = MODE_NONE
                lastX = event.x
                lastY = event.y
                // Плашку прожига можно перетащить по горизонтали прямо в предпросмотре.
                if (regen.enabled) {
                    RegenBannerPainter.bounds(headerBand(), regen, bannerScale(), bannerLabel(), textPaint, bannerRect)
                    if (bannerRect.contains(event.x, event.y)) mode = MODE_BANNER
                }
                val sel = selectedItem()
                if (sel != null && mode == MODE_NONE) {
                    itemRect(sel, tmp)
                    if (hypot(event.x - tmp.right, event.y - tmp.bottom) <= HANDLE_DP * density * 2f) mode = MODE_RESIZE
                }
                if (mode == MODE_NONE) {
                    var hit: NavItem? = null
                    for (i in items.indices.reversed()) {
                        itemRect(items[i], tmp)
                        if (tmp.contains(event.x, event.y)) {
                            hit = items[i]
                            break
                        }
                    }
                    selectedId = hit?.id
                    if (hit != null) mode = MODE_MOVE
                    onSelectionChanged?.invoke()
                }
                downX = event.x
                downY = event.y
                moved = false
                pressHandler.removeCallbacks(longPress)
                if (mode == MODE_MOVE) {
                    pressHandler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!moved) {
                    if (hypot(event.x - downX, event.y - downY) <= slop) return true
                    moved = true
                    pressHandler.removeCallbacks(longPress)
                    lastX = downX
                    lastY = downY
                }
                if (mode == MODE_BANNER) {
                    val next = regen.copy(
                        x = RegenBannerPainter.xFor(headerBand(), regen, bannerScale(), bannerLabel(), textPaint, event.x)
                    )
                    regen = next
                    onRegenChanged?.invoke(next)
                    return true
                }
                val sel = selectedItem()
                if (sel != null && (mode == MODE_MOVE || mode == MODE_RESIZE) && area.width() > 0f && area.height() > 0f) {
                    val dx = (event.x - lastX) / area.width()
                    val dy = (event.y - lastY) / area.height()
                    lastX = event.x
                    lastY = event.y
                    val list = forms[formKey]
                    val idx = list?.indexOfFirst { it.id == sel.id } ?: -1
                    if (list != null && idx >= 0) {
                        if (mode == MODE_MOVE) {
                            var nx = (sel.x + dx).coerceIn(0f, max(0f, 1f - sel.w))
                            var ny = (sel.y + dy).coerceIn(0f, max(0f, 1f - sel.h))
                            if (snapToGrid) {
                                val gx = 1f / gridCols; val gy = 1f / gridRows
                                nx = (nx / gx).roundToInt() * gx
                                ny = (ny / gy).roundToInt() * gy
                                nx = nx.coerceIn(0f, max(0f, 1f - sel.w))
                                ny = ny.coerceIn(0f, max(0f, 1f - sel.h))
                            }
                            list[idx] = sel.copy(x = nx, y = ny)
                        } else {
                            var nw = (sel.w + dx).coerceIn(MIN_SIZE, max(MIN_SIZE, 1f - sel.x))
                            var nh = (sel.h + dy).coerceIn(MIN_SIZE, max(MIN_SIZE, 1f - sel.y))
                            if (snapToGrid) {
                                val gx = 1f / gridCols; val gy = 1f / gridRows
                                nw = (nw / gx).roundToInt() * gx
                                nh = (nh / gy).roundToInt() * gy
                                if (nw < MIN_SIZE) nw = gx
                                if (nh < MIN_SIZE) nh = gy
                            }
                            list[idx] = sel.copy(w = nw, h = nh)
                        }
                        invalidate()
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pressHandler.removeCallbacks(longPress)
                mode = MODE_NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        pressHandler.removeCallbacks(longPress)
        super.onDetachedFromWindow()
    }

    companion object {
        private const val MODE_NONE = 0
        private const val MODE_MOVE = 1
        private const val MODE_RESIZE = 2
        private const val MODE_BANNER = 3
        private const val MIN_SIZE = 0.06f
        private const val HANDLE_DP = 11f
    }
}
