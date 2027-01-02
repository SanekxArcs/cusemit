package dev.od.cusemit.ui

import android.Manifest
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.od.cusemit.AppState
import dev.od.cusemit.ToastKind
import dev.od.cusemit.Toasts
import dev.od.cusemit.audio.VoiceController
import dev.od.cusemit.audio.startAlarm
import dev.od.cusemit.audio.startVibration
import dev.od.cusemit.data.ClockSettings
import dev.od.cusemit.data.Fonts
import dev.od.cusemit.data.HandsFreeStore
import dev.od.cusemit.data.SettingsStore
import dev.od.cusemit.data.TimerConfig
import dev.od.cusemit.data.TimerEngine
import dev.od.cusemit.data.TimerState
import dev.od.cusemit.data.VoiceEngine
import dev.od.cusemit.data.VoiceStore
import dev.od.cusemit.data.VoiceTimerCommand
import dev.od.cusemit.data.brightnessNow
import dev.od.cusemit.data.formatMs
import dev.od.cusemit.data.parseTargetMillis
import dev.od.cusemit.data.voiceTimerConfig
import dev.od.cusemit.monitor.MonitorHost
import dev.od.cusemit.monitor.MonitorViewer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class Alert(val id: String, val label: String, val sound: String, val custom: File?, val flash: Boolean)

private const val TIMER_LABEL_SEPARATOR = "  "
private const val CONTROLS_HIDE_MS = 10_000L

