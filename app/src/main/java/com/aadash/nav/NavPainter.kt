package com.aadash.nav

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import com.aadash.obd.MazdaPids
import com.aadash.stats.R
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Рисование элементов раскладки в заданной области. Общий код для экрана в машине (NavRenderer)
 * и предпросмотра в редакторе на телефоне (NavEditorView), поэтому вид совпадает.
 * Положение и размер элемента берутся из долей области, значения и тексты передаёт вызывающий.
 * Если задана тема (theme), циферблат и стрелка рисуются картинками темы из старого интерфейса.
 */
class NavPainter {
    var appContext: android.content.Context? = null
    /** Тема из старого интерфейса; null - плоский вид. */
    var theme: NavThemeRes? = null

    /** Деления: циферблат с делениями (true) или пустой (false). Только для темы. */
    var ticksOn: Boolean = true
    /** Множитель размера текста: подписи, значения и легенда (для плохого зрения). */
    var textScale: Float = 1f
    /** Масштаб под разрешение экрана: 1 при опорной высоте ~800 px. */
    var pxScale: Float = 1f

    /** Шрифт подписей приборов (null - системный). */
    var typeface: Typeface? = null
        set(value) {
            field = value
            text.typeface = value
        }

    private val rectF = RectF()
    private val graphPath = android.graphics.Path()
    private val fill = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
    private val stroke = Paint().apply { style = Paint.Style.STROKE; isAntiAlias = true }
    // Тень у текста: подписи читаются и на светлом ободе циферблата, и на фоновом рисунке
    private val text = Paint().apply {
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
        setShadowLayer(3f, 0f, 1.5f, Color.argb(190, 0, 0, 0))
    }

    /** Фон области: тёмный цвет, поверх него фон темы, если он есть. */
    fun background(c: Canvas, rect: RectF) {
        fill.color = Color.rgb(8, 12, 28)
        c.drawRect(rect, fill)
        val d = theme?.carBackground
        if (d != null) {
            d.setBounds(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt())
            d.draw(c)
        }
    }

    /** Число с запятой: decimals = 0 - целое, иначе две цифры после запятой. */
    fun formatValue(v: Double?, decimals: Int): String {
        if (v == null) return "--"
        if (decimals == 0) return v.roundToInt().toString()
        val k = (v * 100.0).roundToInt()
        val sign = if (k < 0) "-" else ""
        val a = kotlin.math.abs(k)
        return "$sign${a / 100},${(a % 100).toString().padStart(2, '0')}"
    }

    /** Текст показания прибора: до 10 - с десятыми, иначе целое. */
    fun gaugeText(shown: Float, max: Float): String {
        val tenths = max <= 10f
        val key = if (tenths) (shown * 10f).roundToInt() else shown.roundToInt()
        if (!tenths) return key.toString()
        val sign = if (key < 0) "-" else ""
        val a = kotlin.math.abs(key)
        return "$sign${a / 10},${a % 10}"
    }

    /** Текстовое значение: подпись сверху, готовый текст (число и единица) снизу, в своей ячейке. */
    fun info(c: Canvas, area: RectF, item: NavItem, valueText: String, warn: Boolean = false) {
        val left = area.left + item.x * area.width()
        val top = area.top + item.y * area.height()
        val w = item.w * area.width()
        val h = item.h * area.height()
        if (w <= 1f || h <= 1f) return
        val cx = left + w / 2f
        text.color = Color.rgb(170, 185, 220)
        text.textSize = min(h * 0.26f, w / 7f) * textScale
        c.drawText(item.label, cx, top + h * 0.40f, text)
        text.color = if (warn) Color.rgb(255, 90, 70) else Color.WHITE
        text.textSize = min(h * 0.40f, w / 5f) * textScale
        c.drawText(valueText, cx, top + h * 0.86f, text)
    }

