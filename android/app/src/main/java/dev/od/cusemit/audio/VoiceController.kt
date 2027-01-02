package dev.od.cusemit.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.od.cusemit.Toasts
import dev.od.cusemit.data.HandsFreeStore
import dev.od.cusemit.data.VoiceEngine
import dev.od.cusemit.data.VoiceKeyError
import dev.od.cusemit.data.VoiceStore
import dev.od.cusemit.data.VoiceTimerCommand
import dev.od.cusemit.data.interpretVoiceTimer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.max
import kotlin.math.min

private const val MAX_RECORDING_MS = 15_000L
private const val GEMINI_TIMEOUT_MS = 30_000L

/** The first command also waits for the model to load, slowly on an old tablet. */
private const val LOCAL_TIMEOUT_MS = 90_000L

/** Hears the command out with the engine chosen in Voice settings. */
private suspend fun interpret(frames: List<ShortArray>): VoiceTimerCommand {
    val model = VoiceEngine.model
    return if (model != null) withTimeout(LOCAL_TIMEOUT_MS) { LocalSpeech.understand(frames, model) }
    else withTimeout(GEMINI_TIMEOUT_MS) { interpretVoiceTimer(wavBytes(frames), VoiceStore.apiKey) }
}

/**
 * Owns the microphone for both ways of speaking a timer: the push-to-talk
 * button and hands-free listening after a wake phrase. Only one of them holds
 * the microphone at a time.
 */
