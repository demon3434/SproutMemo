package com.sproutmemo.android.ui.components.imageeditor

import android.graphics.Bitmap
import android.net.Uri
import com.sproutmemo.android.ui.components.SproutToastController
import com.sproutmemo.android.ui.components.SproutToastHost
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

@Composable
internal fun ImageAnnotationEditorDialog(
    imageUri: Uri,
    originalUri: Uri?,
    initialRotation: Float = 0f,
    outputDir: File,
    canResetToOriginal: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (editedFileUri: Uri?, isResetToOriginal: Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val sessionDir = remember(imageUri, originalUri) {
        File(context.cacheDir, "img_editor_undo/${UUID.randomUUID().toString().take(8)}")
    }
    DisposableEffect(sessionDir) {
        onDispose { sessionDir.deleteRecursively() }
    }

    var workingBitmap by remember(imageUri) { mutableStateOf<Bitmap?>(null) }
    var isLoading by remember(imageUri) { mutableStateOf(true) }
    var isBusy by remember(imageUri) { mutableStateOf(false) }

    DisposableEffect(workingBitmap) {
        val bmp = workingBitmap
        onDispose { if (bmp != null && !bmp.isRecycled) bmp.recycle() }
    }

    var primaryCategory by remember(imageUri) { mutableStateOf(EditorPrimaryCategory.CROP) }
    var lastRedactTool by remember(imageUri) { mutableStateOf(EditorTool.REDACT_BRUSH) }
    var lastShapeTool by remember(imageUri) { mutableStateOf(EditorTool.RECT) }

    val activeTool = when (primaryCategory) {
        EditorPrimaryCategory.CROP -> EditorTool.CROP
        EditorPrimaryCategory.TRANSFORM -> EditorTool.NONE
        EditorPrimaryCategory.DOODLE -> EditorTool.DOODLE
        EditorPrimaryCategory.REDACT -> lastRedactTool
        EditorPrimaryCategory.SHAPE -> lastShapeTool
        EditorPrimaryCategory.TEXT -> EditorTool.TEXT
    }

    var cropAspectRatio by remember(imageUri) { mutableStateOf<CropAspectRatio?>(null) }
    var cropRect by remember(imageUri) { mutableStateOf(NormalizedCropRect()) }
    var annotations by remember(imageUri) { mutableStateOf<List<ImageAnnotation>>(emptyList()) }
    var selectedTextId by remember(imageUri) { mutableStateOf<String?>(null) }

    var selectedDrawColor by remember { mutableIntStateOf(EditorPalette.RED) }
    var selectedRedactColor by remember { mutableIntStateOf(EditorPalette.PAPER_WHITE) }
    var selectedTextColor by remember { mutableIntStateOf(EditorPalette.RED) }
    var selectedTextStyle by remember { mutableStateOf(TextBadgeStyle.LIGHT_PILL) }
    var strokeWeight by remember { mutableStateOf(StrokeWeight.MEDIUM) }

    var undoStack by remember(imageUri) { mutableStateOf<List<EditorCheckpoint>>(emptyList()) }
    var redoStack by remember(imageUri) { mutableStateOf<List<EditorCheckpoint>>(emptyList()) }
    var pendingCropBeforeDrag by remember { mutableStateOf<EditorCheckpoint.CropStep?>(null) }
    var wasResetToOriginal by remember(imageUri) { mutableStateOf(false) }

    var textBeforeGesture by remember { mutableStateOf<List<ImageAnnotation>?>(null) }
    var pendingNewTextPoint by remember { mutableStateOf<NormPoint?>(null) }
    var editingTextItem by remember { mutableStateOf<ImageAnnotation.TextItem?>(null) }
    var colorPickerTarget by remember { mutableStateOf<ColorPickerTarget?>(null) }

    var showCancelConfirm by remember { mutableStateOf(false) }
    var showDoneConfirm by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(imageUri) {
        isLoading = true
        val loaded = withContext(Dispatchers.IO) {
            ImageEditorBitmapIo.loadEditableBitmap(context, imageUri, initialRotation)
        }
        isLoading = false
        if (loaded == null) {
            SproutToastController.error("图片加载失败，请检查文件或网络状态")
            onDismiss()
        } else {
            workingBitmap = loaded
        }
    }

    val allowReset = canResetToOriginal || undoStack.isNotEmpty() || annotations.isNotEmpty() || !cropRect.isFullImage()
    val selectedTextItem = selectedTextId?.let { id ->
        annotations.filterIsInstance<ImageAnnotation.TextItem>().firstOrNull { it.id == id }
    }

    fun pushVectorSnapshot(prevAnnotations: List<ImageAnnotation>, prevSelected: String? = selectedTextId) {
        undoStack = undoStack + EditorCheckpoint.VectorStep(prevAnnotations, prevSelected)
        redoStack = emptyList()
    }

    fun applyBitmapTransform(
        targetCrop: NormalizedCropRect?,
        rotateDegrees: Float,
        flipHorizontal: Boolean,
        flipVertical: Boolean,
        nextCategory: EditorPrimaryCategory
    ) {
        val currentBmp = workingBitmap ?: return
        if (isBusy) return
        val prevCategory = primaryCategory
        val prevCrop = cropRect
        val prevAspect = cropAspectRatio
        scope.launch {
            isBusy = true
            try {
                val (chkFile, nextBmp) = bakeBitmapStep(
                    currentBmp, annotations, targetCrop, rotateDegrees, flipHorizontal, flipVertical, sessionDir
                )
                undoStack = undoStack + EditorCheckpoint.BitmapStep(
                    bitmapFile = chkFile,
                    annotations = annotations,
                    cropRect = prevCrop,
                    aspectRatio = prevAspect,
                    primaryCategory = prevCategory
                )
                redoStack = emptyList()
                workingBitmap = nextBmp
                annotations = emptyList()
                selectedTextId = null
                cropRect = NormalizedCropRect()
                cropAspectRatio = null
                primaryCategory = nextCategory
            } finally {
                isBusy = false
            }
        }
    }

    fun handleSelectPrimaryCategory(target: EditorPrimaryCategory) {
        if (isBusy) return
        if (target != EditorPrimaryCategory.TEXT) selectedTextId = null
        if (primaryCategory == target) return
        if (primaryCategory == EditorPrimaryCategory.CROP && !cropRect.isFullImage()) {
            applyBitmapTransform(cropRect, 0f, false, false, target)
        } else {
            if (primaryCategory == EditorPrimaryCategory.CROP) cropAspectRatio = null
            primaryCategory = target
        }
    }

    fun stepHistory(isUndo: Boolean) {
        val currentBmp = workingBitmap ?: return
        val top = (if (isUndo) undoStack else redoStack).lastOrNull() ?: return
        if (isBusy) return
        val snapshot = EditorMutableStateSnapshot(
            bitmap = currentBmp,
            annotations = annotations,
            cropRect = cropRect,
            aspectRatio = cropAspectRatio,
            primaryCategory = primaryCategory,
            selectedTextId = selectedTextId
        )
        scope.launch {
            isBusy = true
            try {
                val res = transitionEditorHistoryStep(top, snapshot, sessionDir) ?: return@launch
                if (isUndo) {
                    undoStack = undoStack.dropLast(1)
                    redoStack = redoStack + res.pushedInverse
                } else {
                    redoStack = redoStack.dropLast(1)
                    undoStack = undoStack + res.pushedInverse
                }
                workingBitmap = res.restored.bitmap
                annotations = res.restored.annotations
                cropRect = res.restored.cropRect
                cropAspectRatio = res.restored.aspectRatio
                primaryCategory = res.restored.primaryCategory
                selectedTextId = res.restored.selectedTextId
            } finally {
                isBusy = false
            }
        }
    }

    fun handleResetToOriginal() {
        val targetOrig = originalUri ?: imageUri
        scope.launch {
            isBusy = true
            try {
                val loaded = withContext(Dispatchers.IO) {
                    ImageEditorBitmapIo.loadEditableBitmap(context, targetOrig, 0f)
                }
                if (loaded == null) {
                    SproutToastController.error("加载原图失败，请检查网络连接")
                } else {
                    workingBitmap = loaded
                    annotations = emptyList()
                    undoStack = emptyList()
                    redoStack = emptyList()
                    selectedTextId = null
                    cropRect = NormalizedCropRect()
                    cropAspectRatio = null
                    primaryCategory = EditorPrimaryCategory.CROP
                    wasResetToOriginal = true
                }
            } finally {
                isBusy = false
            }
        }
    }

    fun executeDone() {
        val currentBmp = workingBitmap ?: return
        if (isBusy) return
        val hasPendingCrop = primaryCategory == EditorPrimaryCategory.CROP && !cropRect.isFullImage()
        if (!hasPendingCrop && undoStack.isEmpty() && annotations.isEmpty()) {
            if (wasResetToOriginal) onConfirm(null, true) else onDismiss()
            return
        }
        selectedTextId = null
        scope.launch {
            isBusy = true
            try {
                val outFile = exportFinalEditedFile(
                    currentBmp = currentBmp,
                    annotations = annotations,
                    pendingCrop = if (hasPendingCrop) cropRect else null,
                    outputDir = outputDir
                )
                if (outFile != null && outFile.exists()) {
                    onConfirm(Uri.fromFile(outFile), false)
                } else {
                    SproutToastController.error("导出图片失败，请重试")
                }
            } finally {
                isBusy = false
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!isBusy) showCancelConfirm = true },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        ConfigureImmersiveEditorWindow()
        BackHandler(enabled = true) { if (!isBusy) showCancelConfirm = true }

        Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            ImageEditorTopBar(
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                canResetToOriginal = allowReset,
                isExporting = isBusy,
                onCancel = { if (!isBusy) showCancelConfirm = true },
                onUndo = { stepHistory(isUndo = true) },
                onRedo = { stepHistory(isUndo = false) },
                onResetToOriginal = { if (allowReset && !isBusy) showResetConfirm = true },
                onDone = { if (!isBusy) showDoneConfirm = true }
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                val bmp = workingBitmap
                if (isLoading || bmp == null) {
                    CircularProgressIndicator(color = Color.White)
                } else {
                    val activeColor = when (activeTool) {
                        EditorTool.REDACT_BRUSH, EditorTool.REDACT_BOX -> selectedRedactColor
                        EditorTool.TEXT -> selectedTextColor
                        else -> selectedDrawColor
                    }
                    ImageEditorCanvas(
                        workingBitmap = bmp,
                        activeTool = activeTool,
                        annotations = annotations,
                        cropRect = cropRect,
                        cropAspectRatio = cropAspectRatio,
                        selectedColorArgb = activeColor,
                        strokeWeight = strokeWeight,
                        selectedTextId = selectedTextId,
                        onSelectText = { selectedTextId = it },
                        onCropChange = { cropRect = it },
                        onCropDragStart = {
                            pendingCropBeforeDrag = EditorCheckpoint.CropStep(cropRect, cropAspectRatio)
                        },
                        onCropDragEnd = { changed ->
                            if (changed) {
                                pendingCropBeforeDrag?.let {
                                    undoStack = undoStack + it
                                    redoStack = emptyList()
                                }
                            }
                            pendingCropBeforeDrag = null
                        },
                        onCommitAnnotation = { item ->
                            pushVectorSnapshot(annotations)
                            annotations = annotations + item
                        },
                        onUpdateTextTransform = { textId, newPos, newFontSizeRatio, isFinal ->
                            if (!isFinal && textBeforeGesture == null) textBeforeGesture = annotations
                            if (isFinal) {
                                textBeforeGesture?.let { pushVectorSnapshot(it, textId) }
                                textBeforeGesture = null
                            }
                            annotations = annotations.map { item ->
                                if (item is ImageAnnotation.TextItem && item.id == textId) {
                                    item.copy(position = newPos, fontSizeRatio = TextScaleBounds.clamp(newFontSizeRatio))
                                } else item
                            }
                        },
                        onDeleteText = { textId ->
                            pushVectorSnapshot(annotations, textId)
                            annotations = annotations.filterNot { it.id == textId }
                            if (selectedTextId == textId) selectedTextId = null
                        },
                        onRequestAddText = { point -> pendingNewTextPoint = point },
                        onRequestEditText = { item -> editingTextItem = item }
                    )
                }
            }

            ImageEditorBottomPanel(
                primaryCategory = primaryCategory,
                activeTool = activeTool,
                cropAspectRatio = cropAspectRatio,
                drawColor = selectedDrawColor,
                redactColor = selectedRedactColor,
                textColor = selectedTextItem?.colorArgb ?: selectedTextColor,
                textStyle = selectedTextItem?.style ?: selectedTextStyle,
                strokeWeight = strokeWeight,
                isBusy = isBusy || isLoading,
                onSelectPrimaryCategory = ::handleSelectPrimaryCategory,
                onSelectCropRatio = { ratio ->
                    val bmp = workingBitmap
                    if (bmp != null && bmp.height > 0) {
                        undoStack = undoStack + EditorCheckpoint.CropStep(cropRect, cropAspectRatio)
                        redoStack = emptyList()
                        if (cropAspectRatio == ratio) {
                            cropAspectRatio = null
                        } else {
                            cropAspectRatio = ratio
                            val imgAspect = bmp.width.toFloat() / bmp.height.toFloat()
                            cropRect = NormalizedCropRect.fitAspectRatio(ratio.targetPixelRatio(), imgAspect)
                        }
                    }
                },
                onRotateLeft = { applyBitmapTransform(null, -90f, false, false, EditorPrimaryCategory.TRANSFORM) },
                onRotateRight = { applyBitmapTransform(null, 90f, false, false, EditorPrimaryCategory.TRANSFORM) },
                onFlipHorizontal = { applyBitmapTransform(null, 0f, true, false, EditorPrimaryCategory.TRANSFORM) },
                onFlipVertical = { applyBitmapTransform(null, 0f, false, true, EditorPrimaryCategory.TRANSFORM) },
                onSelectSubTool = { subTool ->
                    when (primaryCategory) {
                        EditorPrimaryCategory.REDACT -> lastRedactTool = subTool
                        EditorPrimaryCategory.SHAPE -> lastShapeTool = subTool
                        else -> Unit
                    }
                },
                onSelectDrawColor = { selectedDrawColor = it },
                onSelectRedactColor = { selectedRedactColor = it },
                onSelectTextColor = { argb ->
                    selectedTextColor = argb
                    selectedTextId?.let { selId ->
                        pushVectorSnapshot(annotations, selId)
                        annotations = annotations.map { item ->
                            if (item is ImageAnnotation.TextItem && item.id == selId) item.copy(colorArgb = argb) else item
                        }
                    }
                },
                onSelectTextStyle = { style ->
                    selectedTextStyle = style
                    selectedTextId?.let { selId ->
                        pushVectorSnapshot(annotations, selId)
                        annotations = annotations.map { item ->
                            if (item is ImageAnnotation.TextItem && item.id == selId) item.copy(style = style) else item
                        }
                    }
                },
                onSelectStrokeWeight = { strokeWeight = it },
                onOpenColorPicker = { target -> colorPickerTarget = target },
                onQuickAddText = { pendingNewTextPoint = NormPoint(0.5f, 0.5f) }
            )
        }
        SproutToastHost(bottomOffset = 88.dp)
        }

        EditorTextAndColorModals(
            editingItem = editingTextItem,
            newPoint = pendingNewTextPoint,
            colorPickerTarget = colorPickerTarget,
            selectedDrawColor = selectedDrawColor,
            selectedRedactColor = selectedRedactColor,
            selectedTextColor = selectedTextColor,
            selectedTextItem = selectedTextItem,
            onDismissText = {
                editingTextItem = null
                pendingNewTextPoint = null
            },
            onDeleteText = { item ->
                pushVectorSnapshot(annotations, item.id)
                annotations = annotations.filterNot { it.id == item.id }
                if (selectedTextId == item.id) selectedTextId = null
                editingTextItem = null
            },
            onConfirmEditText = { target, text, colorArgb, sizeRatio, style ->
                pushVectorSnapshot(annotations, target.id)
                selectedTextColor = colorArgb
                selectedTextStyle = style
                annotations = annotations.map { item ->
                    if (item.id == target.id && item is ImageAnnotation.TextItem) {
                        item.copy(text = text, colorArgb = colorArgb, fontSizeRatio = sizeRatio, style = style)
                    } else item
                }
                editingTextItem = null
            },
            onConfirmNewText = { point, text, colorArgb, sizeRatio, style ->
                val created = ImageAnnotation.TextItem(
                    text = text,
                    position = point,
                    colorArgb = colorArgb,
                    fontSizeRatio = sizeRatio,
                    style = style
                )
                pushVectorSnapshot(annotations, selectedTextId)
                selectedTextColor = colorArgb
                selectedTextStyle = style
                annotations = annotations + created
                selectedTextId = created.id
                pendingNewTextPoint = null
            },
            onDismissColorPicker = { colorPickerTarget = null },
            onConfirmColorPicker = { target, argb ->
                when (target) {
                    ColorPickerTarget.DRAW -> selectedDrawColor = argb
                    ColorPickerTarget.REDACT -> selectedRedactColor = argb
                    ColorPickerTarget.TEXT -> {
                        selectedTextColor = argb
                        selectedTextId?.let { selId ->
                            pushVectorSnapshot(annotations, selId)
                            annotations = annotations.map { item ->
                                if (item is ImageAnnotation.TextItem && item.id == selId) item.copy(colorArgb = argb) else item
                            }
                        }
                    }
                }
                colorPickerTarget = null
            }
        )

        EditorActionConfirmModals(
            showCancelConfirm = showCancelConfirm,
            showDoneConfirm = showDoneConfirm,
            showResetConfirm = showResetConfirm,
            onDismissCancel = { showCancelConfirm = false },
            onConfirmCancel = {
                showCancelConfirm = false
                onDismiss()
            },
            onDismissDone = { showDoneConfirm = false },
            onConfirmDone = {
                showDoneConfirm = false
                executeDone()
            },
            onDismissReset = { showResetConfirm = false },
            onConfirmReset = {
                showResetConfirm = false
                handleResetToOriginal()
            }
        )
    }
}
