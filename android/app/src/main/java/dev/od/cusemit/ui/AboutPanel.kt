package dev.od.cusemit.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.od.cusemit.BuildConfig
import dev.od.cusemit.Toasts
import dev.od.cusemit.data.SettingsStore
import dev.od.cusemit.data.SyncStore
import dev.od.cusemit.data.VoiceStore
import dev.od.cusemit.data.formatCode
import java.text.DateFormat
import java.util.Date

@Composable
private fun SyncSection() {
    val context = LocalContext.current
    Section("Sync", "Carry your look to another device, or to Cusemit in a browser, with a short code. Nothing syncs on its own: you choose when to upload and when to download.") {
        if (!SyncStore.isConfigured) {
            Note("Sync is unavailable in this build.")
            return@Section
        }
        val link = SyncStore.link
        val busy = SyncStore.busy
        if (link == null) {
            UiButton(
                { SyncStore.createCode() }, Modifier.fillMaxWidth(), kind = ButtonKind.Primary, enabled = busy == "idle",
                icon = Lucide.Cloud, label = if (busy == "creating") "Creating…" else "Create a sync code",
            )
            var code by remember { mutableStateOf("") }
            T("Already have a code?")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextInput(code, { code = it.uppercase() }, Modifier.weight(1f), placeholder = "ABCD-EFGH", keyboard = KeyboardType.Ascii, maxLength = 9)
                UiButton(
                    { SyncStore.connect(code) }, enabled = busy == "idle" && code.isNotBlank(),
                    icon = Lucide.CloudDownload, label = if (busy == "connecting") "Connecting…" else "Use code",
                )
            }
            Note("Using a code replaces the look on this device with the one stored under it. Positioning, timers, your background image and location stay on each device.")
        } else {
            // Reading settings and the key here keeps the "changes" line current.
            SettingsStore.settings
            VoiceStore.apiKey
            val changed = SyncStore.hasLocalChanges(SyncStore.currentPayload())
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(C.Muted).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                T(formatCode(link.code), Modifier.weight(1f), size = 20.sp, weight = FontWeight.SemiBold, letterSpacing = 2.sp)
                UiButton(
                    {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("Cusemit sync code", formatCode(link.code)))
                        Toasts.success("Sync code copied")
                    },
                    kind = ButtonKind.Ghost, icon = Lucide.Copy, label = "Copy",
                )
            }
            Note(
                (if (link.syncedAt > 0) "Last synced " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(link.syncedAt)) + ". " else "") +
                    if (changed) "This device has changes that are not uploaded." else "This device matches the last sync.",
            )
            if (SyncStore.conflict) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Lucide.TriangleAlert, tint = C.Danger)
                Note("Another device uploaded newer settings. Download them, or upload anyway to replace them.", C.Danger)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                UiButton(
                    { SyncStore.upload(force = SyncStore.conflict) }, Modifier.weight(1f),
                    kind = if (changed || SyncStore.conflict) ButtonKind.Primary else ButtonKind.Default,
                    enabled = busy == "idle" && (changed || SyncStore.conflict), icon = Lucide.CloudUpload,
                    label = when {
                        busy == "pushing" -> "Uploading…"
                        SyncStore.conflict -> "Upload anyway"
                        changed -> "Upload changes"
                        else -> "Nothing to upload"
                    },
                )
                UiButton(
                    {
                        if (changed) confirm(context, "Download settings? Changes on this device that were not uploaded will be replaced.", "Download") { SyncStore.download() }
                        else SyncStore.download()
                    },
                    Modifier.weight(1f), enabled = busy == "idle", icon = Lucide.CloudDownload,
                    label = if (busy == "pulling") "Downloading…" else "Download settings",
                )
            }
            UiButton(
                { confirm(context, "Stop using this sync code on this device? Your settings stay as they are.", "Disconnect") { SyncStore.disconnect() } },
                kind = ButtonKind.Ghost, icon = Lucide.Unlink, label = "Disconnect this device",
            )
        }
        SyncStore.error?.let { Note(it, C.Danger) }
    }
}

@Composable
fun AboutPanel() {
    val context = LocalContext.current
    Section("About") {
        Note("Cusemit is a fullscreen clock you shape to your space: type, color, background, brightness and timers, all saved on this device.")
        Note("The screen stays awake while the clock is open. For always-on use, AMOLED mode and Brightness keep the display gentle on the eyes and the panel.")
        Note("Voice timers work offline with a model you download, or online with your own Gemini API key. The wake phrase is always detected on the device; nothing is recorded until you start a command, and only Gemini sends it anywhere.")
        Note("Offline speech: sherpa-onnx (Apache 2.0) with NVIDIA NeMo FastConformer and Parakeet TDT models.")
        T("Made by Sanekx · Android ${BuildConfig.VERSION_NAME}", size = 11.sp, color = C.MutedForeground)
        UiButton(
            { openUrl(context, "https://github.com/SanekxArcs/cusemit") }, kind = ButtonKind.Default,
            icon = Lucide.ExternalLink, label = "View source",
        )
        UiButton(
            { openUrl(context, "https://pay.o-d.dev/?project=cusemit&lang=en") }, kind = ButtonKind.Default,
            icon = Lucide.ExternalLink, label = "Leave a tip",
        )
    }
    UpdateSection()
    SyncSection()
}
