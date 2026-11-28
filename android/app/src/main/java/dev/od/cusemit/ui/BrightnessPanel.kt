package dev.od.cusemit.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.od.cusemit.Toasts
import dev.od.cusemit.data.BrightnessPoint
import dev.od.cusemit.data.ClockSettings
import dev.od.cusemit.data.DAY_MINUTES
import dev.od.cusemit.data.DEFAULT_BRIGHTNESS_POINTS
import dev.od.cusemit.data.MAX_POINTS
import dev.od.cusemit.data.MIN_LEVEL
import dev.od.cusemit.data.SettingsStore
import dev.od.cusemit.data.SunTimes
import dev.od.cusemit.data.brightnessNow
import dev.od.cusemit.data.clampLevel
import dev.od.cusemit.data.formatMinute
import dev.od.cusemit.data.getBrightnessSchedule
import dev.od.cusemit.data.levelAt
import dev.od.cusemit.data.makePointId
import dev.od.cusemit.data.minuteOfDay
import kotlinx.coroutines.delay
import java.util.Calendar
import kotlin.math.hypot
import kotlin.math.roundToInt

private fun set(change: ClockSettings.() -> ClockSettings) = SettingsStore.update(change)

// Plot geometry in the web app's viewBox units; the canvas scales to its width.
private const val W = 320f
private const val H = 176f
private const val L = 32f
private const val R = 10f
private const val TOP = 12f
private const val B = 24f
private const val PW = W - L - R
private const val PH = H - TOP - B
private const val SNAP_MINUTES = 5

@Composable
private fun BrightnessCurve(
    points: List<BrightnessPoint>,
    transition: Double,
    sun: SunTimes?,
    twelveHour: Boolean,
    nowMinute: Double,
    selected: String? = null,
    onSelect: ((String?) -> Unit)? = null,
    onChange: ((List<BrightnessPoint>) -> Unit)? = null,
) {
    val latest by rememberUpdatedState(points)
    val editable = onChange != null
    Canvas(
        Modifier
            .fillMaxWidth()
            .aspectRatio(W / H)
            .clip(RoundedCornerShape(11.dp))
            .background(C.Input)
            .border(1.dp, C.Border, RoundedCornerShape(11.dp))
            .then(
                if (!editable) Modifier else Modifier
                    .pointerInput(Unit) {
                        fun nearest(at: Offset): BrightnessPoint? {
                            val k = size.width / W
                            return latest.minByOrNull {
                                hypot(L + it.minute / 1440f * PW - at.x / k, TOP + (1 - it.level / 100f) * PH - at.y / k)
                            }?.takeIf {
                                hypot(L + it.minute / 1440f * PW - at.x / k, TOP + (1 - it.level / 100f) * PH - at.y / k) <= 18
                            }
                        }
                        detectTapGestures { at ->
                            val k = size.width / W
                            val hit = nearest(at)
                            if (hit != null) onSelect?.invoke(hit.id)
                            else if (latest.size < MAX_POINTS) {
                                val minute = (((at.x / k - L) / PW * 1440 / SNAP_MINUTES).roundToInt() * SNAP_MINUTES).coerceIn(0, 1435)
                                val level = clampLevel(((1 - (at.y / k - TOP) / PH) * 100).toDouble())
                                val point = BrightnessPoint(makePointId(), minute, level)
                                onChange?.invoke(latest + point)
                                onSelect?.invoke(point.id)
                            } else Toasts.info("A curve holds up to $MAX_POINTS points.")
                        }
                    }
                    .pointerInput(Unit) {
                        var dragging: String? = null
                        detectDragGestures(
                            onDragStart = { at ->
                                val k = size.width / W
                                dragging = latest.minByOrNull {
                                    hypot(L + it.minute / 1440f * PW - at.x / k, TOP + (1 - it.level / 100f) * PH - at.y / k)
                                }?.takeIf {
                                    hypot(L + it.minute / 1440f * PW - at.x / k, TOP + (1 - it.level / 100f) * PH - at.y / k) <= 22
                                }?.id
                                dragging?.let { onSelect?.invoke(it) }
                            },
                            onDragEnd = { dragging = null },
                            onDragCancel = { dragging = null },
                        ) { change, _ ->
                            val id = dragging ?: return@detectDragGestures
                            change.consume()
                            val k = size.width / W
                            val minute = (((change.position.x / k - L) / PW * 1440 / SNAP_MINUTES).roundToInt() * SNAP_MINUTES).coerceIn(0, 1435)
                            val level = clampLevel(((1 - (change.position.y / k - TOP) / PH) * 100).toDouble())
                            onChange?.invoke(latest.map { if (it.id == id) it.copy(minute = minute, level = level) else it })
                        }
                    },
            ),
    ) {
        val k = size.width / W
        fun x(minute: Double) = (L + (minute / DAY_MINUTES).toFloat() * PW) * k
        fun y(level: Double) = (TOP + (1 - level.toFloat() / 100) * PH) * k
        val grid = Color(0x14FFFFFF)
        val label = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = C.MutedForeground.toArgb()
            textSize = 9f * k
        }
        drawIntoCanvas { canvas ->
            for (level in listOf(0, 50, 100)) {
                drawLine(grid, Offset(L * k, y(level.toDouble())), Offset((L + PW) * k, y(level.toDouble())), 1f)
                label.textAlign = android.graphics.Paint.Align.RIGHT
                canvas.nativeCanvas.drawText("$level%", (L - 6) * k, y(level.toDouble()) + 3 * k, label)
            }
            for (hour in listOf(0, 6, 12, 18, 24)) {
                drawLine(grid, Offset(x(hour * 60.0), TOP * k), Offset(x(hour * 60.0), (TOP + PH) * k), 1f)
                label.textAlign = when (hour) {
                    0 -> android.graphics.Paint.Align.LEFT
                    24 -> android.graphics.Paint.Align.RIGHT
                    else -> android.graphics.Paint.Align.CENTER
                }
                val text = if (twelveHour) formatMinute(hour * 60.0, true).replace(":00", "") else "%02d".format(hour % 24)
                canvas.nativeCanvas.drawText(text, x(hour * 60.0), (H - 8) * k, label)
            }
        }
        if (sun != null) for (minute in listOfNotNull(sun.sunrise, sun.sunset))
            drawLine(
                Color(0x66F5C56B), Offset(x(minute), (TOP + 14) * k), Offset(x(minute), (TOP + PH) * k), 1.5f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f * k, 3f * k)),
            )
        val line = Path()
        val area = Path()
        var minute = 0
        while (minute <= DAY_MINUTES) {
            val px = x(minute.toDouble())
            val py = y(levelAt(points, minute.toDouble(), transition))
            if (minute == 0) {
                line.moveTo(px, py)
                area.moveTo(px, (TOP + PH) * k)
                area.lineTo(px, py)
            } else {
                line.lineTo(px, py)
                area.lineTo(px, py)
            }
            minute += 10
        }
        area.lineTo(x(DAY_MINUTES.toDouble()), (TOP + PH) * k)
        area.close()
        drawPath(area, Brush.verticalGradient(listOf(C.Primary.copy(alpha = 0.28f), C.Primary.copy(alpha = 0.02f)), TOP * k, (TOP + PH) * k))
        drawPath(line, C.Primary, style = Stroke(2f * k))
        drawLine(Color(0x99FFFFFF), Offset(x(nowMinute), TOP * k), Offset(x(nowMinute), (TOP + PH) * k), 1.5f)
        if (editable) for (point in points) {
            val centre = Offset(x(point.minute.toDouble()), y(point.level.toDouble()))
            if (point.id == selected) drawCircle(C.Primary.copy(alpha = 0.25f), 10f * k, centre)
            drawCircle(C.Background, 5.5f * k, centre)
            drawCircle(C.Primary, 5.5f * k, centre, style = Stroke(2f * k))
        }
    }
}

