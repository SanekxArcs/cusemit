package dev.od.cusemit.data

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class CuratedFont(val label: String, val weights: List<Int>)

/** The web app's curated Google Fonts (src/lib/fonts.ts). */
val CURATED_FONTS = listOf(
    CuratedFont("Inter", listOf(400, 500, 600, 700)),
    CuratedFont("Roboto", listOf(400, 500, 700)),
    CuratedFont("Poppins", listOf(400, 500, 600, 700)),
    CuratedFont("Montserrat", listOf(400, 500, 600, 700)),
    CuratedFont("Open Sans", listOf(400, 500, 600, 700)),
    CuratedFont("Lato", listOf(400, 700, 900)),
    CuratedFont("Raleway", listOf(400, 500, 600, 700)),
    CuratedFont("Ubuntu", listOf(400, 500, 700)),
    CuratedFont("Playfair Display", listOf(400, 600, 700, 900)),
    CuratedFont("Merriweather", listOf(400, 700, 900)),
    CuratedFont("Lora", listOf(400, 500, 600, 700)),
    CuratedFont("JetBrains Mono", listOf(400, 500, 600, 700)),
    CuratedFont("IBM Plex Mono", listOf(400, 500, 600, 700)),
    CuratedFont("Source Code Pro", listOf(400, 500, 600, 700)),
    CuratedFont("Fira Mono", listOf(400, 700)),
    CuratedFont("Space Grotesk", listOf(400, 500, 700)),
    CuratedFont("Orbitron", listOf(400, 700, 900)),
    CuratedFont("Bebas Neue", listOf(400)),
    CuratedFont("Fredoka One", listOf(400)),
    CuratedFont("Righteous", listOf(400)),
    CuratedFont("Press Start 2P", listOf(400)),
    CuratedFont("Vast Shadow", listOf(400)),
    CuratedFont("Modak", listOf(400)),
    CuratedFont("Oi", listOf(400)),
    CuratedFont("Honk", listOf(400)),
    CuratedFont("Frijole", listOf(400)),
    CuratedFont("Kumar One", listOf(400)),
    CuratedFont("Rubik Glitch Pop", listOf(400)),
)

/** Settings written by the web app spell spaces as `+` ("Open+Sans"). */
fun normalizeFont(name: String): String = name.trim().replace('+', ' ').replace(Regex("\\s+"), " ")

fun fontWeights(family: String): List<Int> =
    CURATED_FONTS.firstOrNull { it.label == normalizeFont(family) }?.weights
        ?: listOf(400, 500, 600, 700, 800, 900)

/**
 * Google Fonts on demand. A font that has been shown once stays in the cache
 * directory; "Save offline" moves it into app storage, which Android never
 * clears on its own.
 */
object Fonts {
    private val loaded = mutableStateMapOf<String, Typeface>()

    /** Per family: "loading", "ready" or "error". */
    val status = mutableStateMapOf<String, String>()
    private val inFlight = HashSet<String>()
    private lateinit var savedDir: File
    private lateinit var cacheDir: File

    /** Bumps when a font is saved or removed, so lists re-read [isSaved]. */
    var revision by mutableIntStateOf(0)
        private set

    fun init(context: Context) {
        savedDir = File(context.filesDir, "fonts").apply { mkdirs() }
        cacheDir = File(context.cacheDir, "fonts").apply { mkdirs() }
    }

    private fun slug(family: String) = normalizeFont(family).replace(Regex("[^A-Za-z0-9]+"), "_")
    private fun fileName(family: String, weight: Int) = "${slug(family)}-$weight.ttf"

