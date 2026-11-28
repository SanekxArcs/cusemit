package dev.od.cusemit.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.od.cusemit.BuildConfig
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * The settings that travel with a sync code, in the web app's order. Left out
 * because they describe this screen rather than your taste: Positioning, the
 * uploaded background image and its framing, timers, and the sunrise location.
 */
val SYNCABLE_KEYS = listOf(
    // AMOLED
    "enableAMOLEDSaver", "amoledSaverMode", "amoledMeshType",
    // Brightness
    "brightnessMode", "brightnessFixedLevel", "brightnessDayLevel", "brightnessNightLevel",
    "brightnessTransition", "brightnessPoints",
    // Background
    "backgroundMode", "solidColor", "gradientStart", "gradientEnd", "bgGradientAngle",
    "animatedGradient", "backgroundPattern", "patternOpacity", "patternSize",
    // Clock
    "clockMode", "clockColor", "clockGradientStart", "clockGradientEnd", "clockGradientAngle",
    "showStroke", "strokeWidth", "strokeColor", "fontFamily", "customFontFamily", "fontWeight",
    "tabularNums", "tabularNumsFallback", "savedFonts", "hiddenCuratedFonts", "customColors",
    // Display
    "showSeconds", "clockFormat", "orientation", "animationMode", "autoHideControls",
    "ampmPosition", "pulseColon", "showTopText", "showBottomText", "topText", "bottomText",
    "topTextSize", "bottomTextSize", "topTextColor", "bottomTextColor",
)

/** Keys are written in a fixed order so identical states serialize identically. */
fun serializeSyncable(settings: ClockSettings, geminiApiKey: String? = null): String {
    val payload = JSONObject()
    for (key in SYNCABLE_KEYS) settings.putJson(payload, key)
    if (geminiApiKey != null) payload.put("geminiApiKey", geminiApiKey)
    return payload.toString()
}

/** Applies the keys we recognize; unknown keys and wrong types are ignored. */
fun parseSyncable(payload: String, current: ClockSettings): ClockSettings {
    val source = try {
        JSONObject(payload)
    } catch (_: Exception) {
        throw IllegalArgumentException("These settings could not be read.")
    }
    val known = JSONObject()
    for (key in SYNCABLE_KEYS) if (source.has(key)) known.put(key, source.get(key))
    return settingsFromJson(known, current)
}

fun parseSyncedVoiceKey(payload: String): String? {
    val value = try {
        JSONObject(payload).opt("geminiApiKey")
    } catch (_: Exception) {
        null
    }
    return (value as? String)?.takeIf { it.length <= 1024 }?.trim()
}

/** FNV-1a: a short, stable stand-in for the payload so we don't keep a copy. */
fun fingerprint(value: String): String {
    var hash = 0x811c9dc5.toInt()
    for (char in value) {
        hash = hash xor char.code
        hash *= 0x01000193
    }
    return hash.toUInt().toString(36)
}

fun formatCode(code: String): String =
    if (code.length == 8) "${code.take(4)}-${code.drop(4)}" else code

fun normalizeCode(raw: String): String = raw.uppercase().replace(Regex("[^A-Z0-9]"), "")

class SyncLink(
    val code: String,
    /** Revision of the last upload or download this device took part in. */
    val revision: Long,
    /** Fingerprint of the settings at that moment, to spot local changes since. */
    val fingerprint: String,
    val syncedAt: Long,
)

/**
 * Manual sync against the same Convex backend as the web app. Nothing is held
 * open and nothing polls: a request happens only while a button is pressed.
 */
object SyncStore {
    private const val KEY = "app.clock.sync.v1"
    private val convexUrl = BuildConfig.CONVEX_URL.trimEnd('/')
    val isConfigured = convexUrl.isNotEmpty()

    var link by mutableStateOf<SyncLink?>(null)
        private set

    /** "idle", "creating", "connecting", "pushing" or "pulling". */
    var busy by mutableStateOf("idle")
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Set when the server refused an upload because another device pushed first. */
    var conflict by mutableStateOf(false)
        private set