@Composable
fun MainScreen() {
    val s = SettingsStore.settings
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotion()
    var panel by remember { mutableStateOf<String?>(null) }
    val alerts = remember { mutableStateListOf<Alert>() }

    // ── Timers ───────────────────────────────────────────────────────────────
    LaunchedEffect(s.timers) { TimerEngine.sync(s.timers) }
    LaunchedEffect(Unit) {
        TimerEngine.run { id ->
            val timer = SettingsStore.settings.timers.firstOrNull { it.id == id } ?: return@run
            // A date that passed while the app was closed should not ring on launch.
            val recent = timer.inputMode == "duration" ||
                (parseTargetMillis(timer.targetDatetime)?.let { System.currentTimeMillis() - it < 120_000 } ?: false)
            if (recent) alerts += Alert(
                timer.id, timer.label.ifBlank { "Timer" }, timer.alarmSound,
                SettingsStore.customSoundFile(timer.id).takeIf { timer.alarmSound == "custom" && it.exists() },
                timer.flashOnExpire,
            )
            if (timer.autoDelete) scope.launch {
                delay(800)
                SettingsStore.removeTimer(id)
            }
        }
    }

    // ── Voice ────────────────────────────────────────────────────────────────
    fun onVoiceCommand(command: VoiceTimerCommand) {
        if (command.mode == "cancel_last" || command.mode == "cancel_all") {
            val current = SettingsStore.settings.timers
            val cancelled = if (command.mode == "cancel_all") current else current.takeLast(1)
            if (cancelled.isEmpty()) {
                Toasts.info("No timers to cancel")
                return
            }
            val ids = cancelled.map { it.id }.toSet()
            val snapshots: Map<String, TimerState> = cancelled.associate { it.id to TimerEngine.state(it.id) }
            SettingsStore.updateNow { copy(timers = timers.filterNot { it.id in ids }) }
            alerts.removeAll { it.id in ids }
            var canUndo = true
            Toasts.show(
                ToastKind.Success,
                if (cancelled.size == 1) "Timer cancelled: " + cancelled[0].label else "${cancelled.size} timers cancelled",
                description = "Undo restores the remaining time at cancellation.",
                durationMs = 10_000,
                actionLabel = "Undo",
                onAction = {
                    if (canUndo) {
                        canUndo = false
                        val live = SettingsStore.settings.timers
                        val restored = cancelled.filter { timer -> live.none { it.id == timer.id } }
                        val merged = live.toMutableList()
                        for (timer in restored) merged.add(min(current.indexOf(timer), merged.size), timer)
                        SettingsStore.updateNow { copy(timers = merged) }
                        TimerEngine.sync(merged)
                        for (timer in restored) snapshots[timer.id]?.let { TimerEngine.restore(timer.id, it) }
                    }
                },
                onDismiss = {
                    if (canUndo) {
                        canUndo = false
                        for (timer in cancelled)
                            if (SettingsStore.settings.timers.none { it.id == timer.id })
                                SettingsStore.customSoundFile(timer.id).delete()
                    }
                },
            )
            return
        }
        val config = voiceTimerConfig(command)
        val id = SettingsStore.addTimer(config)
        TimerEngine.sync(SettingsStore.settings.timers)
        if (config.inputMode == "duration") TimerEngine.play(id)
        Toasts.show(
            ToastKind.Success,
            "Timer started: " + config.label.ifBlank { "Voice timer" },
            description = if (config.inputMode == "duration") formatMs(config.durationMs)
            else parseTargetMillis(config.targetDatetime)
                ?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) },
            durationMs = 10_000,
            actionLabel = "Undo",
            onAction = {
                SettingsStore.removeTimer(id)
                alerts.removeAll { it.id == id }
            },
        )
    }

    val onCommand by rememberUpdatedState(::onVoiceCommand)
    val voice = remember { VoiceController(context.applicationContext, scope) { onCommand(it) } }
    val voiceBusy = voice.phase != "idle" || voice.handsFreePhase == "recording" || voice.handsFreePhase == "processing"
    val voiceReady = VoiceEngine.ready

    val handsFreeAllowed = HandsFreeStore.enabled && panel == null && voiceReady &&
        voice.phase == "idle" && AppState.resumed &&
        // The baby monitor needs the microphone, or would trigger the wake phrase.
        MonitorHost.watchers.isEmpty() && MonitorViewer.device == null
    LaunchedEffect(handsFreeAllowed, VoiceEngine.choice, VoiceStore.apiKey, HandsFreeStore.phrase, HandsFreeStore.silenceMs) {
        if (handsFreeAllowed) voice.runHandsFree(HandsFreeStore.phrase, HandsFreeStore.silenceMs)
    }
    LaunchedEffect(AppState.resumed) { if (!AppState.resumed) voice.cancel() }

    // ── Controls that step out of the way ────────────────────────────────────
    var controlsVisible by remember { mutableStateOf(true) }
    var lastTouch by remember { mutableLongStateOf(0L) }
    LaunchedEffect(lastTouch, s.autoHideControls, panel, voiceBusy) {
        controlsVisible = true
        if (s.autoHideControls && panel == null && !voiceBusy) {
            delay(CONTROLS_HIDE_MS)
            controlsVisible = false
        }
    }
    BackHandler(panel != null) { panel = null }

    // ── AMOLED pixel shift ───────────────────────────────────────────────────
    var drift by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(s.enableAMOLEDSaver, panel != null) {
        if (!s.enableAMOLEDSaver) {
            drift = Offset.Zero
            return@LaunchedEffect
        }
        if (panel != null) return@LaunchedEffect
        while (true) {
            delay(60_000)
            fun step() = (if (Math.random() < 0.5) -1 else 1) * (1..3).random() * density
            drift = Offset(step(), step())
        }
    }
    val driftShift = s.enableAMOLEDSaver && s.amoledSaverMode == "drift"

    // ── Brightness ───────────────────────────────────────────────────────────
    var minuteTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(20_000)
            minuteTick++
        }
    }
    val roomLevels = RoomLight(s, panel == "brightness", reducedMotion)
    val timeBrightness = remember(s, minuteTick) { brightnessNow(s, Calendar.getInstance()) }
    val brightness = roomLevels?.picture ?: timeBrightness
    val dim by animateFloatAsState(
        (1 - brightness / 100).toFloat().coerceIn(0f, 0.95f),
        tween(if (reducedMotion) 0 else 2000, easing = LinearEasing), label = "dim",
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        lastTouch = System.currentTimeMillis()
                    }
                }
            },
    ) {
        Backdrop(s, reducedMotion)

        RotatedStage(s.orientation, Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            TimerPager(
                s, ringing = alerts.map { it.id }.toSet(), paused = panel != null || voiceBusy, lastTouch = lastTouch,
                controlsVisible = controlsVisible && panel == null, drift = if (driftShift) drift else Offset.Zero,
                driftMargin = if (driftShift) 3f else 0f, reducedMotion = reducedMotion,
            ) { onPages ->
                ClockStage(s, onPages, if (driftShift) drift else Offset.Zero, if (driftShift) 3f else 0f, reducedMotion, controlsVisible)
            }
        }

        if (s.enableAMOLEDSaver && s.amoledSaverMode == "mesh") Mesh(s.amoledMeshType, if (reducedMotion) Offset.Zero else drift * 2f)

        // Under the dimming, so it never lights up a dark bedroom.
        MonitorSign(controlsVisible)

        // Dims the picture but not the controls, as in the web app.
        if (dim > 0.001f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = dim }.background(Color.Black))

        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val compact = maxWidth < 600.dp
                val short = maxHeight < 480.dp
                val railAlpha by animateFloatAsState(if (controlsVisible || panel != null) 1f else 0f, tween(300), label = "rail")

                if (panel != null) {
                    // A tap beside the panel closes it.
                    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { panel = null } })
                    val railSpace = if (compact) 65.dp else 86.dp
                    Box(
                        Modifier
                            .align(Alignment.CenterEnd)
                            .padding(
                                start = if (compact) 7.dp else 12.dp, end = railSpace,
                                top = if (compact) 8.dp else 12.dp, bottom = if (compact) 8.dp else 12.dp,
                            )
                            .then(if (compact) Modifier.fillMaxWidth() else Modifier.width(368.dp)),
                    ) {
                        PanelContent(panel!!, short, onClose = { panel = null })
                    }
                }

                if (railAlpha > 0.01f) Rail(
                    // Ten labelled buttons need more height than a panel does.
                    active = panel, compact = compact, short = maxHeight < if (compact) 510.dp else 555.dp,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = if (compact) 7.dp else 12.dp)
                        .graphicsLayer { alpha = railAlpha },
                    onSelect = { panel = if (panel == it) null else it },
                )

                if (panel == null) MonitorPill(controlsVisible)
                if (voiceReady && panel == null) VoiceDock(voice, visible = controlsVisible || voiceBusy, reducedMotion = reducedMotion)
            }
        }

        if (MonitorViewer.device != null && MonitorViewer.expanded) MonitorScreen()
        TimerAlarm(alerts) { alerts.clear() }
        ToastHost()
    }
}