    /** Медиа: подпись сверху, название трека снизу (одна строка, при необходимости уменьшенный шрифт). */
    fun media(c: Canvas, area: RectF, item: NavItem, valueText: String) {
        val left = area.left + item.x * area.width()
        val top = area.top + item.y * area.height()
        val w = item.w * area.width()
        val h = item.h * area.height()
        if (w <= 1f || h <= 1f) return
        val cx = left + w / 2f
        text.color = Color.rgb(170, 185, 220)
        text.textSize = min(h * 0.26f, w / 7f) * textScale
        c.drawText(item.label.ifBlank { appContext?.getString(R.string.nav_media_default_label) ?: "Track" }, cx, top + h * 0.34f, text)
        text.color = Color.WHITE
        var size = min(h * 0.34f, w / 6f) * textScale
        while (size > 9f * pxScale && text.measureText(valueText) > w * 0.92f) {
            size -= 1f * pxScale
            text.textSize = size
        }
        text.textSize = size
        c.drawText(valueText, cx, top + h * 0.82f, text)
    }

    /** Прибор: круг (квадрат картинки темы) вписан в свою ячейку, размер задаёт item.size. */
    fun gauge(
        c: Canvas, area: RectF, item: NavItem, shown: Float, valueText: String,
        shown2: Float = 0f, valueText2: String = ""
    ) {
        val cx = area.left + (item.x + item.w / 2f) * area.width()
        val cy = area.top + (item.y + item.h / 2f) * area.height()
        val maxR = minOf(cx - area.left, area.right - cx, cy - area.top, area.bottom - cy).coerceAtLeast(0f)
        val r = min(min(item.w * area.width(), item.h * area.height()) / 2f * item.size, maxR)
        if (r <= 1f) return
        if (item.dialStyle == NavItem.DIAL_HALF_LEFT ||
            item.dialStyle == NavItem.DIAL_HALF_RIGHT ||
            item.dialStyle == NavItem.DIAL_HALF_DUAL
        ) {
            halfGauge(c, cx, cy, r, item, shown, shown2)
            return
        }
        val frac = ((shown - item.min) / (item.max - item.min)).coerceIn(0f, 1f)
        val redFrac = if (item.red > item.min && item.red < item.max)
            (item.red - item.min) / (item.max - item.min) else -1f
        val th = theme
        if (th != null && (th.dialTicks != null || th.dialEmpty != null)) {
            val divisions = GaugeScale.ticks(item.max - item.min, item.min).second - 1
            themedDial(c, cx, cy, r, th, frac, divisions, redFrac)
            if (ticksOn && th.dialTicks != null) tickLabels(c, cx, cy, r, item, th)
        } else {
            flatDial(c, cx, cy, r, frac, redFrac)
        }
        val warn = item.red > item.min && shown >= item.red
        gaugeTexts(c, cx, cy, r, item, valueText, warn)
    }

    /** Полукруглые шкалы: одиночная (левый/правый полукруг) и сдвоенная (две половины в одном круге). */
    private fun halfGauge(
        c: Canvas, cx: Float, cy: Float, r: Float, item: NavItem,
        shown: Float, shown2: Float
    ) {
        val th = theme
        if (item.dialStyle != NavItem.DIAL_HALF_LEFT && item.dialStyle != NavItem.DIAL_HALF_RIGHT) {
            val dial = th?.dialEmpty ?: th?.dialTicks
            if (dial != null) {
                dial.setBounds((cx - r).toInt(), (cy - r).toInt(), (cx + r).toInt(), (cy + r).toInt())
                dial.draw(c)
            } else {
                fill.color = Color.rgb(18, 26, 54)
                c.drawCircle(cx, cy, r, fill)
                stroke.color = Color.rgb(55, 68, 105)
                stroke.strokeWidth = max(1.5f, r * 0.025f)
                c.drawCircle(cx, cy, r - stroke.strokeWidth * 0.5f, stroke)
            }
        }

        val needleColor = if (th != null && Color.alpha(th.indicatorColor) >= 128) {
            th.indicatorColor
        } else {
            Color.WHITE
        }

        val frac1 = if (item.max > item.min) ((shown - item.min) / (item.max - item.min)).coerceIn(0f, 1f) else 0f
        val redFrac1 = if (item.red > item.min && item.red < item.max) (item.red - item.min) / (item.max - item.min) else -1f
        val warn1 = item.red > item.min && shown >= item.red

        when (item.dialStyle) {
            NavItem.DIAL_HALF_LEFT -> {
                drawHalfArc(c, cx, cy, cx - r * 0.18f, cy, r, 115f, 130f, frac1, redFrac1, needleColor, item.min, item.max, ticksOn)
                drawHalfTitle(c, cx - r * 0.24f, cy + r * 0.28f, r * 0.34f, r, item.label, warn1)
            }
            NavItem.DIAL_HALF_RIGHT -> {
                drawHalfArc(c, cx, cy, cx + r * 0.18f, cy, r, 65f, -130f, frac1, redFrac1, needleColor, item.min, item.max, ticksOn)
                drawHalfTitle(c, cx + r * 0.24f, cy + r * 0.28f, r * 0.34f, r, item.label, warn1)
            }
            else -> {
                drawHalfArc(c, cx, cy, cx - r * 0.22f, cy, r, 115f, 130f, frac1, redFrac1, needleColor, item.min, item.max, ticksOn)
                drawHalfTitle(c, cx - r * 0.24f, cy - r * 0.24f, r * 0.34f, r, item.label, warn1)

                val max2 = if (item.max2 > item.min2) item.max2 else item.min2 + 100f
                val frac2 = ((shown2 - item.min2) / (max2 - item.min2)).coerceIn(0f, 1f)
                val redFrac2 = if (item.red2 > item.min2 && item.red2 < max2) (item.red2 - item.min2) / (max2 - item.min2) else -1f
                val warn2 = item.red2 > item.min2 && shown2 >= item.red2
                drawHalfArc(c, cx, cy, cx + r * 0.22f, cy, r, 65f, -130f, frac2, redFrac2, needleColor, item.min2, max2, ticksOn)
                drawHalfTitle(c, cx + r * 0.24f, cy - r * 0.24f, r * 0.34f, r, item.label2, warn2)
            }
        }
    }

