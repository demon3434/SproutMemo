package com.sproutmemo.android.ui.components.imageeditor

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal sealed class EditorCheckpoint {
    data class CropStep(
        val cropRect: NormalizedCropRect,
        val aspectRatio: CropAspectRatio?
    ) : EditorCheckpoint()

    data class VectorStep(
        val annotations: List<ImageAnnotation>,
        val selectedTextId: String? = null
    ) : EditorCheckpoint()

    data class BitmapStep(
        val bitmapFile: File,
        val annotations: List<ImageAnnotation>,
        val cropRect: NormalizedCropRect,
        val aspectRatio: CropAspectRatio?,
        val primaryCategory: EditorPrimaryCategory
    ) : EditorCheckpoint()
}

internal data class EditorMutableStateSnapshot(
    val bitmap: Bitmap,
    val annotations: List<ImageAnnotation>,
    val cropRect: NormalizedCropRect,
    val aspectRatio: CropAspectRatio?,
    val primaryCategory: EditorPrimaryCategory,
    val selectedTextId: String?
)

internal data class HistoryTransitionResult(
    val pushedInverse: EditorCheckpoint,
    val restored: EditorMutableStateSnapshot
)

internal suspend fun transitionEditorHistoryStep(
    step: EditorCheckpoint,
    current: EditorMutableStateSnapshot,
    sessionDir: File
): HistoryTransitionResult? {
    return when (step) {
        is EditorCheckpoint.CropStep -> HistoryTransitionResult(
            pushedInverse = EditorCheckpoint.CropStep(current.cropRect, current.aspectRatio),
            restored = current.copy(
                cropRect = step.cropRect,
                aspectRatio = step.aspectRatio,
                primaryCategory = EditorPrimaryCategory.CROP
            )
        )
        is EditorCheckpoint.VectorStep -> HistoryTransitionResult(
            pushedInverse = EditorCheckpoint.VectorStep(current.annotations, current.selectedTextId),
            restored = current.copy(
                annotations = step.annotations,
                selectedTextId = step.selectedTextId
            )
        )
        is EditorCheckpoint.BitmapStep -> {
            val (curChk, loaded) = withContext(Dispatchers.IO) {
                val savedCur = ImageEditorBitmapIo.saveCheckpointBitmap(current.bitmap, sessionDir)
                val restoredBmp = ImageEditorBitmapIo.loadCheckpointBitmap(step.bitmapFile)
                savedCur to restoredBmp
            }
            if (loaded == null) {
                null
            } else {
                HistoryTransitionResult(
                    pushedInverse = EditorCheckpoint.BitmapStep(
                        bitmapFile = curChk,
                        annotations = current.annotations,
                        cropRect = current.cropRect,
                        aspectRatio = current.aspectRatio,
                        primaryCategory = current.primaryCategory
                    ),
                    restored = EditorMutableStateSnapshot(
                        bitmap = loaded,
                        annotations = step.annotations,
                        cropRect = step.cropRect,
                        aspectRatio = step.aspectRatio,
                        primaryCategory = step.primaryCategory,
                        selectedTextId = null
                    )
                )
            }
        }
    }
}

internal suspend fun bakeBitmapStep(
    currentBmp: Bitmap,
    annotations: List<ImageAnnotation>,
    targetCrop: NormalizedCropRect?,
    rotateDegrees: Float,
    flipHorizontal: Boolean,
    flipVertical: Boolean,
    sessionDir: File
): Pair<File, Bitmap> = withContext(Dispatchers.IO) {
    val savedChk = ImageEditorBitmapIo.saveCheckpointBitmap(currentBmp, sessionDir)
    val baked = ImageEditorRenderer.bakeBitmap(
        base = currentBmp,
        annotations = annotations,
        cropRect = targetCrop,
        rotateDegrees = rotateDegrees,
        flipHorizontal = flipHorizontal,
        flipVertical = flipVertical
    )
    savedChk to baked
}

internal suspend fun exportFinalEditedFile(
    currentBmp: Bitmap,
    annotations: List<ImageAnnotation>,
    pendingCrop: NormalizedCropRect?,
    outputDir: File
): File? = withContext(Dispatchers.IO) {
    val exportSource = if (pendingCrop != null) {
        ImageEditorRenderer.bakeBitmap(currentBmp, annotations, pendingCrop)
    } else {
        currentBmp
    }
    val exportAnnotations = if (pendingCrop != null) emptyList() else annotations
    val saved = ImageEditorBitmapIo.exportEditedImage(exportSource, exportAnnotations, outputDir)
    if (exportSource !== currentBmp && !exportSource.isRecycled) exportSource.recycle()
    saved
}
