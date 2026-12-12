package com.sproutmemo.android.ui.components.imageeditor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.theme.LocalAppColors

@Composable
internal fun ImageEditorTopBar(
    canUndo: Boolean,
    canRedo: Boolean,
    canResetToOriginal: Boolean,
    isExporting: Boolean,
    onCancel: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onResetToOriginal: () -> Unit,
    onDone: () -> Unit
) {
    val colors = LocalAppColors.current
    val pillBg = Color(0xFF262629)
    val pillBorder = Color.White.copy(alpha = 0.16f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.78f))
            .displayCutoutPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Left: pure-icon Cancel (×) + segmented Undo/Redo [↶ | ↷]
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(pillBg)
                    .border(0.8.dp, pillBorder, CircleShape)
                    .clickable(enabled = !isExporting, onClick = onCancel),
                contentAlignment = Alignment.Center
            ) {
                StationeryIcon(name = "close", size = 17.dp, tint = Color.White)
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .height(38.dp)
                    .clip(RoundedCornerShape(19.dp))
                    .background(pillBg)
                    .border(0.8.dp, pillBorder, RoundedCornerShape(19.dp))
            ) {
                Box(
                    modifier = Modifier
                        .width(42.dp)
                        .fillMaxHeight()
                        .clickable(enabled = canUndo && !isExporting, onClick = onUndo),
                    contentAlignment = Alignment.Center
                ) {
                    StationeryIcon(
                        name = "undo",
                        size = 17.dp,
                        tint = if (canUndo) Color.White else Color.White.copy(alpha = 0.34f)
                    )
                }
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(16.dp)
                        .background(Color.White.copy(alpha = 0.18f))
                )
                Box(
                    modifier = Modifier
                        .width(42.dp)
                        .fillMaxHeight()
                        .clickable(enabled = canRedo && !isExporting, onClick = onRedo),
                    contentAlignment = Alignment.Center
                ) {
                    StationeryIcon(
                        name = "redo",
                        size = 17.dp,
                        tint = if (canRedo) Color.White else Color.White.copy(alpha = 0.34f)
                    )
                }
            }
        }

        // Right: pure-icon Reset (↺) + highlighted Done (✓)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (canResetToOriginal) pillBg else Color(0xFF1A1A1D))
                    .border(
                        width = 0.8.dp,
                        color = if (canResetToOriginal) pillBorder else Color.White.copy(alpha = 0.08f),
                        shape = CircleShape
                    )
                    .clickable(enabled = canResetToOriginal && !isExporting, onClick = onResetToOriginal),
                contentAlignment = Alignment.Center
            ) {
                StationeryIcon(
                    name = "reset",
                    size = 17.dp,
                    tint = if (canResetToOriginal) Color.White else Color.White.copy(alpha = 0.3f)
                )
            }

            Box(
                modifier = Modifier
                    .width(48.dp)
                    .height(38.dp)
                    .clip(RoundedCornerShape(19.dp))
                    .background(colors.neonBlue)
                    .clickable(enabled = !isExporting, onClick = onDone),
                contentAlignment = Alignment.Center
            ) {
                if (isExporting) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    StationeryIcon(name = "check", size = 19.dp, tint = Color.White)
                }
            }
        }
    }
}

@Composable
internal fun ImageEditorBottomPanel(
    primaryCategory: EditorPrimaryCategory,
    activeTool: EditorTool,
    cropAspectRatio: CropAspectRatio?,
    drawColor: Int,
    redactColor: Int,
    textColor: Int,
    textStyle: TextBadgeStyle,
    strokeWeight: StrokeWeight,
    isBusy: Boolean,
    onSelectPrimaryCategory: (EditorPrimaryCategory) -> Unit,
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
    val colors = LocalAppColors.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.84f))
            .displayCutoutPadding()
            .padding(top = 8.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ImageEditorSecondaryBar(
            primaryCategory = primaryCategory,
            activeTool = activeTool,
            cropAspectRatio = cropAspectRatio,
            drawColor = drawColor,
            redactColor = redactColor,
            textColor = textColor,
            textStyle = textStyle,
            strokeWeight = strokeWeight,
            isBusy = isBusy,
            accentColor = colors.neonBlue,
            onSelectCropRatio = onSelectCropRatio,
            onRotateLeft = onRotateLeft,
            onRotateRight = onRotateRight,
            onFlipHorizontal = onFlipHorizontal,
            onFlipVertical = onFlipVertical,
            onSelectSubTool = onSelectSubTool,
            onSelectDrawColor = onSelectDrawColor,
            onSelectRedactColor = onSelectRedactColor,
            onSelectTextColor = onSelectTextColor,
            onSelectTextStyle = onSelectTextStyle,
            onSelectStrokeWeight = onSelectStrokeWeight,
            onOpenColorPicker = onOpenColorPicker,
            onQuickAddText = onQuickAddText
        )

        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color(0xFF1C1C1F))
                    .border(0.8.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(28.dp))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EditorPrimaryCategory.entries.forEach { category ->
                    PrimaryDockItem(
                        category = category,
                        selected = primaryCategory == category,
                        accentColor = colors.neonBlue,
                        onClick = { onSelectPrimaryCategory(category) }
                    )
                }
            }
        }
    }
}

@Composable
private fun PrimaryDockItem(
    category: EditorPrimaryCategory,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    val activeTint = if (selected) accentColor else Color.White.copy(alpha = 0.85f)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(22.dp))
            .background(if (selected) accentColor.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 6.dp)
    ) {
        StationeryIcon(name = category.iconName, size = 18.dp, tint = activeTint)
        Text(
            text = category.label,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) accentColor else Color.White.copy(alpha = 0.78f)
        )
    }
}
