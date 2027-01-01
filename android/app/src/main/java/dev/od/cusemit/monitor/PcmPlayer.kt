package dev.od.cusemit.monitor

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import dev.od.cusemit.audio.SAMPLE_RATE
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.max

/**
 * Plays live PCM as it arrives. It holds the speaker only while sound keeps
 * coming, and drops the oldest sound instead of falling behind.
 */
class PcmPlayer(
    private val context: Context,
    /** Turns a low volume up to be heard across a room, and back afterwards. */
    private val raiseVolume: Boolean = false,
    private val onPlaying: (Boolean) -> Unit = {},
) {
    private val queue = ArrayBlockingQueue<ByteArray>(12)
    private var playing = false

    fun push(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        while (!queue.offer(pcm)) queue.poll()
        synchronized(this) {
            if (playing) return
            playing = true
        }
        thread(name = "cusemit-monitor-player") {
            onPlaying(true)
            do runCatching { play() } while (!finished())
            onPlaying(false)
        }
    }

    /** Sound that arrived while the last round was closing starts another. */
    @Synchronized
    private fun finished(): Boolean {
        if (queue.isNotEmpty()) return false
        playing = false
        return true
    }

    private fun play() {
        val manager = context.getSystemService(AudioManager::class.java)
        val before = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val loud = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 6 / 10
        val raised = raiseVolume && before < loud &&
            runCatching { manager.setStreamVolume(AudioManager.STREAM_MUSIC, loud, 0) }.isSuccess
        var track: AudioTrack? = null
        try {
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
                )
                .setBufferSizeInBytes(
                    max(AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), SAMPLE_RATE / 2),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track.play()
            while (true) {
                val chunk = queue.poll(1500, TimeUnit.MILLISECONDS) ?: break
                if (track.write(chunk, 0, chunk.size) < 0) break
            }
            track.stop()
        } catch (failure: Exception) {
            // Without a speaker there is nothing to keep the sound for.
            queue.clear()
            throw failure
        } finally {
            track?.release()
            if (raised) runCatching { manager.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0) }
        }
    }
}
