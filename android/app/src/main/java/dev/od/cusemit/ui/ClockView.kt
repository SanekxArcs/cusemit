package dev.od.cusemit.ui

import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import dev.od.cusemit.data.ClockSettings
import dev.od.cusemit.data.Fonts
import kotlinx.coroutines.delay
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

// The web clock measures each glyph's ink, not its line box, and fits that ink
// to the screen (src/lib/clockLayout.ts). This is the same layout on a Canvas:
// the main line is set at size 100 and everything is scaled together.

private class Glyph(
    val char: String,
    var x: Float,
    var y: Float,
    val size: Float,
    val advance: Float,
    var opacity: Float = 1f,
    var color: String? = null,
    /** Position in the time line, or -1 for labels and AM/PM. */
    var slot: Int = -1,
    /** Left edge and width of the cell the glyph sits in. */
    var cell: Float = 0f,
    var cellWidth: Float = 0f,
)

private class InkLine(val glyphs: List<Glyph>, var x: Float, var y: Float, val width: Float, val height: Float) {
    fun move(dx: Float, dy: Float, opacity: Float, color: String? = null): InkLine {
        x += dx
        y += dy
        for (glyph in glyphs) {
            glyph.x += dx
            glyph.y += dy
            glyph.cell += dx
            glyph.opacity = opacity
            glyph.color = color
        }
        return this
    }
}

private class ClockLayout(val lines: List<InkLine>, val main: InkLine) {
    val x = lines.minOf { it.x }
    val y = lines.minOf { it.y }
    val width = lines.maxOf { it.x + it.width } - x
    val height = lines.maxOf { it.y + it.height } - y
}

/** Measured ten times larger than drawn: Android reports ink in whole pixels. */
private const val PRECISION = 10f

private fun codePoints(text: String): List<String> {
    val result = ArrayList<String>(text.length)
    var i = 0
    while (i < text.length) {
        val length = Character.charCount(text.codePointAt(i))
        result += text.substring(i, i + length)
        i += length
    }
    return result
}

private fun measureInkLine(paint: Paint, text: String, size: Float, tabular: Boolean, isMain: Boolean): InkLine {
    paint.textSize = size * PRECISION
    val rect = Rect()
    val digitWidths = FloatArray(10) { paint.measureText(it.toString()) / PRECISION }
    val digitWidth = digitWidths.max()
    var digitLeft = Float.POSITIVE_INFINITY
    var digitRight = Float.NEGATIVE_INFINITY
    var digitTop = Float.POSITIVE_INFINITY
    var digitBottom = Float.NEGATIVE_INFINITY
    // Equal advances alone are not enough: fitting the current ink would still
    // zoom and recentre on thin digits, so every digit's ink is reserved.
    for (d in 0..9) {
        paint.getTextBounds(d.toString(), 0, 1, rect)
        val start = (digitWidth - digitWidths[d]) / 2
        digitLeft = min(digitLeft, start + rect.left / PRECISION)
        digitRight = max(digitRight, start + rect.right / PRECISION)
        digitTop = min(digitTop, rect.top / PRECISION)
        digitBottom = max(digitBottom, rect.bottom / PRECISION)
    }
    var cursor = 0f
    var left = Float.POSITIVE_INFINITY
    var right = Float.NEGATIVE_INFINITY
    var top = Float.POSITIVE_INFINITY
    var bottom = Float.NEGATIVE_INFINITY
    val glyphs = codePoints(text).mapIndexed { index, char ->
        val natural = paint.measureText(char) / PRECISION
        val fixed = tabular && char.length == 1 && char[0] in '0'..'9'
        val width = if (fixed) digitWidth else natural
        val x = cursor + (width - natural) / 2
        if (char.isNotBlank()) {
            paint.getTextBounds(char, 0, char.length, rect)
            left = min(left, if (fixed) cursor + digitLeft else x + rect.left / PRECISION)
            right = max(right, if (fixed) cursor + digitRight else x + rect.right / PRECISION)
            top = min(top, if (fixed) digitTop else rect.top / PRECISION)
            bottom = max(bottom, if (fixed) digitBottom else rect.bottom / PRECISION)
        }
        val glyph = Glyph(char, x, 0f, size, natural, slot = if (isMain) index else -1, cell = cursor, cellWidth = width)
        cursor += width
        glyph
    }
    return if (left.isFinite()) InkLine(glyphs, left, top, right - left, bottom - top)
    else InkLine(glyphs, 0f, 0f, 1f, 1f)
}

