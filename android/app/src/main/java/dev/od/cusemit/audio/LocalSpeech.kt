package dev.od.cusemit.audio

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import dev.od.cusemit.data.AppScope
import dev.od.cusemit.data.SpeechModel
import dev.od.cusemit.data.SpeechModels
import dev.od.cusemit.data.VoiceTimerCommand
import dev.od.cusemit.data.parseSpokenTimer
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

private const val KEEP_LOADED_MS = 10 * 60_000L

/**
 * Speech to text on the device. Loading a model takes longer than using it, so
 * it stays in memory for a while after each command and is then let go.
 */
object LocalSpeech {
    // One thread for everything: the native recognizer is never freed while it works.
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "cusemit-speech") }.asCoroutineDispatcher()
    private var recognizer: OfflineRecognizer? = null
    private var loaded: SpeechModel? = null
    private var unload: Job? = null

    /** Loads the model while the command is still being spoken. */
    fun warmUp(model: SpeechModel) {
        keep()
        AppScope.launch(thread) { runCatching { load(model) } }
    }

    /** What the recording asks for, read until two readings mean the same. */
    suspend fun understand(frames: List<ShortArray>, model: SpeechModel): VoiceTimerCommand {
        keep()
        val readings = ArrayList<Result<VoiceTimerCommand>>()
        for (trim in READINGS) {
            val heard = transcribe(speechOnly(frames, trim), model)
            readings += runCatching { parseSpokenTimer(heard) }
            // Two that agree are already the majority of three.
            val understood = readings.mapNotNull { it.getOrNull() }.map(::meaning)
            if (understood.size > understood.distinct().size) break
        }
        return agree(readings)
    }

    private suspend fun transcribe(samples: FloatArray, model: SpeechModel): String = withContext(thread) {
        val engine = try {
            load(model)
        } catch (_: Throwable) {
            throw Exception("The offline model could not be loaded. Close other apps, or remove the model in Voice settings and download it again.")
        }
        val stream = engine.createStream()
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            engine.decode(stream)
            engine.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    fun release() {
        unload?.cancel()
        AppScope.launch(thread) { free() }
    }

    private fun keep() {
        unload?.cancel()
        unload = AppScope.launch {
            delay(KEEP_LOADED_MS)
            withContext(thread) { free() }
        }
    }

    private fun free() {
        recognizer?.release()
        recognizer = null
        loaded = null
    }

    private fun load(model: SpeechModel): OfflineRecognizer {
        recognizer?.takeIf { loaded == model }?.let { return it }
        free()
        val folder = SpeechModels.folder(model)
        // The native side ends the whole app when a file is missing.
        fun path(name: String) = File(folder, name).also { check(it.length() > 0) }.path
        val cores = Runtime.getRuntime().availableProcessors()
        val next = OfflineRecognizer(
            null,
            OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = path("encoder.int8.onnx"), decoder = path("decoder.int8.onnx"), joiner = path("joiner.int8.onnx"),
                    ),
                    tokens = path("tokens.txt"),
                    modelType = "nemo_transducer",
                    numThreads = (cores / 2).coerceIn(1, 4),
                    provider = "cpu",
                ),
            ),
        )
        recognizer = next
        loaded = model
        return next
    }
}

/** How much silence to leave before and after the words. */
internal class Trim(val leadMs: Int, val tailMs: Int)

/**
 * Both models now and then lose a word, and which one depends on the silence
 * around the command. Three readings rarely lose the same word.
 */
private val READINGS = listOf(Trim(100, 500), Trim(100, 100), Trim(200, 100))

/** The recording without the long silence around the words. */
internal fun speechOnly(frames: List<ShortArray>, trim: Trim): FloatArray {
    val levels = frames.map(::frameLevel)
    val threshold = max(0.004, (levels.maxOrNull() ?: 0.0) * 0.08)
    val first = levels.indexOfFirst { it >= threshold }
    val last = levels.indexOfLast { it >= threshold }
    val all = FloatArray(frames.sumOf { it.size })
    var at = 0
    for (frame in frames) for (sample in frame) all[at++] = sample / 32768f
    if (first < 0) return all
    val from = frames.take(first).sumOf { it.size } - trim.leadMs * SAMPLE_RATE / 1000
    val to = frames.take(last + 1).sumOf { it.size } + trim.tailMs * SAMPLE_RATE / 1000
    return all.copyOfRange(max(0, from), min(all.size, to))
}

private fun meaning(c: VoiceTimerCommand) = listOf(c.mode, c.durationSeconds, c.targetDatetime, c.sound)

/** The command that most [readings] agree on; the earliest wins a draw. */
internal fun agree(readings: List<Result<VoiceTimerCommand>>): VoiceTimerCommand {
    val understood = readings.mapNotNull { it.getOrNull() }
    val votes = understood.groupingBy(::meaning).eachCount()
    return understood.maxByOrNull { votes.getValue(meaning(it)) } ?: readings.first().getOrThrow()
}
