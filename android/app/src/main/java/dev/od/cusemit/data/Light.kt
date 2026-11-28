package dev.od.cusemit.data

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

// Brightness that follows the room light, measured by the phone's light sensor.
// Android only: browsers don't expose the sensor, so none of this is synced.

/** At [lux] room light, the screen is at [screen]% and the picture at [picture]%. */
data class LightPoint(val id: String, val lux: Double, val screen: Int, val picture: Int)

const val MAX_LUX = 10_000.0
const val MIN_SCREEN = 1

/**
 * A dark bedroom, an evening lamp, a lit office, daylight by a window. The
 * picture levels assume the screen itself stays at full brightness.
 */
val DEFAULT_LIGHT_POINTS = listOf(
    LightPoint("lp-dark", 0.0, 3, 15),
    LightPoint("lp-dim", 30.0, 20, 45),
    LightPoint("lp-room", 300.0, 55, 80),
    LightPoint("lp-day", 3000.0, 100, 100),
)

/** Lux are perceived on a log scale: 1 → 10 feels like 100 → 1000. */
fun luxToScale(lux: Double): Double = log10(lux.coerceIn(0.0, MAX_LUX) + 1)
fun scaleToLux(scale: Double): Double = (10.0.pow(scale) - 1).coerceIn(0.0, MAX_LUX)
val MAX_SCALE = luxToScale(MAX_LUX)

fun roundLux(lux: Double): Double = when {
    lux < 10 -> (lux * 10).roundToInt() / 10.0
    lux < 1000 -> lux.roundToInt().toDouble()
    else -> (lux / 10).roundToInt() * 10.0
}

fun formatLux(lux: Double): String = when {
    lux < 10 -> "%.1f lux".format(java.util.Locale.US, lux).replace(".0 ", " ")
    lux < 10_000 -> "${lux.roundToInt()} lux"
    else -> "${(lux / 1000).roundToInt()}k lux"
}

class LightLevels(val screen: Double, val picture: Double)

/** Levels at [lux], straight lines between points on the log scale, held flat past either end. */
fun lightLevelsAt(points: List<LightPoint>, lux: Double): LightLevels {
    if (points.isEmpty()) return LightLevels(100.0, 100.0)
    val sorted = points.sortedBy { it.lux }
    val x = luxToScale(lux)
    val first = sorted.first()
    val last = sorted.last()
    if (x <= luxToScale(first.lux)) return LightLevels(first.screen.toDouble(), first.picture.toDouble())
    if (x >= luxToScale(last.lux)) return LightLevels(last.screen.toDouble(), last.picture.toDouble())
    val i = sorted.indexOfLast { luxToScale(it.lux) <= x }
    val a = sorted[i]
    val b = sorted[i + 1]
    val span = luxToScale(b.lux) - luxToScale(a.lux)
    val t = if (span <= 0) 1.0 else (x - luxToScale(a.lux)) / span
    return LightLevels(a.screen + (b.screen - a.screen) * t, a.picture + (b.picture - a.picture) * t)
}

fun makeLightPointId(): String = makePointId().replaceFirst("bp-", "lp-")

fun lightPointsJson(points: List<LightPoint>): JSONArray = JSONArray().apply {
    for (p in points) put(JSONObject().put("id", p.id).put("lux", p.lux).put("screen", p.screen).put("picture", p.picture))
}

/** Null when the value isn't a usable list, so the caller keeps what it has. */
fun sanitizeLightPoints(value: JSONArray?): List<LightPoint>? {
    value ?: return null
    val points = ArrayList<LightPoint>()
    for (i in 0 until min(value.length(), MAX_POINTS)) {
        val item = value.optJSONObject(i) ?: return null
        val lux = (item.opt("lux") as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null
        val screen = (item.opt("screen") as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null
        val picture = (item.opt("picture") as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null
        val id = (item.opt("id") as? String)?.takeIf { it.isNotEmpty() } ?: makeLightPointId()
        points += LightPoint(id, lux.coerceIn(0.0, MAX_LUX), screen.roundToInt().coerceIn(MIN_SCREEN, 100), clampLevel(picture))
    }
    return points.takeIf { it.isNotEmpty() }
}

/**
 * The light sensor, read only while something shows or uses it.
 *
 * [lux] is the raw reading. [steadyLux] is what brightness follows: it moves
 * only once the room has stayed clearly brighter or darker for the reaction
 * time, so a passing shadow or a hand over the phone doesn't make it flicker.
 */
object AmbientLight {
    /** Readings within this factor of the steady value count as "the same light". */
    private const val THRESHOLD = 1.2

    var lux by mutableStateOf<Double?>(null)
        private set
    var steadyLux by mutableStateOf<Double?>(null)
        private set

    private var manager: SensorManager? = null
    private var sensor: Sensor? = null
    private var listening = false
    /** Raw readings since the light left the steady band: time to log-lux. */
    private val pending = ArrayList<Pair<Long, Double>>()
    private var pendingSide = 0

    fun available(context: Context): Boolean =
        context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_LIGHT) != null

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val value = event.values.firstOrNull()?.toDouble()?.takeIf { it.isFinite() } ?: return
            lux = value.coerceIn(0.0, MAX_LUX * 10)
            record(value)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun start(context: Context) {
        if (listening) return
        val m = context.getSystemService(SensorManager::class.java) ?: return
        val s = m.getDefaultSensor(Sensor.TYPE_LIGHT) ?: return
        manager = m
        sensor = s
        listening = m.registerListener(listener, s, SensorManager.SENSOR_DELAY_NORMAL)
    }

    fun stop() {
        if (!listening) return
        manager?.unregisterListener(listener)
        listening = false
        pending.clear()
        pendingSide = 0
    }

    private fun record(value: Double) {
        val now = System.currentTimeMillis()
        val steady = steadyLux
        if (steady == null) {
            steadyLux = value.coerceIn(0.0, MAX_LUX)
            return
        }
        val ratio = (value + 1) / (steady + 1)
        val side = when {
            ratio > THRESHOLD -> 1
            ratio < 1 / THRESHOLD -> -1
            else -> 0
        }
        if (side == 0 || side != pendingSide) pending.clear()
        pendingSide = side
        if (side != 0) pending += now to luxToScale(value)
        settle(now)
    }

    /** Light sensors report on change only, so the reaction time is also checked on a timer. */
    fun settle(now: Long = System.currentTimeMillis()) {
        val first = pending.firstOrNull() ?: return
        if (now - first.first < reactionMs) return
        // Average the readings on the log scale: a flicker counts as little as it looks.
        steadyLux = roundLux(scaleToLux(pending.sumOf { it.second } / pending.size))
        pending.clear()
        pendingSide = 0
    }

    /** Set from the settings: how long the light must change before brightness follows. */
    var reactionMs: Long = 3_000

    /** Makes brightness follow the current reading right away, e.g. after the curve was edited. */
    fun snap() {
        lux?.let { steadyLux = roundLux(it.coerceIn(0.0, MAX_LUX)) }
        pending.clear()
        pendingSide = 0
    }
}