private fun layoutClock(
    paint: Paint, s: ClockSettings, time: String, ampm: String?, topText: String?, bottomText: String?, narrowLabels: Boolean,
): ClockLayout {
    fun line(text: String, size: Float, isMain: Boolean = false) = measureInkLine(paint, text, size, s.tabularNums, isMain)
    val main = line(time, 100f, true)
    val lines = arrayListOf(main)
    val center = main.x + main.width / 2
    fun label(text: String, size: Float): InkLine {
        val natural = line(text, size)
        return if (narrowLabels && natural.width > main.width) line(text, size * main.width / natural.width) else natural
    }
    fun above(text: String, size: Float, opacity: Float, color: String? = null) {
        val l = label(text, size)
        lines += l.move(center - l.x - l.width / 2, main.y - 12 - l.y - l.height, opacity, color)
    }
    fun below(text: String, size: Float, opacity: Float, color: String? = null) {
        val l = label(text, size)
        lines += l.move(center - l.x - l.width / 2, main.y + main.height + 12 - l.y, opacity, color)
    }
    if (ampm != null && s.ampmPosition == "top") above(ampm, 32f, 0.8f)
    else if (!topText.isNullOrEmpty())
        above(topText, s.topTextSize.toFloat(), if (s.topTextColor.isEmpty()) 0.6f else 1f, s.topTextColor.ifEmpty { null })
    if (ampm != null && s.ampmPosition == "bottom") below(ampm, 32f, 0.8f)
    else if (!bottomText.isNullOrEmpty())
        below(bottomText, s.bottomTextSize.toFloat(), if (s.bottomTextColor.isEmpty()) 0.6f else 1f, s.bottomTextColor.ifEmpty { null })
    if (ampm != null && s.ampmPosition != "top" && s.ampmPosition != "bottom") {
        val l = line(ampm, 36f)
        lines += l.move(
            if (s.ampmPosition == "before") main.x - 14 - l.x - l.width else main.x + main.width + 14 - l.x,
            main.y + main.height / 2 - l.y - l.height / 2,
            0.8f,
        )
    }
    return ClockLayout(lines, main)
}

// ── Digit animation ──────────────────────────────────────────────────────────

private const val SHUFFLE_STEPS = 7
private const val SHUFFLE_MS = 45L
private const val TYPE_CARET_MS = 130L

private fun animationMs(mode: String): Long = when (mode) {
    "none" -> 0
    "flow" -> 520
    "shuffle" -> SHUFFLE_STEPS * SHUFFLE_MS
    "type" -> TYPE_CARET_MS
    "bounce" -> 480
    else -> 300
}

/** Remembers what each slot showed last, so a change can be animated. */
private class DigitAnimator {
    var shown = emptyList<String>()
    var old = emptyList<String>()
    var changedAt = LongArray(0)

    /** Until when (uptime) something is still moving. */
    var activeUntil = 0L

    fun update(chars: List<String>, now: Long, duration: Long) {
        if (chars.size != shown.size) {
            // A different shape (seconds toggled): nothing to animate from.
            shown = chars
            old = chars
            changedAt = LongArray(chars.size)
            return
        }
        if (chars == shown) return
        val nextOld = old.toMutableList()
        for (i in chars.indices) if (chars[i] != shown[i]) {
            nextOld[i] = shown[i]
            changedAt[i] = now
        }
        old = nextOld
        shown = chars
        activeUntil = now + duration + 34
    }
}

