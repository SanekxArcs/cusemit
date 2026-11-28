package dev.od.cusemit.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.od.cusemit.AppState
import dev.od.cusemit.Toasts
import dev.od.cusemit.data.AmbientLight
import dev.od.cusemit.data.ClockSettings
import dev.od.cusemit.data.DEFAULT_LIGHT_POINTS
import dev.od.cusemit.data.LightLevels
import dev.od.cusemit.data.LightPoint
import dev.od.cusemit.data.MAX_POINTS
import dev.od.cusemit.data.MAX_SCALE
import dev.od.cusemit.data.MIN_LEVEL
import dev.od.cusemit.data.MIN_SCREEN
import dev.od.cusemit.data.SettingsStore
import dev.od.cusemit.data.clampLevel
import dev.od.cusemit.data.formatLux
import dev.od.cusemit.data.lightLevelsAt
import dev.od.cusemit.data.luxToScale
import dev.od.cusemit.data.makeLightPointId
import dev.od.cusemit.data.roundLux
import dev.od.cusemit.data.scaleToLux
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** The picture line; the screen line uses the primary color. */
private val PictureColor = Color(0xFFF5C56B)

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/**
 * Runs the light sensor while it is needed and sets the screen brightness of
 * this window from it. Returns the levels for the current room light, or null
 * when the clock is not following the room light.
 */
