package com.aadash.nav

import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import com.aadash.stats.R
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.LifecycleOwner
import com.aadash.obd.ObdBridgeService
import com.aadash.stats.NotiService
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import timber.log.Timber

/** Вход для Android Auto в категории навигации: приборы рисуются на всей поверхности. */
class NavCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = NavSession()
}

class NavSession : Session() {
    private var conn: ServiceConnection? = null
    private var screen: NavScreen? = null

    private val mediaRegistrations = HashMap<Int, () -> Unit>()
    private val mediaUpdates = MutableSharedFlow<MediaMetadata?>(extraBufferCapacity = 1)
    private var mediaJob: Job? = null

    override fun onCreateScreen(intent: Intent): Screen {
        // запускаем и держим службу связи с адаптером, пока открыт экран
        ObdBridgeService.start(carContext)
        val c = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {}
            override fun onServiceDisconnected(name: ComponentName?) {}
        }
        conn = c
        try {
            carContext.bindService(Intent(carContext, ObdBridgeService::class.java), c, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) {
            conn = null
        }
        NavScreen.currentIndex = 0
        NavData.start()
        startMediaTracking()

        carContext.getCarService(AppManager::class.java).setSurfaceCallback(NavRenderer(carContext))

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            // после выхода в меню магнитолы и возврата хост отдаёт прежнюю (маленькую) область,
            // пока не перезапросить шаблон: обновляем его при каждом показе экрана
            override fun onStart(owner: LifecycleOwner) {
                screen?.invalidate()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                stopMediaTracking()
                NavData.stop()
                conn?.let {
                    try {
                        carContext.unbindService(it)
                    } catch (e: Exception) {
                    }
                }
                conn = null
            }
        })
        return NavScreen(carContext).also { screen = it }
    }

    private fun startMediaTracking() {
        Timber.i("Media: notification access enabled = %s", NotiService.isNotificationAccessEnabled(carContext))
        if (!NotiService.isNotificationAccessEnabled(carContext)) return
        mediaJob = lifecycleScope.launch {
            mediaUpdates.asSharedFlow().distinctUntilChangedBy { meta ->
                listOf(
                    meta?.getString(MediaMetadata.METADATA_KEY_TITLE),
                    meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ).hashCode()
            }.collect { meta ->
                val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
                val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                val text = when {
                    !artist.isNullOrBlank() && !title.isNullOrBlank() -> "$artist — $title"
                    !title.isNullOrBlank() -> title
                    !artist.isNullOrBlank() -> artist
                    else -> null
                }
                NavData.setText("media_title", text)
            }
        }
        registerMediaSessions()
    }

    private var sessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var mediaManager: MediaSessionManager? = null

    private fun registerMediaSessions() {
        val mm = ContextCompat.getSystemService(carContext, MediaSessionManager::class.java) ?: return
        val component = ComponentName(carContext, NotiService::class.java)
        sessionsListener?.let { prev ->
            try { mediaManager?.removeOnActiveSessionsChangedListener(prev) } catch (_: Exception) {}
        }
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            updateMediaSessions(controllers ?: emptyList())
        }
        try {
            mm.addOnActiveSessionsChangedListener(listener, component)
            mediaManager = mm
            sessionsListener = listener
            val sessions = mm.getActiveSessions(component)
            Timber.i("Media: active sessions = %d: %s", sessions.size, sessions.map { it.packageName + " / " + it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) }.joinToString())
            updateMediaSessions(sessions)
        } catch (e: SecurityException) {
            Timber.e("No permission to read media", e)
        }
    }

    private fun updateMediaSessions(controllers: List<MediaController>) {
        val found = controllers.map { mc ->
            val code = mc.sessionToken.hashCode()
            if (!mediaRegistrations.containsKey(code)) {
                val cb = object : MediaController.Callback() {
                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        lifecycleScope.launch { mediaUpdates.emit(metadata) }
                    }

                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        if (isActive(state)) {
                            lifecycleScope.launch { mediaUpdates.emit(mc.metadata) }
                        }
                    }
                }
                mc.registerCallback(cb)
                mediaRegistrations[code] = {
                    mc.unregisterCallback(cb)
                    mediaRegistrations.remove(code)
                }
                val meta = mc.metadata
                if (meta != null && (!meta.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank() || isActive(mc.playbackState))) {
                    lifecycleScope.launch { mediaUpdates.emit(meta) }
                }
            }
            code
        }.toSet()
        mediaRegistrations.filterNot { found.contains(it.key) }.forEach { it.value() }
    }

    private fun isActive(state: PlaybackState?): Boolean = when (state?.state) {
        PlaybackState.STATE_PLAYING,
        PlaybackState.STATE_BUFFERING,
        PlaybackState.STATE_CONNECTING,
        PlaybackState.STATE_FAST_FORWARDING,
        PlaybackState.STATE_REWINDING,
        PlaybackState.STATE_SKIPPING_TO_NEXT,
        PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
        PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM -> true
        else -> false
    }

    private fun stopMediaTracking() {
        mediaJob?.cancel()
        mediaJob = null
        sessionsListener?.let { listener ->
            try { mediaManager?.removeOnActiveSessionsChangedListener(listener) } catch (_: Exception) {}
        }
        sessionsListener = null
        mediaManager = null
        mediaRegistrations.values.toList().forEach { it() }
        mediaRegistrations.clear()
        NavData.setText("media_title", null)
    }
}

class NavScreen(carContext: CarContext) : Screen(carContext) {
    companion object {
        @Volatile var currentIndex: Int = 0
    }

    fun screenCount(): Int = 1 + NavLayoutStore.layout.graphs.size

    private fun screenName(i: Int): String = if (i == 0) "Приборы" else NavLayoutStore.layout.graphs.getOrNull(i - 1)?.name ?: "График $i"

    override fun onGetTemplate(): Template {
        val exit = Action.Builder()
            .setTitle(carContext.getString(R.string.nav_exit))
            .setOnClickListener { carContext.finishCarApp() }
            .build()
        val strip = ActionStrip.Builder()
        val count = screenCount()
        // Вариант A: первые 2 экрана кнопками, остальные через «⋯»
        val buttonCount = if (count <= 3) count else 2
        for (i in 0 until buttonCount) {
            val idx = i
            val btn = Action.Builder()
                .setTitle(screenName(i).take(10))
                .setOnClickListener {
                    currentIndex = idx
                    invalidate()
                }
                .build()
            strip.addAction(btn)
        }
        if (count > buttonCount) {
            val more = Action.Builder()
                .setTitle("⋯")
                .setOnClickListener {
                    carContext.getCarService(androidx.car.app.ScreenManager::class.java)
                        .push(NavScreensScreen(carContext, this@NavScreen))
                }
                .build()
            strip.addAction(more)
        }
        strip.addAction(exit)
        return NavigationTemplate.Builder()
            .setActionStrip(strip.build())
            .build()
    }
}
