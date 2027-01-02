package dev.od.cusemit.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.DateFormat as AndroidDateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.od.cusemit.Toasts
import dev.od.cusemit.audio.ALARM_SOUND_OPTIONS
import dev.od.cusemit.audio.MAX_CUSTOM_SOUND_BYTES
import dev.od.cusemit.audio.startAlarm
import dev.od.cusemit.data.ClockSettings
import dev.od.cusemit.data.SettingsStore
import dev.od.cusemit.data.TimerConfig
import dev.od.cusemit.data.TimerEngine
import dev.od.cusemit.data.formatMs
import dev.od.cusemit.data.parseTargetMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/** Copies a picked sound into app storage; returns its display name, or null if it is too large or unreadable. */
private fun saveCustomSound(context: Context, uri: Uri, timerId: String): String? = try {
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        while (buffer.size() <= MAX_CUSTOM_SOUND_BYTES) {
            val read = input.read(chunk)
            if (read < 0) break
            buffer.write(chunk, 0, read)
        }
        buffer.toByteArray()
    }
    if (bytes == null || bytes.isEmpty() || bytes.size > MAX_CUSTOM_SOUND_BYTES) null
    else {
        SettingsStore.customSoundFile(timerId).writeBytes(bytes)
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: "Custom sound"
    }
} catch (_: Exception) {
    null
}

private fun pickDateTime(context: Context, current: String, onPicked: (String) -> Unit) {
    val calendar = Calendar.getInstance()
    parseTargetMillis(current)?.let { calendar.timeInMillis = it } ?: calendar.add(Calendar.HOUR_OF_DAY, 1)
    DatePickerDialog(
        context, android.R.style.Theme_DeviceDefault_Dialog_Alert,
        { _, year, month, day ->
            TimePickerDialog(
                context, android.R.style.Theme_DeviceDefault_Dialog_Alert,
                { _, hour, minute ->
                    // The same local wall-clock form the web app's datetime-local field writes.
                    onPicked("%04d-%02d-%02dT%02d:%02d".format(year, month + 1, day, hour, minute))
                },
                calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE), AndroidDateFormat.is24HourFormat(context),
            ).show()
        },
        calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH), calendar.get(Calendar.DAY_OF_MONTH),
    ).apply { datePicker.minDate = System.currentTimeMillis() - 1000 }.show()
}

@Composable
private fun NumberField(label: String, value: Int, max: Int, modifier: Modifier, onChange: (Int) -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        T(label, size = 11.sp, color = C.MutedForeground)
        TextInput(
            if (value == 0) "" else value.toString(),
            { text -> onChange((text.filter(Char::isDigit).take(3).toIntOrNull() ?: 0).coerceIn(0, max)) },
            Modifier.fillMaxWidth(), placeholder = "0", keyboard = KeyboardType.Number, maxLength = 3, align = TextAlign.Center,
        )
    }
}

@Composable
fun TimerPanel(s: ClockSettings, short: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var soundTarget by remember { mutableStateOf<String?>(null) }
    val soundPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val id = soundTarget
        if (uri != null && id != null) scope.launch {
            val name = withContext(Dispatchers.IO) { saveCustomSound(context, uri, id) }
            if (name == null) Toasts.error("That sound could not be used. Choose an audio file under 5 MB.")
            else SettingsStore.updateTimer(id) { copy(alarmSound = "custom", customSoundName = name) }
        }
    }
    // One preview at a time, four seconds long.
    var preview by remember { mutableStateOf<Pair<String, Long>?>(null) }
    LaunchedEffect(preview) {
        val (id, stamp) = preview ?: return@LaunchedEffect
        val timer = SettingsStore.settings.timers.firstOrNull { it.id == id } ?: return@LaunchedEffect
        val stop = startAlarm(timer.alarmSound, SettingsStore.customSoundFile(id))
        try {
            delay(4000)
        } finally {
            stop()
            if (preview?.second == stamp) preview = null
        }
    }

    var tab by remember { mutableStateOf("timers") }

    PanelShell(
        "Timers", "Count down to what comes next.", short, onClose,
        footer = {
            if (tab == "timers") UiButton(
                {
                    SettingsStore.addTimer()
                    TimerEngine.sync(SettingsStore.settings.timers)
                },
                icon = Lucide.Plus, label = "Add timer",
            )
        },
    ) {
        Segments(listOf("timers" to "My timers", "screen" to "Full screen"), tab, { tab = it })
        if (tab == "screen") {
            TimerScreenSettings(s)
            return@PanelShell
        }
        if (s.timers.isEmpty()) Column(
            Modifier.fillMaxWidth().padding(vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Lucide.Timer, size = 28.dp, tint = C.MutedForeground)
            T("Make time for one thing.", size = 15.sp, weight = FontWeight.Medium)
            Note("Add a timer to count down a duration or towards a date.")
        }
        for (timer in s.timers) key(timer.id) {
            TimerCard(
                timer,
                previewing = preview?.first == timer.id,
                onPreview = { preview = if (preview?.first == timer.id) null else timer.id to System.currentTimeMillis() },
                onPickSound = {
                    soundTarget = timer.id
                    soundPicker.launch("audio/*")
                },
            )
        }
    }
}