// ── Background ───────────────────────────────────────────────────────────────

@Composable
private fun rememberBackgroundImage(present: Boolean): ImageBitmap? {
    val revision = SettingsStore.backgroundRevision
    return remember(present, revision) {
        if (!present) null
        else runCatching { BitmapFactory.decodeFile(SettingsStore.backgroundImageFile.path)?.asImageBitmap() }.getOrNull()
    }
}

/** CSS `background-size: N%` with `background-position: X% Y%`. */
private fun DrawScope.drawPositioned(image: ImageBitmap, scale: Float, offsetX: Float, offsetY: Float, alpha: Float = 1f) {
    val width = size.width * scale
    val height = width * image.height / image.width
    drawImage(
        image,
        dstOffset = IntOffset(((size.width - width) * offsetX / 100).roundToInt(), ((size.height - height) * offsetY / 100).roundToInt()),
        dstSize = IntSize(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1)),
        alpha = alpha,
    )
}

private fun patternTile(pattern: String, sizePx: Int, lineWidth: Float): ImageBitmap {
    val bitmap = android.graphics.Bitmap.createBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        strokeWidth = lineWidth
    }
    val edge = sizePx.toFloat()
    when (pattern) {
        "dots" -> canvas.drawCircle(edge / 2, edge / 2, lineWidth * 1.25f, paint)
        "grid" -> {
            canvas.drawRect(0f, 0f, edge, lineWidth, paint)
            canvas.drawRect(0f, 0f, lineWidth, edge, paint)
        }
        "diagonal" -> {
            canvas.drawLine(-edge, edge, edge, -edge, paint)
            canvas.drawLine(0f, edge, edge, 0f, paint)
            canvas.drawLine(0f, 2 * edge, 2 * edge, 0f, paint)
        }
    }
    return bitmap.asImageBitmap()
}