private fun easeOut(t: Float) = 1 - (1 - t).pow(3)
private fun easeInOut(t: Float) = ((1 - cos(PI * t)) / 2).toFloat()
private fun overshoot(t: Float): Float {
    val c = 1.9f
    return 1 + (c + 1) * (t - 1).pow(3) + c * (t - 1).pow(2)
}

@Composable
fun rememberReducedMotion(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember {
        android.provider.Settings.Global.getFloat(
            context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
        ) == 0f
    }
}

/** The current time as the clock shows it, re-read twice a second. */
@Composable
fun rememberClockTime(twelveHour: Boolean, showSeconds: Boolean): Pair<String, String?> {
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(500 - System.currentTimeMillis() % 500 + 5)
            tick = System.currentTimeMillis()
        }
    }
    val calendar = Calendar.getInstance().apply { timeInMillis = tick }
    val hour24 = calendar.get(Calendar.HOUR_OF_DAY)
    val hour = if (twelveHour) (hour24 % 12).let { if (it == 0) 12 else it } else hour24
    val base = "%02d:%02d".format(hour, calendar.get(Calendar.MINUTE))
    val time = if (showSeconds) base + ":%02d".format(calendar.get(Calendar.SECOND)) else base
    return time to if (twelveHour) (if (hour24 < 12) "AM" else "PM") else null
}

/**
 * The clock: time, optional AM/PM and the labels above and below, fitted to
 * the space it is given.
 *
 * @param fitted floating clocks always fill their box, whatever the position mode says.
 * @param narrowLabels keeps the labels no wider than the time, so a long one does not shrink it.
 */