@Composable
private fun TimerScreenSettings(s: ClockSettings) {
    fun edit(change: ClockSettings.() -> ClockSettings) = SettingsStore.update(change)
    Section("Full-screen timer", "Swipe left on the clock to see a running timer across the whole screen, and right to go back.") {
        Toggle("Full-screen timers", s.timerScreen, { edit { copy(timerScreen = it) } })
        if (!s.timerScreen) return@Section
        Segments(
            listOf("all" to "All active", "next" to "Ends first"), s.timerScreenWhich,
            { edit { copy(timerScreenWhich = it) } }, "Timers to show",
        )
        Toggle(
            "Open when a timer starts", s.timerScreenAutoOpen, { edit { copy(timerScreenAutoOpen = it) } },
            "Jumps to the new timer, also after a voice command.",
        )
        Toggle(
            "Hide these timers on the clock", s.timerScreenHideOnClock, { edit { copy(timerScreenHideOnClock = it) } },
            "Keeps the clock clean while a timer has a screen of its own.",
        )
    }
    if (!s.timerScreen) return
    Section("Auto-scroll", "Shows the clock and the timers in turn. It waits while a panel is open, an alarm rings or you are speaking.") {
        Toggle("Auto-scroll", s.timerCarousel, { edit { copy(timerCarousel = it) } })
        if (s.timerCarousel) {
            Range("Clock", s.timerCarouselClockSeconds, { edit { copy(timerCarouselClockSeconds = it) } }, 2.0, 60.0, 1.0, suffix = " s")
            Range("Each timer", s.timerCarouselTimerSeconds, { edit { copy(timerCarouselTimerSeconds = it) } }, 2.0, 60.0, 1.0, suffix = " s")
        }
        Segments(
            listOf("slide" to "Slide", "fade" to "Fade", "none" to "None"), s.timerScreenTransition,
            { edit { copy(timerScreenTransition = it) } }, "Transition",
        )
    }
    Section("Look", "Font, color and digit animation come from the clock.") {
        Toggle("Show the name", s.timerScreenLabel, { edit { copy(timerScreenLabel = it) } })
        if (s.timerScreenLabel) Segments(
            listOf("top" to "Above", "bottom" to "Below"), s.timerScreenLabelPosition,
            { edit { copy(timerScreenLabelPosition = it) } }, "Name position",
        )
        Toggle("Show the time of day", s.timerScreenClock, { edit { copy(timerScreenClock = it) } }, "A small clock on the other side of the timer.")
        if (s.timerScreenLabel || s.timerScreenClock)
            Range("Text size", s.timerScreenLabelSize, { edit { copy(timerScreenLabelSize = it) } }, 10.0, 60.0)
        Toggle("Progress bar", s.timerScreenProgress, { edit { copy(timerScreenProgress = it) } }, "For timers with a duration.")
        Toggle("Hide empty hours", s.timerScreenTrimHours, { edit { copy(timerScreenTrimHours = it) } }, "04:59 instead of 00:04:59, so the digits are larger.")
    }
}

