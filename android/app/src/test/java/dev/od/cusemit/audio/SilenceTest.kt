package dev.od.cusemit.audio

import dev.od.cusemit.data.VoiceTimerCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class SilenceTest {
    private val frameSize = SAMPLE_RATE / 10
    private fun tone(amplitude: Double) =
        ShortArray(frameSize) { (sin(2 * PI * 220 * it / SAMPLE_RATE) * amplitude * 32767).toInt().toShort() }
    private val random = Random(1)
    private fun noise(amplitude: Double) =
        ShortArray(frameSize) { ((random.nextDouble() * 2 - 1) * amplitude * 32767).toInt().toShort() }

    private fun QuietMeter.feed(seconds: Int, frame: () -> ShortArray): Long {
        var quiet = 0L
        repeat(seconds * 10) { quiet = push(frame()) }
        return quiet
    }

    @Test
    fun silenceAddsUpAndSpeechStartsItAgain() {
        val meter = QuietMeter()
        assertEquals(60_000, meter.feed(60) { noise(0.001) })
        assertEquals(0, meter.feed(1) { tone(0.1) })
        assertEquals(5_000, meter.feed(5) { noise(0.001) })
    }

    @Test
    fun aKnockIsNotAConversation() {
        val meter = QuietMeter()
        meter.feed(10) { noise(0.001) }
        meter.push(tone(0.5))
        assertEquals(20_100, meter.feed(10) { noise(0.001) })
    }

    @Test
    fun aFanBecomesSilence() {
        val meter = QuietMeter()
        assertTrue(meter.feed(300) { noise(0.05) } > 120_000)
        // And a voice over the fan is still heard.
        assertEquals(0, meter.feed(1) { tone(0.3) })
    }

    @Test
    fun aRecordingEndsAfterThePauseEvenInANoisyRoom() {
        val recorder = SilenceRecorder(2000, 0.008, peakShare = 0.15)
        repeat(15) { assertEquals(SilenceRecorder.State.Recording, recorder.push(tone(0.5))) }
        repeat(19) { assertEquals(SilenceRecorder.State.Recording, recorder.push(noise(0.03))) }
        assertEquals(SilenceRecorder.State.Ready, recorder.push(noise(0.03)))
    }

    @Test
    fun silenceAroundTheWordsIsCut() {
        val quiet = List(20) { ShortArray(frameSize) }
        val samples = speechOnly(quiet + List(5) { tone(0.3) } + quiet, Trim(leadMs = 200, tailMs = 500))
        assertEquals((2 + 5 + 5) * frameSize, samples.size)
        // Never more than there is.
        assertEquals(5 * frameSize, speechOnly(List(5) { tone(0.3) }, Trim(200, 500)).size)
    }

    @Test
    fun readingsVote() {
        fun heard(seconds: Int, label: String = "Tea") =
            Result.success(VoiceTimerCommand("", label, "duration", seconds, "", "default"))
        val missed = Result.failure<VoiceTimerCommand>(Exception("Heard nothing"))
        assertEquals(1530, agree(listOf(heard(1230), heard(1530), heard(1530))).durationSeconds)
        assertEquals(300, agree(listOf(missed, missed, heard(300))).durationSeconds)
        assertEquals(60, agree(listOf(heard(60), heard(90), missed)).durationSeconds)
        // The name does not split the vote; the first spelling is kept.
        assertEquals("Tea", agree(listOf(heard(60), heard(60, "Tee"), heard(90))).label)
        assertEquals("Heard nothing", runCatching { agree(listOf(missed, missed)) }.exceptionOrNull()?.message)
    }
}