class VoiceController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onCommand: (VoiceTimerCommand) -> Unit,
) {
    /** Push-to-talk: "idle", "permission", "recording" or "processing". */
    var phase by mutableStateOf("idle")
        private set

    /** Hands-free: "off", "loading", "armed", "recording" or "processing". */
    var handsFreePhase by mutableStateOf("off")
        private set

    /** Live input level for the waveform, 0–1. */
    var level by mutableFloatStateOf(0f)
        private set

    private var recording: Job? = null
    private var stopSignal: CompletableDeferred<Unit>? = null
    private var handsFreeEvents: Channel<HandsFreeEvent>? = null

    val hasMicPermission: Boolean
        get() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun awaitingPermission() {
        if (phase == "idle") phase = "permission"
    }

    private fun report(failure: Throwable, timedOut: Boolean) {
        // A rejected key has to be checked again before the microphone returns.
        if (failure is VoiceKeyError) VoiceStore.setKey(VoiceStore.apiKey)
        Toasts.error(
            if (timedOut && VoiceEngine.model != null) "The offline model took too long. The light model is faster."
            else if (timedOut) "Gemini took too long. Please try again."
            else failure.message ?: "Could not interpret the recording."
        )
    }

    // ── Push-to-talk ─────────────────────────────────────────────────────────

    fun startRecording() {
        if (recording != null) return
        if (!hasMicPermission) {
            phase = "idle"
            Toasts.error("Microphone permission was denied. Allow microphone access in Android settings and try again.")
            return
        }
        val stop = CompletableDeferred<Unit>()
        stopSignal = stop
        phase = "recording"
        level = 0f
        VoiceEngine.model?.let(LocalSpeech::warmUp)
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            val frames = ArrayList<ShortArray>()
            val failed = CompletableDeferred<Unit>()
            var lastPaint = 0L
            // Holding the button says when to stop; after a tap, silence does.
            val silence = if (VoiceStore.autoStop && !VoiceStore.holdToTalk) SilenceRecorder(VoiceStore.autoStopMs, 0.008, peakShare = 0.15) else null
            var unheard = false
            val mic = MicCapture(
                onFrame = { frame ->
                    synchronized(frames) { frames += frame }
                    if (silence != null && !stop.isCompleted) when (silence.push(frame)) {
                        SilenceRecorder.State.Recording -> Unit
                        SilenceRecorder.State.Ready -> stop.complete(Unit)
                        SilenceRecorder.State.Empty -> {
                            unheard = true
                            stop.complete(Unit)
                        }
                    }
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastPaint > 65) {
                        lastPaint = now
                        level = min(1.0, frameLevel(frame) * 12).toFloat()
                    }
                },
                onError = { failed.complete(Unit) },
            )
            var timedOut = false
            try {
                mic.start()
                // Ends on release, a second tap, a microphone failure or the limit.
                withTimeoutOrNull(MAX_RECORDING_MS) {
                    kotlinx.coroutines.selects.select<Unit> {
                        stop.onAwait {}
                        failed.onAwait {}
                    }
                }
                mic.stop()
                if (failed.isCompleted)
                    throw Exception("Recording failed. Please check your microphone and try again.")
                if (unheard) {
                    Toasts.info("No command heard, so the microphone is off.")
                    return@launch
                }
                phase = "processing"
                val audio = synchronized(frames) { frames.toList() }
                checkVoiceAudio(audio)
                val command = try {
                    interpret(audio)
                } catch (timeout: TimeoutCancellationException) {
                    timedOut = true
                    throw timeout
                }
                onCommand(command)
            } catch (failure: Exception) {
                if (failure is CancellationException && !timedOut) throw failure
                report(failure, timedOut)
            } finally {
                mic.stop()
                // A cancelled recording must not reset one that started after it.
                if (recording === job) {
                    recording = null
                    stopSignal = null
                    phase = "idle"
                }
            }
        }
        recording = job
        job.start()
    }

    fun stopRecording() {
        if (phase == "recording") stopSignal?.complete(Unit) else if (phase == "permission") cancel()
    }

    /** Drops the microphone and any answer still on its way. */
    fun cancel() {
        recording?.cancel()
        recording = null
        stopSignal = null
        phase = "idle"
    }

    // ── Hands-free ───────────────────────────────────────────────────────────

    private sealed interface HandsFreeEvent {
        class Frame(val samples: ShortArray, val wake: Boolean) : HandsFreeEvent
        data object Failed : HandsFreeEvent
        data object Start : HandsFreeEvent
        data object Finish : HandsFreeEvent
        class Done(val heard: VoiceTimerCommand?, val failure: Throwable?, val timedOut: Boolean) : HandsFreeEvent
    }

    fun handsFreeStart() {
        handsFreeEvents?.trySend(HandsFreeEvent.Start)
    }

    fun handsFreeFinish() {
        handsFreeEvents?.trySend(HandsFreeEvent.Finish)
    }

    private fun fail(message: String) {
        HandsFreeStore.enabled = false
        Toasts.error(message)
    }

    /**
     * Listens until cancelled. Waiting audio only ever reaches the local
     * keyword spotter; just the command spoken after the wake phrase is kept,
     * and it goes to the chosen engine once the speaker pauses.
     */
    suspend fun runHandsFree(phrase: String, silenceMs: Int) = coroutineScope {
        if (!hasMicPermission) {
            fail("Microphone permission is needed for hands-free listening.")
            return@coroutineScope
        }
        handsFreePhase = "loading"
        var wakeWord: WakeWord? = null
        var mic: MicCapture? = null
        val events = Channel<HandsFreeEvent>(Channel.UNLIMITED)
        try {
            wakeWord = try {
                withContext(Dispatchers.Default) { WakeWord(context, phrase) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                fail("Could not start local wake-word detection on this device.")
                return@coroutineScope
            }
            val spotter = wakeWord
            mic = MicCapture(
                onFrame = { frame ->
                    val wake = try {
                        spotter.accept(frame)
                    } catch (_: Throwable) {
                        events.trySend(HandsFreeEvent.Failed)
                        false
                    }
                    events.trySend(HandsFreeEvent.Frame(frame, wake))
                },
                onError = { events.trySend(HandsFreeEvent.Failed) },
            )
            mic.start()
            handsFreeEvents = events
            handsFreePhase = "armed"

            var recorder: SilenceRecorder? = null
            var noise = 0.002
            var lastPaint = 0L
            var request: Job? = null
            var room = QuietMeter()

            fun begin() {
                if (handsFreePhase != "armed") return
                VoiceEngine.model?.let(LocalSpeech::warmUp)
                recorder = SilenceRecorder(silenceMs, max(0.006, noise * 2.2))
                level = 0f
                handsFreePhase = "recording"
                playVoiceCue()
            }

            fun send() {
                if (handsFreePhase != "recording") return
                val audio = recorder?.finish()
                recorder = null
                if (audio == null) {
                    handsFreePhase = "armed"
                    Toasts.error("No command heard after the wake phrase. Try again after the cue.")
                    return
                }
                handsFreePhase = "processing"
                request = launch {
                    var timedOut = false
                    val outcome = try {
                        HandsFreeEvent.Done(interpret(audio), null, false)
                    } catch (timeout: TimeoutCancellationException) {
                        timedOut = true
                        HandsFreeEvent.Done(null, timeout, true)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        HandsFreeEvent.Done(null, failure, timedOut)
                    }
                    events.trySend(outcome)
                }
            }

            while (true) {
                // Frames arrive about sixteen times a second; four silent
                // seconds means the microphone was taken away.
                val event = withTimeoutOrNull(4000) { events.receive() }
                when (event) {
                    null -> {
                        fail("The microphone stopped delivering audio. Enable hands-free again to reconnect.")
                        break
                    }
                    HandsFreeEvent.Failed -> {
                        fail("The wake-word engine stopped. Check microphone permission, then enable hands-free again.")
                        break
                    }
                    HandsFreeEvent.Start -> begin()
                    HandsFreeEvent.Finish -> send()
                    is HandsFreeEvent.Done -> {
                        request = null
                        if (event.heard != null) onCommand(event.heard)
                        else if (event.failure != null) {
                            if (event.failure is VoiceKeyError) HandsFreeStore.enabled = false
                            report(event.failure, event.timedOut)
                        }
                        if (handsFreePhase == "processing") handsFreePhase = "armed"
                        room = QuietMeter()
                    }
                    is HandsFreeEvent.Frame -> {
                        val frameLevel = frameLevel(event.samples)
                        if (handsFreePhase == "armed") {
                            noise = noise * 0.98 + min(0.006, frameLevel) * 0.02
                            val quietMs = room.push(event.samples)
                            val limit = HandsFreeStore.idleMinutes
                            if (event.wake) begin()
                            else if (limit > 0 && quietMs >= limit * 60_000L) {
                                HandsFreeStore.enabled = false
                                Toasts.info("Microphone off after $limit quiet ${if (limit == 1) "minute" else "minutes"}.")
                                break
                            }
                        } else if (handsFreePhase == "recording") {
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastPaint > 65) {
                                lastPaint = now
                                level = min(1.0, frameLevel * 12).toFloat()
                            }
                            if (recorder?.push(event.samples) != SilenceRecorder.State.Recording) send()
                        }
                    }
                }
            }
            request?.cancel()
        } finally {
            handsFreeEvents = null
            mic?.stop()
            // The capture thread may be mid-decode; let it finish before freeing the model.
            val model = wakeWord
            if (model != null) Thread {
                Thread.sleep(400)
                model.release()
            }.start()
            handsFreePhase = "off"
        }
    }
}
