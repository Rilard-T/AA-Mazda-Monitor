package com.aadash.stats

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.media.MediaMetadata
import android.os.Build
import android.os.Bundle
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.InputDeviceCompat
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.aadash.datastore.UserPreference
import com.aadash.prefs.SettingsViewModel
import com.aadash.prefs.dataStore
import com.aadash.stats.databinding.FragmentDashboardBinding
import com.aadash.utils.CountDownLatch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.math.abs


open class DashboardFragment : AlbumArt() {
    lateinit var rootView: View
    lateinit var mLayoutDashboard: ConstraintLayout

    val gaugeRefresher = GaugeRefresher()
    private val obdService = ObdServiceClient()

    private lateinit var mBtnNext: ImageButton
    private lateinit var mBtnPrev: ImageButton
    private lateinit var mTitleElement: TextView
    private lateinit var mWrapper: RelativeLayout
    lateinit var mConStatus: TextView

    var guages = arrayOfNulls<GaugeFragment>(3)
    var displays = arrayOfNulls<DisplayFragment>(4)
    var gaugeViews = arrayOfNulls<FragmentContainerView>(3)

    private var screensAnimating = false
    private var mStarted = false
    lateinit var binding: FragmentDashboardBinding
    lateinit var chartFragment: ChartFragment
    lateinit var settingsViewModel: SettingsViewModel

    val viewReady = CountDownLatch(1)
    private var lastBackground: Int = 0
    val albumArtReady = CountDownLatch(2)
    var shouldDisplayArtwork = false
    var displayingArtwork = false
    var albumBlurEffect: RenderEffect? = null
        set(value) {
            if (Build.VERSION.SDK_INT >= 31) {
                if (displayingArtwork) {
                    binding.blurEffect = value
                }
                field = value
            }
        }
        get() {
            return if (Build.VERSION.SDK_INT >= 31) field else null
        }
    var albumColorFilter: PorterDuffColorFilter? = null
        set(value) {
            field = value
            if (displayingArtwork) {
                binding.colorFilter = value
            }
        }

