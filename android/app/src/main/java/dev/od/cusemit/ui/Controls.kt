package dev.od.cusemit.ui

import android.app.AlertDialog
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt
import kotlin.math.roundToLong



fun Modifier.tap(enabled: Boolean = true, onClick: () -> Unit): Modifier =
    clickable(interactionSource = null, indication = null, enabled = enabled, onClick = onClick)

enum class ButtonKind { Default, Primary, Ghost, Danger }

@Composable
fun UiButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Default,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    label: String? = null,
    minHeight: Dp = 38.dp,
) {
    val background = when (kind) {
        ButtonKind.Primary -> C.Primary
        ButtonKind.Ghost -> Color.Transparent
        else -> C.Muted
    }
    val content = when (kind) {
        ButtonKind.Primary -> C.PrimaryForeground
        ButtonKind.Danger -> C.Danger
        else -> C.Foreground
    }
    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .defaultMinSize(minHeight = minHeight)
            .clip(RoundedCornerShape(9.dp))
            .background(background)
            .then(if (kind == ButtonKind.Default || kind == ButtonKind.Danger) Modifier.border(1.dp, C.Border, RoundedCornerShape(9.dp)) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (label == null) 9.dp else 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, size = 15.dp, tint = content)
        if (label != null) T(label, color = content, weight = FontWeight.Medium, maxLines = 2, align = TextAlign.Center)
    }
}

@Composable
fun TextInput(
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    password: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    maxLength: Int = 200,
    align: TextAlign = TextAlign.Start,
) {
    BasicTextField(
        value = value,
        onValueChange = { if (it.length <= maxLength) onChange(it.replace("\n", "")) },
        singleLine = true,
        textStyle = TextStyle(color = C.Foreground, fontSize = 14.sp, textAlign = align),
        cursorBrush = SolidColor(C.Primary),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard),
        modifier = modifier
            .defaultMinSize(minHeight = 38.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(C.Input)
            .border(1.dp, C.Border, RoundedCornerShape(9.dp)),
        decorationBox = { inner ->
            Box(Modifier.padding(horizontal = 11.dp, vertical = 9.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) T(placeholder, size = 14.sp, color = C.MutedForeground, maxLines = 1, modifier = Modifier.fillMaxWidth(), align = align)
                inner()
            }
        },
    )
}

@Composable
fun Switch(checked: Boolean, enabled: Boolean = true) {
    val position by animateFloatAsState(if (checked) 1f else 0f, label = "switch")
    Box(
        Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .size(38.dp, 22.dp)
            .clip(CircleShape)
            .background(if (checked) C.Primary else C.SwitchOff),
    ) {
        Box(
            Modifier
                .offset(x = 3.dp + 16.dp * position, y = 3.dp)
                .size(16.dp)
                .clip(CircleShape)
                .background(if (checked) C.PrimaryForeground else C.Thumb),
        )
    }
}

@Composable
fun Toggle(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    description: String? = null,
    enabled: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().tap(enabled) { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            T(label)
            if (description != null) T(description, size = 11.sp, color = C.MutedForeground, lineHeight = 15.sp)
        }
        Switch(checked, enabled)
    }
}

fun formatNumber(value: Double, decimals: Int): String =
    if (decimals == 0) value.roundToLong().toString() else "%.${decimals}f".format(java.util.Locale.US, value)

/** A labelled slider that snaps to [step], like the web app's range row. */
@Composable
fun Range(
    label: String,
    value: Double,
    onChange: (Double) -> Unit,
    min: Double,
    max: Double,
    step: Double = 1.0,
    suffix: String = "",
    display: ((Double) -> String)? = null,
) {
    val decimals = when {
        step >= 1 -> 0
        step >= 0.1 -> 1
        else -> 2
    }
    val current by rememberUpdatedState(onChange)
    var width by remember { mutableIntStateOf(1) }
    val thumb = with(LocalDensity.current) { 18.dp.toPx() }
    fun at(x: Float) {
        val fraction = ((x - thumb / 2) / (width - thumb).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val raw = min + fraction * (max - min)
        val snapped = (min + ((raw - min) / step).roundToLong() * step).coerceIn(min, max)
        // Avoid 0.30000000000000004 reaching storage and sync.
        current(formatNumber(snapped, 4).toDouble())
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            T(label, modifier = Modifier.weight(1f))
            T(display?.invoke(value) ?: (formatNumber(value, decimals) + suffix), color = C.MutedForeground)
        }
        val fraction = ((value - min) / (max - min)).coerceIn(0.0, 1.0).toFloat()
        Box(
            Modifier
                .fillMaxWidth()
                .height(30.dp)
                .onSizeChanged { width = it.width }
                .pointerInput(min, max, step) { detectTapGestures { at(it.x) } }
                .pointerInput(min, max, step) {
                    detectHorizontalDragGestures(onDragStart = { at(it.x) }) { change, _ ->
                        change.consume()
                        at(change.position.x)
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(C.SliderTrack))
            Box(Modifier.fillMaxWidth(fraction).height(4.dp).clip(CircleShape).background(C.Primary))
            Box(
                Modifier
                    .offset { androidx.compose.ui.unit.IntOffset(((width - thumb) * fraction).roundToInt(), 0) }
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(C.Thumb),
            )
        }
    }
}

@Composable
fun Segments(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    label: String? = null,
    columns: Int = options.size,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label != null) T(label)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.Segments).padding(3.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            for (row in options.chunked(columns.coerceAtLeast(1))) Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for ((value, text) in row) {
                    val active = value == selected
                    Box(
                        Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) C.SegmentSelected else Color.Transparent)
                            .clickable { onSelect(value) }
                            .padding(horizontal = 6.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        T(
                            text, size = 12.sp, align = TextAlign.Center, maxLines = 2,
                            color = if (active) C.Foreground else C.MutedForeground,
                            weight = if (active) FontWeight.Medium else FontWeight.Normal,
                        )
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun Section(title: String, description: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            T(title.uppercase(), size = 10.sp, color = C.MutedForeground, weight = FontWeight.SemiBold, letterSpacing = 1.1.sp)
            if (description != null) Note(description)
        }
        content()
    }
}

@Composable
fun Note(text: String, color: Color = C.MutedForeground) {
    T(text, size = 12.sp, color = color, lineHeight = 17.sp)
}

@Composable
fun Divider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(C.Hairline))
}

@Composable
fun RowScope.Gap(width: Dp) = Spacer(Modifier.width(width))

fun confirm(context: Context, message: String, action: String, onConfirm: () -> Unit) {
    AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setMessage(message)
        .setPositiveButton(action) { _, _ -> onConfirm() }
        .setNegativeButton("Cancel", null)
        .show()
}
