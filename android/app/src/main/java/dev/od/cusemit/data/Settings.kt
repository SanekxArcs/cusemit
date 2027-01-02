package dev.od.cusemit.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// Field names and JSON keys match the web app's ClockSettings exactly, so a
// sync code moves a look between the browser and this app in both directions.

data class TimerConfig(
    val id: String = newTimerId(),
    val label: String = "Timer",
    /** "duration" or "datetime". */
    val inputMode: String = "duration",
    val hours: Int = 0,
    val minutes: Int = 5,
    val seconds: Int = 0,
    val targetDatetime: String = "",
    /** "top", "bottom" or "floating". */
    val displayPosition: String = "bottom",
    val floatX: Double = 50.0,
    val floatY: Double = 80.0,
    val floatScale: Double = 1.0,
    val floatRotation: Double = 0.0,
    val useClockFont: Boolean = false,
    val showSeconds: Boolean = true,
    val autoDelete: Boolean = false,
    /** "none", "beep", "chime", "bell", "digital" or "custom". */
    val alarmSound: String = "chime",
    /** File name of the custom sound; the audio itself is in app storage. */
    val customSoundName: String = "",
    val flashOnExpire: Boolean = false,
) {
    val durationMs: Long get() = (hours * 3600L + minutes * 60L + seconds) * 1000L
}

fun newTimerId(): String =
    "timer-${System.currentTimeMillis()}-${(1..5).map { "abcdefghijklmnopqrstuvwxyz0123456789".random() }.joinToString("")}"

data class BrightnessPoint(val id: String, val minute: Int, val level: Int)

data class ClockSettings(
    val customColors: List<String> = emptyList(),
    // Background
    val backgroundMode: String = "solid",
    val solidColor: String = "#1a1a1a",
    val gradientStart: String = "#1a1a1a",
    val gradientEnd: String = "#2d2d2d",
    val bgGradientAngle: Double = 135.0,
    val animatedGradient: Boolean = false,
    /** Non-empty when an image is saved; the pixels live in [backgroundImageFile]. */
    val backgroundImage: String = "",
    val bgScale: Double = 1.1,
    val bgOffsetX: Double = 50.0,
    val bgOffsetY: Double = 50.0,
    val backgroundPattern: String = "none",
    val patternOpacity: Double = 0.12,
    val patternSize: Double = 32.0,
    // Clock appearance
    val clockMode: String = "solid",
    val clockColor: String = "#ffffff",
    val clockGradientStart: String = "#ffffff",
    val clockGradientEnd: String = "#666666",
    val clockGradientAngle: Double = 135.0,
    val showStroke: Boolean = false,
    val strokeWidth: Double = 1.0,
    val strokeColor: String = "#000000",
    val fontFamily: String = "Inter",
    val customFontFamily: String = "",
    val fontWeight: Int = 700,
    // Scale and position (when the clock is not floating)
    val scale: Double = 1.0,
    val autoFit: Boolean = true,
    val edgePadding: Double = 16.0,
    val offsetX: Double = 0.0,
    val offsetY: Double = 0.0,
    // Floating clock
    val clockFloating: Boolean = false,
    val clockFloatX: Double = 50.0,
    val clockFloatY: Double = 50.0,
    val clockFloatScale: Double = 1.0,
    val clockFloatRotation: Double = 0.0,
    // Display
    val showSeconds: Boolean = false,
    val clockFormat: String = "24h",
    val orientation: String = "default",
    val animationMode: String = "slide-v",
    val autoHideControls: Boolean = true,
    val ampmPosition: String = "after",
    val pulseColon: Boolean = true,
    // AMOLED saver
    val enableAMOLEDSaver: Boolean = false,
    val amoledSaverMode: String = "drift",
    val amoledMeshType: String = "pixel",
    // Brightness
    val brightnessMode: String = "off",
    val brightnessFixedLevel: Double = 60.0,
    val brightnessDayLevel: Double = 100.0,
    val brightnessNightLevel: Double = 25.0,
    val brightnessTransition: Double = 60.0,
    val brightnessPoints: List<BrightnessPoint> = DEFAULT_BRIGHTNESS_POINTS,
    val brightnessLatitude: Double? = null,
    val brightnessLongitude: Double? = null,
    // Room light (Android only, never synced): overrides brightnessMode while on.
    val lightSensor: Boolean = false,
    val lightPoints: List<LightPoint> = DEFAULT_LIGHT_POINTS,
    // Off by default: on AMOLED the picture dim already lowers the light, and many
    // people keep the system at full brightness.
    val lightScreen: Boolean = false,
    val lightReaction: Double = 3.0,
    // Fonts
    val savedFonts: List<String> = emptyList(),
    val hiddenCuratedFonts: List<String> = emptyList(),
    // Labels
    val topText: String = "",
    val bottomText: String = "",
    val topTextSize: Double = 26.0,
    val bottomTextSize: Double = 26.0,
    val topTextColor: String = "",
    val bottomTextColor: String = "",
    val showTopText: Boolean = false,
    val showBottomText: Boolean = false,
    // Typography
    val tabularNums: Boolean = true,
    val tabularNumsFallback: Boolean = false,
    // Full-screen timers (src/store/settings.ts): which device shows them how is its own business, so never synced.
    val timerScreen: Boolean = true,
    /** "all", or "next" for only the one that ends first. */
    val timerScreenWhich: String = "all",
    val timerScreenLabel: Boolean = true,
    val timerScreenLabelPosition: String = "top",
    val timerScreenLabelSize: Double = 26.0,
    val timerScreenClock: Boolean = false,
    val timerScreenProgress: Boolean = true,
    val timerScreenTrimHours: Boolean = true,
    val timerScreenHideOnClock: Boolean = false,
    val timerScreenAutoOpen: Boolean = false,
    /** "slide", "fade" or "none". */
    val timerScreenTransition: String = "slide",
    val timerCarousel: Boolean = false,
    val timerCarouselClockSeconds: Double = 5.0,
    val timerCarouselTimerSeconds: Double = 5.0,
    val timers: List<TimerConfig> = emptyList(),
) {
    val activeFont: String get() = customFontFamily.ifEmpty { fontFamily }
}

