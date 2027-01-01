package dev.od.cusemit.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.od.cusemit.AppState
import dev.od.cusemit.Toasts
import dev.od.cusemit.data.ClockSettings
import dev.od.cusemit.data.SettingsStore
import dev.od.cusemit.data.fontWeights
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

private fun set(change: ClockSettings.() -> ClockSettings) = SettingsStore.update(change)

@Composable
fun PanelShell(
    title: String,
    description: String,
    short: Boolean,
    onClose: () -> Unit,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .clip(RoundedCornerShape(15.dp))
            .background(C.Background.copy(alpha = 0.97f))
            .border(1.dp, C.Hairline, RoundedCornerShape(15.dp))
            // Taps on the panel itself must not reach the "tap outside to close" layer.
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = if (short) 12.dp else 18.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (!short) T("MAKE TIME YOURS", size = 10.sp, color = C.Primary, weight = FontWeight.SemiBold, letterSpacing = 1.3.sp)
            T(title, size = 22.sp, weight = FontWeight.SemiBold)
            if (!short) Note(description)
        }
        Divider()
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            content = content,
        )
        Divider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (footer != null) footer()
            else T("Changes save automatically", size = 11.sp, color = C.MutedForeground, modifier = Modifier.weight(1f))
            if (footer != null) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            UiButton(onClose, kind = ButtonKind.Primary, label = "Done")
        }
    }
}

@Composable
fun PanelContent(panel: String, short: Boolean, onClose: () -> Unit) {
    val s = SettingsStore.settings
    when (panel) {
        "voice" -> PanelShell("Voice", "Start a timer by saying it out loud.", short, onClose) { VoiceSettings() }
        "amoled" -> PanelShell("AMOLED", "Pure black and gentle movement to protect OLED screens.", short, onClose) { AmoledPanel(s) }
        "brightness" -> PanelShell("Brightness", "Dim the clock by hand, with the sun, on your own curve, or by the room light.", short, onClose) { BrightnessPanel(s) }
        "background" -> PanelShell("Background", "Set the scene behind the time.", short, onClose) { BackgroundPanel(s) }
        "clock" -> PanelShell("Clock", "Choose the typeface, weight and color of the time.", short, onClose) { ClockPanel(s) }
        "display" -> PanelShell("Display", "Decide what the clock shows and how it moves.", short, onClose) { DisplayPanel(s) }
        "position" -> PanelShell("Positioning", "Fit the clock to the screen or place it yourself.", short, onClose) { PositionPanel(s) }
        "monitor" -> PanelShell("Baby monitor", "Hear and see another room over your home Wi-Fi.", short, onClose) { MonitorPanel() }
        "timers" -> TimerPanel(s, short, onClose)
        "about" -> PanelShell("Cusemit", "Your time. Your space. Your clock.", short, onClose) { AboutPanel() }
    }
}

// ── AMOLED ───────────────────────────────────────────────────────────────────

@Composable
private fun AmoledPanel(s: ClockSettings) {
    Section("AMOLED mode") {
        Toggle(
            "AMOLED mode", s.enableAMOLEDSaver, { set { copy(enableAMOLEDSaver = it) } },
            "A pure black background, so unlit pixels stay off.",
        )
    }
    if (s.enableAMOLEDSaver) Section("Screen protection") {
        Segments(
            listOf("drift" to "Pixel shift", "mesh" to "Pixel mesh"), s.amoledSaverMode,
            { set { copy(amoledSaverMode = it) } }, "Protection method",
        )
        if (s.amoledSaverMode == "mesh") Segments(
            listOf("pixel" to "Pixels", "v-lines" to "Vertical", "h-lines" to "Horizontal"), s.amoledMeshType,
            { set { copy(amoledMeshType = it) } }, "Mesh pattern",
        )
        Note(
            if (s.amoledSaverMode == "mesh") "A fine mesh rests a share of the pixels at all times."
            else "The clock moves a few pixels every minute, too little to notice.",
        )
    }
}

// ── Background ───────────────────────────────────────────────────────────────

