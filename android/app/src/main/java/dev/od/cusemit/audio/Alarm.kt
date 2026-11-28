package dev.od.cusemit.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.io.File
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

// Built-in sounds are synthesised, as in the web app, so they cost nothing to
// ship. Custom sounds are files the person picked, copied into app storage.

val ALARM_SOUND_OPTIONS = listOf(
    "none" to "None", "beep" to "Beep", "chime" to "Chime",
    "bell" to "Bell", "digital" to "Digital", "custom" to "Custom",
)

const val MAX_CUSTOM_SOUND_BYTES = 5 * 1024 * 1024

private class Note(val at: Double, val freq: Double, val duration: Double, val square: Boolean, val volume: Double)
private class Pattern(val period: Double, val notes: List<Note>)

private val PATTERNS = mapOf(
    "beep" to Pattern(1.4, listOf(0.0, 0.18, 0.36, 0.54).map { Note(it, 880.0, 0.1, true, 0.18) }),
    "chime" to Pattern(
        1.8,
        listOf(Note(0.0, 659.25, 0.9, false, 0.45), Note(0.35, 880.0, 1.2, false, 0.45)),
    ),
    "bell" to Pattern(
        2.2,
        listOf(
            Note(0.0, 523.25, 2.0, false, 0.45),
            Note(0.0, 1046.5, 1.2, false, 0.18),
            Note(0.0, 1567.98, 0.6, false, 0.08),
        ),
    ),
    "digital" to Pattern(
        0.9,
        listOf(
            Note(0.0, 1000.0, 0.08, true, 0.15), Note(0.1, 1500.0, 0.08, true, 0.15),
            Note(0.2, 1000.0, 0.08, true, 0.15), Note(0.3, 1500.0, 0.08, true, 0.15),
        ),
    ),
)

private const val RATE = 44_100
private const val FLOOR = 0.0001

/** One period of a pattern as 16-bit mono PCM. */
private fun render(pattern: Pattern): ShortArray {
    val mix = DoubleArray((pattern.period * RATE).toInt())
    for (note in pattern.notes) {
        val start = (note.at * RATE).toInt()
        val length = (note.duration * RATE).toInt()
        val attack = (0.01 * RATE).toInt()
        for (i in 0 until length) {
            val index = start + i
            if (index >= mix.size) break
            // Short attack and exponential release: no clicks, and bells ring out.
            val envelope = if (i < attack) FLOOR * (note.volume / FLOOR).pow(i.toDouble() / attack)
            else note.volume * (FLOOR / note.volume).pow((i - attack).toDouble() / (length - attack))
            val phase = sin(2 * PI * note.freq * i / RATE)
            mix[index] += envelope * if (note.square) (if (phase >= 0) 1.0 else -1.0) else phase
        }
    }
    return ShortArray(mix.size) { (mix[it].coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort() }
}

private fun track(samples: ShortArray, usage: Int): AudioTrack =
    AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(usage)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        )
        .setAudioFormat(
            AudioFormat.Builder().setSampleRate(RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        )
        .setTransferMode(AudioTrack.MODE_STATIC)
        .setBufferSizeInBytes(samples.size * 2)
        .build()
        .also { it.write(samples, 0, samples.size) }

/**
 * Starts a sound that loops until the returned function is called. A custom
 * sound that cannot play (missing or undecodable) falls back to Beep.
 */
fun startAlarm(sound: String, customFile: File? = null): () -> Unit {
    if (sound == "none") return {}
    if (sound == "custom") {
        if (customFile == null || !customFile.exists()) return startAlarm("beep")
        var fallback: (() -> Unit)? = null
        var stopped = false
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            )
            player.setDataSource(customFile.path)
            player.isLooping = true
            player.setOnErrorListener { _, _, _ ->
                if (!stopped && fallback == null) fallback = startAlarm("beep")
                true
            }
            player.prepare()
            player.start()
        } catch (_: Exception) {
            fallback = startAlarm("beep")
        }
        return {
            stopped = true
            runCatching { player.release() }
            fallback?.invoke()
        }
    }
    val pattern = PATTERNS[sound] ?: return {}
    return try {
        val samples = render(pattern)
        val audio = track(samples, AudioAttributes.USAGE_ALARM)
        audio.setLoopPoints(0, samples.size, -1)
        audio.play();
        { runCatching { audio.stop(); audio.release() } }
    } catch (_: Exception) {
        {}
    }
}

/** The short blip that says "I heard the wake phrase, go ahead". */
fun playVoiceCue() {
    try {
        val samples = render(Pattern(0.12, listOf(Note(0.0, 880.0, 0.06, false, 0.12))))
        val audio = track(samples, AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
        audio.setNotificationMarkerPosition(samples.size - 1)
        audio.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(track: AudioTrack) = track.release()
            override fun onPeriodicNotification(track: AudioTrack) = Unit
        })
        audio.play()
    } catch (_: Exception) {
        // A missing cue is not worth interrupting the command for.
    }
}

private val VIBRATION_PATTERN = longArrayOf(0, 400, 200, 400, 200, 400, 1000)

/** Buzzes in a loop until the returned function is called. */
fun startVibration(context: Context): () -> Unit {
    val vibrator = if (Build.VERSION.SDK_INT >= 31)
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    else @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    if (vibrator == null || !vibrator.hasVibrator()) return {}
    return try {
        vibrator.vibrate(VibrationEffect.createWaveform(VIBRATION_PATTERN, 0));
        { runCatching { vibrator.cancel() } }
    } catch (_: Exception) {
        {}
    }
}
