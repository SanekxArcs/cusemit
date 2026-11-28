package dev.od.cusemit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.od.cusemit.Toasts
import dev.od.cusemit.data.CURATED_FONTS
import dev.od.cusemit.data.ClockSettings
import dev.od.cusemit.data.Connectivity
import dev.od.cusemit.data.Fonts
import dev.od.cusemit.data.SettingsStore
import dev.od.cusemit.data.fontWeights
import dev.od.cusemit.data.isHexColor
import dev.od.cusemit.data.normalizeFont
import kotlinx.coroutines.launch
import kotlin.math.abs

// ── Colors ───────────────────────────────────────────────────────────────────

@Composable
private fun Swatch(color: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val parsed = parseCssColor(color)
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(7.dp))
            .background(parsed)
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) C.Primary else Color(0x26FFFFFF),
                RoundedCornerShape(7.dp),
            )
            .tap(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(Lucide.Check, size = 13.dp, tint = if (parsed.luminance() > 0.5f) Color.Black else Color.White)
    }
}

/** A collapsed row that opens into essentials, the Tailwind palette and saved colors. */
@Composable
fun ColorPicker(label: String, value: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val current = value.trim().lowercase()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(C.Input).border(1.dp, C.Border, RoundedCornerShape(11.dp)),
    ) {
        Row(
            Modifier.fillMaxWidth().tap { open = !open }.padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)).background(parseCssColor(value))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(7.dp)),
            )
            Column(Modifier.weight(1f)) {
                T(label)
                T(colorName(value), size = 11.sp, color = C.MutedForeground, maxLines = 1)
            }
            Icon(if (open) Lucide.ChevronDown else Lucide.ChevronRight, tint = C.MutedForeground)
        }
        if (!open) return@Column
        Column(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            T("Essentials", size = 11.sp, color = C.MutedForeground)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (hex in listOf("#000000", "#ffffff")) Swatch(hex, current == hex, Modifier.weight(1f)) { onChange(hex) }
                repeat(9) { Box(Modifier.weight(1f)) }
            }
            var family by remember {
                mutableStateOf(TAILWIND_PALETTE.firstOrNull { f -> f.shades.any { it.css == current } }?.name)
            }
            T("Palette", size = 11.sp, color = C.MutedForeground)
            for (row in TAILWIND_PALETTE.chunked(6)) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (item in row) Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (family == item.name) C.SegmentSelected else Color.Transparent)
                        .tap { family = if (family == item.name) null else item.name }
                        .padding(vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(Modifier.size(18.dp).clip(CircleShape).background(Color(item.shades[item.shades.size / 2].argb)))
                    T(item.name, size = 9.sp, color = C.MutedForeground, maxLines = 1)
                }
                repeat(6 - row.size) { Box(Modifier.weight(1f)) }
            }
            TAILWIND_PALETTE.firstOrNull { it.name == family }?.let { chosen ->
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (shade in chosen.shades) Swatch(shade.css, current == shade.css, Modifier.weight(1f)) { onChange(shade.css) }
                }
            }

            val saved = SettingsStore.settings.customColors
            if (saved.isNotEmpty()) {
                T("Your colors", size = 11.sp, color = C.MutedForeground)
                for (row in saved.chunked(8)) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (hex in row) Swatch(hex, current == hex, Modifier.weight(1f)) { onChange(hex) }
                    repeat(8 - row.size) { Box(Modifier.weight(1f)) }
                }
                if (current in saved) UiButton(
                    {
                        SettingsStore.update { copy(customColors = customColors - current) }
                    },
                    kind = ButtonKind.Ghost, icon = Lucide.Trash2, label = "Remove saved color",
                )
            }

            var draft by remember { mutableStateOf("") }
            var invalid by remember { mutableStateOf(false) }
            T("Add custom color", size = 11.sp, color = C.MutedForeground)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextInput(
                    draft, { draft = it; invalid = false }, Modifier.weight(1f), placeholder = "#A3E635", maxLength = 7,
                )
                UiButton(
                    {
                        val hex = draft.trim().let { if (it.startsWith("#")) it else "#$it" }.lowercase()
                        if (!isHexColor(hex)) invalid = true
                        else {
                            SettingsStore.update { copy(customColors = (customColors + hex).distinct()) }
                            onChange(hex)
                            draft = ""
                        }
                    },
                    icon = Lucide.Plus, label = "Add",
                )
            }
            if (invalid) Note("Use six hex digits, for example #A3E635.", C.Danger)
        }
    }
}

// ── Fonts ────────────────────────────────────────────────────────────────────

private fun curated(name: String) = CURATED_FONTS.any { it.label == name }

private fun selectFont(name: String) = SettingsStore.update {
    val weights = fontWeights(name)
    val weight = weights.minBy { abs(it - fontWeight) }
    // Curated fonts are stored the way the web app spells them ("Open+Sans").
    if (curated(name)) copy(fontFamily = name.replace(' ', '+'), customFontFamily = "", fontWeight = weight)
    else copy(customFontFamily = name, fontWeight = weight)
}