@Composable
private fun Backdrop(s: ClockSettings, reducedMotion: Boolean) {
    val needsImage = s.backgroundImage.isNotEmpty() &&
        (s.backgroundMode == "image" || s.backgroundPattern == "image")
    val image = rememberBackgroundImage(needsImage)
    val animated = s.backgroundMode == "gradient" && s.animatedGradient && !s.enableAMOLEDSaver && !reducedMotion
    var flow by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(animated) {
        if (!animated) return@LaunchedEffect
        val start = withFrameMillis { it }
        // 18 seconds there and back, eased like the CSS keyframes.
        while (true) withFrameMillis { flow = ((1 - cos(2 * Math.PI * ((it - start) % 18_000) / 18_000.0)) / 2).toFloat() }
    }
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        if (s.enableAMOLEDSaver) {
            drawRect(Color.Black)
            return@Canvas
        }
        when (s.backgroundMode) {
            "gradient" -> {
                // The animated gradient is four screens wide and slides underneath.
                val span = if (animated) 4f else 1f
                val box = Size(size.width * span, size.height)
                val shift = if (animated) -(box.width - size.width) * flow else 0f
                val angle = Math.toRadians(s.bgGradientAngle)
                val dx = sin(angle).toFloat()
                val dy = -cos(angle).toFloat()
                val half = (abs(box.width * dx) + abs(box.height * dy)) / 2
                val centre = Offset(shift + box.width / 2, box.height / 2)
                drawRect(
                    Brush.linearGradient(
                        listOf(parseCssColor(s.gradientStart, Color.Black), parseCssColor(s.gradientEnd, Color.Black)),
                        start = centre - Offset(dx, dy) * half, end = centre + Offset(dx, dy) * half,
                    ),
                )
            }
            "image" -> {
                drawRect(parseCssColor(s.solidColor, Color.Black))
                if (image != null) drawPositioned(image, s.bgScale.toFloat(), s.bgOffsetX.toFloat(), s.bgOffsetY.toFloat())
            }
            else -> drawRect(parseCssColor(s.solidColor, Color.Black))
        }
    }
    if (s.enableAMOLEDSaver || s.backgroundPattern == "none") return
    val density = LocalDensity.current.density
    val tile = remember(s.backgroundPattern, s.patternSize, density) {
        if (s.backgroundPattern == "image") null
        else patternTile(s.backgroundPattern, (s.patternSize * density).roundToInt().coerceIn(4, 1024), density)
    }
    val opacity = s.patternOpacity.toFloat().coerceIn(0f, 1f)
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = opacity }) {
        if (tile != null) drawRect(ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated)))
        else if (image != null && s.backgroundMode != "image")
            drawPositioned(image, s.bgScale.toFloat(), s.bgOffsetX.toFloat(), s.bgOffsetY.toFloat())
    }
}

/** A fine black mesh that rests a share of the pixels (the web app's AmoledMesh). */
@Composable
private fun Mesh(type: String, shift: Offset) {
    val tile = remember(type) {
        val (w, h) = when (type) {
            "v-lines" -> 2 to 1
            "h-lines" -> 1 to 2
            else -> 3 to 3
        }
        android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
            .apply { setPixel(0, 0, android.graphics.Color.BLACK) }.asImageBitmap()
    }
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 0.5f }) {
        translate(shift.x % 6 - 6, shift.y % 6 - 6) {
            drawRect(
                ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated)),
                size = Size(size.width + 12, size.height + 12),
            )
        }
    }
}

// ── Stage ────────────────────────────────────────────────────────────────────

/** Turns its content in quarter turns, giving it the swapped width and height. */
@Composable
private fun RotatedStage(orientation: String, modifier: Modifier, content: @Composable () -> Unit) {
    val degrees = when (orientation) {
        "rotate90" -> 90f
        "rotate180" -> 180f
        "rotate270" -> 270f
        else -> 0f
    }
    Layout(
        content = { Box(Modifier.graphicsLayer { rotationZ = degrees }) { content() } },
        modifier = modifier,
    ) { measurables, constraints ->
        val swap = degrees == 90f || degrees == 270f
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val child = measurables.first().measure(
            Constraints.fixed(if (swap) height else width, if (swap) width else height),
        )
        layout(width, height) { child.place((width - child.width) / 2, (height - child.height) / 2) }
    }
}