    private fun drawHalfArc(
        c: Canvas, cx: Float, cy: Float, pivotX: Float, pivotY: Float, r: Float,
        startDeg: Float, sweepDeg: Float, frac: Float, redFrac: Float, needleColor: Int,
        minVal: Float, maxVal: Float, showLabels: Boolean
    ) {
        val ring = r * 0.84f
        rectF.set(cx - ring, cy - ring, cx + ring, cy + ring)
        stroke.strokeCap = Paint.Cap.BUTT
        stroke.strokeWidth = max(1.5f, r * 0.03f)
        stroke.color = Color.argb(90, 180, 195, 225)
        c.drawArc(rectF, startDeg, sweepDeg, false, stroke)

        if (redFrac > 0f && redFrac < 1f) {
            val redStart = startDeg + sweepDeg * redFrac
            val redSweep = sweepDeg * (1f - redFrac)
            stroke.strokeWidth = max(2f, r * 0.05f)
            stroke.color = Color.rgb(235, 70, 55)
            c.drawArc(rectF, redStart, redSweep, false, stroke)
        }

        val steps = 8
        for (i in 0..steps) {
            val major = (i % 2 == 0)
            val a = (startDeg + sweepDeg * i / steps) * PI / 180.0
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            val inner = if (major) r * 0.72f else r * 0.77f
            stroke.color = if (redFrac > 0f && i.toFloat() / steps >= redFrac) Color.rgb(235, 70, 55) else Color.WHITE
            stroke.strokeWidth = if (major) max(1.5f, r * 0.032f) else max(1f, r * 0.018f)
            c.drawLine(cx + inner * ca, cy + inner * sa, cx + r * 0.84f * ca, cy + r * 0.84f * sa, stroke)
        }

        if (showLabels && maxVal > minVal) {
            val labelR = r * 0.59f
            text.color = Color.WHITE
            text.textSize = max(7.5f * pxScale, r * 0.075f) * textScale
            val stepVal = (maxVal - minVal) / 4f
            val intLabels = abs(stepVal - stepVal.roundToInt()) < 1e-3f && abs(minVal - minVal.roundToInt()) < 1e-3f
            for (j in 0..4) {
                val i = j * 2
                val a = (startDeg + sweepDeg * i / steps) * PI / 180.0
                val lx = cx + labelR * cos(a).toFloat()
                val ly = cy + labelR * sin(a).toFloat()
                val v = minVal + stepVal * j
                val s = if (intLabels) v.roundToInt().toString() else "%.1f".format(Locale.US, v).replace('.', ',')
                c.drawText(s, lx, ly + text.textSize * 0.35f, text)
            }
        }

        val na = (startDeg + sweepDeg * frac) * PI / 180.0
        val tipR = r * 0.61f
        val tx = cx + tipR * cos(na).toFloat()
        val ty = cy + tipR * sin(na).toFloat()
        stroke.color = needleColor
        stroke.strokeWidth = max(2f, r * 0.035f)
        stroke.strokeCap = Paint.Cap.ROUND
        c.drawLine(pivotX, pivotY, tx, ty, stroke)
        stroke.strokeCap = Paint.Cap.BUTT
        fill.color = needleColor
        c.drawCircle(pivotX, pivotY, max(2.5f, r * 0.045f), fill)
    }