/** Copies a picked image into app storage, at most 1600 px on its long side. */
private fun saveBackgroundImage(context: Context, uri: Uri): Boolean = try {
    val limit = 1600
    val bitmap: Bitmap? = if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > limit) decoder.setTargetSize(
                (info.size.width * limit.toFloat() / longest).roundToInt().coerceAtLeast(1),
                (info.size.height * limit.toFloat() / longest).roundToInt().coerceAtLeast(1),
            )
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= limit) sample *= 2
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
    if (bitmap == null) false
    else {
        val file = SettingsStore.backgroundImageFile
        val partial = java.io.File(file.path + ".part")
        partial.outputStream().use {
            @Suppress("DEPRECATION")
            bitmap.compress(if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP, 80, it)
        }
        file.delete()
        partial.renameTo(file)
    }
} catch (_: Exception) {
    false
}

@Composable
private fun BackgroundPanel(s: ClockSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            if (withContext(Dispatchers.IO) { saveBackgroundImage(context, uri) }) {
                SettingsStore.updateNow { copy(backgroundImage = "saved") }
                SettingsStore.backgroundImageSaved()
            } else Toasts.error("That image could not be read. Try a JPEG, PNG or WebP file.")
        }
    }
    if (s.enableAMOLEDSaver) Note("AMOLED mode is on, so the background stays pure black. Turn it off to see these settings.", C.Danger)

    Section("Base background") {
        Segments(
            listOf("solid" to "Solid", "gradient" to "Gradient", "image" to "Image"), s.backgroundMode,
            { set { copy(backgroundMode = it) } }, "Background style",
        )
        when (s.backgroundMode) {
            "solid" -> ColorPicker("Background color", s.solidColor) { set { copy(solidColor = it) } }
            "gradient" -> {
                ColorPicker("Start color", s.gradientStart) { set { copy(gradientStart = it) } }
                ColorPicker("End color", s.gradientEnd) { set { copy(gradientEnd = it) } }
                Range("Angle", s.bgGradientAngle, { set { copy(bgGradientAngle = it) } }, 0.0, 360.0, suffix = "°")
                Toggle("Animate gradient", s.animatedGradient, { set { copy(animatedGradient = it) } }, "A slow drift between the two colors.")
            }
        }
        if (s.backgroundMode == "image" || s.backgroundPattern == "image") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                UiButton(
                    { picker.launch("image/*") }, Modifier.weight(1f), icon = Lucide.Upload,
                    label = if (s.backgroundImage.isEmpty()) "Choose an image" else "Replace image",
                )
                if (s.backgroundImage.isNotEmpty()) UiButton(
                    {
                        SettingsStore.backgroundImageFile.delete()
                        SettingsStore.updateNow { copy(backgroundImage = "") }
                        SettingsStore.backgroundImageSaved()
                    },
                    kind = ButtonKind.Danger, icon = Lucide.Trash2,
                )
            }
            if (s.backgroundImage.isNotEmpty()) {
                Range("Zoom", s.bgScale, { set { copy(bgScale = it) } }, 1.0, 4.0, 0.05, display = { "${(it * 100).roundToInt()}%" })
                Range("Horizontal position", s.bgOffsetX, { set { copy(bgOffsetX = it) } }, 0.0, 100.0, suffix = "%")
                Range("Vertical position", s.bgOffsetY, { set { copy(bgOffsetY = it) } }, 0.0, 100.0, suffix = "%")
            } else Note("The image stays on this device and is not part of a sync code.")
        }
    }
    Section("Texture") {
        Segments(
            listOf("none" to "Clean", "dots" to "Dots", "grid" to "Grid", "diagonal" to "Diagonal", "image" to "Your image"),
            s.backgroundPattern, { set { copy(backgroundPattern = it) } }, columns = 3,
        )
        if (s.backgroundPattern != "none") {
            Range("Opacity", s.patternOpacity, { set { copy(patternOpacity = it) } }, 0.02, 1.0, 0.01, display = { "${(it * 100).roundToInt()}%" })
            if (s.backgroundPattern != "image")
                Range("Spacing", s.patternSize, { set { copy(patternSize = it) } }, 8.0, 100.0, suffix = " px")
        }
    }
}

// ── Clock ────────────────────────────────────────────────────────────────────

