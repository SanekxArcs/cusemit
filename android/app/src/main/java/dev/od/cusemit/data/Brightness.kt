package dev.od.cusemit.data

import org.json.JSONArray
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// A straight port of the web app's brightness.ts and sun.ts.

const val DAY_MINUTES = 1440

/** Fully black would look like a dead screen; keep a glow you can find. */
const val MIN_LEVEL = 5
const val MAX_POINTS = 12

val DEFAULT_BRIGHTNESS_POINTS = listOf(
    BrightnessPoint("bp-day", 7 * 60, 100),
    BrightnessPoint("bp-night", 22 * 60, 20),
)

fun makePointId(): String =
    "bp-${System.currentTimeMillis().toString(36)}-${(1..4).map { "abcdefghijklmnopqrstuvwxyz0123456789".random() }.joinToString("")}"

private fun mod(value: Double, base: Double) = ((value % base) + base) % base
private fun ease(t: Double) = (1 - cos(PI * t)) / 2
fun clampLevel(level: Double): Int = min(100, max(MIN_LEVEL, level.roundToInt()))

/**
 * Brightness at [minute] for a set of points on a 24-hour loop. Each point is
 * reached exactly at its time: the previous level holds, then eases over the
 * last [transition] minutes before the point (or the whole gap, if shorter).
 */
fun levelAt(points: List<BrightnessPoint>, minute: Double, transition: Double): Double {
    if (points.isEmpty()) return 100.0
    if (points.size == 1) return points[0].level.toDouble()
    val sorted = points.sortedBy { it.minute }
    val m = mod(minute, DAY_MINUTES.toDouble())
    var i = sorted.size - 1
    for (k in sorted.indices) if (sorted[k].minute <= m) i = k
    val from = sorted[i]
    val to = sorted[(i + 1) % sorted.size]
    val gap = mod((to.minute - from.minute).toDouble(), DAY_MINUTES.toDouble())
        .let { if (it == 0.0) DAY_MINUTES.toDouble() else it }
    val elapsed = mod(m - from.minute, DAY_MINUTES.toDouble())
    val window = min(max(transition, 1.0), gap)
    val holdUntil = gap - window
    if (elapsed <= holdUntil) return from.level.toDouble()
    return from.level + (to.level - from.level) * ease((elapsed - holdUntil) / window)
}

class SunTimes(val sunrise: Double?, val sunset: Double?, val polar: String?)

/** Used until the person shares a location. */
private val FALLBACK_SUN = SunTimes(7 * 60.0, 19 * 60.0, null)

private const val RAD = PI / 180
private const val DAY_MS = 86_400_000.0
private const val J1970 = 2440587.5
private const val J2000 = 2451545.0

/** Sunrise and sunset for the local calendar day of [date]; longitude is east-positive. */
fun getSunTimes(date: Calendar, lat: Double, lon: Double): SunTimes {
    val midnight = (date.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    val noon = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(date.get(Calendar.YEAR), date.get(Calendar.MONTH), date.get(Calendar.DAY_OF_MONTH), 12, 0, 0)
    }.timeInMillis
    val n = Math.round(noon / DAY_MS + J1970 - J2000 + 0.0008).toDouble()
    val meanSolarTime = n - lon / 360
    val m = (357.5291 + 0.98560028 * meanSolarTime) % 360
    val center = 1.9148 * sin(m * RAD) + 0.02 * sin(2 * m * RAD) + 0.0003 * sin(3 * m * RAD)
    val eclipticLon = (m + center + 180 + 102.9372) % 360
    val transit = J2000 + meanSolarTime + 0.0053 * sin(m * RAD) - 0.0069 * sin(2 * eclipticLon * RAD)
    val declination = asin(sin(eclipticLon * RAD) * sin(23.4397 * RAD))
    val cosHourAngle = (sin(-0.833 * RAD) - sin(lat * RAD) * sin(declination)) /
        (cos(lat * RAD) * cos(declination))
    if (cosHourAngle < -1) return SunTimes(null, null, "day")
    if (cosHourAngle > 1) return SunTimes(null, null, "night")
    val hourAngle = acos(cosHourAngle) / RAD
    fun toLocalMinutes(j: Double): Double {
        val minutes = ((j - J1970) * DAY_MS - midnight.timeInMillis) / 60_000
        return mod(minutes, 1440.0)
    }
    return SunTimes(toLocalMinutes(transit - hourAngle / 360), toLocalMinutes(transit + hourAngle / 360), null)
}