    /** Короткая подпись на полушкале с автоподбором размера под ширину [maxW] без наезда на цифры. */
    private fun drawHalfTitle(
        c: Canvas, x: Float, y: Float, maxW: Float, r: Float,
        label: String, warn: Boolean
    ) {
        if (label.isBlank()) return
        text.color = if (warn) Color.rgb(255, 95, 80) else Color.rgb(185, 200, 230)
        var sz = max(7.5f * pxScale, r * 0.10f) * textScale
        text.textSize = sz
        val w = text.measureText(label)
        if (w > maxW && w > 0f) {
            sz = max(6.5f * pxScale, sz * (maxW / w))
            text.textSize = sz
        }
        var out = label
        if (text.measureText(out) > maxW && out.length > 4) {
            while (out.length > 3 && text.measureText("$out…") > maxW) {
                out = out.dropLast(1)
            }
            out = "$out…"
        }
        c.drawText(out, x, y, text)
    }

    /** Плоский вид (без темы): тёмный круг, дуга, деления и стрелка. */
    private fun flatDial(c: Canvas, cx: Float, cy: Float, r: Float, frac: Float, redFrac: Float = -1f) {
        fill.color = Color.rgb(18, 26, 54)
        c.drawCircle(cx, cy, r, fill)

        val ring = r * 0.86f
        rectF.set(cx - ring, cy - ring, cx + ring, cy + ring)
        stroke.strokeWidth = r * 0.07f
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.color = Color.rgb(40, 52, 90)
        c.drawArc(rectF, 135f, 270f, false, stroke)
        stroke.color = if (frac > 0.85f) Color.rgb(255, 80, 60) else Color.rgb(60, 170, 255)
        c.drawArc(rectF, 135f, 270f * frac, false, stroke)
        stroke.strokeCap = Paint.Cap.BUTT
        drawRedZone(c, cx, cy, r, redFrac)

        // деления
        stroke.strokeWidth = r * 0.02f
        stroke.color = Color.rgb(170, 185, 220)
        val ticks = 10
        for (i in 0..ticks) {
            val a = (135.0 + 270.0 * i / ticks) * PI / 180.0
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            c.drawLine(cx + r * 0.70f * ca, cy + r * 0.70f * sa, cx + r * 0.78f * ca, cy + r * 0.78f * sa, stroke)
        }

        // стрелка
        val na = (135.0 + 270.0 * frac) * PI / 180.0
        stroke.strokeWidth = r * 0.035f
        stroke.color = Color.rgb(255, 190, 60)
        c.drawLine(cx, cy, cx + r * 0.66f * cos(na).toFloat(), cy + r * 0.66f * sin(na).toFloat(), stroke)
        fill.color = Color.rgb(255, 190, 60)
        c.drawCircle(cx, cy, r * 0.05f, fill)
    }

    /**
     * Вид темы: картинка циферблата на весь квадрат прибора, поверх неё стрелка. Как в старом интерфейсе,
     * стрелка-картинка занимает тот же квадрат и поворачивается вокруг центра от 225 градусов (минимум) на 270.
     * Если в теме нет картинки стрелки, рисуется линия цвета индикатора темы (приближённо).
     */
    private fun themedDial(
        c: Canvas, cx: Float, cy: Float, r: Float, th: NavThemeRes, frac: Float, divisions: Int,
        redFrac: Float = -1f
    ) {
        // Циферблат темы: пустая картинка без рисок (themedEmptyDialBackground). Риски и подписи
        // рисуем сами — они всегда совпадают со шкалой прибора и не наслаиваются на риски картинки.
        // Для тем без пустого циферблата берём картинку с рисками.
        val dial = th.dialEmpty ?: th.dialTicks
        val l = (cx - r).toInt()
        val t = (cy - r).toInt()
        val rr = (cx + r).toInt()
        val b = (cy + r).toInt()
        if (dial != null) {
            dial.setBounds(l, t, rr, b)
            dial.draw(c)
        }
        if (ticksOn) drawTicks(c, cx, cy, r, divisions)
        drawRedZone(c, cx, cy, r, redFrac)
        val needle = th.needle
        if (th.imageNeedle && needle != null) {
            c.save()
            c.rotate(225f + 270f * frac, cx, cy)
            needle.setBounds(l, t, rr, b)
            needle.draw(c)
            c.restore()
        } else {
            val color = if (Color.alpha(th.indicatorColor) < 128) th.needleColor else th.indicatorColor
            val a = (135.0 + 270.0 * frac) * PI / 180.0
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            stroke.color = color
            stroke.strokeWidth = max(th.indicatorWidth, r * 0.03f)
            stroke.strokeCap = Paint.Cap.ROUND
            c.drawLine(cx + r * 0.30f * ca, cy + r * 0.30f * sa, cx + r * 0.80f * ca, cy + r * 0.80f * sa, stroke)
            stroke.strokeCap = Paint.Cap.BUTT
            fill.color = color
            c.drawCircle(cx, cy, r * 0.04f, fill)
        }
    }