/** Browse, preview, add and keep Google Fonts. */
@Composable
fun FontBrowser(s: ClockSettings) {
    val scope = rememberCoroutineScope()
    val active = normalizeFont(s.activeFont)
    val collection = CURATED_FONTS.map { it.label }.filterNot { it in s.hiddenCuratedFonts.map(::normalizeFont) } +
        s.savedFonts.map(::normalizeFont).filterNot(::curated)
    val all = if (active in collection) collection else collection + active
    val typeface = Fonts.typeface(active, s.fontWeight)
    val status = Fonts.status[active]
    val saved = Fonts.isSaved(active)

    fun step(by: Int) {
        val index = all.indexOf(active)
        selectFont(all[((index + by) % all.size + all.size) % all.size])
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(C.Input).border(1.dp, C.Border, RoundedCornerShape(11.dp)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            UiButton({ step(-1) }, kind = ButtonKind.Ghost, icon = Lucide.ChevronLeft)
            BasicText(
                "12:48", Modifier.weight(1f),
                style = TextStyle(color = C.Foreground, fontSize = 40.sp, fontFamily = FontFamily(typeface), textAlign = TextAlign.Center),
                maxLines = 1,
            )
            UiButton({ step(1) }, kind = ButtonKind.Ghost, icon = Lucide.ChevronRight)
        }
        T(active, Modifier.fillMaxWidth(), weight = FontWeight.Medium, align = TextAlign.Center)
        T(
            when {
                status == "loading" -> "Loading from Google Fonts…"
                status == "error" && !Connectivity.online -> "You are offline and this font is not on the device yet."
                status == "error" -> "This font could not be loaded. Check the name and your connection."
                saved -> "Saved on this device for offline use"
                else -> "Loaded from Google Fonts"
            },
            Modifier.fillMaxWidth(), size = 11.sp, align = TextAlign.Center,
            color = if (status == "error") C.Danger else C.MutedForeground,
        )
        var saving by remember { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UiButton(
                {
                    saving = true
                    scope.launch {
                        val ok = Fonts.saveOffline(active)
                        saving = false
                        if (ok) {
                            if (!curated(active)) SettingsStore.update { copy(savedFonts = (savedFonts + active).distinct()) }
                        } else Toasts.error("Could not save $active. Check your connection and try again.")
                    }
                },
                Modifier.weight(1f), enabled = !saved && !saving,
                icon = if (saved) Lucide.Check else if (saving) Lucide.LoaderCircle else Lucide.Download,
                label = if (saved) "Saved" else if (saving) "Saving…" else "Save offline",
            )
            if (status == "error") UiButton({ Fonts.retry(active) }, icon = Lucide.RotateCcw, label = "Retry")
        }
    }

    var draft by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        T("Add font")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextInput(draft, { draft = it }, Modifier.weight(1f), placeholder = "Google Fonts family name", maxLength = 60)
            UiButton(
                {
                    val name = normalizeFont(draft)
                    if (name.isNotEmpty()) {
                        if (!curated(name)) SettingsStore.update { copy(savedFonts = (savedFonts + name).distinct()) }
                        else SettingsStore.update { copy(hiddenCuratedFonts = hiddenCuratedFonts.filterNot { normalizeFont(it) == name }) }
                        Fonts.retry(name)
                        selectFont(name)
                        draft = ""
                    }
                },
                enabled = draft.isNotBlank(), icon = Lucide.Plus, label = "Add",
            )
        }
        Note("Type the family name exactly as Google Fonts shows it, for example “DM Serif Display”.")
    }

    var filter by remember { mutableStateOf("all") }
    Segments(listOf("all" to "All fonts", "saved" to "Saved offline"), filter, { filter = it }, "Your collection")
    val shown = if (filter == "saved") all.filter { Fonts.isSaved(it) } else all
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(C.Input).border(1.dp, C.Border, RoundedCornerShape(11.dp)).padding(4.dp),
    ) {
        if (shown.isEmpty()) T(
            "Nothing saved yet. Open a font and choose Save offline.", Modifier.fillMaxWidth().padding(12.dp),
            size = 12.sp, color = C.MutedForeground, align = TextAlign.Center,
        )
        for (name in shown) Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(if (name == active) C.SegmentSelected else Color.Transparent)
                .tap { selectFont(name) }
                .padding(start = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            T(name, Modifier.weight(1f), maxLines = 1, color = if (name == active) C.Foreground else C.MutedForeground)
            if (Fonts.isSaved(name)) Icon(Lucide.Download, size = 13.dp, tint = C.Primary)
            if (name == active) Box(Modifier.height(34.dp).padding(end = 10.dp), contentAlignment = Alignment.Center) { Icon(Lucide.Check, tint = C.Primary) }
            else UiButton(
                {
                    Fonts.forget(name)
                    SettingsStore.update {
                        if (curated(name)) copy(hiddenCuratedFonts = (hiddenCuratedFonts + name).distinct())
                        else copy(savedFonts = savedFonts.filterNot { normalizeFont(it) == name })
                    }
                },
                kind = ButtonKind.Ghost, icon = Lucide.X, minHeight = 34.dp,
            )
        }
    }
    if (s.hiddenCuratedFonts.isNotEmpty()) UiButton(
        { SettingsStore.update { copy(hiddenCuratedFonts = emptyList()) } },
        Modifier.fillMaxWidth(), icon = Lucide.RotateCcw, label = "Restore hidden fonts",
    )
}
