package dev.od.cusemit.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

const val SAMPLE_RATE = 16_000
private const val FRAME_SAMPLES = 1024

/**
 * The microphone as a stream of 16 kHz mono frames, delivered on its own
 * thread. Android records PCM directly, so there is nothing to decode or
 * resample before a command goes to the wake-word engine or to Gemini.
 */
class MicCapture(
    private val onFrame: (ShortArray) -> Unit,
    private val onError: () -> Unit,
    private val source: Int = MediaRecorder.AudioSource.VOICE_RECOGNITION,
) {
    @Volatile
    private var running = true
    private var worker: Thread? = null

    @SuppressLint("MissingPermission") // Callers check RECORD_AUDIO first.
    fun start() {
        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = try {
            AudioRecord(
                source, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                max(minimum, FRAME_SAMPLES * 2 * 4),
            ).takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        } catch (_: Exception) {
            null
        }
        if (record == null) {
            onError()
            return
        }
        worker = thread(name = "cusemit-mic") {
            try {
                record.startRecording()
                val buffer = ShortArray(FRAME_SAMPLES)
                while (running) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read < 0) {
                        if (running) onError()
                        break
                    }
                    if (read > 0 && running) onFrame(buffer.copyOf(read))
                }
            } catch (_: Exception) {
                if (running) onError()
            } finally {
                runCatching { record.stop() }
                record.release()
            }
        }
    }

    fun stop() {
        running = false
    }
}

/** Root-mean-square level of a frame, 0–1. */
fun frameLevel(frame: ShortArray): Double {
    var energy = 0.0
    for (sample in frame) {
        val value = sample / 32768.0
        energy += value * value
    }
    return sqrt(energy / max(1, frame.size))
}

fun wavBytes(frames: List<ShortArray>): ByteArray {
    val samples = frames.sumOf { it.size }
    val out = ByteArrayOutputStream(44 + samples * 2)
    val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    header.put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVE".toByteArray())
    header.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
    header.putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort(2).putShort(16)
    header.put("data".toByteArray()).putInt(samples * 2)
    out.write(header.array())
    for (frame in frames) {
        val bytes = ByteBuffer.allocate(frame.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asShortBuffer().put(frame)
        out.write(bytes.array())
    }
    return out.toByteArray()
}

/**
 * Checks a finished push-to-talk recording before any quota is spent: empty,
 * very short and digitally silent recordings get a local error instead.
 * Quiet audio is not treated as silence.
 */
fun checkVoiceAudio(frames: List<ShortArray>) {
    val samples = frames.sumOf { it.size }
    if (samples == 0)
        throw Exception("The recording is empty or too large. Please record a short command.")
    if (samples < SAMPLE_RATE * 0.25)
        throw Exception("The recording was too short. Wait for Listening, then say the whole timer command.")
    if (samples > SAMPLE_RATE * 20)
        throw Exception("The microphone recording has an invalid length. Please record a short command.")
    var peak = 0
    for (frame in frames) for (sample in frame) peak = max(peak, abs(sample.toInt()))
    if (peak < 1)
        throw Exception("The microphone recorded silence. Check that it is not muted and that no other app is using it.")
}

/**
 * Collects a hands-free command and decides when it is over. An energy and
 * noise-floor detector, not speaker identification or a neural VAD.
 */
class SilenceRecorder(
    private val silenceMs: Int,
    private val threshold: Double,
    /** Sound below this share of the loudest moment counts as a pause too, for noisy rooms. */
    private val peakShare: Double = 0.0,
) {
    enum class State { Recording, Ready, Empty }

    private val frames = ArrayList<ShortArray>()
    private var samples = 0
    private var voicedSamples = 0
    private var quietSamples = 0
    private var peak = 0.0

    fun push(frame: ShortArray): State {
        frames += frame
        samples += frame.size
        val level = frameLevel(frame)
        peak = max(peak, level)
        if (level >= max(threshold, peak * peakShare)) {
            voicedSamples += frame.size
            quietSamples = 0
        } else quietSamples += frame.size
        val hasSpeech = voicedSamples >= SAMPLE_RATE * 0.2
        if (hasSpeech && quietSamples >= SAMPLE_RATE * silenceMs / 1000) return State.Ready
        if (samples >= SAMPLE_RATE * 15) return if (hasSpeech) State.Ready else State.Empty
        if (!hasSpeech && samples >= SAMPLE_RATE * 5) return State.Empty
        return State.Recording
    }

    fun finish(): List<ShortArray>? = if (voicedSamples < SAMPLE_RATE * 0.2) null else frames
}

/**
 * Measures how long a room has been quiet. Follows the background level, so a
 * fan or a fridge counts as silence and a voice over it does not. A single
 * click or knock is not enough to count as sound.
 */
class QuietMeter {
    private var floor = 0.002
    private var loud = 0
    private var quiet = 0L

    /** Milliseconds since the last sustained sound, up to and including this frame. */
    fun push(frame: ShortArray): Long {
        val level = frameLevel(frame)
        quiet += frame.size
        if (level >= max(0.006, floor * 2.2)) {
            loud += frame.size
            if (loud >= SAMPLE_RATE * 0.2) quiet = 0
        } else loud = 0
        // Falls at once, rises over about a minute.
        floor = if (level < floor) floor * 0.8 + level * 0.2 else floor + (level - floor) * 0.002
        return quiet * 1000 / SAMPLE_RATE
    }
}

/**
 * Local keyword spotting with sherpa-onnx, on the same model and pre-tokenized
 * phrases as the web app (see public/voice/sherpa/NOTICE.md). Audio given to it
 * never leaves the device.
 */
class WakeWord(context: Context, phrase: String) {
    private val spotter: KeywordSpotter
    private val stream: OnlineStream

    init {
        val keywords = "kws/keywords_" + phrase.lowercase().replace(' ', '_') + ".txt"
        spotter = KeywordSpotter(
            context.assets,
            KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = "kws/encoder.int8.onnx",
                        decoder = "kws/decoder.int8.onnx",
                        joiner = "kws/joiner.int8.onnx",
                    ),
                    tokens = "kws/tokens.txt",
                    numThreads = 1,
                    provider = "cpu",
                ),
                maxActivePaths = 4,
                keywordsFile = keywords,
                keywordsScore = 1.5f,
                keywordsThreshold = 0.25f,
                numTrailingBlanks = 1,
            ),
        )
        stream = spotter.createStream()
    }

    /** True when the phrase was heard in this frame. */
    fun accept(frame: ShortArray): Boolean {
        stream.acceptWaveform(FloatArray(frame.size) { frame[it] / 32768f }, SAMPLE_RATE)
        var woke = false
        while (spotter.isReady(stream)) {
            spotter.decode(stream)
            if (spotter.getResult(stream).keyword.isNotEmpty()) {
                spotter.reset(stream)
                woke = true
            }
        }
        return woke
    }

    fun release() {
        runCatching { stream.release() }
        runCatching { spotter.release() }
    }
}