    /** Красная зона (отсечка): дуга от redFrac до конца шкалы, поверх циферблата, под стрелкой. */
    private fun drawRedZone(c: Canvas, cx: Float, cy: Float, r: Float, redFrac: Float) {
        if (redFrac <= 0f || redFrac >= 1f) return
        val start = 135f + 270f * redFrac
        rectF.set(cx - r * 0.86f, cy - r * 0.86f, cx + r * 0.86f, cy + r * 0.86f)
        stroke.strokeCap = Paint.Cap.BUTT
        stroke.strokeWidth = r * 0.05f
        stroke.color = Color.rgb(235, 70, 55)
        c.drawArc(rectF, start, 135f + 270f - start, false, stroke)
    }

    /** Деления шкалы, когда циферблат темы пустой или его рисок не хватает под текущую шкалу. */
    private fun drawTicks(c: Canvas, cx: Float, cy: Float, r: Float, divisions: Int) {
        if (divisions <= 0) return
        // Плотное кольцо рисок: между двумя соседними цифрами —
        // 3 риски: 2 маленькие и 1 средняя (больше маленьких, но меньше основной).
        // Цифра попадает на 5-ю риску от предыдущей (индекс 4).
        val subdiv = 4
        val total = divisions * subdiv
        stroke.strokeCap = Paint.Cap.BUTT
        for (i in 0..total) {
            val pos = i % subdiv
            val major = (pos == 0)
            val medium = (pos == subdiv / 2)
            val a = (135.0 + 270.0 * i / total) * PI / 180.0
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            val inner = when {
                major -> r * 0.72f
                medium -> r * 0.76f
                else -> r * 0.80f
            }
            stroke.color = Color.WHITE
            stroke.strokeWidth = when {
                major -> r * 0.04f
                medium -> r * 0.03f
                else -> r * 0.02f
            }
            c.drawLine(cx + inner * ca, cy + inner * sa, cx + r * 0.84f * ca, cy + r * 0.84f * sa, stroke)
        }
    }

    /**
     * Числа шкалы у делений, внутри круга. Число подписей и значения берутся из min/max прибора
     * (в масштабе прибора: обороты в тысячах, своя отсечка у каждой машины). Угол i-й подписи
     * 135 + 270*i/(N-1), как в старом интерфейсе; N = 9, а при небольшом диапазоне (целом или
     * с шагом 0,5) шаг подписей 1 или 0,5. Удалённость от центра приближённо берётся из
     * отступа sv_tickPadding темы.
     */
    private fun tickLabels(c: Canvas, cx: Float, cy: Float, r: Float, item: NavItem, th: NavThemeRes) {
        val range = item.max - item.min
        if (range <= 0f) return
        val (step, n) = GaugeScale.ticks(range, item.min)
        val intLabels = abs(step - step.roundToInt()) < 1e-4f && abs(item.min - item.min.roundToInt()) < 1e-4f
        // Кольцо подписей всегда внутри рисок и на тёмном поле циферблата: у тем
        // разные обода, поэтому отступ не берём из sv_tickPadding.
        val radius = r * 0.62f
        text.color = Color.WHITE
        text.textSize = max(r * 0.085f, 9f * pxScale) * textScale
        for (i in 0 until n) {
            val v = item.min + step * i
            val deg = 135f + 270f * i / (n - 1)
            val a = deg * PI / 180.0
            val x = cx + radius * cos(a).toFloat()
            val y = cy + radius * sin(a).toFloat()
            val s = if (intLabels) v.roundToInt().toString() else "%.1f".format(Locale.US, v).replace('.', ',')
            c.save()
            if (th.tickRotation) c.rotate(deg + 90f, x, y)
            c.drawText(s, x, y + text.textSize * 0.35f, text)
            c.restore()
        }
    }