/** Places its content centred on a point given as fractions of the parent. */
private fun Modifier.centredAt(x: Float, y: Float) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = Constraints.Infinity, maxHeight = Constraints.Infinity))
    layout(constraints.maxWidth, constraints.maxHeight) {
        placeable.place(
            (constraints.maxWidth * x - placeable.width / 2f).roundToInt(),
            (constraints.maxHeight * y - placeable.height / 2f).roundToInt(),
        )
    }
}

/** Movement reported inside a turned, scaled layer, as the parent sees it. */
private fun Offset.toParent(scale: Float, degrees: Float): Offset {
    val angle = Math.toRadians(degrees.toDouble())
    val c = cos(angle).toFloat()
    val sn = sin(angle).toFloat()
    return Offset((x * c - y * sn) * scale, (x * sn + y * c) * scale)
}

private fun snapRotation(degrees: Float): Float {
    val nearest = (degrees / 90).roundToInt() * 90f
    return if (abs(degrees - nearest) <= 12) nearest else degrees
}

@Composable
private fun ClockStage(s: ClockSettings, onPages: Set<String>, drift: Offset, driftMargin: Float, reducedMotion: Boolean, controlsVisible: Boolean) {
    val (time, ampm) = rememberClockTime(s.clockFormat == "12h", s.showSeconds)
    val shownTimers = if (s.timerScreenHideOnClock) s.timers.filter { it.id !in onPages } else s.timers
    fun label(position: String, show: Boolean, text: String): String? {
        // Timers shown above or below the clock take the label's place.
        val timers = shownTimers.filter { it.displayPosition == position }
        return if (timers.isNotEmpty())
            timers.joinToString(TIMER_LABEL_SEPARATOR) { formatMs(TimerEngine.state(it.id).remainingMs, it.showSeconds) }
        else text.takeIf { show && it.isNotEmpty() }
    }
    val top = label("top", s.showTopText, s.topText)
    val bottom = label("bottom", s.showBottomText, s.bottomText)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val stageWidth = constraints.maxWidth.toFloat()
        val stageHeight = constraints.maxHeight.toFloat()
        if (!s.clockFloating) {
            ClockView(
                s, time, ampm, top, bottom, Modifier.fillMaxSize().graphicsLayer(),
                drift = drift, driftMargin = driftMargin, reducedMotion = reducedMotion,
            )
        } else {
            // Rotation is kept unsnapped while fingers are down, so a slow turn
            // can leave a snap point again.
            var rawRotation by remember { mutableFloatStateOf(s.clockFloatRotation.toFloat()) }
            Box(
                Modifier
                    .centredAt(s.clockFloatX.toFloat() / 100, s.clockFloatY.toFloat() / 100)
                    .graphicsLayer {
                        scaleX = s.clockFloatScale.toFloat()
                        scaleY = s.clockFloatScale.toFloat()
                        rotationZ = s.clockFloatRotation.toFloat()
                        translationX = drift.x
                        translationY = drift.y
                    }
                    .size(400.dp, 180.dp)
                    .pointerInput(stageWidth, stageHeight) {
                        detectTransformGestures { _, pan, zoom, rotation ->
                            val now = SettingsStore.settings
                            val moved = pan.toParent(now.clockFloatScale.toFloat(), now.clockFloatRotation.toFloat())
                            if (rotation != 0f) rawRotation = (rawRotation + rotation).coerceIn(-180f, 360f)
                            else if (abs(rawRotation - now.clockFloatRotation.toFloat()) > 13) rawRotation = now.clockFloatRotation.toFloat()
                            SettingsStore.update {
                                copy(
                                    clockFloatX = (clockFloatX + moved.x / stageWidth * 100).coerceIn(0.0, 100.0),
                                    clockFloatY = (clockFloatY + moved.y / stageHeight * 100).coerceIn(0.0, 100.0),
                                    clockFloatScale = (clockFloatScale * zoom).coerceIn(0.15, 6.0),
                                    clockFloatRotation = if (rotation != 0f) snapRotation(rawRotation).toDouble() else clockFloatRotation,
                                )
                            }
                        }
                    },
            ) {
                ClockView(s, time, ampm, top, bottom, Modifier.fillMaxSize(), fitted = true, edgePaddingDp = 8f, reducedMotion = reducedMotion)
            }
        }
        for (timer in shownTimers) if (timer.displayPosition == "floating")
            androidx.compose.runtime.key(timer.id) { TimerWidget(s, timer, stageWidth, stageHeight, controlsVisible) }
    }
}

