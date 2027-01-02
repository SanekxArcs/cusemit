package dev.od.cusemit.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.od.cusemit.Toasts
import dev.od.cusemit.audio.LocalSpeech
import dev.od.cusemit.audio.VoiceController
import dev.od.cusemit.data.HandsFreeStore
import dev.od.cusemit.data.IDLE_MINUTES
import dev.od.cusemit.data.SpeechModel
import dev.od.cusemit.data.SpeechModels
import dev.od.cusemit.data.VOICE_MODEL
import dev.od.cusemit.data.VoiceEngine
import dev.od.cusemit.data.VoiceStore
import dev.od.cusemit.data.WAKE_PHRASES
import kotlin.math.roundToInt
import kotlin.math.sin

fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        Toasts.error("No app on this device can open links.")
    }
}

// ── Settings ─────────────────────────────────────────────────────────────────

@Composable
fun VoiceSettings() {
    Section("Speech recognition", "What turns your words into a timer. The offline models understand English, Polish and Ukrainian commands and need no account.") {
        Segments(
            listOf("gemini" to "Gemini online") + SpeechModel.entries.map { it.id to it.label },
            VoiceEngine.choice,
            {
                LocalSpeech.release()
                VoiceEngine.choose(it)
            },
        )
        VoiceEngine.model?.let { ModelSettings(it) }
    }

    if (VoiceEngine.model == null) GeminiSettings()

    Section(
        "Hands-free",
        "Say a wake phrase, then your timer. The phrase is spotted on this device; only the command after it goes to speech recognition.",
    ) {
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) HandsFreeStore.enabled = true
            else Toasts.error("Microphone permission is needed for hands-free listening.")
        }
        Segments(WAKE_PHRASES.map { it to it }, HandsFreeStore.phrase, { HandsFreeStore.update(newPhrase = it) }, "Wake phrase")
        Range(
            "Silence before sending", HandsFreeStore.silenceMs / 1000.0,
            { HandsFreeStore.update(newSilenceMs = (it * 1000).roundToInt()) }, 1.0, 3.0, 0.1, suffix = " s",
        )
        Toggle(
            "Hands-free listening", HandsFreeStore.enabled,
            { on ->
                if (!on) HandsFreeStore.enabled = false
                else if (!VoiceEngine.ready) Toasts.error(
                    if (VoiceEngine.model != null) "Download the offline model first." else "Verify your Gemini key while online first.",
                )
                else permission.launch(Manifest.permission.RECORD_AUDIO)
            },
            "Listens while the clock is on screen and this panel is closed. Turns off whenever the app restarts.",
        )
        Segments(
            IDLE_MINUTES.map { it.toString() to if (it == 0) "Never" else if (it == 60) "1 hour" else "$it min" },
            HandsFreeStore.idleMinutes.toString(), { HandsFreeStore.updateIdleMinutes(it.toInt()) },
            "Turn off after silence", columns = 3,
        )
        Note("The microphone switches itself off once the room has been quiet this long. Steady noise like a fan counts as quiet.")
    }

    Section("Microphone button") {
        Toggle(
            "Hold to talk", VoiceStore.holdToTalk, { VoiceStore.updateHoldToTalk(it) },
            "Record only while the button is held. When off, tap once to start and again to send.",
        )
        if (!VoiceStore.holdToTalk) {
            Toggle(
                "Stop on silence", VoiceStore.autoStop, { VoiceStore.updateAutoStop(on = it) },
                "Sends the command when you stop talking, and closes the microphone after 5 seconds if you say nothing.",
            )
            if (VoiceStore.autoStop) Range(
                "Silence before sending", VoiceStore.autoStopMs / 1000.0,
                { VoiceStore.updateAutoStop(ms = (it * 1000).roundToInt()) }, 1.0, 5.0, 0.5, suffix = " s",
            )
        }
        Note("Try “ten minute tea timer”, “timer for 7:30 tomorrow, no sound”, “cancel last timer” or “cancel all timers”.")
    }
}