    /** График (одиночный или совмещённый): линии по истории pid, сетка, легенда. */
    fun graph(c: Canvas, area: RectF, g: GraphDef) {
        // Подписи графика считаются от размера области, а не в абсолютных пикселях:
        // на большом экране машины и в маленьком предпросмотре на телефоне вид одинаковый.
        val unit = min(area.width(), area.height())
        if (unit < 32f) return
        val titleSize = max(11f * pxScale, unit * 0.07f) * textScale
        val subSize = titleSize * 0.72f
        var legendSize = max(10f * pxScale, unit * 0.055f) * textScale

        val left = area.left + area.width() * 0.06f
        val right = area.right - area.width() * 0.04f
        val top = area.top + titleSize * 2f
        val bottom = area.bottom - if (g.pids.size > 1) legendSize * 2.1f else legendSize * 0.8f
        if (right - left < 10f || bottom - top < 10f) return

        // окно времени
        val now = SystemClock.uptimeMillis()
        val windowMs = g.windowMin * 60_000L
        val cutoff = now - windowMs

        // собрать точки по pid без промежуточных списков
        val series = ArrayList<List<Pair<Long, Double>>>(g.pids.size)
        var yMin = Double.POSITIVE_INFINITY
        var yMax = Double.NEGATIVE_INFINITY
        var hasVals = false
        for (pid in g.pids) {
            val pts = NavData.historySince(pid, cutoff)
            series.add(pts)
            for (p in pts) {
                hasVals = true
                if (p.second < yMin) yMin = p.second
                if (p.second > yMax) yMax = p.second
            }
        }

        // Y-диапазон
        if (g.autoScaleY && hasVals) {
            if (yMax - yMin < 1e-6) { yMin -= 1.0; yMax += 1.0 }
            val pad = (yMax - yMin) * 0.1
            yMin -= pad; yMax += pad
        } else {
            // из PidDef
            yMin = Double.POSITIVE_INFINITY
            yMax = Double.NEGATIVE_INFINITY
            var hasDef = false
            for (pid in g.pids) {
                val def = MazdaPids.byId(pid) ?: continue
                hasDef = true
                if (def.min < yMin) yMin = def.min
                if (def.max > yMax) yMax = def.max
            }
            if (!hasDef || yMax <= yMin) { yMin = 0.0; yMax = 100.0 }
        }

        // сетка
        if (g.grid) {
            stroke.strokeWidth = 1f * pxScale
            stroke.color = Color.argb(60, 170, 185, 220)
            for (i in 0..4) {
                val yy = top + (bottom - top) * i / 4f
                c.drawLine(left, yy, right, yy, stroke)
            }
            for (i in 0..4) {
                val xx = left + (right - left) * i / 4f
                c.drawLine(xx, top, xx, bottom, stroke)
            }
        }
        // рамка
        stroke.strokeWidth = 1.5f * pxScale
        stroke.color = Color.argb(120, 170, 185, 220)
        c.drawRect(left, top, right, bottom, stroke)

        // линии через переиспользуемый Path
        for (idx in g.pids.indices) {
            val pts = series[idx]
            if (pts.size < 2) continue
            val color = if (idx < g.colors.size) g.colors[idx] else 0xFF3AA6FF.toInt()
            stroke.color = color
            stroke.strokeWidth = g.thickness * pxScale
            stroke.strokeCap = Paint.Cap.ROUND
            stroke.strokeJoin = Paint.Join.ROUND
            graphPath.reset()
            var first = true
            for (p in pts) {
                val t = ((p.first - cutoff).toFloat() / windowMs).coerceIn(0f, 1f)
                val x = left + (right - left) * t
                val frac = ((p.second - yMin) / (yMax - yMin)).coerceIn(0.0, 1.0).toFloat()
                val y = bottom - (bottom - top) * frac
                if (first) {
                    graphPath.moveTo(x, y)
                    first = false
                } else {
                    graphPath.lineTo(x, y)
                }
            }
            c.drawPath(graphPath, stroke)
            stroke.strokeCap = Paint.Cap.BUTT
            stroke.strokeJoin = Paint.Join.MITER
        }

        // заголовок и окно времени
        text.color = Color.WHITE
        text.textSize = titleSize
        text.textAlign = Paint.Align.LEFT
        c.drawText(g.name, left, area.top + titleSize * 1.25f, text)
        text.textSize = subSize
        text.color = Color.rgb(170, 185, 220)
        text.textAlign = Paint.Align.RIGHT
        c.drawText(appContext?.getString(R.string.nav_graph_window_fmt, g.windowMin) ?: "${g.windowMin} min", right, area.top + titleSize * 1.25f, text)
        text.textAlign = Paint.Align.CENTER

        // легенда (если >1): крупная, во всю ширину графика, с подгонкой по месту
        if (g.pids.size > 1) {
            val names = g.pids.map { pid ->
                val pd = MazdaPids.byId(pid)
                if (appContext != null && pd != null) pd.short(appContext!!) else pid
            }
            text.textSize = legendSize
            val dotR = legendSize * 0.32f
            val gapAfterDot = legendSize * 0.6f
            val itemGap = legendSize * 1.6f
            var totalW = 0f
            for (nm in names) totalW += dotR * 2f + gapAfterDot + text.measureText(nm) + itemGap
            val availW = right - left
            if (totalW > availW && totalW > 0f) {
                legendSize = max(9f * pxScale, legendSize * availW / totalW)
                text.textSize = legendSize
            }
            val r = legendSize * 0.32f
            val gap = legendSize * 0.6f
            val step = legendSize * 1.6f
            val ly = area.bottom - legendSize * 1.05f
            var lx = left
            text.textAlign = Paint.Align.LEFT
            for ((idx, nm) in names.withIndex()) {
                val color = if (idx < g.colors.size) g.colors[idx] else 0xFF3AA6FF.toInt()
                fill.color = color
                c.drawCircle(lx + r, ly - legendSize * 0.32f, r, fill)
                text.color = Color.rgb(200, 210, 240)
                c.drawText(nm, lx + r * 2f + gap, ly, text)
                lx += r * 2f + gap + text.measureText(nm) + step
            }
            text.textAlign = Paint.Align.CENTER
        }
    }

