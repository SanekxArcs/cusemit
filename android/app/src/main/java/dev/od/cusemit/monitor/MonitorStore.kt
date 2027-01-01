package dev.od.cusemit.monitor

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A device in the baby's room that this phone has been paired with. */
data class MonitorDevice(val fingerprint: String, val name: String, val host: String, val port: Int, val key: String)

/** The part of a fingerprint that is announced on the network, to find a paired device after its address changed. */
fun shortId(fingerprint: String) = fingerprint.take(16)

/**
 * Baby monitor settings. They live in a file that Android does not back up:
 * a phone restored from a backup must not come up as an open microphone, and
 * pairings belong to one device. They are not part of sync codes either.
 */
object MonitorStore {
    private var file: File? = null

    /** This device is the one in the baby's room. */
    var hosting by mutableStateOf(false)
        private set
    var code by mutableStateOf("")
        private set
    var devices by mutableStateOf(emptyList<MonitorDevice>())
        private set
    var frontCamera by mutableStateOf(true)
        private set
    var quarterTurns by mutableStateOf(0)
        private set

    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        val source = File(context.applicationContext.noBackupFilesDir, "monitor.json")
        file = source
        runCatching {
            if (!source.exists()) return@runCatching
            val saved = JSONObject(source.readText())
            hosting = saved.optBoolean("hosting")
            code = saved.optString("code")
            frontCamera = saved.optBoolean("frontCamera", true)
            quarterTurns = saved.optInt("quarterTurns")
            val list = saved.optJSONArray("devices") ?: JSONArray()
            devices = List(list.length()) { list.getJSONObject(it) }.map {
                MonitorDevice(it.getString("fingerprint"), it.getString("name"), it.getString("host"), it.getInt("port"), it.getString("key"))
            }
        }
        if (parsePairingCode(code) == null) code = newPairingCode()
    }

    @Synchronized
    private fun save() {
        val target = file ?: return
        val json = JSONObject()
            .put("hosting", hosting).put("code", code)
            .put("frontCamera", frontCamera).put("quarterTurns", quarterTurns)
            .put("devices", JSONArray(devices.map {
                JSONObject().put("fingerprint", it.fingerprint).put("name", it.name).put("host", it.host).put("port", it.port).put("key", it.key)
            }))
        runCatching {
            val partial = File(target.path + ".part")
            partial.writeText(json.toString())
            partial.renameTo(target)
        }
    }

    fun updateHosting(value: Boolean) {
        hosting = value
        save()
    }

    fun renewCode() {
        code = newPairingCode()
        save()
    }

    fun updateView(front: Boolean = frontCamera, turns: Int = quarterTurns) {
        frontCamera = front
        quarterTurns = turns % 4
        save()
    }

    @Synchronized
    fun saveDevice(device: MonitorDevice) {
        val known = devices.any { it.fingerprint == device.fingerprint }
        devices = if (known) devices.map { if (it.fingerprint == device.fingerprint) device else it } else devices + device
        save()
    }

    @Synchronized
    fun forget(fingerprint: String) {
        devices = devices.filterNot { it.fingerprint == fingerprint }
        save()
    }
}

/** The name the other device shows: the one from Android's settings, or the model. */
fun deviceName(context: Context): String =
    (runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
        ?.takeIf { it.isNotBlank() } ?: Build.MODEL).trim().take(40)