/** A timer that floats over the clock: drag it, pinch it, tap it for controls. */
@Composable
private fun TimerWidget(s: ClockSettings, timer: TimerConfig, stageWidth: Float, stageHeight: Float, controlsVisible: Boolean) {
    val state = TimerEngine.state(timer.id)
    var showControls by remember { mutableStateOf(false) }
    var touched by remember { mutableLongStateOf(0L) }
    LaunchedEffect(touched) {
        if (touched == 0L) return@LaunchedEffect
        showControls = true
        delay(5000)
        showControls = false
    }
    val text = if (state.isExpired) "Time's up!" else formatMs(state.remainingMs, timer.showSeconds)
    val family = if (timer.useClockFont) FontFamily(Fonts.typeface(s.activeFont, s.fontWeight)) else FontFamily.Default
    Column(
        Modifier
            .centredAt(timer.floatX.toFloat() / 100, timer.floatY.toFloat() / 100)
            .graphicsLayer {
                scaleX = timer.floatScale.toFloat()
                scaleY = timer.floatScale.toFloat()
                rotationZ = timer.floatRotation.toFloat()
            }
            .pointerInput(timer.id, stageWidth, stageHeight) {
                detectTransformGestures { _, pan, zoom, _ ->
                    touched = System.currentTimeMillis()
                    val now = SettingsStore.settings.timers.firstOrNull { it.id == timer.id } ?: return@detectTransformGestures
                    val moved = pan.toParent(now.floatScale.toFloat(), now.floatRotation.toFloat())
                    SettingsStore.updateTimer(timer.id) {
                        copy(
                            floatX = (floatX + moved.x / stageWidth * 100).coerceIn(0.0, 100.0),
                            floatY = (floatY + moved.y / stageHeight * 100).coerceIn(0.0, 100.0),
                            floatScale = (floatScale * zoom).coerceIn(0.3, 5.0),
                        )
                    }
                }
            }
            .pointerInput(timer.id) { detectTapGestures { touched = System.currentTimeMillis() } }
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BasicText(
            text,
            style = TextStyle(
                color = if (state.isExpired) C.Danger else parseCssColor(if (s.clockMode == "gradient") s.clockGradientStart else s.clockColor),
                fontSize = 34.sp, fontFamily = family,
                fontWeight = if (timer.useClockFont) null else FontWeight.SemiBold,
                fontFeatureSettings = "tnum", textAlign = TextAlign.Center,
            ),
        )
        if (timer.label.isNotBlank() && timer.label != "Timer")
            T(timer.label, size = 12.sp, color = C.Foreground.copy(alpha = 0.7f), maxLines = 1, modifier = Modifier.widthIn(max = 220.dp))
        if (showControls && controlsVisible) Row(
            Modifier.clip(RoundedCornerShape(12.dp)).background(C.Background.copy(alpha = 0.92f)).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (timer.inputMode == "duration") {
                UiButton(
                    { touched = System.currentTimeMillis(); if (state.isRunning) TimerEngine.pause(timer.id) else TimerEngine.play(timer.id) },
                    kind = ButtonKind.Ghost, icon = if (state.isRunning) Lucide.Pause else Lucide.Play,
                )
                UiButton({ touched = System.currentTimeMillis(); TimerEngine.reset(timer.id) }, kind = ButtonKind.Ghost, icon = Lucide.RotateCcw)
            }
            UiButton(
                { touched = System.currentTimeMillis(); SettingsStore.updateTimer(timer.id) { copy(useClockFont = !useClockFont) } },
                kind = ButtonKind.Ghost, label = "Aa",
            )
        }
    }
}

// ── Rail ─────────────────────────────────────────────────────────────────────

private val RAIL_ITEMS = listOf(
    Triple("voice", "Voice", Lucide.Mic),
    Triple("amoled", "AMOLED", Lucide.Moon),
    Triple("brightness", "Brightness", Lucide.SunMoon),
    Triple("background", "Background", Lucide.Palette),
    Triple("clock", "Clock", Lucide.Type),
    Triple("display", "Display", Lucide.Monitor),
    Triple("position", "Position", Lucide.Scan),
    null,
    Triple("timers", "Timers", Lucide.Timer),
    Triple("monitor", "Baby", Lucide.Baby),
    Triple("about", "About", Lucide.Info),
)