    fun init() {
        link = try {
            SettingsStore.prefs().getString(KEY, null)?.let {
                val o = JSONObject(it)
                SyncLink(o.getString("code"), o.getLong("revision"), o.getString("fingerprint"), o.optLong("syncedAt", 0))
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun persist(next: SyncLink?) {
        link = next
        SettingsStore.prefs().edit().apply {
            if (next == null) remove(KEY)
            else putString(
                KEY,
                JSONObject().put("code", next.code).put("revision", next.revision)
                    .put("fingerprint", next.fingerprint).put("syncedAt", next.syncedAt).toString(),
            )
        }.apply()
    }

    fun currentPayload(): String = serializeSyncable(SettingsStore.settings, VoiceStore.apiKey)

    fun hasLocalChanges(payload: String): Boolean = link?.let { fingerprint(payload) != it.fingerprint } ?: false

    /** Calls a Convex function over its plain HTTP API and returns its value. */
    private suspend fun call(kind: String, path: String, args: JSONObject): Any? {
        if (!isConfigured) throw IllegalStateException("Sync is not configured for this build.")
        val response = try {
            http(
                "$convexUrl/api/$kind", "POST", mapOf("Content-Type" to "application/json"),
                JSONObject().put("path", path).put("args", args).put("format", "json").toString().toByteArray(),
                timeoutMs = 20_000,
            )
        } catch (_: java.io.IOException) {
            throw IllegalStateException("Sync failed. Check your connection and try again.")
        }
        val result = try {
            JSONObject(response.text)
        } catch (_: Exception) {
            throw IllegalStateException("Sync failed. Check your connection and try again.")
        }
        if (result.optString("status") != "success") {
            // Convex wraps handler errors with server context; the last line is the message.
            val last = result.optString("errorMessage").trim().lines().lastOrNull()?.trim().orEmpty()
            throw IllegalStateException(last.removePrefix("Uncaught Error:").trim().ifEmpty { "Sync failed." })
        }
        return result.opt("value")
    }

    private fun run(state: String, block: suspend () -> Unit) {
        if (busy != "idle") return
        busy = state
        error = null
        AppScope.launch {
            try {
                block()
            } catch (failure: Exception) {
                error = failure.message ?: "Sync failed."
            } finally {
                busy = "idle"
            }
        }
    }

    fun createCode() = run("creating") {
        conflict = false
        val payload = currentPayload()
        val result = call("mutation", "settings:create", JSONObject().put("payload", payload)) as JSONObject
        persist(SyncLink(result.getString("code"), result.getLong("revision"), fingerprint(payload), result.getLong("updatedAt")))
    }

    /** Links to an existing code and immediately takes its settings. */
    fun connect(raw: String) {
        val code = normalizeCode(raw)
        if (code.length != 8) {
            error = "A sync code is 8 characters."
            return
        }
        run("connecting") {
            conflict = false
            val remote = call("query", "settings:pull", JSONObject().put("code", code)) as? JSONObject
                ?: throw IllegalStateException("No settings found for that code.")
            take(code, remote)
        }
    }

    fun upload(force: Boolean = false) {
        val current = link ?: return
        run("pushing") {
            val payload = currentPayload()
            val result = call(
                "mutation", "settings:push",
                JSONObject().put("code", current.code).put("payload", payload)
                    .put("baseRevision", current.revision).put("force", force),
            ) as JSONObject
            when (result.optString("status")) {
                "missing" -> throw IllegalStateException("This code no longer exists. Create a new one.")
                "stale" -> {
                    conflict = true
                    throw IllegalStateException("Another device uploaded newer settings. Download them, or upload again to replace them.")
                }
            }
            conflict = false
            persist(SyncLink(current.code, result.getLong("revision"), fingerprint(payload), result.getLong("updatedAt")))
        }
    }

    fun download() {
        val current = link ?: return
        run("pulling") {
            val remote = call("query", "settings:pull", JSONObject().put("code", current.code)) as? JSONObject
                ?: throw IllegalStateException("This code no longer exists. Create a new one.")
            take(current.code, remote)
            conflict = false
        }
    }

    fun disconnect() {
        persist(null)
        error = null
        conflict = false
    }

    private fun take(code: String, remote: JSONObject) {
        val payload = remote.getString("payload")
        val updated = parseSyncable(payload, SettingsStore.settings)
        SettingsStore.updateNow { updated }
        val remoteKey = parseSyncedVoiceKey(payload)
        if (remoteKey != null) {
            if (remoteKey != VoiceStore.apiKey) VoiceStore.setKey(remoteKey)
            if (remoteKey.isNotEmpty() && !VoiceStore.verified) VoiceStore.checkKey()
        }
        // An older payload without a key leaves this device's key alone, and
        // that key alone should not count as an unsynced change.
        val print = if (remoteKey == null && VoiceStore.apiKey.isNotEmpty())
            fingerprint(serializeSyncable(SettingsStore.settings))
        else fingerprint(currentPayload())
        persist(SyncLink(code, remote.getLong("revision"), print, remote.getLong("updatedAt")))
    }
}
