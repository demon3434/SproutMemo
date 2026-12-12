package com.sproutmemo.android.ui.components.imageeditor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.sproutmemo.android.ui.components.ConfigureDialogImeResize
import com.sproutmemo.android.ui.components.SproutOutlinedTextField
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.theme.LocalAppColors
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImageEditorTextDialog(
    initialItem: ImageAnnotation.TextItem?,
    defaultColorArgb: Int,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)?,
    onConfirm: (text: String, colorArgb: Int, fontSizeRatio: Float, style: TextBadgeStyle) -> Unit
) {
    val colors = LocalAppColors.current
    var text by remember(initialItem) { mutableStateOf(initialItem?.text ?: "") }
    var colorArgb by remember(initialItem) { mutableIntStateOf(initialItem?.colorArgb ?: defaultColorArgb) }
    var fontSizeRatio by remember(initialItem) {
        mutableFloatStateOf(initialItem?.fontSizeRatio ?: TextScaleBounds.DEFAULT_RATIO)
    }
    var badgeStyle by remember(initialItem) {
        mutableStateOf(initialItem?.style ?: TextBadgeStyle.LIGHT_PILL)
    }
    var showMoreColors by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        ConfigureDialogImeResize()
        Card(
            colors = CardDefaults.cardColors(containerColor = colors.cardBg),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().imePadding().padding(8.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (initialItem == null) "添加文字标注" else "编辑文字标注",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )

                SproutOutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("输入题号、考点或提示（支持换行）...") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("颜色", fontSize = 13.sp, color = colors.textSecondary, fontWeight = FontWeight.Bold)
                    EditorPalette.drawColors.forEach { argb ->
                        DialogColorDot(
                            colorArgb = argb,
                            selected = colorArgb == argb,
                            accent = colors.neonBlue,
                            edge = colors.edge,
                            onClick = { colorArgb = argb }
                        )
                    }
                    if (colorArgb !in EditorPalette.drawColors) {
                        DialogColorDot(
                            colorArgb = colorArgb,
                            selected = true,
                            accent = colors.neonBlue,
                            edge = colors.edge,
                            onClick = { showMoreColors = true }
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(colors.paper3)
                            .border(1.dp, colors.edge, CircleShape)
                            .clickable { showMoreColors = true },
                        contentAlignment = Alignment.Center
                    ) {
                        StationeryIcon(name = "palette", size = 14.dp, tint = colors.textPrimary)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("字号", fontSize = 13.sp, color = colors.textSecondary, fontWeight = FontWeight.Bold)
                        TextSizeLevel.entries.forEach { level ->
                            FilterChip(
                                selected = abs(fontSizeRatio - level.ratio) < 0.003f,
                                onClick = { fontSizeRatio = level.ratio },
                                label = { Text(level.label, fontSize = 12.sp) }
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = "画布可自由缩放",
                            fontSize = 11.sp,
                            color = colors.textSecondary
                        )
                    }
                    Slider(
                        value = fontSizeRatio,
                        onValueChange = { fontSizeRatio = TextScaleBounds.clamp(it) },
                        valueRange = TextScaleBounds.MIN_RATIO..TextScaleBounds.MAX_RATIO,
                        modifier = Modifier.fillMaxWidth().height(28.dp)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("底色", fontSize = 13.sp, color = colors.textSecondary, fontWeight = FontWeight.Bold)
                    TextBadgeStyle.entries.forEach { style ->
                        FilterChip(
                            selected = badgeStyle == style,
                            onClick = { badgeStyle = style },
                            label = { Text(style.label, fontSize = 12.sp) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onDelete != null) {
                        OutlinedButton(
                            onClick = onDelete,
                            border = BorderStroke(1.dp, colors.neonRed),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.neonRed)
                        ) {
                            Text("删除")
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) {
                        Text("取消", color = colors.textSecondary)
                    }
                    Button(
                        onClick = {
                            if (text.isNotBlank()) {
                                onConfirm(text.trim(), colorArgb, fontSizeRatio, badgeStyle)
                            }
                        },
                        enabled = text.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.neonBlue)
                    ) {
                        Text("确定", color = Color.White)
                    }
                }
            }
        }
    }

    if (showMoreColors) {
        ImageEditorColorPickerDialog(
            initialColorArgb = colorArgb,
            onDismiss = { showMoreColors = false },
            onConfirm = { picked ->
                colorArgb = picked
                showMoreColors = false
            }
        )
    }
}

@Composable
private fun DialogColorDot(
    colorArgb: Int,
    selected: Boolean,
    accent: Color,
    edge: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(if (selected) 24.dp else 20.dp)
            .clip(CircleShape)
            .background(Color(colorArgb))
            .border(
                width = if (selected) 2.2.dp else 1.dp,
                color = if (selected) accent else edge,
                shape = CircleShape
            )
            .clickable(onClick = onClick)
    )
}