@Composable
private fun TimerCard(timer: TimerConfig, previewing: Boolean, onPreview: () -> Unit, onPickSound: () -> Unit) {
    val context = LocalContext.current
    val state = TimerEngine.state(timer.id)
    fun edit(change: TimerConfig.() -> TimerConfig) = SettingsStore.updateTimer(timer.id, change)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(C.Muted.copy(alpha = 0.6f))
            .border(1.dp, C.Border, RoundedCornerShape(13.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextInput(timer.label, { edit { copy(label = it) } }, Modifier.weight(1f), placeholder = "Timer name", maxLength = 80)
            UiButton({ SettingsStore.removeTimer(timer.id) }, kind = ButtonKind.Danger, icon = Lucide.Trash2)
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                formatMs(state.remainingMs, timer.showSeconds),
                style = TextStyle(
                    color = if (state.isExpired) C.Danger else C.Foreground, fontSize = 34.sp,
                    fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum",
                ),
            )
            T(
                if (state.isExpired) "Time is up" else if (state.isRunning) "Running" else "Ready when you are",
                size = 11.sp, color = if (state.isExpired) C.Danger else C.MutedForeground,
            )
        }
        Segments(
            listOf("duration" to "Duration", "datetime" to "Date & time"), timer.inputMode, { edit { copy(inputMode = it) } },
        )
        if (timer.inputMode == "duration") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField("Hours", timer.hours, 99, Modifier.weight(1f)) { edit { copy(hours = it) } }
                NumberField("Minutes", timer.minutes, 59, Modifier.weight(1f)) { edit { copy(minutes = it) } }
                NumberField("Seconds", timer.seconds, 59, Modifier.weight(1f)) { edit { copy(seconds = it) } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                UiButton(
                    {
                        // Make sure a duration typed a moment ago is the one that starts.
                        TimerEngine.sync(SettingsStore.settings.timers)
                        if (state.isRunning) TimerEngine.pause(timer.id) else TimerEngine.play(timer.id)
                    },
                    Modifier.weight(1f), kind = ButtonKind.Primary, enabled = state.isRunning || timer.durationMs > 0,
                    icon = if (state.isRunning) Lucide.Pause else Lucide.Play, label = if (state.isRunning) "Pause" else "Start",
                )
                UiButton({ TimerEngine.reset(timer.id) }, icon = Lucide.RotateCcw, label = "Reset")
            }
        } else {
            val target = parseTargetMillis(timer.targetDatetime)
            UiButton(
                { pickDateTime(context, timer.targetDatetime) { picked -> edit { copy(targetDatetime = picked) } } },
                Modifier.fillMaxWidth(),
                label = target?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) }
                    ?: "Choose a date and time",
            )
            if (timer.targetDatetime.isNotEmpty())
                UiButton({ edit { copy(targetDatetime = "") } }, kind = ButtonKind.Ghost, icon = Lucide.X, label = "Clear target")
        }
        Segments(
            listOf("top" to "Above clock", "bottom" to "Below clock", "floating" to "Floating"), timer.displayPosition,
            { edit { copy(displayPosition = it) } }, "Show timer",
        )
        if (timer.displayPosition == "floating") Toggle("Use clock font", timer.useClockFont, { edit { copy(useClockFont = it) } })
        Toggle("Show seconds", timer.showSeconds, { edit { copy(showSeconds = it) } })
        Toggle("Auto-delete when done", timer.autoDelete, { edit { copy(autoDelete = it) } })
        Segments(
            ALARM_SOUND_OPTIONS, timer.alarmSound,
            { sound -> if (sound == "custom" && timer.customSoundName.isEmpty()) onPickSound() else edit { copy(alarmSound = sound) } },
            "When time is up", columns = 3,
        )
        if (timer.alarmSound == "custom") Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Lucide.Music, tint = C.MutedForeground)
            T(timer.customSoundName.ifEmpty { "No file chosen" }, Modifier.weight(1f), size = 12.sp, color = C.MutedForeground, maxLines = 1)
            UiButton(onPickSound, icon = Lucide.Upload, label = "Choose")
        }
        if (timer.alarmSound != "none") UiButton(
            onPreview, kind = ButtonKind.Ghost,
            icon = if (previewing) Lucide.Square else Lucide.Play, label = if (previewing) "Stop preview" else "Preview sound",
        )
        Toggle("Flash the screen", timer.flashOnExpire, { edit { copy(flashOnExpire = it) } }, "Blinks black and white until you tap.")
    }
}
