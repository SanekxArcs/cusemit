package dev.od.cusemit.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** The web app's control palette (src/styles/globals.css). */
object C {
    val Background = Color(0xFF17191C)
    val Foreground = Color(0xFFEEEEEF)
    val Muted = Color(0xFF22252A)
    val MutedForeground = Color(0xFF90959F)
    val Border = Color(0xFF30343A)
    val Primary = Color(0xFFC1D8AD)
    val PrimaryForeground = Color(0xFF172012)
    val Input = Color(0xFF111316)
    val Segments = Color(0xFF101215)
    val SegmentSelected = Color(0xFF30353C)
    val SwitchOff = Color(0xFF41464E)
    val SliderTrack = Color(0xFF383D45)
    val Thumb = Color(0xFFE4EDDD)
    val Danger = Color(0xFFEFAA91)
    val Hairline = Color(0x13FFFFFF)
}

// ── Colors ───────────────────────────────────────────────────────────────────

private val paletteByCss: Map<String, Color> by lazy {
    TAILWIND_PALETTE.flatMap { family -> family.shades.map { it.css to Color(it.argb) } }.toMap()
}
private val parsedColors = HashMap<String, Color>()
private val OKLCH = Regex("^oklch\\(\\s*([\\d.]+)(%?)\\s+([\\d.]+)\\s+([\\d.]+)(?:deg)?\\s*(?:/\\s*([\\d.]+)(%?))?\\s*\\)$")

private fun gamma(x: Double): Float {
    val v = if (x <= 0.0031308) 12.92 * x else 1.055 * x.pow(1 / 2.4) - 0.055
    return v.coerceIn(0.0, 1.0).toFloat()
}

/**
 * Settings hold colors as the web app writes them: `#rrggbb` from the custom
 * editor, or Tailwind's `oklch(L% C H)` strings from the palette.
 */
fun parseCssColor(value: String, fallback: Color = Color.White): Color {
    val key = value.trim().lowercase()
    paletteByCss[key]?.let { return it }
    synchronized(parsedColors) { parsedColors[key] }?.let { return it }
    val parsed: Color? = when {
        key.startsWith("#") -> {
            val hex = key.drop(1)
            val full = when (hex.length) {
                3, 4 -> hex.map { "$it$it" }.joinToString("")
                else -> hex
            }
            when (full.length) {
                6 -> full.toLongOrNull(16)?.let { Color(0xFF000000 or it) }
                8 -> full.toLongOrNull(16)?.let { Color((it shr 8) or ((it and 0xFF) shl 24)) }
                else -> null
            }
        }
        key == "black" -> Color.Black
        key == "white" -> Color.White
        key == "transparent" -> Color.Transparent
        else -> OKLCH.find(key)?.let { match ->
            val (lRaw, lPercent, cRaw, hRaw, aRaw, aPercent) = match.destructured
            val l = lRaw.toDouble() / if (lPercent.isEmpty()) 1.0 else 100.0
            val c = cRaw.toDouble()
            val h = Math.toRadians(hRaw.toDouble())
            val a = c * cos(h)
            val b = c * sin(h)
            val lc = (l + 0.3963377774 * a + 0.2158037573 * b).pow(3)
            val mc = (l - 0.1055613458 * a - 0.0638541728 * b).pow(3)
            val sc = (l - 0.0894841775 * a - 1.2914855480 * b).pow(3)
            val alpha = if (aRaw.isEmpty()) 1f
            else (aRaw.toDouble() / if (aPercent.isEmpty()) 1.0 else 100.0).coerceIn(0.0, 1.0).toFloat()
            Color(
                gamma(4.0767416621 * lc - 3.3077115913 * mc + 0.2309699292 * sc),
                gamma(-1.2684380046 * lc + 2.6097574011 * mc - 0.3413193965 * sc),
                gamma(-0.0041960863 * lc - 0.7034186147 * mc + 1.7076147010 * sc),
                alpha,
            )
        }
    }
    if (parsed != null) synchronized(parsedColors) { parsedColors[key] = parsed }
    return parsed ?: fallback
}

/** A readable name for a stored color: "sky 500", "Black" or the hex value. */
fun colorName(value: String): String {
    val key = value.trim().lowercase()
    for (family in TAILWIND_PALETTE) for (shade in family.shades)
        if (shade.css == key) return "${family.name} ${shade.shade}"
    return when (key) {
        "#000000", "#000", "black" -> "Black"
        "#ffffff", "#fff", "white" -> "White"
        "" -> "Clock color"
        else -> value.uppercase()
    }
}

// ── Icons ────────────────────────────────────────────────────────────────────

/** Lucide's 24-unit stroked icons; the tint is applied where they are drawn. */
fun lucideIcon(vararg paths: String): ImageVector {
    val builder = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
    for (d in paths) builder.addPath(
        pathData = PathParser().parsePathString(d).toNodes(),
        pathFillType = PathFillType.NonZero,
        fill = null,
        stroke = SolidColor(Color.White),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    )
    return builder.build()
}

@Composable
fun Icon(icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 16.dp, tint: Color = C.Foreground) {
    Image(
        painter = rememberVectorPainter(icon),
        contentDescription = null,
        colorFilter = ColorFilter.tint(tint),
        modifier = modifier.size(size),
    )
}

// ── Text ─────────────────────────────────────────────────────────────────────

@Composable
fun T(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 13.sp,
    color: Color = C.Foreground,
    weight: FontWeight = FontWeight.Normal,
    align: TextAlign = TextAlign.Start,
    maxLines: Int = Int.MAX_VALUE,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color, fontSize = size, fontWeight = weight, textAlign = align,
            letterSpacing = letterSpacing, lineHeight = lineHeight,
        ),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}