@Composable
private fun ClockPanel(s: ClockSettings) {
    Section("Typography") {
        FontBrowser(s)
        val weights = fontWeights(s.activeFont)
        if (weights.size > 1) Segments(
            weights.map { it.toString() to it.toString() }, s.fontWeight.toString(),
            { set { copy(fontWeight = it.toInt()) } }, "Font weight", columns = minOf(weights.size, 6),
        )
        Toggle(
            "Equal-width digits", s.tabularNums, { set { copy(tabularNums = it) } },
            "Keeps the clock from shifting as the digits change.",
        )
    }
    Section("Clock color") {
        Segments(listOf("solid" to "Solid", "gradient" to "Gradient"), s.clockMode, { set { copy(clockMode = it) } }, "Color style")
        if (s.clockMode == "solid") ColorPicker("Clock color", s.clockColor) { set { copy(clockColor = it) } }
        else {
            ColorPicker("Start color", s.clockGradientStart) { set { copy(clockGradientStart = it) } }
            ColorPicker("End color", s.clockGradientEnd) { set { copy(clockGradientEnd = it) } }
            Range("Angle", s.clockGradientAngle, { set { copy(clockGradientAngle = it) } }, 0.0, 360.0, suffix = "°")
        }
    }
    Section("Outline") {
        Toggle("Outline", s.showStroke, { set { copy(showStroke = it) } })
        if (s.showStroke) {
            ColorPicker("Outline color", s.strokeColor) { set { copy(strokeColor = it) } }
            Range("Outline width", s.strokeWidth, { set { copy(strokeWidth = it) } }, 0.5, 10.0, 0.5, suffix = " px")
        }
    }
}

// ── Display ──────────────────────────────────────────────────────────────────

private val ANIMATIONS = listOf(
    "none" to "None", "flow" to "Number flow", "shuffle" to "Shuffle", "type" to "Typewriter",
    "slide-v" to "Slide vertically", "slide-h" to "Slide horizontally", "fade" to "Fade", "zoom" to "Zoom",
    "flip-v" to "Flip vertically", "flip-h" to "Flip horizontally", "blur" to "Blur", "bounce" to "Bounce",
    "rotate" to "Rotate",
)

@Composable
private fun LabelSettings(
    name: String, placeholder: String, show: Boolean, text: String, size: Double, color: String,
    onShow: (Boolean) -> Unit, onText: (String) -> Unit, onSize: (Double) -> Unit, onColor: (String) -> Unit,
) {
    Toggle("$name label", show, onShow)
    if (!show) return
    TextInput(text, onText, Modifier.fillMaxWidth(), placeholder = placeholder, maxLength = 120)
    Range("$name label size", size, onSize, 8.0, 80.0, suffix = "%")
    Toggle("Use clock color for ${name.lowercase()} label", color.isEmpty(), { onColor(if (it) "" else "#ffffff") })
    if (color.isNotEmpty()) ColorPicker("$name label color", color, onColor)
}