// ── JSON ─────────────────────────────────────────────────────────────────────

private fun JSONObject.str(key: String, fallback: String): String =
    (opt(key) as? String) ?: fallback

private fun JSONObject.num(key: String, fallback: Double): Double =
    (opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: fallback

private fun JSONObject.int(key: String, fallback: Int): Int =
    (opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() }?.toInt() ?: fallback

private fun JSONObject.bool(key: String, fallback: Boolean): Boolean =
    (opt(key) as? Boolean) ?: fallback

private fun JSONObject.strings(key: String): List<String>? {
    val array = optJSONArray(key) ?: return null
    val result = ArrayList<String>(array.length())
    for (i in 0 until array.length()) result += (array.opt(i) as? String) ?: return null
    return result
}

fun TimerConfig.toJson(): JSONObject = JSONObject()
    .put("id", id).put("label", label).put("inputMode", inputMode)
    .put("hours", hours).put("minutes", minutes).put("seconds", seconds)
    .put("targetDatetime", targetDatetime).put("displayPosition", displayPosition)
    .put("floatX", floatX).put("floatY", floatY).put("floatScale", floatScale)
    .put("floatRotation", floatRotation).put("useClockFont", useClockFont)
    .put("showSeconds", showSeconds).put("autoDelete", autoDelete)
    .put("alarmSound", alarmSound).put("customSoundName", customSoundName)
    .put("flashOnExpire", flashOnExpire)

private fun timerFromJson(o: JSONObject): TimerConfig {
    val d = TimerConfig()
    return TimerConfig(
        id = o.str("id", d.id), label = o.str("label", d.label),
        inputMode = o.str("inputMode", d.inputMode),
        hours = o.int("hours", d.hours), minutes = o.int("minutes", d.minutes),
        seconds = o.int("seconds", d.seconds),
        targetDatetime = o.str("targetDatetime", d.targetDatetime),
        displayPosition = o.str("displayPosition", d.displayPosition),
        floatX = o.num("floatX", d.floatX), floatY = o.num("floatY", d.floatY),
        floatScale = o.num("floatScale", d.floatScale),
        floatRotation = o.num("floatRotation", d.floatRotation),
        useClockFont = o.bool("useClockFont", d.useClockFont),
        showSeconds = o.bool("showSeconds", d.showSeconds),
        autoDelete = o.bool("autoDelete", d.autoDelete),
        alarmSound = o.str("alarmSound", d.alarmSound),
        customSoundName = o.str("customSoundName", d.customSoundName),
        flashOnExpire = o.bool("flashOnExpire", d.flashOnExpire),
    )
}

fun brightnessPointsJson(points: List<BrightnessPoint>): JSONArray = JSONArray().apply {
    for (p in points) put(JSONObject().put("id", p.id).put("minute", p.minute).put("level", p.level))
}

/** One writer for both storage and sync; [keys] limits and orders the output. */
fun ClockSettings.putJson(o: JSONObject, key: String) {
    when (key) {
        "customColors" -> o.put(key, JSONArray(customColors))
        "backgroundMode" -> o.put(key, backgroundMode)
        "solidColor" -> o.put(key, solidColor)
        "gradientStart" -> o.put(key, gradientStart)
        "gradientEnd" -> o.put(key, gradientEnd)
        "bgGradientAngle" -> o.put(key, bgGradientAngle)
        "animatedGradient" -> o.put(key, animatedGradient)
        "backgroundImage" -> o.put(key, backgroundImage)
        "bgScale" -> o.put(key, bgScale)
        "bgOffsetX" -> o.put(key, bgOffsetX)
        "bgOffsetY" -> o.put(key, bgOffsetY)
        "backgroundPattern" -> o.put(key, backgroundPattern)
        "patternOpacity" -> o.put(key, patternOpacity)
        "patternSize" -> o.put(key, patternSize)
        "clockMode" -> o.put(key, clockMode)
        "clockColor" -> o.put(key, clockColor)
        "clockGradientStart" -> o.put(key, clockGradientStart)
        "clockGradientEnd" -> o.put(key, clockGradientEnd)
        "clockGradientAngle" -> o.put(key, clockGradientAngle)
        "showStroke" -> o.put(key, showStroke)
        "strokeWidth" -> o.put(key, strokeWidth)
        "strokeColor" -> o.put(key, strokeColor)
        "fontFamily" -> o.put(key, fontFamily)
        "customFontFamily" -> o.put(key, customFontFamily)
        "fontWeight" -> o.put(key, fontWeight)
        "scale" -> o.put(key, scale)
        "autoFit" -> o.put(key, autoFit)
        "edgePadding" -> o.put(key, edgePadding)
        "offsetX" -> o.put(key, offsetX)
        "offsetY" -> o.put(key, offsetY)
        "clockFloating" -> o.put(key, clockFloating)
        "clockFloatX" -> o.put(key, clockFloatX)
        "clockFloatY" -> o.put(key, clockFloatY)
        "clockFloatScale" -> o.put(key, clockFloatScale)
        "clockFloatRotation" -> o.put(key, clockFloatRotation)
        "showSeconds" -> o.put(key, showSeconds)
        "clockFormat" -> o.put(key, clockFormat)
        "orientation" -> o.put(key, orientation)
        "animationMode" -> o.put(key, animationMode)
        "autoHideControls" -> o.put(key, autoHideControls)
        "ampmPosition" -> o.put(key, ampmPosition)
        "pulseColon" -> o.put(key, pulseColon)
        "enableAMOLEDSaver" -> o.put(key, enableAMOLEDSaver)
        "amoledSaverMode" -> o.put(key, amoledSaverMode)
        "amoledMeshType" -> o.put(key, amoledMeshType)
        "brightnessMode" -> o.put(key, brightnessMode)
        "brightnessFixedLevel" -> o.put(key, brightnessFixedLevel)
        "brightnessDayLevel" -> o.put(key, brightnessDayLevel)
        "brightnessNightLevel" -> o.put(key, brightnessNightLevel)
        "brightnessTransition" -> o.put(key, brightnessTransition)
        "brightnessPoints" -> o.put(key, brightnessPointsJson(brightnessPoints))
        "brightnessLatitude" -> o.put(key, brightnessLatitude ?: JSONObject.NULL)
        "brightnessLongitude" -> o.put(key, brightnessLongitude ?: JSONObject.NULL)
        "lightSensor" -> o.put(key, lightSensor)
        "lightPoints" -> o.put(key, lightPointsJson(lightPoints))
        "lightScreenControl" -> o.put(key, lightScreen)
        "lightReaction" -> o.put(key, lightReaction)
        "savedFonts" -> o.put(key, JSONArray(savedFonts))
        "hiddenCuratedFonts" -> o.put(key, JSONArray(hiddenCuratedFonts))
        "topText" -> o.put(key, topText)
        "bottomText" -> o.put(key, bottomText)
        "topTextSize" -> o.put(key, topTextSize)
        "bottomTextSize" -> o.put(key, bottomTextSize)
        "topTextColor" -> o.put(key, topTextColor)
        "bottomTextColor" -> o.put(key, bottomTextColor)
        "showTopText" -> o.put(key, showTopText)
        "showBottomText" -> o.put(key, showBottomText)
        "tabularNums" -> o.put(key, tabularNums)
        "tabularNumsFallback" -> o.put(key, tabularNumsFallback)
        "timerScreen" -> o.put(key, timerScreen)
        "timerScreenWhich" -> o.put(key, timerScreenWhich)
        "timerScreenLabel" -> o.put(key, timerScreenLabel)
        "timerScreenLabelPosition" -> o.put(key, timerScreenLabelPosition)
        "timerScreenLabelSize" -> o.put(key, timerScreenLabelSize)
        "timerScreenClock" -> o.put(key, timerScreenClock)
        "timerScreenProgress" -> o.put(key, timerScreenProgress)
        "timerScreenTrimHours" -> o.put(key, timerScreenTrimHours)
        "timerScreenHideOnClock" -> o.put(key, timerScreenHideOnClock)
        "timerScreenAutoOpen" -> o.put(key, timerScreenAutoOpen)
        "timerScreenTransition" -> o.put(key, timerScreenTransition)
        "timerCarousel" -> o.put(key, timerCarousel)
        "timerCarouselClockSeconds" -> o.put(key, timerCarouselClockSeconds)
        "timerCarouselTimerSeconds" -> o.put(key, timerCarouselTimerSeconds)
        "timers" -> o.put(key, JSONArray().apply { timers.forEach { put(it.toJson()) } })
        else -> error("Unknown settings key $key")
    }
}

val ALL_SETTINGS_KEYS = listOf(
    "customColors", "backgroundMode", "solidColor", "gradientStart", "gradientEnd",
    "bgGradientAngle", "animatedGradient", "backgroundImage", "bgScale", "bgOffsetX",
    "bgOffsetY", "backgroundPattern", "patternOpacity", "patternSize", "clockMode",
    "clockColor", "clockGradientStart", "clockGradientEnd", "clockGradientAngle",
    "showStroke", "strokeWidth", "strokeColor", "fontFamily", "customFontFamily",
    "fontWeight", "scale", "autoFit", "edgePadding", "offsetX", "offsetY",
    "clockFloating", "clockFloatX", "clockFloatY", "clockFloatScale",
    "clockFloatRotation", "showSeconds", "clockFormat", "orientation", "animationMode",
    "autoHideControls", "ampmPosition", "pulseColon", "enableAMOLEDSaver",
    "amoledSaverMode", "amoledMeshType", "brightnessMode", "brightnessFixedLevel",
    "brightnessDayLevel", "brightnessNightLevel", "brightnessTransition",
    "brightnessPoints", "brightnessLatitude", "brightnessLongitude", "lightSensor",
    "lightPoints", "lightScreenControl", "lightReaction", "savedFonts",
    "hiddenCuratedFonts", "topText", "bottomText", "topTextSize", "bottomTextSize",
    "topTextColor", "bottomTextColor", "showTopText", "showBottomText", "tabularNums",
    "tabularNumsFallback",
    "timerScreen", "timerScreenWhich", "timerScreenLabel",
    "timerScreenLabelPosition", "timerScreenLabelSize", "timerScreenClock",
    "timerScreenProgress", "timerScreenTrimHours", "timerScreenHideOnClock",
    "timerScreenAutoOpen", "timerScreenTransition", "timerCarousel",
    "timerCarouselClockSeconds", "timerCarouselTimerSeconds",
    "timers",
)

fun ClockSettings.toJson(): JSONObject =
    JSONObject().also { o -> ALL_SETTINGS_KEYS.forEach { putJson(o, it) } }

private fun normalizeOrientation(value: String): String = when (value) {
    "rotate90", "rotate180", "rotate270" -> value
    "landscape" -> "rotate90"
    "portrait-secondary" -> "rotate180"
    "landscape-secondary" -> "rotate270"
    else -> "default"
}

private val HEX_COLOR = Regex("^#[\\da-f]{6}$", RegexOption.IGNORE_CASE)
fun isHexColor(value: String) = HEX_COLOR.matches(value)

/**
 * Overlays the keys present in [o] onto [base]. Used for stored settings (base
 * is the defaults) and for downloaded ones (base is the current settings), so
 * anything missing or of the wrong type keeps the value it already had.
 */
fun settingsFromJson(o: JSONObject, base: ClockSettings = ClockSettings()): ClockSettings {
    val timers = o.optJSONArray("timers")?.let { array ->
        (0 until array.length()).mapNotNull { array.optJSONObject(it) }.map(::timerFromJson)
    } ?: base.timers
    return base.copy(
        customColors = o.strings("customColors")
            ?.filter(::isHexColor)?.map { it.lowercase() }?.distinct() ?: base.customColors,
        backgroundMode = o.str("backgroundMode", base.backgroundMode),
        solidColor = o.str("solidColor", base.solidColor),
        gradientStart = o.str("gradientStart", base.gradientStart),
        gradientEnd = o.str("gradientEnd", base.gradientEnd),
        bgGradientAngle = o.num("bgGradientAngle", base.bgGradientAngle),
        animatedGradient = o.bool("animatedGradient", base.animatedGradient),
        backgroundImage = o.str("backgroundImage", base.backgroundImage),
        bgScale = o.num("bgScale", base.bgScale),
        bgOffsetX = o.num("bgOffsetX", base.bgOffsetX),
        bgOffsetY = o.num("bgOffsetY", base.bgOffsetY),
        backgroundPattern = o.str("backgroundPattern", base.backgroundPattern),
        patternOpacity = o.num("patternOpacity", base.patternOpacity),
        patternSize = o.num("patternSize", base.patternSize),
        clockMode = o.str("clockMode", base.clockMode),
        clockColor = o.str("clockColor", base.clockColor),
        clockGradientStart = o.str("clockGradientStart", base.clockGradientStart),
        clockGradientEnd = o.str("clockGradientEnd", base.clockGradientEnd),
        clockGradientAngle = o.num("clockGradientAngle", base.clockGradientAngle),
        showStroke = o.bool("showStroke", base.showStroke),
        strokeWidth = o.num("strokeWidth", base.strokeWidth),
        strokeColor = o.str("strokeColor", base.strokeColor),
        fontFamily = o.str("fontFamily", base.fontFamily),
        customFontFamily = o.str("customFontFamily", base.customFontFamily),
        fontWeight = o.int("fontWeight", base.fontWeight),
        scale = o.num("scale", base.scale),
        autoFit = o.bool("autoFit", base.autoFit),
        edgePadding = o.num("edgePadding", base.edgePadding),
        offsetX = o.num("offsetX", base.offsetX),
        offsetY = o.num("offsetY", base.offsetY),
        clockFloating = o.bool("clockFloating", base.clockFloating),
        clockFloatX = o.num("clockFloatX", base.clockFloatX),
        clockFloatY = o.num("clockFloatY", base.clockFloatY),
        clockFloatScale = o.num("clockFloatScale", base.clockFloatScale),
        clockFloatRotation = o.num("clockFloatRotation", base.clockFloatRotation),
        showSeconds = o.bool("showSeconds", base.showSeconds),
        clockFormat = o.str("clockFormat", base.clockFormat),
        orientation = if (o.has("orientation")) normalizeOrientation(o.str("orientation", "default"))
        else base.orientation,
        animationMode = o.str("animationMode", base.animationMode),
        autoHideControls = o.bool("autoHideControls", base.autoHideControls),
        ampmPosition = o.str("ampmPosition", base.ampmPosition),
        pulseColon = o.bool("pulseColon", base.pulseColon),
        enableAMOLEDSaver = o.bool("enableAMOLEDSaver", base.enableAMOLEDSaver),
        amoledSaverMode = o.str("amoledSaverMode", base.amoledSaverMode),
        amoledMeshType = o.str("amoledMeshType", base.amoledMeshType),
        brightnessMode = o.str("brightnessMode", base.brightnessMode),
        brightnessFixedLevel = o.num("brightnessFixedLevel", base.brightnessFixedLevel),
        brightnessDayLevel = o.num("brightnessDayLevel", base.brightnessDayLevel),
        brightnessNightLevel = o.num("brightnessNightLevel", base.brightnessNightLevel),
        brightnessTransition = o.num("brightnessTransition", base.brightnessTransition),
        brightnessPoints = sanitizeBrightnessPoints(o.optJSONArray("brightnessPoints"))
            ?: base.brightnessPoints,
        brightnessLatitude = if (o.has("brightnessLatitude"))
            (o.opt("brightnessLatitude") as? Number)?.toDouble()?.takeIf { it.isFinite() }
        else base.brightnessLatitude,
        brightnessLongitude = if (o.has("brightnessLongitude"))
            (o.opt("brightnessLongitude") as? Number)?.toDouble()?.takeIf { it.isFinite() }
        else base.brightnessLongitude,
        lightSensor = o.bool("lightSensor", base.lightSensor),
        lightPoints = sanitizeLightPoints(o.optJSONArray("lightPoints")) ?: base.lightPoints,
        lightScreen = o.bool("lightScreenControl", base.lightScreen),
        lightReaction = o.num("lightReaction", base.lightReaction),
        savedFonts = o.strings("savedFonts") ?: base.savedFonts,
        hiddenCuratedFonts = o.strings("hiddenCuratedFonts") ?: base.hiddenCuratedFonts,
        topText = o.str("topText", base.topText),
        bottomText = o.str("bottomText", base.bottomText),
        topTextSize = o.num("topTextSize", base.topTextSize),
        bottomTextSize = o.num("bottomTextSize", base.bottomTextSize),
        topTextColor = o.str("topTextColor", base.topTextColor),
        bottomTextColor = o.str("bottomTextColor", base.bottomTextColor),
        showTopText = o.bool("showTopText", base.showTopText),
        showBottomText = o.bool("showBottomText", base.showBottomText),
        tabularNums = o.bool("tabularNums", base.tabularNums),
        tabularNumsFallback = o.bool("tabularNumsFallback", base.tabularNumsFallback),
        timerScreen = o.bool("timerScreen", base.timerScreen),
        timerScreenWhich = o.str("timerScreenWhich", base.timerScreenWhich),
        timerScreenLabel = o.bool("timerScreenLabel", base.timerScreenLabel),
        timerScreenLabelPosition = o.str("timerScreenLabelPosition", base.timerScreenLabelPosition),
        timerScreenLabelSize = o.num("timerScreenLabelSize", base.timerScreenLabelSize),
        timerScreenClock = o.bool("timerScreenClock", base.timerScreenClock),
        timerScreenProgress = o.bool("timerScreenProgress", base.timerScreenProgress),
        timerScreenTrimHours = o.bool("timerScreenTrimHours", base.timerScreenTrimHours),
        timerScreenHideOnClock = o.bool("timerScreenHideOnClock", base.timerScreenHideOnClock),
        timerScreenAutoOpen = o.bool("timerScreenAutoOpen", base.timerScreenAutoOpen),
        timerScreenTransition = o.str("timerScreenTransition", base.timerScreenTransition),
        timerCarousel = o.bool("timerCarousel", base.timerCarousel),
        timerCarouselClockSeconds = o.num("timerCarouselClockSeconds", base.timerCarouselClockSeconds),
        timerCarouselTimerSeconds = o.num("timerCarouselTimerSeconds", base.timerCarouselTimerSeconds),
        timers = timers,
    )
}

// ── Store ────────────────────────────────────────────────────────────────────

object SettingsStore {
    private const val KEY = "app.clock.settings.v1"
    private const val PERSIST_DELAY_MS = 500L
    private lateinit var store: SharedPreferences
    private lateinit var filesDir: File
    private val handler = Handler(Looper.getMainLooper())
    private val persist = Runnable { write() }

    var settings by mutableStateOf(ClockSettings())
        private set

    /** Changes whenever the saved background image is replaced. */
    var backgroundRevision by mutableStateOf(0)
        private set

    val backgroundImageFile: File get() = File(filesDir, "background.webp")

    fun init(context: Context) {
        if (::store.isInitialized) return
        store = context.getSharedPreferences("cusemit", Context.MODE_PRIVATE)
        filesDir = context.filesDir
        settings = try {
            store.getString(KEY, null)?.let { settingsFromJson(JSONObject(it)) }
        } catch (_: Exception) {
            null
        } ?: ClockSettings()
        if (settings.backgroundImage.isNotEmpty() && !backgroundImageFile.exists())
            settings = settings.copy(backgroundImage = "")
    }

    fun prefs(): SharedPreferences = store

    private var pending = false

    private fun write() {
        handler.removeCallbacks(persist)
        pending = false
        store.edit().putString(KEY, settings.toJson().toString()).apply()
    }

    /** Debounced: sliders and text fields call this on every change. */
    fun update(change: ClockSettings.() -> ClockSettings) {
        val next = settings.change()
        if (next == settings) return
        settings = next
        handler.removeCallbacks(persist)
        pending = true
        handler.postDelayed(persist, PERSIST_DELAY_MS)
    }

    fun updateNow(change: ClockSettings.() -> ClockSettings) {
        settings = settings.change()
        write()
    }

    fun flush() {
        if (pending) write()
    }

    fun resetToDefaults() {
        settings.timers.forEach { customSoundFile(it.id).delete() }
        backgroundImageFile.delete()
        settings = ClockSettings()
        write()
    }

    fun backgroundImageSaved() {
        backgroundRevision++
    }

    // Timers
    fun addTimer(timer: TimerConfig = TimerConfig()): String {
        updateNow { copy(timers = timers + timer) }
        return timer.id
    }

    fun removeTimer(id: String) {
        updateNow { copy(timers = timers.filterNot { it.id == id }) }
        customSoundFile(id).delete()
    }

    fun updateTimer(id: String, change: TimerConfig.() -> TimerConfig) =
        update { copy(timers = timers.map { if (it.id == id) it.change() else it }) }

    fun customSoundFile(timerId: String): File =
        File(File(filesDir, "alarm-sounds").apply { mkdirs() }, timerId.replace(Regex("[^\\w-]"), "_"))
}
