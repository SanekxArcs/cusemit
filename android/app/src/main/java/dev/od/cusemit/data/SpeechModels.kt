package dev.od.cusemit.data

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import android.os.StatFs
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.od.cusemit.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** A file to download, pinned to one revision and checked after the download. */
class ModelFile(val name: String, val url: String, val size: Long, val sha256: String)

/**
 * A speech model that runs on the device. Both are NeMo transducers for the
 * sherpa-onnx runtime that the wake phrase already uses, and find out the
 * language by themselves.
 */
enum class SpeechModel(
    val id: String,
    val label: String,
    val description: String,
    /** Total memory the device should have, so loading it does not push out the clock. */
    val minMemoryGb: Double,
    val files: List<ModelFile>,
) {
    Light(
        "light", "Light",
        "Quick and easy on memory, right for most phones and older tablets. Now and then it misspells a timer's name.",
        0.0,
        listOf(
            // One archive: its publisher does not offer the files one by one.
            ModelFile(
                "model.tar.bz2",
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/" +
                    "sherpa-onnx-nemo-fast-conformer-transducer-be-de-en-es-fr-hr-it-pl-ru-uk-20k-int8.tar.bz2",
                106_546_673, "06072bad277f0f4c29cc866d7c62b0e47936da39afafeae453faa925025ccad6",
            ),
        ),
    ),
    Accurate(
        "accurate", "Accurate",
        "A much larger model. Takes several seconds to wake up and needs a phone with 6 GB of memory or more.",
        5.0,
        listOf(
            parakeet("encoder.int8.onnx", 653_312_901, "75746d7d8c3c386eb12e4a853f97bc821c577f2635aba078777ed3466c5dfd2f"),
            parakeet("decoder.int8.onnx", 11_845_274, "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5"),
            parakeet("joiner.int8.onnx", 6_355_277, "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98"),
            parakeet("tokens.txt", 93_939, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
        ),
    );

    val downloadSize: Long get() = files.sumOf { it.size }
}

private fun parakeet(name: String, size: Long, sha256: String) = ModelFile(
    name,
    "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/1b9656b62082e659d631466eedad15e7fa75b2e0/$name",
    size, sha256,
)

/** What the recognizer needs, whichever way the model was packed. */
val MODEL_PARTS = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")

/** The speech models on this device: what is installed, and downloading or removing one. */
object SpeechModels {
    class Progress(val done: Long, val total: Long, val unpacking: Boolean = false) {
        val fraction get() = (done.toFloat() / total).coerceIn(0f, 1f)
    }

    private lateinit var root: File
    private var totalMemory = 0L
    private val jobs = HashMap<SpeechModel, Job>()
    private val installed = mutableStateMapOf<SpeechModel, Boolean>()

    val progress = mutableStateMapOf<SpeechModel, Progress>()
    val errors = mutableStateMapOf<SpeechModel, String>()

    fun init(context: Context) {
        if (::root.isInitialized) return
        // Hundreds of megabytes that can be fetched again do not belong in a backup.
        root = File(context.noBackupFilesDir, "speech-models")
        totalMemory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem
        for (model in SpeechModel.entries) installed[model] = MODEL_PARTS.all { File(folder(model), it).length() > 0 }
    }

    fun folder(model: SpeechModel) = File(root, model.id)
    fun isInstalled(model: SpeechModel) = installed[model] == true

    /** Why this device cannot run [model], or null when it can. */
    fun obstacle(model: SpeechModel): String? = when {
        model.minMemoryGb > 0 && !Process.is64Bit() -> "This device runs 32-bit apps, which cannot load a model of this size."
        totalMemory < model.minMemoryGb * 1_000_000_000 -> "This device has too little memory for it."
        else -> null
    }

    fun download(model: SpeechModel) {
        if (jobs[model]?.isActive == true || isInstalled(model)) return
        errors.remove(model)
        progress[model] = Progress(0, model.downloadSize)
        lateinit var job: Job
        job = AppScope.launch(start = CoroutineStart.LAZY) {
            try {
                withContext(Dispatchers.IO) { fetch(model) { AppScope.launch { if (jobs[model] === job) progress[model] = it } } }
                installed[model] = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (jobs[model] === job) errors[model] = failure.message ?: "The download failed. Try again to go on from where it stopped."
            } finally {
                if (jobs[model] === job) {
                    jobs.remove(model)
                    progress.remove(model)
                }
            }
        }
        jobs[model] = job
        job.start()
    }

    /** Keeps what has arrived, so the next download goes on from there. */
    fun cancel(model: SpeechModel) {
        jobs.remove(model)?.cancel()
        progress.remove(model)
    }

    fun remove(model: SpeechModel) {
        cancel(model)
        installed[model] = false
        errors.remove(model)
        folder(model).deleteRecursively()
        partial(model).deleteRecursively()
    }

    private fun partial(model: SpeechModel) = File(root, model.id + ".part")

    private suspend fun fetch(model: SpeechModel, report: (Progress) -> Unit) {
        val work = partial(model).apply { mkdirs() }
        val total = model.downloadSize
        val have = work.walk().filter { it.isFile }.sumOf { it.length() }
        // An archive needs room for its contents next to it.
        val room = (if (model.files.size == 1) total * 5 / 2 else total) - have + 200_000_000
        if (StatFs(work.path).availableBytes < room)
            throw IOException("Not enough free space: about ${room / 1_000_000} MB should be free.")
        var before = 0L
        for (file in model.files) {
            val target = File(work, file.name)
            if (!target.exists()) fetchFile(file, File(work, file.name + ".download")) { report(Progress(before + it, total)) }
                .renameTo(target)
            before += file.size
        }
        val archive = File(work, "model.tar.bz2")
        if (archive.exists()) {
            unpack(archive, work) { report(Progress(it, archive.length(), unpacking = true)) }
            archive.delete()
        }
        if (MODEL_PARTS.any { File(work, it).length() == 0L }) throw IOException("The downloaded model is incomplete. Try again.")
        val folder = folder(model)
        folder.deleteRecursively()
        if (!work.renameTo(folder)) throw IOException("The model could not be saved on this device.")
    }

    private suspend fun fetchFile(file: ModelFile, part: File, report: (Long) -> Unit): File {
        if (part.length() > file.size) part.delete()
        if (part.length() < file.size) {
            val connection = (URL(file.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "Cusemit-Android/${BuildConfig.VERSION_NAME}")
                if (part.length() > 0) setRequestProperty("Range", "bytes=${part.length()}-")
            }
            try {
                val status = try {
                    connection.responseCode
                } catch (_: IOException) {
                    throw IOException("Could not reach the download server. Check your internet connection.")
                }
                if (status != 200 && status != 206) throw IOException("The download server answered with error $status. Try again later.")
                // A server that ignores the range starts from the beginning.
                part.outputStream(append = status == 206).use { output ->
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(128 * 1024)
                        var done = part.length()
                        var reported = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            done += read
                            if (done - reported > 1_000_000) {
                                reported = done
                                report(done)
                            }
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
        if (part.length() < file.size) throw IOException("The download was interrupted. Try again to go on from where it stopped.")
        if (sha256(part) != file.sha256) {
            part.delete()
            throw IOException("The downloaded file was damaged. Please try again.")
        }
        return part
    }

    private fun File.outputStream(append: Boolean) = java.io.FileOutputStream(this, append)

    private suspend fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 17)
            while (true) {
                coroutineContext.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Takes only the files the recognizer needs, by name, wherever they are in the archive. */
    private suspend fun unpack(archive: File, folder: File, report: (Long) -> Unit) {
        var read = 0L
        val counting = object : java.io.FilterInputStream(archive.inputStream().buffered(1 shl 17)) {
            override fun read(): Int = super.read().also { if (it >= 0) read++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) read += it }
        }
        TarArchiveInputStream(BZip2CompressorInputStream(counting)).use { tar ->
            val buffer = ByteArray(1 shl 17)
            while (true) {
                val entry = tar.nextEntry ?: break
                val name = entry.name.substringAfterLast('/')
                if (entry.isDirectory || name !in MODEL_PARTS) continue
                File(folder, name).outputStream().use { output ->
                    var reported = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = tar.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        if (read - reported > 1_000_000) {
                            reported = read
                            report(read)
                        }
                    }
                }
            }
        }
    }
}

/** Who turns speech into a timer: Gemini over the internet, or a model on this device. */
object VoiceEngine {
    private const val KEY = "app.clock.voice.engine"

    /** "gemini", or the id of a [SpeechModel]. */
    var choice by mutableStateOf("gemini")
        private set

    val model: SpeechModel? get() = SpeechModel.entries.firstOrNull { it.id == choice }

    /** Whether a command spoken now could be understood. */
    val ready: Boolean
        get() = model?.let(SpeechModels::isInstalled)
            ?: (VoiceStore.verified && VoiceStore.apiKey.isNotEmpty() && Connectivity.online)

    fun init() {
        choice = SettingsStore.prefs().getString(KEY, null)?.takeIf { id -> SpeechModel.entries.any { it.id == id } } ?: "gemini"
    }

    fun choose(id: String) {
        if (id == choice) return
        choice = id
        SettingsStore.prefs().edit().putString(KEY, id).apply()
    }
}
