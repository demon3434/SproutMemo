package com.sproutmemo.android.ui.components.imageeditor

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
internal fun ImageEditorCanvas(
    workingBitmap: Bitmap,
    activeTool: EditorTool,
    annotations: List<ImageAnnotation>,
    cropRect: NormalizedCropRect,
    cropAspectRatio: CropAspectRatio?,
    selectedColorArgb: Int,
    strokeWeight: StrokeWeight,
    selectedTextId: String?,
    onSelectText: (String?) -> Unit,
    onCropChange: (NormalizedCropRect) -> Unit,
    onCropDragStart: () -> Unit,
    onCropDragEnd: (Boolean) -> Unit,
    onCommitAnnotation: (ImageAnnotation) -> Unit,
    onUpdateTextTransform: (textId: String, newPos: NormPoint, newFontSizeRatio: Float, isFinal: Boolean) -> Unit,
    onDeleteText: (String) -> Unit,
    onRequestAddText: (NormPoint) -> Unit,
    onRequestEditText: (ImageAnnotation.TextItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val baseHandleRadiusPx = remember(density) { with(density) { 12.dp.toPx() } }
    val handleHitRadiusPx = remember(density) { with(density) { 24.dp.toPx() } }

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var zoomScale by remember(workingBitmap) { mutableFloatStateOf(1f) }
    var panOffset by remember(workingBitmap) { mutableStateOf(Offset.Zero) }
    var inProgressAnnotation by remember(workingBitmap) { mutableStateOf<ImageAnnotation?>(null) }

    LaunchedEffect(activeTool) {
        if (activeTool == EditorTool.CROP) {
            zoomScale = 1f
            panOffset = Offset.Zero
            inProgressAnnotation = null
        }
    }

    val imageDisplayRect = remember(containerSize, workingBitmap.width, workingBitmap.height) {
        computeImageDisplayRect(containerSize, workingBitmap.width, workingBitmap.height)
    }
    val imageBitmap = remember(workingBitmap) { workingBitmap.asImageBitmap() }

    val currentTool by rememberUpdatedState(activeTool)
    val currentAnnotations by rememberUpdatedState(annotations)
    val currentColor by rememberUpdatedState(selectedColorArgb)
    val currentWeight by rememberUpdatedState(strokeWeight)
    val currentDisplayRect by rememberUpdatedState(imageDisplayRect)
    val currentContainerSize by rememberUpdatedState(containerSize)
    val currentSelectedTextId by rememberUpdatedState(selectedTextId)
    val currentOnSelectText by rememberUpdatedState(onSelectText)
    val currentOnCommit by rememberUpdatedState(onCommitAnnotation)
    val currentOnUpdateText by rememberUpdatedState(onUpdateTextTransform)
    val currentOnDeleteText by rememberUpdatedState(onDeleteText)
    val currentOnAddText by rememberUpdatedState(onRequestAddText)
    val currentOnEditText by rememberUpdatedState(onRequestEditText)

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { containerSize = it }
    ) {
        val gestureModifier = if (activeTool == EditorTool.CROP) {
            Modifier.fillMaxSize()
        } else {
            Modifier
                .fillMaxSize()
                .pointerInput(workingBitmap) {
                    val touchSlop = viewConfiguration.touchSlop
                    var lastTapTime = 0L

                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val tool = currentTool
                        val rect = currentDisplayRect
                        val cSize = currentContainerSize
                        if (rect.width <= 1f || rect.height <= 1f) return@awaitEachGesture

                        var isMultiTouch = false
                        var movedBeyondSlop = false
                        val startScreen = firstDown.position
                        val startCanvasPx = screenToCanvasPx(startScreen, cSize, zoomScale, panOffset)
                        val startNorm = canvasPxToNormalized(startCanvasPx, rect)

                        var activeTextTarget: ImageAnnotation.TextItem? = null
                        var handleAction: TextHandleAction? = null
                        var wasAlreadySelected = false
                        var textDragOffset = Offset.Zero
                        var resizeCenterPx = Offset.Zero
                        var resizeInitDist = 1f
                        var resizeInitRatio = TextScaleBounds.DEFAULT_RATIO
                        var draftPoints: MutableList<NormPoint>? = null

                        if (tool == EditorTool.TEXT) {
                            val selectedItem = currentSelectedTextId?.let { id ->
                                currentAnnotations.filterIsInstance<ImageAnnotation.TextItem>().firstOrNull { it.id == id }
                            }
                            if (selectedItem != null) {
                                val boxPx: RectF = ImageEditorRenderer.measureTextBoxPx(
                                    selectedItem, rect.width, rect.height, rect.left, rect.top
                                )
                                handleAction = hitTestTextHandle(
                                    startCanvasPx, boxPx, handleHitRadiusPx / zoomScale.coerceAtLeast(1f)
                                )
                                if (handleAction != null) {
                                    activeTextTarget = selectedItem
                                    wasAlreadySelected = true
                                    resizeCenterPx = Offset(boxPx.centerX(), boxPx.centerY())
                                    resizeInitDist = hypot(
                                        (startCanvasPx.x - resizeCenterPx.x).toDouble(),
                                        (startCanvasPx.y - resizeCenterPx.y).toDouble()
                                    ).toFloat().coerceAtLeast(12f)
                                    resizeInitRatio = selectedItem.fontSizeRatio
                                }
                            }
                            if (handleAction == null) {
                                val hit = hitTestTextItem(startNorm, currentAnnotations, rect.width, rect.height)
                                if (hit != null) {
                                    wasAlreadySelected = (hit.id == currentSelectedTextId)
                                    currentOnSelectText(hit.id)
                                    activeTextTarget = hit
                                    textDragOffset = Offset(hit.position.x - startNorm.x, hit.position.y - startNorm.y)
                                }
                            }
                        } else if (isDrawableTool(tool)) {
                            draftPoints = mutableListOf(startNorm)
                            inProgressAnnotation = buildDraftAnnotation(
                                tool, draftPoints, startNorm, currentColor, currentWeight
                            )
                        }

                        var prevSinglePos = startScreen
                        var pinchTextTarget: ImageAnnotation.TextItem? = null
                        var pinchScaleAcc = 1f
                        var pinchTextModified = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }

                            if (pressed.size >= 2) {
                                if (!isMultiTouch) {
                                    isMultiTouch = true
                                    inProgressAnnotation = null
                                    if (tool == EditorTool.TEXT && currentSelectedTextId != null) {
                                        pinchTextTarget = currentAnnotations
                                            .filterIsInstance<ImageAnnotation.TextItem>()
                                            .firstOrNull { it.id == currentSelectedTextId }
                                        pinchScaleAcc = 1f
                                        pinchTextModified = false
                                    }
                                }
                                val zoomChange = event.calculateZoom()
                                val targetText = pinchTextTarget
                                if (targetText != null) {
                                    if (abs(zoomChange - 1f) > 0.001f) {
                                        pinchTextModified = true
                                        pinchScaleAcc *= zoomChange
                                        val nextRatio = TextScaleBounds.clamp(targetText.fontSizeRatio * pinchScaleAcc)
                                        currentOnUpdateText(targetText.id, targetText.position, nextRatio, false)
                                    }
                                } else {
                                    val panChange = event.calculatePan()
                                    val nextScale = (zoomScale * zoomChange).coerceIn(1f, 4f)
                                    zoomScale = nextScale
                                    panOffset = clampPan(panOffset + panChange, cSize, nextScale)
                                }
                                event.changes.forEach { it.consume() }
                                continue
                            }

                            if (pressed.isEmpty()) {
                                event.changes.forEach { it.consume() }
                                break
                            }

                            val change = pressed.first()
                            val moveDist = hypot(
                                (change.position.x - startScreen.x).toDouble(),
                                (change.position.y - startScreen.y).toDouble()
                            ).toFloat()
                            if (moveDist > touchSlop) movedBeyondSlop = true

                            if (isMultiTouch) {
                                prevSinglePos = change.position
                                change.consume()
                                continue
                            }

                            val stepDelta = change.position - prevSinglePos
                            prevSinglePos = change.position
                            change.consume()

                            val currPx = screenToCanvasPx(change.position, cSize, zoomScale, panOffset)
                            val currNorm = canvasPxToNormalized(currPx, rect)

                            when (tool) {
                                EditorTool.NONE -> {
                                    if (zoomScale > 1.02f) {
                                        panOffset = clampPan(panOffset + stepDelta, cSize, zoomScale)
                                    }
                                }
                                EditorTool.TEXT -> {
                                    val target = activeTextTarget
                                    if (target != null && movedBeyondSlop) {
                                        when (handleAction) {
                                            TextHandleAction.RESIZE -> {
                                                val dist = hypot(
                                                    (currPx.x - resizeCenterPx.x).toDouble(),
                                                    (currPx.y - resizeCenterPx.y).toDouble()
                                                ).toFloat()
                                                val nextRatio = TextScaleBounds.clamp(resizeInitRatio * (dist / resizeInitDist))
                                                currentOnUpdateText(target.id, target.position, nextRatio, false)
                                            }
                                            null -> {
                                                val nextPos = NormPoint(
                                                    (currNorm.x + textDragOffset.x).coerceIn(0.05f, 0.95f),
                                                    (currNorm.y + textDragOffset.y).coerceIn(0.05f, 0.95f)
                                                )
                                                currentOnUpdateText(target.id, nextPos, target.fontSizeRatio, false)
                                            }
                                            else -> Unit
                                        }
                                    }
                                }
                                else -> {
                                    if (isDrawableTool(tool)) {
                                        if (tool == EditorTool.DOODLE || tool == EditorTool.REDACT_BRUSH) {
                                            val pts = draftPoints
                                            if (pts != null && (pts.isEmpty() || distNorm(pts.last(), currNorm) > 0.003f)) {
                                                pts.add(currNorm)
                                            }
                                        }
                                        inProgressAnnotation = buildDraftAnnotation(
                                            tool, draftPoints ?: listOf(startNorm), currNorm, currentColor, currentWeight
                                        )
                                    }
                                }
                            }
                        }

                        if (isMultiTouch) {
                            val targetText = pinchTextTarget
                            if (targetText != null && pinchTextModified) {
                                val finalRatio = TextScaleBounds.clamp(targetText.fontSizeRatio * pinchScaleAcc)
                                currentOnUpdateText(targetText.id, targetText.position, finalRatio, true)
                            }
                            inProgressAnnotation = null
                        } else {
                            when (tool) {
                                EditorTool.NONE -> {
                                    if (!movedBeyondSlop) {
                                        val now = System.currentTimeMillis()
                                        if (now - lastTapTime < 280L) {
                                            if (zoomScale > 1.1f) {
                                                zoomScale = 1f
                                                panOffset = Offset.Zero
                                            } else {
                                                zoomScale = 2.2f
                                            }
                                            lastTapTime = 0L
                                        } else {
                                            lastTapTime = now
                                        }
                                    }
                                }
                                EditorTool.TEXT -> {
                                    val target = activeTextTarget
                                    if (target != null) {
                                        when (handleAction) {
                                            TextHandleAction.DELETE -> if (!movedBeyondSlop) currentOnDeleteText(target.id)
                                            TextHandleAction.EDIT -> if (!movedBeyondSlop) currentOnEditText(target)
                                            TextHandleAction.RESIZE -> if (movedBeyondSlop) {
                                                val endPx = screenToCanvasPx(prevSinglePos, cSize, zoomScale, panOffset)
                                                val endDist = hypot(
                                                    (endPx.x - resizeCenterPx.x).toDouble(),
                                                    (endPx.y - resizeCenterPx.y).toDouble()
                                                ).toFloat()
                                                val finalRatio = TextScaleBounds.clamp(resizeInitRatio * (endDist / resizeInitDist))
                                                currentOnUpdateText(target.id, target.position, finalRatio, true)
                                            }
                                            null -> {
                                                if (movedBeyondSlop) {
                                                    val finalPx = screenToCanvasPx(prevSinglePos, cSize, zoomScale, panOffset)
                                                    val finalNorm = canvasPxToNormalized(finalPx, rect)
                                                    val finalPos = NormPoint(
                                                        (finalNorm.x + textDragOffset.x).coerceIn(0.05f, 0.95f),
                                                        (finalNorm.y + textDragOffset.y).coerceIn(0.05f, 0.95f)
                                                    )
                                                    currentOnUpdateText(target.id, finalPos, target.fontSizeRatio, true)
                                                } else if (wasAlreadySelected) {
                                                    currentOnEditText(target)
                                                }
                                            }
                                        }
                                    } else if (!movedBeyondSlop) {
                                        if (currentSelectedTextId != null) {
                                            currentOnSelectText(null)
                                        } else {
                                            currentOnAddText(startNorm)
                                        }
                                    }
                                }
                                else -> {
                                    val draft = inProgressAnnotation
                                    inProgressAnnotation = null
                                    if (draft != null && shouldCommitAnnotation(draft, movedBeyondSlop)) {
                                        currentOnCommit(draft)
                                    }
                                }
                            }
                        }
                    }
                }
        }

        Box(
            modifier = gestureModifier.graphicsLayer {
                scaleX = zoomScale
                scaleY = zoomScale
                translationX = panOffset.x
                translationY = panOffset.y
            }
        ) {
            Image(
                bitmap = imageBitmap,
                contentDescription = "编辑图片",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )

            Canvas(modifier = Modifier.fillMaxSize()) {
                val all = if (inProgressAnnotation != null) {
                    annotations + listOfNotNull(inProgressAnnotation)
                } else {
                    annotations
                }
                if (imageDisplayRect.width > 1f && imageDisplayRect.height > 1f && all.isNotEmpty()) {
                    drawIntoCanvas { canvas ->
                        ImageEditorRenderer.drawAnnotations(
                            canvas = canvas.nativeCanvas,
                            width = imageDisplayRect.width,
                            height = imageDisplayRect.height,
                            annotations = all,
                            originX = imageDisplayRect.left,
                            originY = imageDisplayRect.top,
                            selectedTextId = if (activeTool == EditorTool.TEXT) selectedTextId else null,
                            handleRadiusPx = baseHandleRadiusPx / zoomScale.coerceAtLeast(1f)
                        )
                    }
                }
            }
        }

        if (activeTool == EditorTool.CROP) {
            val imgAspect = workingBitmap.width.toFloat() / workingBitmap.height.coerceAtLeast(1).toFloat()
            ImageEditorCropOverlay(
                imageDisplayRect = imageDisplayRect,
                cropRect = cropRect,
                aspectRatio = cropAspectRatio,
                imageAspect = imgAspect,
                onCropChange = onCropChange,
                onCropDragStart = onCropDragStart,
                onCropDragEnd = onCropDragEnd
            )
        }

        if (zoomScale > 1.05f && activeTool != EditorTool.CROP) {
            Text(
                text = "${(zoomScale * 100).roundToInt()}% · 点此复位",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                    .clickable {
                        zoomScale = 1f
                        panOffset = Offset.Zero
                    }
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            )
        }
    }
}