@Composable
private fun GeminiSettings() {
    val context = LocalContext.current
    Section(
        "Gemini API key",
        "Voice timers send a short recording to Google's $VOICE_MODEL with your own key. The key is stored on this device, and travels with a sync code if you use one.",
    ) {
        TextInput(VoiceStore.apiKey, { VoiceStore.setKey(it) }, Modifier.fillMaxWidth(), placeholder = "Paste your Gemini API key", password = true, maxLength = 1024)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UiButton(
                { VoiceStore.checkKey() }, Modifier.weight(1f),
                kind = if (VoiceStore.verified) ButtonKind.Default else ButtonKind.Primary,
                enabled = VoiceStore.apiKey.isNotEmpty() && !VoiceStore.checking && !VoiceStore.verified,
                icon = if (VoiceStore.verified) Lucide.Check else null,
                label = if (VoiceStore.verified) "Key verified" else if (VoiceStore.checking) "Checking…" else "Check key",
            )
            if (VoiceStore.apiKey.isNotEmpty()) UiButton(
                {
                    VoiceStore.setKey("")
                    HandsFreeStore.enabled = false
                },
                kind = ButtonKind.Danger, label = "Forget key",
            )
        }
        if (VoiceStore.error.isNotEmpty()) Note(VoiceStore.error, C.Danger)
        if (VoiceStore.verified) Note("The microphone button appears at the bottom left of the clock while you are online.")
        UiButton(
            { openUrl(context, "https://aistudio.google.com/apikey") }, kind = ButtonKind.Ghost,
            icon = Lucide.ExternalLink, label = "Get a key in Google AI Studio",
        )
    }
}

/** One offline model: what it is, and downloading or removing it. */
@Composable
private fun ModelSettings(model: SpeechModel) {
    val context = LocalContext.current
    val megabytes = model.downloadSize / 1_000_000
    Note(model.description)
    val obstacle = SpeechModels.obstacle(model)
    val progress = SpeechModels.progress[model]
    when {
        SpeechModels.isInstalled(model) -> {
            Note("Ready. Commands are understood on this device and never leave it.", C.Primary)
            UiButton(
                {
                    confirm(context, "Remove the ${model.label.lowercase()} model? Using it again means another $megabytes MB download.", "Remove") {
                        LocalSpeech.release()
                        SpeechModels.remove(model)
                    }
                },
                kind = ButtonKind.Danger, icon = Lucide.Trash2, label = "Remove model",
            )
        }
        progress != null -> {
            Note(
                if (progress.unpacking) "Unpacking… ${(progress.fraction * 100).toInt()}%"
                else "Downloading… ${progress.done / 1_000_000} of $megabytes MB",
            )
            ProgressBar(progress.fraction)
            UiButton({ SpeechModels.cancel(model) }, icon = Lucide.X, label = "Cancel")
        }
        obstacle != null -> Note("$obstacle The light model works here.", C.Danger)
        else -> {
            SpeechModels.errors[model]?.let { Note(it, C.Danger) }
            UiButton({ SpeechModels.download(model) }, kind = ButtonKind.Primary, icon = Lucide.Download, label = "Download · $megabytes MB")
            Note("Downloaded once, best on Wi-Fi. Keep Cusemit open until it is done.")
        }
    }
}

// ── Dock ─────────────────────────────────────────────────────────────────────

