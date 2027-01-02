package dev.od.cusemit

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.od.cusemit.data.Connectivity
import dev.od.cusemit.data.Fonts
import dev.od.cusemit.data.HandsFreeStore
import dev.od.cusemit.data.SettingsStore
import dev.od.cusemit.data.SyncStore
import dev.od.cusemit.audio.LocalSpeech
import dev.od.cusemit.data.SpeechModels
import dev.od.cusemit.data.VoiceEngine
import dev.od.cusemit.data.VoiceStore
import dev.od.cusemit.monitor.MonitorHostService
import dev.od.cusemit.monitor.MonitorStore
import dev.od.cusemit.ui.MainScreen

/** Process-wide UI facts the screens react to. */
object AppState {
    private const val FULLSCREEN = "app.clock.fullscreen"

    /** False while the app is in the background: listening and voice work stop. */
    var resumed by mutableStateOf(true)

    /** Whether the status and navigation bars are hidden. */
    var fullscreen by mutableStateOf(true)
        private set

    fun init() {
        fullscreen = SettingsStore.prefs().getBoolean(FULLSCREEN, true)
    }

    fun updateFullscreen(value: Boolean) {
        fullscreen = value
        SettingsStore.prefs().edit().putBoolean(FULLSCREEN, value).apply()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        SettingsStore.init(applicationContext)
        Fonts.init(applicationContext)
        AppState.init()
        VoiceStore.init()
        SpeechModels.init(applicationContext)
        VoiceEngine.init()
        HandsFreeStore.init()
        SyncStore.init()
        Connectivity.init(applicationContext)
        MonitorStore.init(applicationContext)
        // A saved key is checked again on launch, so the microphone is ready without a visit to settings.
        if (savedInstanceState == null && VoiceStore.apiKey.isNotEmpty() && !VoiceStore.verified) VoiceStore.checkKey()

        // A clock that lets the screen sleep is not much of a clock.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            LaunchedEffect(AppState.fullscreen) { applyFullscreen() }
            MainScreen()
        }
    }

    private fun applyFullscreen() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (AppState.fullscreen) controller.hide(WindowInsetsCompat.Type.systemBars())
        else controller.show(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyFullscreen()
    }

    override fun onStart() {
        super.onStart()
        AppState.resumed = true
    }

    override fun onResume() {
        super.onResume()
        // After a restart or an update the baby monitor comes back with the clock.
        if (MonitorStore.hosting && MonitorHostService.canRun(this)) MonitorHostService.start(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // A loaded speech model is by far the largest thing to give back.
        if (level >= TRIM_MEMORY_BACKGROUND) LocalSpeech.release()
    }

    override fun onStop() {
        AppState.resumed = false
        SettingsStore.flush()
        super.onStop()
    }
}