@Composable
fun RoomLight(s: ClockSettings, panelOpen: Boolean, reducedMotion: Boolean): LightLevels? {
    val context = LocalContext.current
    val available = remember { AmbientLight.available(context) }
    val following = available && s.lightSensor
    val active = available && AppState.resumed && (following || panelOpen)

    SideEffect { AmbientLight.reactionMs = (s.lightReaction * 1000).toLong() }
    DisposableEffect(active) {
        if (active) AmbientLight.start(context) else AmbientLight.stop()
        onDispose { AmbientLight.stop() }
    }
    LaunchedEffect(active) {
        while (active) {
            delay(500)
            AmbientLight.settle()
        }
    }

    val levels = AmbientLight.steadyLux?.takeIf { following }?.let { lightLevelsAt(s.lightPoints, it) }

    // Screen brightness is a setting of this window: Android restores its own
    // level (and auto-brightness) as soon as Cusemit is not on screen.
    val window = remember(context) { context.activity()?.window }
    val target = levels?.screen?.takeIf { s.lightScreen }
    val shown by animateFloatAsState(
        (target ?: 100.0).toFloat(),
        tween(if (reducedMotion) 0 else 1500, easing = LinearEasing), label = "screen",
    )
    SideEffect {
        window ?: return@SideEffect
        val value = if (target == null) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        else (shown / 100f).coerceIn(0.01f, 1f)
        if (window.attributes.screenBrightness != value)
            window.attributes = window.attributes.apply { screenBrightness = value }
    }
    DisposableEffect(window) {
        onDispose {
            window?.attributes = window?.attributes?.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
    return levels
}

fun hasLightSensor(context: Context) = AmbientLight.available(context)

// Plot geometry in the same units as the time curve; the canvas scales to its width.
private const val W = 320f
private const val H = 176f
private const val L = 32f
private const val R = 10f
private const val TOP = 12f
private const val B = 24f
private const val PW = W - L - R
private const val PH = H - TOP - B

@Composable
private fun LightCurve(points: List<LightPoint>, nowLux: Double?, selected: String?, onSelect: (String?) -> Unit) {
    val latest by rememberUpdatedState(points)
    Canvas(
        Modifier
            .fillMaxWidth()
            .aspectRatio(W / H)
            .clip(RoundedCornerShape(11.dp))
            .background(C.Input)
            .border(1.dp, C.Border, RoundedCornerShape(11.dp))
            .pointerInput(Unit) {
                detectTapGestures { at ->
                    val k = size.width / W
                    val hit = latest.minByOrNull { abs(L + luxToScale(it.lux) / MAX_SCALE * PW - at.x / k) }
                        ?.takeIf { abs(L + luxToScale(it.lux) / MAX_SCALE * PW - at.x / k) <= 20 }
                    onSelect(hit?.id)
                }
            },
    ) {
        val k = size.width / W
        fun x(scale: Double) = (L + (scale / MAX_SCALE).toFloat() * PW) * k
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
            for ((lux, text) in listOf(0.0 to "0", 10.0 to "10", 100.0 to "100", 1000.0 to "1k", 10_000.0 to "10k lux")) {
                val px = x(luxToScale(lux))
                drawLine(grid, Offset(px, TOP * k), Offset(px, (TOP + PH) * k), 1f)
                label.textAlign = when (lux) {
                    0.0 -> android.graphics.Paint.Align.LEFT
                    10_000.0 -> android.graphics.Paint.Align.RIGHT
                    else -> android.graphics.Paint.Align.CENTER
                }
                canvas.nativeCanvas.drawText(text, px, (H - 8) * k, label)
            }
        }
        val screen = Path()
        val picture = Path()
        for (step in 0..100) {
            val scale = MAX_SCALE * step / 100
            val levels = lightLevelsAt(points, scaleToLux(scale))
            if (step == 0) {
                screen.moveTo(x(scale), y(levels.screen))
                picture.moveTo(x(scale), y(levels.picture))
            } else {
                screen.lineTo(x(scale), y(levels.screen))
                picture.lineTo(x(scale), y(levels.picture))
            }
        }
        drawPath(picture, PictureColor, style = Stroke(2f * k))
        drawPath(screen, C.Primary, style = Stroke(2f * k))
        if (nowLux != null) {
            val px = x(luxToScale(nowLux))
            drawLine(Color(0x99FFFFFF), Offset(px, TOP * k), Offset(px, (TOP + PH) * k), 1.5f)
        }
        for (point in points) {
            val px = x(luxToScale(point.lux))
            if (point.id == selected) drawLine(C.Primary.copy(alpha = 0.35f), Offset(px, TOP * k), Offset(px, (TOP + PH) * k), 6f * k)
            for ((level, color) in listOf(point.picture to PictureColor, point.screen to C.Primary)) {
                val centre = Offset(px, y(level.toDouble()))
                drawCircle(C.Background, 4.5f * k, centre)
                drawCircle(color, 4.5f * k, centre, style = Stroke(2f * k))
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        T(text, size = 12.sp, color = C.MutedForeground)
    }
}

private fun set(change: ClockSettings.() -> ClockSettings) = SettingsStore.update(change)

/** Brightness → Light: what screen and picture brightness to use at each room light. */
@Composable
fun RoomLightSection(s: ClockSettings) {
    val lux = AmbientLight.lux
    val steady = AmbientLight.steadyLux
    var selected by remember { mutableStateOf<String?>(null) }
    val levels = steady?.let { lightLevelsAt(s.lightPoints, it) }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(C.Muted).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            T("Room light now", color = C.MutedForeground)
            T(lux?.let { formatLux(it) } ?: "Waiting for the sensor…", size = 18.sp, weight = FontWeight.SemiBold)
        }
        if (levels != null) Note(
            (if (s.lightScreen) "Screen ${levels.screen.roundToInt()}% · " else "") + "Picture ${levels.picture.roundToInt()}%",
        )
    }

    Section("Your light curve", "Each point says: at this much light, use this brightness. Tap a point on the chart to edit it.") {
        LightCurve(s.lightPoints, lux, selected) { selected = it }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (s.lightScreen) LegendDot(C.Primary, "Screen")
            LegendDot(PictureColor, "Picture")
        }
        UiButton(
            {
                val now = roundLux(lux ?: return@UiButton)
                val close = s.lightPoints.minByOrNull { abs(luxToScale(it.lux) - luxToScale(now)) }
                    ?.takeIf { abs(luxToScale(it.lux) - luxToScale(now)) < 0.05 }
                when {
                    close != null -> selected = close.id
                    s.lightPoints.size >= MAX_POINTS -> Toasts.info("A curve holds up to $MAX_POINTS points.")
                    else -> {
                        val here = lightLevelsAt(s.lightPoints, now)
                        val point = LightPoint(makeLightPointId(), now, here.screen.roundToInt().coerceIn(MIN_SCREEN, 100), clampLevel(here.picture))
                        set { copy(lightPoints = (lightPoints + point).sortedBy { it.lux }) }
                        selected = point.id
                    }
                }
            },
            Modifier.fillMaxWidth(), kind = ButtonKind.Primary, enabled = lux != null, icon = Lucide.Plus,
            label = "Set a point for this light" + (lux?.let { " (${formatLux(roundLux(it))})" } ?: ""),
        )

        val point = s.lightPoints.firstOrNull { it.id == selected }
        if (point != null) Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(C.Muted).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            fun edit(change: LightPoint.() -> LightPoint) {
                set { copy(lightPoints = lightPoints.map { if (it.id == point.id) it.change() else it }.sortedBy { it.lux }) }
                // Show the edit right away instead of after the reaction time.
                AmbientLight.snap()
            }
            Range(
                "Room light", luxToScale(point.lux), { edit { copy(lux = roundLux(scaleToLux(it))) } }, 0.0, MAX_SCALE, 0.01,
                display = { formatLux(roundLux(scaleToLux(it))) },
            )
            if (s.lightScreen) Range("Screen", point.screen.toDouble(), { edit { copy(screen = it.roundToInt().coerceIn(MIN_SCREEN, 100)) } }, MIN_SCREEN.toDouble(), 100.0, suffix = "%")
            Range("Picture", point.picture.toDouble(), { edit { copy(picture = clampLevel(it)) } }, MIN_LEVEL.toDouble(), 100.0, suffix = "%")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (lux != null) UiButton(
                    { edit { copy(lux = roundLux(lux)) } }, icon = Lucide.LocateFixed, label = "Move to this light",
                )
                if (s.lightPoints.size > 1) UiButton(
                    {
                        set { copy(lightPoints = lightPoints.filterNot { it.id == point.id }) }
                        selected = null
                    },
                    kind = ButtonKind.Danger, icon = Lucide.Trash2, label = "Remove",
                )
            }
        }
    }

    Section("Behavior") {
        Toggle(
            "Set screen brightness", s.lightScreen, { set { copy(lightScreen = it) } },
            "Off: only the picture dims. On an AMOLED screen that already lowers the light, so this is usually enough.",
        )
        Range("Reaction time", s.lightReaction.coerceIn(1.0, 30.0), { set { copy(lightReaction = it) } }, 1.0, 30.0, suffix = " s")
        Note("How long the light must stay changed before brightness follows, so a passing shadow doesn't make the clock flicker.")
        UiButton(
            {
                set { copy(lightPoints = DEFAULT_LIGHT_POINTS) }
                selected = null
            },
            Modifier.fillMaxWidth(), icon = Lucide.RotateCcw, label = "Reset the curve",
        )
        Note("The screen level applies only while Cusemit is open. Light sensors differ between phones, so this curve stays on this device and is not synced.")
    }
}
