package com.sproutmemo.android.ui.components.imageeditor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.ui.components.StationeryIcon

internal enum class ColorPickerTarget { DRAW, REDACT, TEXT }

@Composable
internal fun ImageEditorSecondaryBar(
    primaryCategory: EditorPrimaryCategory,
    activeTool: EditorTool,
    cropAspectRatio: CropAspectRatio?,
    drawColor: Int,
    redactColor: Int,
    textColor: Int,
    textStyle: TextBadgeStyle,
    strokeWeight: StrokeWeight,
    isBusy: Boolean,
    accentColor: Color,
    onSelectCropRatio: (CropAspectRatio) -> Unit,
    onRotateLeft: () -> Unit,
    onRotateRight: () -> Unit,
    onFlipHorizontal: () -> Unit,
    onFlipVertical: () -> Unit,
    onSelectSubTool: (EditorTool) -> Unit,
    onSelectDrawColor: (Int) -> Unit,
    onSelectRedactColor: (Int) -> Unit,
    onSelectTextColor: (Int) -> Unit,
    onSelectTextStyle: (TextBadgeStyle) -> Unit,
    onSelectStrokeWeight: (StrokeWeight) -> Unit,
    onOpenColorPicker: (ColorPickerTarget) -> Unit,
    onQuickAddText: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when (primaryCategory) {
                EditorPrimaryCategory.CROP -> {
                    CropAspectRatio.entries.forEach { ratio ->
                        CropRatioChip(
                            ratio = ratio,
                            selected = cropAspectRatio == ratio,
                            accentColor = accentColor,
                            onClick = { onSelectCropRatio(ratio) }
                        )
                    }
                }
                EditorPrimaryCategory.TRANSFORM -> {
                    CircularIconAction(iconName = "rotate-ccw", enabled = !isBusy, onClick = onRotateLeft)
                    CircularIconAction(iconName = "rotate-cw", enabled = !isBusy, onClick = onRotateRight)
                    CircularIconAction(iconName = "flip-horizontal", enabled = !isBusy, onClick = onFlipHorizontal)
                    CircularIconAction(iconName = "flip-vertical", enabled = !isBusy, onClick = onFlipVertical)
                }
                EditorPrimaryCategory.DOODLE -> {
                    ColorRowGroup(
                        presets = EditorPalette.drawColors,
                        selectedColor = drawColor,
                        onSelectColor = onSelectDrawColor,
                        onOpenPicker = { onOpenColorPicker(ColorPickerTarget.DRAW) }
                    )
                    BarDivider()
                    StrokeWeightGroup(
                        selected = strokeWeight,
                        accentColor = accentColor,
                        onSelect = onSelectStrokeWeight
                    )
                }
                EditorPrimaryCategory.REDACT -> {
                    SubToolIconButton(
                        iconName = "eraser",
                        selected = activeTool == EditorTool.REDACT_BRUSH,
                        accentColor = accentColor,
                        onClick = { onSelectSubTool(EditorTool.REDACT_BRUSH) }
                    )
                    SubToolIconButton(
                        iconName = "redact-box",
                        selected = activeTool == EditorTool.REDACT_BOX,
                        accentColor = accentColor,
                        onClick = { onSelectSubTool(EditorTool.REDACT_BOX) }
                    )
                    BarDivider()
                    ColorRowGroup(
                        presets = EditorPalette.redactColors,
                        selectedColor = redactColor,
                        onSelectColor = onSelectRedactColor,
                        onOpenPicker = { onOpenColorPicker(ColorPickerTarget.REDACT) }
                    )
                    if (activeTool == EditorTool.REDACT_BRUSH) {
                        BarDivider()
                        StrokeWeightGroup(
                            selected = strokeWeight,
                            accentColor = accentColor,
                            onSelect = onSelectStrokeWeight
                        )
                    }
                }
                EditorPrimaryCategory.SHAPE -> {
                    listOf(
                        EditorTool.RECT to "square",
                        EditorTool.OVAL to "circle",
                        EditorTool.LINE to "line",
                        EditorTool.ARROW to "arrow-up-right"
                    ).forEach { (shapeTool, iconName) ->
                        SubToolIconButton(
                            iconName = iconName,
                            selected = activeTool == shapeTool,
                            accentColor = accentColor,
                            onClick = { onSelectSubTool(shapeTool) }
                        )
                    }
                    BarDivider()
                    ColorRowGroup(
                        presets = EditorPalette.drawColors,
                        selectedColor = drawColor,
                        onSelectColor = onSelectDrawColor,
                        onOpenPicker = { onOpenColorPicker(ColorPickerTarget.DRAW) }
                    )
                    BarDivider()
                    StrokeWeightGroup(
                        selected = strokeWeight,
                        accentColor = accentColor,
                        onSelect = onSelectStrokeWeight
                    )
                }
                EditorPrimaryCategory.TEXT -> {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                            .clickable(onClick = onQuickAddText),
                        contentAlignment = Alignment.Center
                    ) {
                        StationeryIcon(name = "plus", size = 16.dp, tint = Color.White)
                    }
                    BarDivider()
                    ColorRowGroup(
                        presets = EditorPalette.drawColors,
                        selectedColor = textColor,
                        onSelectColor = onSelectTextColor,
                        onOpenPicker = { onOpenColorPicker(ColorPickerTarget.TEXT) }
                    )
                    BarDivider()
                    TextBadgeStyle.entries.forEach { style ->
                        TextStyleIconBadge(
                            style = style,
                            selected = textStyle == style,
                            accentColor = accentColor,
                            onClick = { onSelectTextStyle(style) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CropRatioChip(
    ratio: CropAspectRatio,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) accentColor else Color(0xFF262629))
            .border(
                width = 0.8.dp,
                color = if (selected) Color.White.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.14f),
                shape = RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Canvas(modifier = Modifier.size(13.dp)) {
            val w: Float
            val h: Float
            when {
                ratio.isSquare -> {
                    w = size.width * 0.78f
                    h = size.height * 0.78f
                }
                ratio.isPortrait -> {
                    h = size.height * 0.88f
                    w = h * ratio.ratio.coerceIn(0.48f, 0.85f)
                }
                else -> {
                    w = size.width * 0.88f
                    h = (w / ratio.ratio).coerceIn(size.height * 0.46f, size.height * 0.82f)
                }
            }
            drawRoundRect(
                color = Color.White,
                topLeft = Offset((size.width - w) / 2f, (size.height - h) / 2f),
                size = Size(w, h),
                cornerRadius = CornerRadius(2.dp.toPx()),
                style = Stroke(width = 1.4.dp.toPx())
            )
        }
        Text(
            text = ratio.label,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
private fun CircularIconAction(iconName: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Color(0xFF262629))
            .border(0.8.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        StationeryIcon(
            name = iconName,
            size = 18.dp,
            tint = if (enabled) Color.White else Color.White.copy(alpha = 0.35f)
        )
    }
}

@Composable
private fun SubToolIconButton(
    iconName: String,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(if (selected) accentColor else Color(0xFF262629))
            .border(
                width = 0.8.dp,
                color = if (selected) Color.White.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.14f),
                shape = CircleShape
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        StationeryIcon(name = iconName, size = 16.dp, tint = Color.White)
    }
}

@Composable
private fun ColorRowGroup(
    presets: List<Int>,
    selectedColor: Int,
    onSelectColor: (Int) -> Unit,
    onOpenPicker: () -> Unit
) {
    presets.forEach { argb ->
        SecondaryColorDot(
            colorArgb = argb,
            selected = selectedColor == argb,
            onClick = { onSelectColor(argb) }
        )
    }
    if (selectedColor !in presets) {
        SecondaryColorDot(
            colorArgb = selectedColor,
            selected = true,
            onClick = onOpenPicker
        )
    }
    val rainbowRing = Brush.sweepGradient(
        listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
    )
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(Color(0xFF262629))
            .border(1.8.dp, rainbowRing, CircleShape)
            .clickable(onClick = onOpenPicker),
        contentAlignment = Alignment.Center
    ) {
        StationeryIcon(name = "palette", size = 13.dp, tint = Color.White)
    }
}

@Composable
private fun SecondaryColorDot(colorArgb: Int, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(if (selected) 24.dp else 20.dp)
            .clip(CircleShape)
            .background(Color(colorArgb))
            .border(
                width = if (selected) 2.5.dp else 1.dp,
                color = if (selected) Color.White else Color.White.copy(alpha = 0.45f),
                shape = CircleShape
            )
            .clickable(onClick = onClick)
    )
}

@Composable
private fun StrokeWeightGroup(
    selected: StrokeWeight,
    accentColor: Color,
    onSelect: (StrokeWeight) -> Unit
) {
    listOf(
        StrokeWeight.THIN to 5.dp,
        StrokeWeight.MEDIUM to 9.dp,
        StrokeWeight.THICK to 13.dp
    ).forEach { (weight, dotSize: Dp) ->
        val isSel = selected == weight
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(if (isSel) accentColor.copy(alpha = 0.35f) else Color(0xFF262629))
                .border(
                    width = if (isSel) 1.2.dp else 0.8.dp,
                    color = if (isSel) accentColor else Color.White.copy(alpha = 0.14f),
                    shape = CircleShape
                )
                .clickable { onSelect(weight) },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(dotSize)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

@Composable
private fun TextStyleIconBadge(
    style: TextBadgeStyle,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    val bgColor = when (style) {
        TextBadgeStyle.OUTLINE -> Color(0xFF262629)
        TextBadgeStyle.LIGHT_PILL -> Color(0xFFFAF6EE)
        TextBadgeStyle.DARK_PILL -> Color(0xFF18181B)
    }
    val textColor = when (style) {
        TextBadgeStyle.LIGHT_PILL -> Color(0xFF1F2937)
        else -> Color.White
    }
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) accentColor else Color.White.copy(alpha = 0.35f),
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "A",
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            color = textColor
        )
    }
}

@Composable
private fun BarDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(18.dp)
            .background(Color.White.copy(alpha = 0.18f))
    )
}

