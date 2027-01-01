package dev.od.cusemit.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.od.cusemit.AppState
import dev.od.cusemit.Toasts
import dev.od.cusemit.monitor.FoundMonitor
import dev.od.cusemit.monitor.MONITOR_PORT
import dev.od.cusemit.monitor.MonitorDeniedException
import dev.od.cusemit.monitor.MonitorDevice
import dev.od.cusemit.monitor.MonitorFinder
import dev.od.cusemit.monitor.MonitorHost
import dev.od.cusemit.monitor.MonitorHostService
import dev.od.cusemit.monitor.MonitorStore
import dev.od.cusemit.monitor.MonitorViewService
import dev.od.cusemit.monitor.MonitorViewer
import dev.od.cusemit.monitor.formatPairingCode
import dev.od.cusemit.monitor.localAddresses
import dev.od.cusemit.monitor.pairWith
import dev.od.cusemit.monitor.parseMonitorAddress
import dev.od.cusemit.monitor.parsePairingCode
import dev.od.cusemit.monitor.shortId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val notificationPermission =
    if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()

// ── Panel ────────────────────────────────────────────────────────────────────

@Composable
fun MonitorPanel() {
    HostSection()
    if (!MonitorStore.hosting) ViewerSection()
}

@Composable
private fun HostSection() {
    val context = LocalContext.current
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (!MonitorHostService.canRun(context)) {
            Toasts.error("The baby monitor needs the microphone. Allow it in Android settings and try again.")
            return@rememberLauncherForActivityResult
        }
        MonitorViewService.stop(context)
        MonitorStore.updateHosting(true)
        MonitorHostService.start(context)
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            Toasts.info("Without camera access the monitor sends sound only.")
    }
    Section("In the baby's room", "Turn this on here, on the device that stays with the baby.") {
        Toggle(
            "Use this device as the monitor", MonitorStore.hosting,
            { on ->
                if (on) permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA) + notificationPermission)
                else {
                    MonitorStore.updateHosting(false)
                    MonitorHostService.stop(context)
                }
            },
            "The microphone and camera are on only while a paired phone is connected, and the clock shows it.",
        )
        if (!MonitorStore.hosting) return@Section
        if (MonitorHost.error.isNotEmpty()) Note(MonitorHost.error, C.Danger)
        if (!MonitorHost.running) return@Section
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(C.Muted).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            T("Code for the parent's phone", color = C.MutedForeground)
            T(formatPairingCode(MonitorStore.code), size = 26.sp, weight = FontWeight.SemiBold, letterSpacing = 1.5.sp)
            val port = MonitorHost.port
            val addresses = remember(port, MonitorHost.running) { localAddresses() }
            Note(
                if (addresses.isEmpty()) "Not connected to Wi-Fi."
                else "Address: " + addresses.joinToString(" or ") { if (port == MONITOR_PORT) it else "$it:$port" },
            )
        }
        Note("On the other phone, open Cusemit → Baby on the same Wi-Fi, pick this device and enter the code once.")
        if (MonitorHost.watchers.isNotEmpty()) Note("Connected now: " + MonitorHost.watchers.joinToString(", "), C.Primary)
        UiButton(
            {
                confirm(context, "Phones paired with the old code will be disconnected and have to pair again.", "New code") {
                    MonitorStore.renewCode()
                    MonitorHost.disconnectAll()
                }
            },
            icon = Lucide.RotateCcw, label = "New code",
        )
        Note("Keep the device on its charger. Both devices stay connected with the screen off.")
    }
}