/** Four points of a day/night curve, each transition centred on its sun event. */
fun sunCurvePoints(sun: SunTimes, dayLevel: Int, nightLevel: Int, transition: Double): List<BrightnessPoint> {
    if (sun.polar == "day") return listOf(BrightnessPoint("sun", 720, dayLevel))
    if (sun.polar == "night") return listOf(BrightnessPoint("sun", 0, nightLevel))
    val rise = sun.sunrise!!
    val set = sun.sunset!!
    val dayLength = mod(set - rise, DAY_MINUTES.toDouble())
    val half = minOf(transition / 2, dayLength / 2, (DAY_MINUTES - dayLength) / 2)
    fun at(minute: Double) = mod(minute, DAY_MINUTES.toDouble()).roundToInt() % DAY_MINUTES
    return listOf(
        BrightnessPoint("dawn-start", at(rise - half), nightLevel),
        BrightnessPoint("dawn-end", at(rise + half), dayLevel),
        BrightnessPoint("dusk-start", at(set - half), dayLevel),
        BrightnessPoint("dusk-end", at(set + half), nightLevel),
    )
}

class BrightnessSchedule(
    val points: List<BrightnessPoint>,
    val transition: Double,
    /** Only in sun mode. */
    val sun: SunTimes?,
    /** True when sun mode is guessing because no location is saved. */
    val approximate: Boolean,
)

fun getBrightnessSchedule(s: ClockSettings, date: Calendar): BrightnessSchedule? = when (s.brightnessMode) {
    "fixed" -> BrightnessSchedule(
        listOf(BrightnessPoint("fixed", 0, s.brightnessFixedLevel.roundToInt())),
        DAY_MINUTES.toDouble(), null, false,
    )
    "sun" -> {
        val hasLocation = s.brightnessLatitude != null && s.brightnessLongitude != null
        val sun = if (hasLocation) getSunTimes(date, s.brightnessLatitude!!, s.brightnessLongitude!!)
        else FALLBACK_SUN
        BrightnessSchedule(
            sunCurvePoints(sun, s.brightnessDayLevel.roundToInt(), s.brightnessNightLevel.roundToInt(), s.brightnessTransition),
            // The points already encode the transition; glide across each gap.
            DAY_MINUTES.toDouble(), sun, !hasLocation,
        )
    }
    "custom" -> BrightnessSchedule(s.brightnessPoints, s.brightnessTransition, null, false)
    else -> null
}

fun minuteOfDay(date: Calendar): Double =
    date.get(Calendar.HOUR_OF_DAY) * 60 + date.get(Calendar.MINUTE) + date.get(Calendar.SECOND) / 60.0

/** Current brightness in percent; 100 when dimming is off. */
fun brightnessNow(s: ClockSettings, date: Calendar): Double {
    val schedule = getBrightnessSchedule(s, date) ?: return 100.0
    return levelAt(schedule.points, minuteOfDay(date), schedule.transition)
}

/** Null when the value isn't a usable list, so the caller keeps what it has. */
fun sanitizeBrightnessPoints(value: JSONArray?): List<BrightnessPoint>? {
    value ?: return null
    val points = ArrayList<BrightnessPoint>()
    for (i in 0 until min(value.length(), MAX_POINTS)) {
        val item = value.optJSONObject(i) ?: return null
        val minute = (item.opt("minute") as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null
        val level = (item.opt("level") as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null
        val id = (item.opt("id") as? String)?.takeIf { it.isNotEmpty() } ?: makePointId()
        points += BrightnessPoint(id, mod(minute, DAY_MINUTES.toDouble()).roundToInt() % DAY_MINUTES, clampLevel(level))
    }
    return points.takeIf { it.isNotEmpty() }
}

fun formatMinute(minute: Double, twelveHour: Boolean): String {
    val m = mod(minute, DAY_MINUTES.toDouble()).roundToInt() % DAY_MINUTES
    val h = m / 60
    val mm = (m % 60).toString().padStart(2, '0')
    if (!twelveHour) return "${h.toString().padStart(2, '0')}:$mm"
    return "${if (h % 12 == 0) 12 else h % 12}:$mm ${if (h < 12) "AM" else "PM"}"
}
