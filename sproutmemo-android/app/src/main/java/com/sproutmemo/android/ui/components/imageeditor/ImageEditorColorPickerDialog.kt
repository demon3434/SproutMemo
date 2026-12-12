package com.sproutmemo.android.ui.components.imageeditor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.sproutmemo.android.ui.theme.LocalAppColors
import android.graphics.Color as AndroidColor

@Composable
internal fun ImageEditorColorPickerDialog(
    initialColorArgb: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    val colors = LocalAppColors.current
    val initialHsv = remember(initialColorArgb) {
        FloatArray(3).also { AndroidColor.colorToHSV(initialColorArgb, it) }
    }
    var hue by remember(initialColorArgb) { mutableFloatStateOf(initialHsv[0]) }
    var sat by remember(initialColorArgb) { mutableFloatStateOf(initialHsv[1]) }
    var value by remember(initialColorArgb) { mutableFloatStateOf(initialHsv[2]) }

    val selectedArgb = AndroidColor.HSVToColor(floatArrayOf(hue, sat, value))
    val pureHueColor = Color(AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f)))
    val hexText = remember(selectedArgb) { String.format("#%06X", selectedArgb and 0xFFFFFF) }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            colors = CardDefaults.cardColors(containerColor = colors.cardBg),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth().padding(6.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color(selectedArgb))
                            .border(1.5.dp, colors.edge, CircleShape)
                    )
                    Text(
                        text = "自定义颜色",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = hexText,
                        fontSize = 12.sp,
                        color = colors.textSecondary,
                        fontWeight = FontWeight.Medium
                    )
                }

                // 2D Saturation & Value panel
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, colors.rule, RoundedCornerShape(12.dp))
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                sat = (down.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                value = 1f - (down.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                                down.consume()
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) {
                                        ch.consume()
                                        break
                                    }
                                    sat = (ch.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    value = 1f - (ch.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                                    ch.consume()
                                }
                            }
                        }
                ) {
                    drawRect(brush = Brush.horizontalGradient(listOf(Color.White, pureHueColor)))
                    drawRect(brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                    val cx = sat * size.width
                    val cy = (1f - value) * size.height
                    drawCircle(Color.Black.copy(alpha = 0.45f), radius = 9.dp.toPx(), center = Offset(cx, cy), style = Stroke(3.dp.toPx()))
                    drawCircle(Color.White, radius = 9.dp.toPx(), center = Offset(cx, cy), style = Stroke(2.dp.toPx()))
                }

                // Hue spectrum bar
                val rainbow = remember {
                    listOf(
                        Color.Red, Color.Yellow, Color.Green,
                        Color.Cyan, Color.Blue, Color.Magenta, Color.Red
                    )
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, colors.rule, RoundedCornerShape(12.dp))
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                hue = (down.position.x / size.width.toFloat()).coerceIn(0f, 1f) * 360f
                                down.consume()
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) {
                                        ch.consume()
                                        break
                                    }
                                    hue = (ch.position.x / size.width.toFloat()).coerceIn(0f, 1f) * 360f
                                    ch.consume()
                                }
                            }
                        }
                ) {
                    drawRect(brush = Brush.horizontalGradient(rainbow))
                    val hx = (hue / 360f).coerceIn(0f, 1f) * size.width
                    drawCircle(Color.Black.copy(alpha = 0.4f), radius = 10.dp.toPx(), center = Offset(hx, size.height / 2f), style = Stroke(3.dp.toPx()))
                    drawCircle(Color.White, radius = 9.dp.toPx(), center = Offset(hx, size.height / 2f), style = Stroke(2.5.dp.toPx()))
                }

                // Extended quick color grid (8 cols x 3 rows)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    EditorPalette.extendedColors.chunked(8).forEach { rowColors ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            rowColors.forEach { argb ->
                                val isChosen = selectedArgb == argb
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(Color(argb))
                                        .border(
                                            width = if (isChosen) 2.5.dp else 1.dp,
                                            color = if (isChosen) colors.neonBlue else colors.edge,
                                            shape = CircleShape
                                        )
                                        .clickable {
                                            val hsv = FloatArray(3)
                                            AndroidColor.colorToHSV(argb, hsv)
                                            hue = hsv[0]
                                            sat = hsv[1]
                                            value = hsv[2]
                                        }
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("取消", color = colors.textSecondary)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { onConfirm(selectedArgb) },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.neonBlue)
                    ) {
                        Text("使用颜色", color = Color.White)
                    }
                }
            }
        }
    }
}