    companion object {
        const val DISPLAY_OFFSET = 3
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsViewModel = ViewModelProvider(this)[SettingsViewModel::class.java]
        val context = requireContext()
        obdService.connect(context)
        val registerWithView = { call: suspend (Flow<UserPreference>) -> Unit ->
            lifecycleScope.launch {
                viewReady.await()
                call(context.dataStore.data)
            }
        }
        registerWithView {
            data -> data.map {
                it.selectedBackground
            }.distinctUntilChanged().collect {
                setupBackground(it)
                albumArtReady.countDown()
            }
        }
        registerWithView {
            data -> data.collect {
                val screenIndex = abs(it.currentScreen) % it.screensCount
                val screens = it.screensList[screenIndex]
                val showChartChanged = binding.showChart != it.showChart
            binding.title = screens.title
            binding.showBtns = false
            settingsViewModel.chartVisible.value = it.showChart
                settingsViewModel.minMaxBelow.value = it.minMaxBelow
                shouldDisplayArtwork = it.albumArt

                albumArtReady.countDown()

                if (it.showChart) {
                    chartFragment.setupItems(
                        screens.gaugesList.mapIndexed { index, display ->
                            gaugeRefresher.updateIfNeeded(index, screenIndex, display)
                        }.toTypedArray()
                    )
                } else {
                    screens.gaugesList.forEachIndexed { index, display ->
                        if (showChartChanged || gaugeRefresher.hasChanged(index, display)) {
                            val clock = gaugeRefresher.populateQuery(index, screenIndex, display)
                            guages[index]?.setupClock(clock)
                        }
                    }
                }
                screens.displaysList.forEachIndexed { index, display ->
                    if (gaugeRefresher.hasChanged(index + DISPLAY_OFFSET, display)) {
                        val td = gaugeRefresher.populateQuery(
                            index + DISPLAY_OFFSET,
                            screenIndex,
                            display
                        )
                        displays[index]?.setupElement(td)
                    }
                }
                gaugeRefresher.makeExecutors(obdService)
            }
        }
        registerWithView {
            data -> data.map {
                it.opacity
            }.distinctUntilChanged().collect {
                binding.gaugeAlpha = if (it == 0) 1f else 0.01f * it
            }
        }
        registerWithView {
            data -> data.map {
                it.darkenArt
            }.distinctUntilChanged().collect {
                albumColorFilter = if (it != 0) {
                    PorterDuffColorFilter(
                        Color.valueOf(0f, 0f, 0f, it * 0.01f).toArgb(),
                        PorterDuff.Mode.DARKEN,
                    )
                } else null
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            registerWithView {
                data -> data.map {
                    it.blurArt
                }.distinctUntilChanged().collect {
                    albumBlurEffect = if (it != 0) {
                        val blurFloat = it.toFloat()
                        RenderEffect.createBlurEffect(
                            blurFloat, blurFloat,
                            Shader.TileMode.MIRROR
                        )
                    } else null
                }
            }
        }
        registerWithView {
            data -> data.map {
                it.selectedFont
            }.distinctUntilChanged().collect(
                this@DashboardFragment::setupTypeface
            )
        }
        registerWithView {
            data -> data.map {
                it.centerGaugeLarge
            }.distinctUntilChanged().collect(
                this@DashboardFragment::updateScale
            )
        }
        registerWithView {
            data -> data.map {
                it.showMusic
            }.distinctUntilChanged().collect {
                binding.showMusic = it
                binding.musicInfo.isSelected = true
            }
        }
        registerWithView {
            data -> data.map {
                listOf(it.gaugeScale, it.valueScale, it.labelScale, if (it.hideHeader) 1 else 0)
            }.distinctUntilChanged().collect {
                applySizes(it[0], it[1], it[2], it[3] == 1)
            }
        }
        registerWithView {
            data -> data.map { it.hideObdIndicator }.distinctUntilChanged().collect {
                binding.showObdDot = !it
            }
        }
        registerWithView {
            data -> data.map { it.ecoMode }.distinctUntilChanged().collect {
                gaugeRefresher.setEcoMode(it)
            }
        }
        registerWithView{
            gaugeRefresher.connectStatus.collect {
                binding.status = when (it) {
                    ConnectStatus.CONNECTING_SERVICE -> R.string.status_connecting_torque
                    ConnectStatus.CONNECTING_ECU -> R.string.status_connecting_to_ecu
                    ConnectStatus.SETUP_GAUGE -> R.string.status_setup_gauges
                    ConnectStatus.CONNECTED -> null
                }
                val dotColor = when (it) {
                    ConnectStatus.CONNECTED -> 0xFF22C55E.toInt()
                    ConnectStatus.CONNECTING_ECU, ConnectStatus.SETUP_GAUGE -> 0xFFFACC15.toInt()
                    ConnectStatus.CONNECTING_SERVICE -> 0xFF94A3B8.toInt()
                }
                binding.obdLinkDot.backgroundTintList = android.content.res.ColorStateList.valueOf(dotColor)
            }
        }
    }

    private var keyDownReceiver: BroadcastReceiver? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        Timber.i("onCreateView")
        binding = FragmentDashboardBinding.inflate(inflater, container, false)

        settingsViewModel.typefaceLiveData.observe(viewLifecycleOwner) {
            binding.font = it
        }
        settingsViewModel.chartVisible.observe(viewLifecycleOwner) {
            binding.showChart = it
        }
        settingsViewModel.minMaxBelow.observe(viewLifecycleOwner) {
            binding.minMaxBelow = it
        }

        rootView = binding.root

        mLayoutDashboard = rootView.findViewById(R.id.layoutDashboard)
        mBtnNext = binding.nextBtn
        mBtnPrev = binding.prevButton
        mBtnNext.setOnClickListener { setScreen(1) }
        mBtnPrev.setOnClickListener  { setScreen(-1) }
        binding.chartBtn.setOnClickListener { toggleShowChart(binding.showChart != true)  }
        mTitleElement = binding.textTitle
        mWrapper = binding.includeWrap
        mConStatus = binding.conStatus
        gaugeViews[0] = binding.gaugeLeft
        gaugeViews[1] = binding.gaugeCenter
        gaugeViews[2] = binding.gaugeRight

        guages[0] = childFragmentManager.findFragmentById(R.id.gaugeLeft)!! as GaugeFragment
        guages[1] = childFragmentManager.findFragmentById(R.id.gaugeCenter)!! as GaugeFragment
        guages[2] = childFragmentManager.findFragmentById(R.id.gaugeRight)!! as GaugeFragment
        displays[0] = childFragmentManager.findFragmentById(R.id.display1)!! as DisplayFragment
        displays[1] = childFragmentManager.findFragmentById(R.id.display2)!! as DisplayFragment
        displays[2] = childFragmentManager.findFragmentById(R.id.display3)!! as DisplayFragment
        displays[3] = childFragmentManager.findFragmentById(R.id.display4)!! as DisplayFragment
        displays[2]!!.isBottomDisplay = true
        displays[3]!!.isBottomDisplay = true
        chartFragment = childFragmentManager.findFragmentById(R.id.chartFrag)!! as ChartFragment
        val filter = IntentFilter().apply { addAction("KEY_DOWN") }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(p0: Context?, intent: Intent?) {
                if (intent?.getIntExtra("KEY_CODE", 0) == KeyEvent.KEYCODE_DPAD_CENTER) {
                    toggleShowChart(binding.showChart != true)
                }
            }
        }
        keyDownReceiver = receiver
        LocalBroadcastManager.getInstance(requireContext())
            .registerReceiver(receiver, filter)
        val gestureDetector =
            GestureDetector(rootView.context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float
                ): Boolean {
                    if (e1 != null) {
                        val diffX = e2.x - e1.x
                        val diffY = e2.y - e1.y

                        // Set a minimum swipe distance threshold (e.g., 100 pixels)
                        if (abs(diffX) > abs(diffY) && abs(diffX) > 100) {
                            if (diffX > 0) {
                                // Swipe Right
                                setScreen(-1)
                            } else {
                                // Swipe Left
                                setScreen(1)
                            }
                            return true
                        } else if (abs(diffY) > abs(diffX) && abs(diffY) > 100) {
                            toggleShowChart(binding.showChart != true)
                        }
                    }
                    return false
                }
            })
        rootView.setOnTouchListener { v, event ->
            gestureDetector.onTouchEvent(event)
            if (event.action == MotionEvent.ACTION_UP) {
                v.performClick() // Handle accessibility
            }
            true
        }
        configureRotaryInput()
        return rootView
    }


    fun setScreen(direction: Int) {
        if (screensAnimating) return
        screensAnimating = true
        val duration = resources.getInteger(android.R.integer.config_shortAnimTime).toLong()
        mTitleElement.animate().alpha(0f).duration = duration
        mWrapper.animate()!!.translationX((rootView.width * -direction).toFloat()).setDuration(
            duration
        ).alpha(0f).setListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) {
                screensAnimating = false
            }

            override fun onAnimationEnd(animation: Animator) {
                val ctx = context
                if (ctx == null || !isAdded) {
                    screensAnimating = false
                    return
                }
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        ctx.dataStore.updateData { currentSettings ->
                            currentSettings.toBuilder().setCurrentScreen(
                                (currentSettings.screensCount +
                                        currentSettings.currentScreen +
                                        direction
                                        ) % currentSettings.screensCount
                            ).build()
                        }
                        mWrapper.translationX = (rootView.width * direction).toFloat()
                        mWrapper.alpha = 1f
                        mWrapper.animate().setListener(object : AnimatorListenerAdapter() {
                            override fun onAnimationCancel(animation: Animator) {
                                screensAnimating = false
                            }

                            override fun onAnimationEnd(animation: Animator) {
                                screensAnimating = false
                            }
                        }).translationX(0f).duration = duration
                        mTitleElement.animate().alpha(1f).duration = duration
                    } catch (e: Exception) {
                        screensAnimating = false
                    }
                }
            }
        })
    }

    fun toggleShowChart(showChart: Boolean) {
        if (screensAnimating) return
        screensAnimating = true
        mWrapper.animate()!!.alpha(0f).setDuration(
            300
        ).setListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) {
                screensAnimating = false
            }

            override fun onAnimationEnd(animation: Animator) {
                mWrapper.animate()!!.alpha(1f).setDuration(300).setListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationCancel(animation: Animator) {
                            screensAnimating = false
                        }

                        override fun onAnimationEnd(animation: Animator) {
                            screensAnimating = false
                        }
                    }
                )
                val ctx = context ?: return
                viewLifecycleOwner.lifecycleScope.launch {
                    ctx.dataStore.updateData { currentSettings ->
                        currentSettings.toBuilder().setShowChart(showChart).build()
                    }
                }
            }
        })
    }

    override fun onResume() {
        Timber.d("onResume")
        super.onResume()
        lifecycleScope.launch {
            gaugeRefresher.makeExecutors(obdService)
        }
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            viewReady.countDown()
        }
    }

    override fun onStop() {
        super.onStop()
        mStarted = false
    }

    override fun onPause() {
        Timber.d("onPause")
        super.onPause()
        gaugeRefresher.stopExecutors()
    }

    override fun onDestroy() {
        super.onDestroy()
        obdService.onDestroy(requireContext())
        gaugeRefresher.shutdown()
    }

    override suspend fun onMediaChanged(medadata: MediaMetadata?) {
        binding.musicText = musicLine(medadata)
        Timber.i("Got new metadata $medadata shouldDisplay: $shouldDisplayArtwork")
        albumArtReady.await()
        if (!shouldDisplayArtwork) return
        if (medadata != null) {
            binding.backgroundBitmap = metaDataToArt(medadata)
            if (binding.backgroundBitmap != null) {
                binding.blurEffect = albumBlurEffect
                binding.colorFilter = albumColorFilter
                displayingArtwork = true
                return
            }
        }
        setupBackground(lastBackground)
    }

    private fun applySizes(gauge: Int, value: Int, label: Int, hideHeader: Boolean) {
        fun pct(v: Int) = (if (v == 0) 100 else v) / 100f
        binding.gaugeScale = pct(gauge)
        binding.hideHeader = hideHeader
        settingsViewModel.valueScale.value = pct(value)
        settingsViewModel.labelScale.value = pct(label)
    }

    private fun musicLine(m: MediaMetadata?): String {
        val title = m?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        val artist = (m?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST))?.trim().orEmpty()
        return listOf(artist, title).filter { it.isNotEmpty() }.joinToString(" — ")
    }

    private fun updateScale(largeCenter: Boolean) {
        binding.largeCenter = largeCenter
    }

    private fun setupBackground(newBackground: String?) {
        lastBackground = context?.let {
            resources.getIdentifier(
                newBackground ?: "background_incar_black",
                "drawable",
                it.packageName
            )
        } ?: lastBackground
        setupBackground(lastBackground)
    }

    private fun setupBackground(resource: Int) {
        binding.blurEffect = null
        binding.colorFilter = null
        displayingArtwork = false
        binding.backgroundResource = resource
    }

    fun configureRotaryInput() {
        rootView.setOnGenericMotionListener { _, ev ->
            if (ev.action == MotionEvent.ACTION_SCROLL &&
                ev.isFromSource(InputDeviceCompat.SOURCE_MOUSE)
            ) {
                val delta = ev.getAxisValue(MotionEvent.AXIS_VSCROLL)
                setScreen(if (delta < 0) 1 else -1)
                true
            } else {
                false
            }
        }
    }

    fun setupTypeface(selectedFont: String) {
        Timber.d("font: $selectedFont")
        val font = when (selectedFont) {
            "segments" -> R.font.digital
            "seat" -> R.font.seat_metastyle_monodigit_regular
            "audi" -> R.font.auditypedisplayhigh
            "vw" -> R.font.vwtextcarui_regular
            "vw2" -> R.font.vwthesis_mib_regular
            "frutiger" -> R.font.frutiger
            "vw3" -> R.font.vw_digit_reg
            "skoda" -> R.font.skoda
            "larabie" -> R.font.larabie
            "ford" -> R.font.unitedsans
            "ev" -> R.font.ev
            else -> R.font.digital
        }
        settingsViewModel.setFont(font)
    }

    override fun onDestroyView() {
        keyDownReceiver?.let { receiver ->
            context?.let { LocalBroadcastManager.getInstance(it).unregisterReceiver(receiver) }
        }
        keyDownReceiver = null
        super.onDestroyView()
    }

}