@SuppressLint("MissingPermission") // Called only after the permission was granted.
private fun fetchLocation(context: Context, onResult: (Location?) -> Unit) {
    try {
        val manager = context.getSystemService(LocationManager::class.java)
        val providers = manager.getProviders(true)
        val known = providers.mapNotNull { manager.getLastKnownLocation(it) }.maxByOrNull { it.time }
        if (known != null) onResult(known)
        else if (Build.VERSION.SDK_INT >= 30 && providers.isNotEmpty()) {
            val provider = if (LocationManager.NETWORK_PROVIDER in providers) LocationManager.NETWORK_PROVIDER else providers.first()
            manager.getCurrentLocation(provider, null, context.mainExecutor) { onResult(it) }
        } else onResult(null)
    } catch (_: Exception) {
        onResult(null)
    }
}

@Composable
fun BrightnessPanel(s: ClockSettings) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            tick++
        }
    }
    val now = remember(tick) { Calendar.getInstance() }
    val schedule = remember(s, tick) { getBrightnessSchedule(s, now) }
    val twelveHour = s.clockFormat == "12h"
    var locating by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            locating = false
            Toasts.error("Location permission was denied. Sunrise and sunset stay approximate.")
        } else fetchLocation(context) { location ->
            locating = false
            if (location == null) Toasts.error("Your location is not available right now. Turn on location and try again.")
            else SettingsStore.updateNow {
                // Two decimals is about a kilometre: plenty for sunrise, and no more than needed.
                copy(
                    brightnessLatitude = (location.latitude * 100).roundToInt() / 100.0,
                    brightnessLongitude = (location.longitude * 100).roundToInt() / 100.0,
                )
            }
        }
    }

    // "Light" is stored apart from brightnessMode: the web app has no light
    // sensor, so the synced mode stays a time-based one it understands.
    val lightAvailable = remember { hasLightSensor(context) }
    val followingLight = lightAvailable && s.lightSensor
    Segments(
        listOf("off" to "Off", "fixed" to "Fixed", "sun" to "Sun", "custom" to "Custom") +
            (if (lightAvailable) listOf("light" to "Light") else emptyList()),
        if (followingLight) "light" else s.brightnessMode,
        { mode -> set { if (mode == "light") copy(lightSensor = true) else copy(lightSensor = false, brightnessMode = mode) } },
        "Dimming",
    )
    if (followingLight) {
        RoomLightSection(s)
        return
    }
    if (s.brightnessMode == "off") {
        Note("The clock stays at full brightness. Dimming darkens the picture inside the app; it does not change your device's brightness setting.")
        return
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(C.Muted).padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        T("Right now", color = C.MutedForeground)
        T("${brightnessNow(s, now).roundToInt()}%", size = 18.sp, weight = FontWeight.SemiBold)
    }

    when (s.brightnessMode) {
        "fixed" -> Section("Fixed level") {
            Range("Brightness", s.brightnessFixedLevel, { set { copy(brightnessFixedLevel = it) } }, MIN_LEVEL.toDouble(), 100.0, suffix = "%")
        }
        "sun" -> Section("Follow the sun") {
            if (schedule != null) BrightnessCurve(schedule.points, schedule.transition, schedule.sun, twelveHour, minuteOfDay(now))
            val sun = schedule?.sun
            if (sun != null) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                when (sun.polar) {
                    "day" -> Note("The sun does not set today.")
                    "night" -> Note("The sun does not rise today.")
                    else -> {
                        Icon(Lucide.Sunrise, tint = C.MutedForeground)
                        T(formatMinute(sun.sunrise ?: 0.0, twelveHour), color = C.MutedForeground)
                        Icon(Lucide.Sunset, tint = C.MutedForeground)
                        T(formatMinute(sun.sunset ?: 0.0, twelveHour), color = C.MutedForeground)
                    }
                }
            }
            if (schedule?.approximate == true) Note("Using 7:00 and 19:00 until you share a location.")
            UiButton(
                {
                    locating = true
                    permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                },
                Modifier.fillMaxWidth(), enabled = !locating, icon = Lucide.LocateFixed,
                label = if (locating) "Finding you…" else if (s.brightnessLatitude == null) "Use my location" else "Update my location",
            )
            Note("Your location is rounded to about a kilometre, stays on this device and is never synced.")
            Range("Transition", s.brightnessTransition.coerceIn(5.0, 360.0), { set { copy(brightnessTransition = it) } }, 5.0, 360.0, 5.0, suffix = " min")
            Range("Day brightness", s.brightnessDayLevel, { set { copy(brightnessDayLevel = it) } }, MIN_LEVEL.toDouble(), 100.0, suffix = "%")
            Range("Night brightness", s.brightnessNightLevel, { set { copy(brightnessNightLevel = it) } }, MIN_LEVEL.toDouble(), 100.0, suffix = "%")
            if (schedule != null && schedule.points.size > 1) UiButton(
                {
                    set {
                        copy(
                            brightnessMode = "custom",
                            brightnessPoints = schedule.points.map { it.copy(id = makePointId()) },
                            brightnessTransition = DAY_MINUTES.toDouble().coerceAtMost(720.0),
                        )
                    }
                },
                Modifier.fillMaxWidth(), icon = Lucide.Spline, label = "Fine-tune as a custom curve",
            )
        }
        "custom" -> Section("Your curve", "Tap the chart to add a point, drag a point to move it.") {
            var selected by remember { mutableStateOf<String?>(null) }
            BrightnessCurve(
                s.brightnessPoints, s.brightnessTransition, null, twelveHour, minuteOfDay(now),
                selected, { selected = it }, { points -> set { copy(brightnessPoints = points) } },
            )
            val point = s.brightnessPoints.firstOrNull { it.id == selected }
            if (point != null) Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(C.Muted).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                fun edit(change: BrightnessPoint.() -> BrightnessPoint) =
                    set { copy(brightnessPoints = brightnessPoints.map { if (it.id == point.id) it.change() else it }) }
                Range(
                    "Time", point.minute.toDouble(), { edit { copy(minute = it.roundToInt()) } }, 0.0, 1435.0, 5.0,
                    display = { formatMinute(it, twelveHour) },
                )
                Range("Brightness", point.level.toDouble(), { edit { copy(level = clampLevel(it)) } }, MIN_LEVEL.toDouble(), 100.0, suffix = "%")
                if (s.brightnessPoints.size > 1) UiButton(
                    {
                        set { copy(brightnessPoints = brightnessPoints.filterNot { it.id == point.id }) }
                        selected = null
                    },
                    kind = ButtonKind.Danger, icon = Lucide.Trash2, label = "Remove point",
                )
            }
            Range("Transition", s.brightnessTransition.coerceIn(5.0, 720.0), { set { copy(brightnessTransition = it) } }, 5.0, 720.0, 5.0, suffix = " min")
            UiButton(
                {
                    set { copy(brightnessPoints = DEFAULT_BRIGHTNESS_POINTS) }
                    selected = null
                },
                Modifier.fillMaxWidth(), icon = Lucide.RotateCcw, label = "Reset to day and night",
            )
        }
    }
}