@Composable
private fun Rail(active: String?, compact: Boolean, short: Boolean, modifier: Modifier, onSelect: (String) -> Unit) {
    val radius = if (compact) 12.dp else 15.dp
    Column(
        modifier
            .clip(RoundedCornerShape(radius))
            .background(C.Background.copy(alpha = 0.95f))
            .border(1.dp, C.Hairline, RoundedCornerShape(radius))
            .padding(if (compact) 3.dp else 5.dp),
        verticalArrangement = Arrangement.spacedBy(if (short) 1.dp else 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (item in RAIL_ITEMS) {
            if (item == null) {
                Box(Modifier.padding(vertical = if (short) 2.dp else 4.dp).width(if (compact) 29.dp else 40.dp).height(1.dp).background(C.Border))
                continue
            }
            val (id, label, icon) = item
            val selected = active == id
            Column(
                Modifier
                    .width(if (compact) 45.dp else 56.dp)
                    .height(if (short) 30.dp else if (compact) 46.dp else 50.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) C.SegmentSelected else Color.Transparent)
                    .tap { onSelect(id) },
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(icon, size = if (short) 16.dp else 18.dp, tint = if (selected) C.Primary else C.Foreground)
                if (!short) T(label, size = if (compact) 8.sp else 9.sp, color = if (selected) C.Foreground else C.MutedForeground, maxLines = 1)
            }
        }
    }
}

// ── Alarm and toasts ─────────────────────────────────────────────────────────

/** Rings, buzzes and optionally flashes until the screen is tapped anywhere. */
@Composable
private fun TimerAlarm(alerts: List<Alert>, onDismiss: () -> Unit) {
    if (alerts.isEmpty()) return
    val context = LocalContext.current
    val latest = alerts.last()
    DisposableEffect(latest.id) {
        val stop = startAlarm(latest.sound, latest.custom)
        onDispose { stop() }
    }
    DisposableEffect(Unit) {
        val stop = startVibration(context)
        onDispose { stop() }
    }
    val flash = alerts.any { it.flash }
    var lit by remember { mutableStateOf(true) }
    LaunchedEffect(flash) {
        while (flash) {
            delay(500)
            lit = !lit
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(if (!flash) Color.Transparent else if (lit) Color.White else Color.Black)
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 16.dp, vertical = 24.dp),
        contentAlignment = if (flash) Alignment.Center else Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(C.Background)
                .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(16.dp))
                .padding(horizontal = 22.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            T(alerts.joinToString(", ") { it.label }, size = 18.sp, weight = FontWeight.Bold, align = TextAlign.Center)
            T("Time is up", color = C.Danger)
            T("Tap anywhere to stop", size = 11.sp, color = C.MutedForeground)
        }
    }
}

@Composable
private fun ToastHost() {
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (toast in Toasts.items) androidx.compose.runtime.key(toast.id) {
            LaunchedEffect(Unit) {
                delay(toast.durationMs)
                Toasts.dismiss(toast)
            }
            Row(
                Modifier
                    .widthIn(max = 380.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(C.Background)
                    .border(1.dp, C.Border, RoundedCornerShape(12.dp))
                    .tap { Toasts.dismiss(toast) }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    when (toast.kind) {
                        ToastKind.Success -> Lucide.Check
                        ToastKind.Error -> Lucide.TriangleAlert
                        ToastKind.Info -> Lucide.Info
                    },
                    tint = when (toast.kind) {
                        ToastKind.Success -> C.Primary
                        ToastKind.Error -> C.Danger
                        ToastKind.Info -> C.MutedForeground
                    },
                )
                Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    T(toast.message, weight = FontWeight.Medium)
                    toast.description?.let { T(it, size = 12.sp, color = C.MutedForeground) }
                }
                if (toast.actionLabel != null)
                    UiButton({ Toasts.dismiss(toast, viaAction = true) }, kind = ButtonKind.Primary, label = toast.actionLabel, minHeight = 30.dp)
            }
        }
    }
}