    /** Индикатор связи с адаптером: маленькая точка в правом верхнем углу области. */
    fun linkBadge(c: Canvas, area: RectF, state: Int) {
        val r = 5f * pxScale
        val pad = 10f * pxScale
        fill.color = when (state) {
            com.aadash.obd.ObdBridgeService.LINK_OK -> Color.rgb(70, 210, 110)
            com.aadash.obd.ObdBridgeService.LINK_WAIT -> Color.rgb(255, 190, 60)
            else -> Color.rgb(235, 75, 75)
        }
        c.drawCircle(area.right - pad, area.top + pad, r, fill)
    }

    /** Подписи прибора: показание, единицы и название. */
    private fun gaugeTexts(c: Canvas, cx: Float, cy: Float, r: Float, item: NavItem, valueText: String, warn: Boolean = false) {
        text.color = if (warn) Color.rgb(255, 90, 70) else Color.WHITE
        text.textSize = r * 0.30f * textScale
        c.drawText(valueText, cx, cy + r * 0.11f, text)
        text.color = Color.rgb(170, 185, 220)
        text.textSize = r * 0.13f * textScale
        c.drawText(item.unit, cx, cy + r * 0.30f, text)
        text.textSize = r * 0.14f * textScale
        // Название прибора — в нижнем разрыве шкалы, не на ободе циферблата
        c.drawText(item.label, cx, cy + r * 0.66f, text)
    }

    companion object {
        /** Опорный размер области: pxScale = 1 при меньшей стороне ~800 px. */
        private const val REFERENCE_SIZE = 800f

        /**
         * Масштаб размеров под область: тот же, что на экране машины. По нему предпросмотр
         * на телефоне и шапка с плашкой прожига выглядят как уменьшенный экран машины.
         */
        fun scaleFor(width: Float, height: Float): Float =
            (min(width, height) / REFERENCE_SIZE).coerceIn(0.6f, 3f)
    }
}