@Composable
private fun Waves(level: Float, reducedMotion: Boolean) {
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(reducedMotion) {
        if (!reducedMotion) while (true) withFrameMillis { phase = it / 140f }
    }
    Row(Modifier.height(22.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(13) { bar ->
            val wobble = if (reducedMotion) 0.5f else (sin(phase + bar * 0.9f) + 1) / 2
            val height = 4 + 18 * (0.15f + 0.85f * level) * (0.35f + 0.65f * wobble)
            Box(Modifier.width(2.5.dp).height(height.dp).clip(CircleShape).background(C.Primary))
        }
    }
}

@Composable
private fun Spinner(reducedMotion: Boolean) {
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(reducedMotion) {
        if (!reducedMotion) while (true) withFrameMillis { angle = it % 900 / 900f * 360f }
    }
    Icon(Lucide.LoaderCircle, Modifier.graphicsLayer { rotationZ = angle }, tint = C.Primary)
}

/** The microphone button at the bottom left, with what it is hearing beside it. */
@Composable
fun BoxScope.VoiceDock(voice: VoiceController, visible: Boolean, reducedMotion: Boolean) {
    val startAfterPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        voice.cancel()
        if (!granted) Toasts.error("Microphone permission was denied. Allow microphone access in Android settings and try again.")
        // In hold-to-talk the finger is long gone; the next press records.
        else if (!VoiceStore.holdToTalk) voice.startRecording()
    }
    val handsFree = voice.handsFreePhase
    val phase = voice.phase
    val alpha by animateFloatAsState(if (visible || handsFree == "recording" || handsFree == "processing") 1f else 0f, tween(300), label = "dock")
    if (alpha <= 0.01f) return

    fun begin() {
        if (!voice.hasMicPermission) {
            voice.awaitingPermission()
            startAfterPermission.launch(Manifest.permission.RECORD_AUDIO)
        } else voice.startRecording()
    }
    val start by rememberUpdatedState(::begin)

    Row(
        Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = 14.dp).graphicsLayer { this.alpha = alpha },
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        val active = phase == "recording" || handsFree == "recording"
        Box(
            Modifier
                .size(58.dp)
                .clip(CircleShape)
                .background(if (active) C.Primary else C.Background)
                .border(1.dp, if (active) C.Primary else Color(0x26FFFFFF), CircleShape)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        val pressedAt = SystemClock.uptimeMillis()
                        // Hands-free owns the microphone while it is on: the button
                        // starts a command early or sends the one being spoken.
                        val hold = VoiceStore.holdToTalk
                        val handsFreeOwns = voice.handsFreePhase != "off"
                        if (hold && !handsFreeOwns && voice.phase == "idle") start()
                        val up = waitForUpOrCancellation()
                        up?.consume()
                        when {
                            handsFreeOwns -> if (up != null) when (voice.handsFreePhase) {
                                "armed" -> voice.handsFreeStart()
                                "recording" -> voice.handsFreeFinish()
                            }
                            hold -> if (SystemClock.uptimeMillis() - pressedAt < 250 && voice.phase == "recording") {
                                voice.cancel()
                                Toasts.info("Hold the button while you speak.")
                            } else voice.stopRecording()
                            up == null -> Unit
                            voice.phase == "idle" -> start()
                            voice.phase == "recording" -> voice.stopRecording()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Lucide.Mic, size = 22.dp, tint = if (active) C.PrimaryForeground else C.Foreground)
        }

        val message = when {
            phase == "permission" -> "Allow microphone…"
            phase == "recording" -> if (VoiceStore.autoStop && !VoiceStore.holdToTalk) "Pause to send · Tap mic to finish" else "Listening…"
            phase == "processing" || handsFree == "processing" -> "Setting your timer…"
            handsFree == "loading" -> "Starting local listener…"
            handsFree == "recording" -> "Pause to send · Tap mic to finish"
            handsFree == "armed" -> "Say “${HandsFreeStore.phrase}” to trigger"
            else -> null
        }
        if (message != null) Row(
            Modifier
                .widthIn(max = 280.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(C.Background.copy(alpha = 0.95f))
                .border(1.dp, C.Hairline, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (phase == "recording" || handsFree == "recording") Waves(voice.level, reducedMotion)
            else if (phase == "processing" || handsFree == "processing" || handsFree == "loading") Spinner(reducedMotion)
            T(message, size = 12.sp, color = C.Foreground, maxLines = 2)
            if (phase != "idle") UiButton({ voice.cancel() }, kind = ButtonKind.Ghost, icon = Lucide.X, minHeight = 28.dp)
        }
    }
}
