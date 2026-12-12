package com.sproutmemo.android.ui.components

import android.net.Uri
import androidx.compose.runtime.Composable
import com.sproutmemo.android.ui.components.imageeditor.ImageAnnotationEditorDialog
import java.io.File

/**
 * 录入与编辑模式下的全屏图片裁剪与标注编辑器入口。
 * 模型 B：会话内支持撤销/重做，点击「完成」烘焙输出本地成品图并保留原图支持一键还原。
 */
@Composable
fun ImageEditDialog(
    imageUri: Uri,
    originalUri: Uri? = null,
    initialRotation: Float = 0f,
    outputDir: File,
    canResetToOriginal: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (editedFileUri: Uri?, isResetToOriginal: Boolean) -> Unit
) {
    ImageAnnotationEditorDialog(
        imageUri = imageUri,
        originalUri = originalUri,
        initialRotation = initialRotation,
        outputDir = outputDir,
        canResetToOriginal = canResetToOriginal,
        onDismiss = onDismiss,
        onConfirm = onConfirm
    )
}