    private fun fallback(weight: Int): Typeface =
        if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.SANS_SERIF, weight, false)
        else if (weight >= 600) Typeface.DEFAULT_BOLD else Typeface.DEFAULT

    private fun existing(family: String, weight: Int): File? =
        listOf(savedDir, cacheDir).map { File(it, fileName(family, weight)) }.firstOrNull { it.length() > 0 }

    private fun onlyRegular(family: String): Boolean =
        listOf(savedDir, cacheDir).any { File(it, "${slug(family)}.regular-only").exists() }

    /** Reads from disk, or returns null when this weight still has to be fetched. */
    private fun fromDisk(family: String, weight: Int): Typeface? {
        existing(family, weight)?.let { file ->
            runCatching { Typeface.createFromFile(file) }.getOrNull()?.let { return it }
            file.delete()
        }
        if (weight != 400 && onlyRegular(family)) existing(family, 400)?.let { file ->
            val regular = runCatching { Typeface.createFromFile(file) }.getOrNull() ?: return null
            return if (Build.VERSION.SDK_INT >= 28) Typeface.create(regular, weight, false) else regular
        }
        return null
    }

    private suspend fun download(family: String, weight: Int, into: File): Boolean {
        val query = normalizeFont(family).replace(' ', '+')
        suspend fun fetch(spec: String, as400: Boolean): Boolean {
            val css = http("https://fonts.googleapis.com/css2?family=$query$spec&display=swap", timeoutMs = 15_000)
            if (!css.ok) return false
            val url = Regex("url\\((https://fonts\\.gstatic\\.com/[^)]+)\\)").find(css.text)?.groupValues?.get(1)
                ?: return false
            val font = http(url, timeoutMs = 30_000)
            if (!font.ok || font.body.isEmpty()) return false
            val target = File(into, fileName(family, if (as400) 400 else weight))
            val partial = File(into, target.name + ".part")
            partial.writeBytes(font.body)
            partial.renameTo(target)
            if (as400 && weight != 400) File(into, "${slug(family)}.regular-only").writeText("")
            return true
        }
        return try {
            fetch(":wght@$weight", false) || fetch("", true)
        } catch (_: java.io.IOException) {
            false
        }
    }

    /**
     * The typeface to draw with right now. Safe to call while composing or
     * drawing: a missing font starts loading and the caller redraws when it
     * arrives, showing the system font meanwhile.
     */
    fun typeface(rawFamily: String, weight: Int): Typeface {
        val family = normalizeFont(rawFamily)
        val key = "$family|$weight"
        loaded[key]?.let { return it }
        if (family.isNotEmpty()) synchronized(inFlight) {
            if (inFlight.add(key)) AppScope.launch(Dispatchers.Main) {
                var face = withContext(Dispatchers.IO) { fromDisk(family, weight) }
                if (face == null) {
                    if (status[family] != "ready") status[family] = "loading"
                    val ok = withContext(Dispatchers.IO) { download(family, weight, cacheDir) }
                    face = if (ok) withContext(Dispatchers.IO) { fromDisk(family, weight) } else null
                }
                if (face != null) {
                    loaded[key] = face
                    status[family] = "ready"
                } else {
                    status[family] = "error"
                    // Let a later attempt (another weight, back online) try again.
                    synchronized(inFlight) { inFlight.remove(key) }
                }
            }
        }
        return fallback(weight)
    }

    fun retry(family: String) {
        val name = normalizeFont(family)
        synchronized(inFlight) { inFlight.removeAll { it.startsWith("$name|") && it !in loaded } }
        status.remove(name)
    }

    fun isSaved(family: String): Boolean {
        revision
        val prefix = slug(family) + "-"
        return savedDir.list()?.any { it.startsWith(prefix) && it.endsWith(".ttf") } == true
    }

    /** Keeps every weight of a family in app storage. False when it could not be fetched. */
    suspend fun saveOffline(family: String): Boolean {
        val ok = withContext(Dispatchers.IO) {
            var any = false
            for (weight in fontWeights(family).filter { it in listOf(400, 500, 600, 700, 900) }) {
                val target = File(savedDir, fileName(family, weight))
                if (target.length() > 0) {
                    any = true
                    continue
                }
                val cached = File(cacheDir, fileName(family, weight))
                if (cached.length() > 0) {
                    cached.copyTo(target, overwrite = true)
                    any = true
                } else if (download(family, weight, savedDir)) any = true
            }
            val marker = File(cacheDir, "${slug(family)}.regular-only")
            if (marker.exists()) File(savedDir, marker.name).writeText("")
            any
        }
        revision++
        return ok
    }

    fun forget(family: String) {
        val prefix = slug(family)
        savedDir.listFiles()?.filter { it.name.startsWith("$prefix-") || it.name == "$prefix.regular-only" }
            ?.forEach { it.delete() }
        revision++
    }
}