@Composable
fun ClockView(
    s: ClockSettings,
    time: String,
    ampm: String?,
    topText: String?,
    bottomText: String?,
    modifier: Modifier = Modifier,
    fitted: Boolean = false,
    narrowLabels: Boolean = false,
    edgePaddingDp: Float = s.edgePadding.toFloat(),
    drift: Offset = Offset.Zero,
    driftMargin: Float = 0f,
    reducedMotion: Boolean = false,
) {
    val typeface: Typeface = Fonts.typeface(s.activeFont, s.fontWeight)
    val layout = remember(
        typeface, time, ampm, topText, bottomText, s.ampmPosition, s.tabularNums,
        s.topTextSize, s.bottomTextSize, s.topTextColor, s.bottomTextColor, narrowLabels,
    ) {
        val paint = Paint().apply { this.typeface = typeface }
        layoutClock(paint, s, time, ampm, topText, bottomText, narrowLabels)
    }
    val mode = if (reducedMotion) "none" else s.animationMode
    val pulse = s.pulseColon && !s.showSeconds && !reducedMotion
    val animator = remember { DigitAnimator() }
    val shuffleSeed = remember { IntArray(64) { (0..9).random() } }
    var frame by remember { mutableLongStateOf(0L) }
    var blurSupported by remember { mutableStateOf(true) }

    // Frames are only requested while something on the clock is moving.
    LaunchedEffect(pulse, mode) {
        if (!pulse && mode == "none") return@LaunchedEffect
        while (true) {
            if (pulse || SystemClock.uptimeMillis() < animator.activeUntil) withFrameMillis { frame = it }
            else delay(40)
        }
    }

    Canvas(modifier) {
        frame // redraw on every animation frame
        val now = SystemClock.uptimeMillis()
        val duration = animationMs(mode)
        animator.update(layout.main.glyphs.map { it.char }, now, duration)

        val strokePx = if (s.showStroke) s.strokeWidth.toFloat() * density else 0f
        val inset = edgePaddingDp * density + strokePx / 2 + driftMargin * density
        val fit = max(
            0.001f,
            min(
                max(1f, size.width - inset * 2) / max(1f, layout.width),
                max(1f, size.height - inset * 2) / max(1f, layout.height),
            ),
        )
        val manual = !fitted && !s.autoFit
        val scale = fit * if (manual) s.scale.toFloat() else 1f
        val x = (size.width - layout.width * scale) / 2 - layout.x * scale +
            (if (manual) size.width * s.offsetX.toFloat() / 100 else 0f) + if (reducedMotion) 0f else drift.x
        val y = (size.height - layout.height * scale) / 2 - layout.y * scale +
            (if (manual) size.height * s.offsetY.toFloat() / 100 else 0f) + if (reducedMotion) 0f else drift.y

        val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.typeface = typeface
            style = Paint.Style.FILL
        }
        val gradient: Shader? = if (s.clockMode == "gradient") {
            // CSS angles: 0° points up, 90° to the right.
            val angle = Math.toRadians(s.clockGradientAngle)
            val dx = sin(angle).toFloat()
            val dy = -cos(angle).toFloat()
            val half = (abs(layout.width * dx) + abs(layout.height * dy)) / 2
            val cx = layout.x + layout.width / 2
            val cy = layout.y + layout.height / 2
            LinearGradient(
                cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half,
                parseCssColor(s.clockGradientStart).toArgb(), parseCssColor(s.clockGradientEnd).toArgb(),
                Shader.TileMode.CLAMP,
            )
        } else null
        val solid = parseCssColor(s.clockColor).toArgb()
        val stroke = if (strokePx > 0) Paint(fill).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeWidth = strokePx / scale
            color = parseCssColor(s.strokeColor, androidx.compose.ui.graphics.Color.Black).toArgb()
        } else null
        val colonAlpha = if (pulse) 0.65f + 0.35f * cos(2 * PI * (now % 2000) / 2000.0).toFloat() else 1f

        drawIntoCanvas { composeCanvas ->
            val canvas = composeCanvas.nativeCanvas
            canvas.save()
            canvas.translate(x, y)
            canvas.scale(scale, scale)

            fun draw(
                glyph: Glyph, char: String, alpha: Float,
                dx: Float = 0f, dy: Float = 0f, sx: Float = 1f, sy: Float = 1f, rotate: Float = 0f, blur: Float = 0f,
            ) {
                if (alpha <= 0.003f || sx == 0f || sy == 0f) return
                fill.textSize = glyph.size
                // A replacement digit is centred in the slot like the one it follows.
                val gx = if (char == glyph.char) glyph.x
                else glyph.cell + (glyph.cellWidth - fill.measureText(char)) / 2
                val custom = glyph.color
                if (custom != null) {
                    fill.shader = null
                    fill.color = parseCssColor(custom).toArgb()
                } else if (gradient != null) {
                    fill.shader = gradient
                    fill.color = android.graphics.Color.WHITE
                } else {
                    fill.shader = null
                    fill.color = solid
                }
                val opacity = (alpha * glyph.opacity).coerceIn(0f, 1f)
                fill.alpha = (fill.alpha * opacity).toInt()
                fill.maskFilter = if (blur > 0.05f && blurSupported) BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL) else null
                val transformed = dx != 0f || dy != 0f || sx != 1f || sy != 1f || rotate != 0f
                if (transformed) {
                    val cx = glyph.cell + glyph.cellWidth / 2
                    val cy = layout.main.y + layout.main.height / 2
                    canvas.save()
                    canvas.translate(dx, dy)
                    canvas.rotate(rotate, cx, cy)
                    canvas.scale(sx, sy, cx, cy)
                }
                if (stroke != null) {
                    stroke.textSize = glyph.size
                    stroke.alpha = (255 * opacity).toInt()
                    stroke.maskFilter = fill.maskFilter
                    canvas.drawText(char, gx, glyph.y, stroke)
                }
                try {
                    canvas.drawText(char, gx, glyph.y, fill)
                } catch (_: Exception) {
                    blurSupported = false
                }
                if (transformed) canvas.restore()
            }

            for (line in layout.lines) for (glyph in line.glyphs) {
                if (glyph.char.isBlank()) continue
                val slot = glyph.slot
                if (slot < 0) {
                    draw(glyph, glyph.char, 1f)
                    continue
                }
                val base = if (glyph.char == ":") colonAlpha else 1f
                val elapsed = now - animator.changedAt.getOrElse(slot) { 0L }
                val previous = animator.old.getOrNull(slot)
                if (mode == "none" || duration <= 0 || elapsed >= duration || previous == null || previous == glyph.char) {
                    draw(glyph, glyph.char, base)
                    continue
                }
                val t = (elapsed.toFloat() / duration).coerceIn(0f, 1f)
                val e = easeOut(t)
                when (mode) {
                    "fade" -> {
                        draw(glyph, previous, 1 - e)
                        draw(glyph, glyph.char, e)
                    }
                    "slide-v" -> {
                        draw(glyph, previous, 1 - e, dy = 12 * e)
                        draw(glyph, glyph.char, e, dy = -12 * (1 - e))
                    }
                    "slide-h" -> {
                        draw(glyph, previous, 1 - e, dx = -12 * e)
                        draw(glyph, glyph.char, e, dx = 12 * (1 - e))
                    }
                    "zoom" -> {
                        draw(glyph, previous, 1 - e, sx = 1 + 0.4f * e, sy = 1 + 0.4f * e)
                        draw(glyph, glyph.char, e, sx = 0.6f + 0.4f * e, sy = 0.6f + 0.4f * e)
                    }
                    "flip-v" ->
                        if (t < 0.5f) draw(glyph, previous, 1f, sy = 1 - easeInOut(t * 2))
                        else draw(glyph, glyph.char, 1f, sy = easeInOut(t * 2 - 1))
                    "flip-h" ->
                        if (t < 0.5f) draw(glyph, previous, 1f, sx = 1 - easeInOut(t * 2))
                        else draw(glyph, glyph.char, 1f, sx = easeInOut(t * 2 - 1))
                    "blur" -> {
                        draw(glyph, previous, 1 - e, blur = 5 * e)
                        draw(glyph, glyph.char, e, blur = 5 * (1 - e))
                    }
                    "bounce" -> {
                        draw(glyph, previous, (1 - t * 3).coerceAtLeast(0f))
                        draw(glyph, glyph.char, (t * 3).coerceAtMost(1f), dy = -16 * (1 - overshoot(t)))
                    }
                    "rotate" -> {
                        draw(glyph, previous, 1 - e, rotate = 30 * e)
                        draw(glyph, glyph.char, e, rotate = -30 * (1 - e))
                    }
                    "flow" -> {
                        // A rolling drum: the old digit leaves through the top
                        // of its slot while the new one rises from below.
                        val travel = layout.main.height * 1.18f
                        val roll = overshoot(t).coerceAtMost(1.04f)
                        canvas.save()
                        canvas.clipRect(
                            glyph.cell - glyph.cellWidth, layout.main.y - 2,
                            glyph.cell + glyph.cellWidth * 2, layout.main.y + layout.main.height + 2,
                        )
                        draw(glyph, previous, 1f, dy = -travel * roll)
                        draw(glyph, glyph.char, 1f, dy = travel * (1 - roll))
                        canvas.restore()
                    }
                    "shuffle" -> {
                        val step = (elapsed / SHUFFLE_MS).toInt()
                        val digit = shuffleSeed[(slot * 7 + step + (now / 1000).toInt()) and 63]
                        draw(glyph, if (glyph.char[0].isDigit()) digit.toString() else glyph.char, base)
                    }
                    "type" -> draw(glyph, "|", 0.7f)
                    else -> draw(glyph, glyph.char, base)
                }
            }
            canvas.restore()
        }
    }
}
