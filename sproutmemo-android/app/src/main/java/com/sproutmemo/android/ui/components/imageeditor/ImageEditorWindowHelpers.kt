package com.sproutmemo.android.ui.components.imageeditor

import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.sproutmemo.android.ui.theme.LocalAppColors

@Composable
internal fun ConfigureImmersiveEditorWindow() {
    val view = LocalView.current
    val dialogWindow = (view.parent as? DialogWindowProvider)?.window

    SideEffect {
        dialogWindow?.let { win ->
            WindowCompat.setDecorFitsSystemWindows(win, false)
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            win.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                win.attributes = win.attributes.apply {
                    layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
            }
            win.setDimAmount(0f)
            win.setBackgroundDrawable(ColorDrawable(android.graphics.Color.BLACK))
            val controller = WindowCompat.getInsetsController(win, view)
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    DisposableEffect(dialogWindow) {
        onDispose {
            dialogWindow?.let { win ->
                WindowCompat.getInsetsController(win, view).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

@Composable
internal fun EditorConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    confirmColor: Color,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val colors = LocalAppColors.current
    Dialog(onDismissRequest = onDismiss) {
        Card(
            colors = CardDefaults.cardColors(containerColor = colors.cardBg),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                Spacer(modifier = Modifier.height(10.dp))
                Text(message, fontSize = 14.sp, color = colors.textSecondary)
                Spacer(modifier = Modifier.height(18.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        border = BorderStroke(1.dp, colors.edge),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textPrimary)
                    ) {
                        Text("取消")
                    }
                    Button(
                        onClick = onConfirm,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = confirmColor)
                    ) {
                        Text(confirmText, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
internal fun EditorActionConfirmModals(
    showCancelConfirm: Boolean,
    showDoneConfirm: Boolean,
    showResetConfirm: Boolean,
    onDismissCancel: () -> Unit,
    onConfirmCancel: () -> Unit,
    onDismissDone: () -> Unit,
    onConfirmDone: () -> Unit,
    onDismissReset: () -> Unit,
    onConfirmReset: () -> Unit
) {
    val colors = LocalAppColors.current
    if (showCancelConfirm) {
        EditorConfirmDialog(
            title = "退出图片编辑",
            message = "确定取消本次编辑并退出吗？未完成的修改不会被保存。",
            confirmText = "确认取消",
            confirmColor = colors.neonRed,
            onDismiss = onDismissCancel,
            onConfirm = onConfirmCancel
        )
    }
    if (showDoneConfirm) {
        EditorConfirmDialog(
            title = "保存编辑结果",
            message = "确定完成并保存当前的裁剪与标注修改吗？",
            confirmText = "确认完成",
            confirmColor = colors.neonBlue,
            onDismiss = onDismissDone,
            onConfirm = onConfirmDone
        )
    }
    if (showResetConfirm) {
        EditorConfirmDialog(
            title = "还原原图",
            message = "确定撤销全部编辑步骤，恢复至最初原图吗？",
            confirmText = "确认还原",
            confirmColor = colors.neonAmber,
            onDismiss = onDismissReset,
            onConfirm = onConfirmReset
        )
    }
}

@Composable
internal fun EditorTextAndColorModals(
    editingItem: ImageAnnotation.TextItem?,
    newPoint: NormPoint?,
    colorPickerTarget: ColorPickerTarget?,
    selectedDrawColor: Int,
    selectedRedactColor: Int,
    selectedTextColor: Int,
    selectedTextItem: ImageAnnotation.TextItem?,
    onDismissText: () -> Unit,
    onDeleteText: (ImageAnnotation.TextItem) -> Unit,
    onConfirmEditText: (ImageAnnotation.TextItem, String, Int, Float, TextBadgeStyle) -> Unit,
    onConfirmNewText: (NormPoint, String, Int, Float, TextBadgeStyle) -> Unit,
    onDismissColorPicker: () -> Unit,
    onConfirmColorPicker: (ColorPickerTarget, Int) -> Unit
) {
    if (editingItem != null) {
        ImageEditorTextDialog(
            initialItem = editingItem,
            defaultColorArgb = selectedTextColor,
            onDismiss = onDismissText,
            onDelete = { onDeleteText(editingItem) },
            onConfirm = { text, colorArgb, sizeRatio, style ->
                onConfirmEditText(editingItem, text, colorArgb, sizeRatio, style)
            }
        )
    } else if (newPoint != null) {
        ImageEditorTextDialog(
            initialItem = null,
            defaultColorArgb = selectedTextColor,
            onDismiss = onDismissText,
            onDelete = null,
            onConfirm = { text, colorArgb, sizeRatio, style ->
                onConfirmNewText(newPoint, text, colorArgb, sizeRatio, style)
            }
        )
    }

    if (colorPickerTarget != null) {
        val initColor = when (colorPickerTarget) {
            ColorPickerTarget.DRAW -> selectedDrawColor
            ColorPickerTarget.REDACT -> selectedRedactColor
            ColorPickerTarget.TEXT -> selectedTextItem?.colorArgb ?: selectedTextColor
        }
        ImageEditorColorPickerDialog(
            initialColorArgb = initColor,
            onDismiss = onDismissColorPicker,
            onConfirm = { argb -> onConfirmColorPicker(colorPickerTarget, argb) }
        )
    }
}
