package dev.od.cusemit

import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.od.cusemit.audio.LocalSpeech
import dev.od.cusemit.data.SpeechModel
import dev.od.cusemit.data.SpeechModels
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Downloads a speech model (over 100 MB) and recognizes real recordings, so it
 * only runs when asked. Push 16 kHz mono 16-bit WAV files to
 * /data/local/tmp/speech, copy them in with
 * `run-as dev.od.cusemit cp -r /data/local/tmp/speech files/` and pass
 * `-e speechModel light` (or accurate). Results go to logcat under CusemitSpeech.
 */
@RunWith(AndroidJUnit4::class)
class OfflineSpeechTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun downloadsAndUnderstandsCommands() {
        val id = InstrumentationRegistry.getArguments().getString("speechModel")
        assumeTrue("No model requested", id != null)
        val model = SpeechModel.entries.first { it.id == id }
        val files = File(instrumentation.targetContext.filesDir, "speech")
            .listFiles { file -> file.extension == "wav" }.orEmpty().sortedBy { it.name }
        assertTrue("No recordings pushed", files.isNotEmpty())
        ActivityScenario.launch(MainActivity::class.java).use {
            fun onMain(action: () -> Unit) = instrumentation.runOnMainSync(action)
            if (!SpeechModels.isInstalled(model)) {
                // Stopping halfway must not lose what has arrived.
                onMain { SpeechModels.download(model) }
                val started = SystemClock.elapsedRealtime()
                while ((SpeechModels.progress[model]?.done ?: 0) < 20_000_000 && SpeechModels.progress[model] != null) SystemClock.sleep(50)
                onMain { SpeechModels.cancel(model) }
                SystemClock.sleep(500)
                onMain { SpeechModels.download(model) }
                SystemClock.sleep(1500)
                assertTrue("resumes", SpeechModels.isInstalled(model) || (SpeechModels.progress[model]?.done ?: 0) >= 15_000_000)
                while (SpeechModels.progress[model] != null) SystemClock.sleep(200)
                assertEquals(null, SpeechModels.errors[model])
                Log.i(TAG, "downloaded in ${SystemClock.elapsedRealtime() - started} ms")
            }
            assertTrue(SpeechModels.isInstalled(model))
            val missed = ArrayList<String>()
            for (file in files) {
                val from = SystemClock.elapsedRealtime()
                val command = runCatching { runBlocking { LocalSpeech.understand(frames(pcm(file)), model) } }
                val took = SystemClock.elapsedRealtime() - from
                val result = command.getOrNull()?.run { "$mode ${durationSeconds}s $targetDatetime $sound \"$label\" ($transcript)" }
                    ?: command.exceptionOrNull()?.message
                Log.i(TAG, "${file.name} ${took}ms | $result")
                if (command.isFailure) missed += file.name + ": " + result
            }
            Log.i(TAG, "understood ${files.size - missed.size} of ${files.size}")
            assertTrue(missed.joinToString("\n"), missed.size <= files.size / 10)
            onMain { LocalSpeech.release() }
        }
    }

    private fun pcm(file: File): ShortArray {
        val bytes = file.readBytes()
        return ShortArray((bytes.size - 44) / 2).also {
            ByteBuffer.wrap(bytes, 44, it.size * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)
        }
    }

    private fun frames(samples: ShortArray) = samples.toList().chunked(1600) { it.toShortArray() }

    private companion object {
        const val TAG = "CusemitSpeech"
    }
}