@Composable
private fun ViewerSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf(emptyList<FoundMonitor>()) }
    DisposableEffect(AppState.resumed) {
        val finder = if (AppState.resumed) MonitorFinder(context) { found = it }.also { it.start() } else null
        onDispose { finder?.stop() }
    }
    var watch by remember { mutableStateOf<MonitorDevice?>(null) }
    // The monitor works without notifications; asking first keeps the question off the live picture.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        watch?.let { MonitorViewService.start(context, it) }
        watch = null
    }

    Section("On the parent's phone", "Listen to and watch a device that is set up as the monitor.") {
        for (device in MonitorStore.devices) Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(C.Muted).padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            T(device.name, Modifier.weight(1f), weight = FontWeight.Medium, maxLines = 2)
            UiButton(
                {
                    confirm(context, "Forget ${device.name}? You will need its code to pair again.", "Forget") {
                        if (MonitorViewer.device?.fingerprint == device.fingerprint) MonitorViewService.stop(context)
                        MonitorStore.forget(device.fingerprint)
                    }
                },
                kind = ButtonKind.Ghost, icon = Lucide.Trash2,
            )
            UiButton(
                {
                    if (MonitorViewer.device?.fingerprint == device.fingerprint) MonitorViewer.expanded = true
                    else {
                        watch = device
                        if (notificationPermission.isEmpty()) {
                            MonitorViewService.start(context, device)
                            watch = null
                        } else permission.launch(notificationPermission)
                    }
                },
                kind = ButtonKind.Primary, icon = Lucide.Play, label = "Watch",
            )
        }

        // ── Pairing ──
        val fresh = found.filter { seen -> MonitorStore.devices.none { shortId(it.fingerprint) == seen.id } }
        var chosen by remember { mutableStateOf<FoundMonitor?>(null) }
        var manual by remember { mutableStateOf(false) }
        var address by remember { mutableStateOf("") }
        var code by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var problem by remember { mutableStateOf("") }

        for (seen in fresh) UiButton(
            { chosen = seen; manual = false; problem = "" }, Modifier.fillMaxWidth(),
            kind = if (chosen == seen && !manual) ButtonKind.Primary else ButtonKind.Default,
            icon = Lucide.Baby, label = "Pair with ${seen.name}",
        )
        if (fresh.isEmpty() && MonitorStore.devices.isEmpty())
            Note("Looking for a monitor on this Wi-Fi… Turn it on first on the device in the baby's room.")
        if (!manual) UiButton(
            { manual = true; chosen = null; problem = "" }, kind = ButtonKind.Ghost, icon = Lucide.Plus, label = "Enter an address",
        )

        if (manual || chosen != null) {
            if (manual) TextInput(address, { address = it }, Modifier.fillMaxWidth(), placeholder = "Address, like 192.168.1.20", maxLength = 24)
            TextInput(code, { code = it.uppercase() }, Modifier.fillMaxWidth(), placeholder = "Code from the other device", maxLength = 12)
            UiButton(
                {
                    val target = if (manual) parseMonitorAddress(address) else chosen?.let { it.host to it.port }
                    val typed = parsePairingCode(code)
                    problem = when {
                        target == null -> "Enter the address shown on the other device."
                        typed == null -> "The code has 8 letters and digits."
                        else -> ""
                    }
                    if (target != null && typed != null) {
                        busy = true
                        scope.launch {
                            try {
                                val device = withContext(Dispatchers.IO) { pairWith(context.applicationContext, target.first, target.second, typed) }
                                Toasts.success("Paired with ${device.name}")
                                chosen = null
                                manual = false
                                code = ""
                                address = ""
                            } catch (_: MonitorDeniedException) {
                                problem = "The code does not match. Check it on the other device."
                            } catch (_: java.io.IOException) {
                                problem = "Could not reach the other device. Check that both are on the same Wi-Fi and the monitor is on."
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
                Modifier.fillMaxWidth(), kind = ButtonKind.Primary, enabled = !busy, label = if (busy) "Pairing…" else "Pair",
            )
            if (problem.isNotEmpty()) Note(problem, C.Danger)
        }
        Note("Sound and picture go straight between the two devices, encrypted, and never through the internet. An alarm sounds if the connection is lost for 15 seconds.")
    }
}

// ── On the clock ─────────────────────────────────────────────────────────────

/** On the baby's device: whoever is in the room can see that someone is listening. */
@Composable
fun BoxScope.MonitorSign(controlsVisible: Boolean) {
    if (!MonitorHost.running) return
    val names = MonitorHost.watchers
    if (names.isEmpty() && !controlsVisible) return
    Row(
        Modifier
            .align(Alignment.TopStart)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(14.dp)
            .clip(CircleShape)
            .background(C.Background.copy(alpha = 0.9f))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Lucide.Baby, size = 14.dp, tint = if (names.isEmpty()) C.MutedForeground else C.Primary)
        T(
            when {
                MonitorHost.talking -> "Someone is talking to you"
                names.isEmpty() -> "Baby monitor is ready"
                else -> names.joinToString(", ") + if (names.size == 1) " is connected" else " are connected"
            },
            size = 12.sp, color = if (names.isEmpty()) C.MutedForeground else C.Foreground, maxLines = 1,
            modifier = Modifier.widthIn(max = 260.dp),
        )
    }
}

/** On the parent's phone, while the monitor plays behind the clock. */
@Composable
fun BoxScope.MonitorPill(controlsVisible: Boolean) {
    val device = MonitorViewer.device ?: return
    val live = MonitorViewer.phase == "live"
    val alpha by animateFloatAsState(if (controlsVisible || !live) 1f else 0.45f, label = "pill")
    Row(
        Modifier
            .align(Alignment.TopStart)
            .padding(14.dp)
            .graphicsLayer { this.alpha = alpha }
            .clip(CircleShape)
            .background(C.Background)
            .border(1.dp, C.Border, CircleShape)
            .tap { MonitorViewer.expanded = true }
            .padding(horizontal = 13.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Lucide.Baby, tint = if (live) C.Primary else C.Danger)
        T(if (live) device.name else "Reconnecting…", size = 12.sp, maxLines = 1, modifier = Modifier.widthIn(max = 160.dp))
        if (live) LevelMeter(MonitorViewer.level, Modifier.size(46.dp, 5.dp))
    }
}

@Composable
private fun LevelMeter(level: Float, modifier: Modifier) {
    val shown by animateFloatAsState(level, label = "level")
    Box(modifier.clip(CircleShape).background(C.SliderTrack)) {
        Box(Modifier.fillMaxWidth(shown.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(C.Primary))
    }
}

// ── Full screen ──────────────────────────────────────────────────────────────

/** Measures its content for the turned screen, so a turned picture still fits. */
private fun Modifier.quarterTurns(turns: Int) = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val placeable = measurable.measure(if (turns % 2 == 1) Constraints.fixed(height, width) else Constraints.fixed(width, height))
    layout(width, height) {
        placeable.placeWithLayer((width - placeable.width) / 2, (height - placeable.height) / 2) { rotationZ = turns * 90f }
    }
}

@Composable
fun MonitorScreen() {
    val context = LocalContext.current
    val device = MonitorViewer.device ?: return
    val phase = MonitorViewer.phase
    val status = MonitorViewer.status
    val picture = MonitorViewer.picture
    BackHandler { MonitorViewer.expanded = false }
    // The camera over there runs only while the picture is on screen here.
    DisposableEffect(AppState.resumed, device.fingerprint) {
        MonitorViewer.wantPicture(AppState.resumed)
        onDispose {
            MonitorViewer.wantPicture(false)
            MonitorViewer.stopTalking()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { } }) {
        if (picture != null) Image(
            picture, "Live picture from ${device.name}",
            Modifier.fillMaxSize().quarterTurns(MonitorStore.quarterTurns), contentScale = ContentScale.Fit,
        )

        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.Background.copy(alpha = 0.85f)).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    T(device.name, size = 15.sp, weight = FontWeight.SemiBold, maxLines = 1)
                    val battery = status?.takeIf { phase == "live" }?.let { " · Battery ${it.battery}%" + if (it.charging) ", charging" else "" }.orEmpty()
                    val low = status != null && !status.charging && status.battery <= 15
                    T(
                        when (phase) {
                            "live" -> "Live$battery"
                            "denied" -> "Not paired any more"
                            "lost" -> "Connection lost. Reconnecting…"
                            else -> "Connecting…"
                        },
                        size = 12.sp, color = if (phase == "lost" || phase == "denied" || low) C.Danger else C.MutedForeground, maxLines = 1,
                    )
                    if (phase == "live") LevelMeter(MonitorViewer.level, Modifier.fillMaxWidth().height(5.dp))
                }
                UiButton({ MonitorViewer.expanded = false }, kind = ButtonKind.Ghost, icon = Lucide.Minimize2)
                UiButton({ MonitorViewService.stop(context) }, kind = ButtonKind.Danger, label = "Stop")
            }

            val message = when {
                MonitorViewer.alarm -> "No sound from ${device.name}"
                phase == "denied" -> "The code on ${device.name} was changed. Forget it in the Baby panel and pair again."
                phase != "live" -> null
                status?.mic == false -> "The microphone over there is not working. Another app may be using it."
                MonitorViewer.deadSilent -> "Complete silence: check that the microphone over there is not blocked."
                status?.camera == false -> "Sound only: the camera over there is off or not allowed."
                picture == null -> "Waiting for the picture…"
                else -> null
            }
            if (message != null) Column(
                Modifier.widthIn(max = 380.dp).clip(RoundedCornerShape(14.dp)).background(C.Background.copy(alpha = 0.92f)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                T(
                    message, align = TextAlign.Center,
                    size = if (MonitorViewer.alarm) 18.sp else 13.sp,
                    weight = if (MonitorViewer.alarm) FontWeight.Bold else FontWeight.Normal,
                )
                if (MonitorViewer.alarm) {
                    Note("Check on the baby. The monitor keeps trying to reconnect.")
                    UiButton({ MonitorViewer.silenceAlarm() }, kind = ButtonKind.Primary, label = "Silence the alarm")
                }
            }

            Row(
                Modifier.clip(RoundedCornerShape(18.dp)).background(C.Background.copy(alpha = 0.85f)).padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                UiButton(
                    { MonitorViewer.muted = !MonitorViewer.muted }, kind = if (MonitorViewer.muted) ButtonKind.Danger else ButtonKind.Ghost,
                    icon = if (MonitorViewer.muted) Lucide.VolumeX else Lucide.Volume2, minHeight = 48.dp,
                )
                TalkButton()
                UiButton({ MonitorViewer.flipCamera() }, kind = ButtonKind.Ghost, icon = Lucide.SwitchCamera, minHeight = 48.dp)
                UiButton(
                    { MonitorStore.updateView(turns = MonitorStore.quarterTurns + 1) }, kind = ButtonKind.Ghost,
                    icon = Lucide.RotateCcw, minHeight = 48.dp,
                )
            }
        }
    }
}

@Composable
private fun TalkButton() {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) Toasts.info("Hold the button while you speak.")
        else Toasts.error("Microphone permission is needed to talk. Allow it in Android settings and try again.")
    }
    val talking = MonitorViewer.talking
    val live = MonitorViewer.phase == "live"
    Row(
        Modifier
            .height(48.dp)
            .clip(CircleShape)
            .background(if (talking) C.Primary else C.Muted)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                        permission.launch(Manifest.permission.RECORD_AUDIO)
                    else MonitorViewer.startTalking()
                    try {
                        // A finger may slide off the button while speaking: only lifting it ends the talk.
                        do {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        MonitorViewer.stopTalking()
                    }
                }
            }
            .padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Lucide.Mic, size = 18.dp, tint = if (talking) C.PrimaryForeground else if (live) C.Foreground else C.MutedForeground)
        T(
            if (talking) "Talking…" else "Hold to talk", weight = FontWeight.Medium, maxLines = 1,
            color = if (talking) C.PrimaryForeground else if (live) C.Foreground else C.MutedForeground,
        )
    }
}