@Composable
private fun DisplayPanel(s: ClockSettings) {
    val context = LocalContext.current
    Section("Time") {
        Segments(listOf("24h" to "24 hour", "12h" to "12 hour"), s.clockFormat, { set { copy(clockFormat = it) } }, "Time format")
        Toggle("Show seconds", s.showSeconds, { set { copy(showSeconds = it) } })
        if (!s.showSeconds) Toggle("Pulse the colon", s.pulseColon, { set { copy(pulseColon = it) } })
        if (s.clockFormat == "12h") Segments(
            listOf("before" to "Before time", "after" to "After time", "top" to "Above time", "bottom" to "Below time"),
            s.ampmPosition, { set { copy(ampmPosition = it) } }, "AM / PM position", columns = 2,
        )
    }
    Section("Screen") {
        Segments(
            listOf(
                "default" to "Natural", "rotate90" to "90° clockwise",
                "rotate180" to "180° upside down", "rotate270" to "90° counterclockwise",
            ),
            s.orientation, { set { copy(orientation = it) } }, "Screen rotation", columns = 2,
        )
        Segments(ANIMATIONS, s.animationMode, { set { copy(animationMode = it) } }, "Digit animation", columns = 2)
        Toggle(
            "Auto-hide controls", s.autoHideControls, { set { copy(autoHideControls = it) } },
            "Controls step aside after ten quiet seconds. Touch the screen to bring them back.",
        )
        UiButton(
            { AppState.updateFullscreen(!AppState.fullscreen) }, Modifier.fillMaxWidth(), icon = Lucide.Expand,
            label = if (AppState.fullscreen) "Show system bars" else "Go fullscreen",
        )
    }
    Section("Labels", "A line above or below the time. Timers shown there take its place while they run.") {
        LabelSettings(
            "Top", "Make room for what matters", s.showTopText, s.topText, s.topTextSize, s.topTextColor,
            { set { copy(showTopText = it) } }, { set { copy(topText = it) } },
            { set { copy(topTextSize = it) } }, { set { copy(topTextColor = it) } },
        )
        Divider()
        LabelSettings(
            "Bottom", "One thing at a time", s.showBottomText, s.bottomText, s.bottomTextSize, s.bottomTextColor,
            { set { copy(showBottomText = it) } }, { set { copy(bottomText = it) } },
            { set { copy(bottomTextSize = it) } }, { set { copy(bottomTextColor = it) } },
        )
    }
    Section("Start fresh", "Returns every setting to how Cusemit first looked, and removes your timers and background image.") {
        UiButton(
            {
                confirm(context, "Reset all settings? This cannot be undone.", "Reset") {
                    SettingsStore.resetToDefaults()
                    SettingsStore.backgroundImageSaved()
                }
            },
            Modifier.fillMaxWidth(), kind = ButtonKind.Danger, icon = Lucide.RotateCcw, label = "Reset all settings",
        )
    }
}

// ── Positioning ──────────────────────────────────────────────────────────────

@Composable
private fun PositionPanel(s: ClockSettings) {
    val mode = if (s.clockFloating) "floating" else if (s.autoFit) "auto" else "manual"
    Segments(
        listOf("auto" to "Automatic", "manual" to "Manual", "floating" to "Floating"), mode,
        {
            set {
                when (it) {
                    "floating" -> copy(clockFloating = true)
                    "auto" -> copy(clockFloating = false, autoFit = true)
                    else -> copy(clockFloating = false, autoFit = false)
                }
            }
        },
        "Position mode",
    )
    when (mode) {
        "auto" -> Section("Fit to your screen", "The clock grows to fill the screen, less the breathing room you leave.") {
            Range("Edge padding", s.edgePadding, { set { copy(edgePadding = it) } }, 0.0, 120.0, suffix = " px")
        }
        "manual" -> Section("Manual adjustment") {
            Range("Edge padding", s.edgePadding, { set { copy(edgePadding = it) } }, 0.0, 120.0, suffix = " px")
            Range("Scale", s.scale, { set { copy(scale = it) } }, 0.1, 4.0, 0.05, display = { "${(it * 100).roundToInt()}%" })
            Range("Horizontal offset", s.offsetX, { set { copy(offsetX = it) } }, -100.0, 100.0, suffix = "%")
            Range("Vertical offset", s.offsetY, { set { copy(offsetY = it) } }, -100.0, 100.0, suffix = "%")
            UiButton(
                { set { copy(scale = 1.0, offsetX = 0.0, offsetY = 0.0) } }, Modifier.fillMaxWidth(),
                icon = Lucide.RotateCcw, label = "Reset position",
            )
        }
        else -> Section("Move it your way", "Drag the clock with one finger. Pinch to resize it and twist to turn it.") {
            Range("Horizontal position", s.clockFloatX, { set { copy(clockFloatX = it) } }, 0.0, 100.0, suffix = "%")
            Range("Vertical position", s.clockFloatY, { set { copy(clockFloatY = it) } }, 0.0, 100.0, suffix = "%")
            Range("Scale", s.clockFloatScale, { set { copy(clockFloatScale = it) } }, 0.15, 6.0, 0.05, display = { "${(it * 100).roundToInt()}%" })
            Range("Rotation", s.clockFloatRotation, { set { copy(clockFloatRotation = it) } }, -180.0, 360.0, suffix = "°")
            UiButton(
                { set { copy(clockFloatX = 50.0, clockFloatY = 50.0, clockFloatScale = 1.0, clockFloatRotation = 0.0) } },
                Modifier.fillMaxWidth(), icon = Lucide.RotateCcw, label = "Reset floating clock",
            )
        }
    }
}
