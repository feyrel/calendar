package org.feyrel.calendar.ui.sheets

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.feyrel.calendar.R
import org.feyrel.calendar.ui.theme.AppAlertDialog
import org.feyrel.calendar.ui.theme.formatHexColor
import org.feyrel.calendar.ui.theme.parseHexColorArgb

private data class PickerColor(val hue: Float, val saturation: Float, val brightness: Float) {
    fun toArgb(): Long =
        AndroidColor.HSVToColor(floatArrayOf(hue, saturation, brightness)).toLong() and 0xFFFFFFFFL

    companion object {
        fun fromArgb(argb: Long): PickerColor {
            val hsv = FloatArray(3)
            AndroidColor.colorToHSV(argb.toInt(), hsv)
            return PickerColor(hsv[0], hsv[1], hsv[2])
        }
    }
}

@Composable
internal fun CustomColorPicker(
    title: String,
    initialArgb: Long,
    onSelect: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var color by remember(initialArgb) { mutableStateOf(PickerColor.fromArgb(initialArgb)) }
    var hex by remember(initialArgb) { mutableStateOf(formatHexColor(initialArgb)) }
    val shape = RoundedCornerShape(8.dp)
    val outline = MaterialTheme.colorScheme.outline

    fun update(next: PickerColor) {
        color = next
        hex = formatHexColor(next.toArgb())
    }

    val validArgb = parseHexColorArgb(hex)
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val previewCd = stringResource(R.string.color_preview_cd, formatHexColor(color.toArgb()))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .background(Color(color.toArgb()), shape)
                        .border(1.dp, outline, shape)
                        .semantics { contentDescription = previewCd },
                )
                SaturationBrightnessPad(color, onChange = ::update)
                ColorChannel(stringResource(R.string.color_hue), color.hue, 0f..359f) { update(color.copy(hue = it)) }
                ColorChannel(stringResource(R.string.color_saturation), color.saturation, 0f..1f) { update(color.copy(saturation = it)) }
                ColorChannel(stringResource(R.string.color_brightness), color.brightness, 0f..1f) { update(color.copy(brightness = it)) }
                OutlinedTextField(
                    value = hex,
                    onValueChange = { input ->
                        hex = input
                        parseHexColorArgb(input)?.let { color = PickerColor.fromArgb(it) }
                    },
                    label = { Text(stringResource(R.string.color_hex_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = validArgb != null,
                onClick = {
                    validArgb?.let(onSelect)
                    onDismiss()
                },
            ) { Text(stringResource(R.string.color_use)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ColorChannel(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Text(label, style = MaterialTheme.typography.labelMedium)
    Slider(
        value = value,
        onValueChange = onChange,
        valueRange = range,
        modifier = Modifier.semantics { contentDescription = label },
    )
}

@Composable
private fun SaturationBrightnessPad(color: PickerColor, onChange: (PickerColor) -> Unit) {
    val latestColor by rememberUpdatedState(color)
    val latestOnChange by rememberUpdatedState(onChange)
    val shape = RoundedCornerShape(8.dp)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(132.dp)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .pointerInput(Unit) {
                fun select(position: Offset) {
                    latestOnChange(
                        latestColor.copy(
                            saturation = (position.x / size.width).coerceIn(0f, 1f),
                            brightness = (1f - position.y / size.height).coerceIn(0f, 1f),
                        ),
                    )
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    select(down.position)
                    down.consume()
                    drag(down.id) { change ->
                        select(change.position)
                        change.consume()
                    }
                }
            },
    ) {
        drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(color.hue, 1f, 1f))))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        val indicatorRadius = 6.dp.toPx()
        if (size.minDimension < 2 * indicatorRadius) return@Canvas
        val center = Offset(
            (size.width * color.saturation).coerceIn(indicatorRadius, size.width - indicatorRadius),
            (size.height * (1f - color.brightness)).coerceIn(indicatorRadius, size.height - indicatorRadius),
        )
        drawCircle(Color.Black, indicatorRadius, center)
        drawCircle(Color.White, indicatorRadius - 2.dp.toPx(), center)
        drawCircle(Color(color.toArgb()), indicatorRadius - 4.dp.toPx(), center)
    }
}
