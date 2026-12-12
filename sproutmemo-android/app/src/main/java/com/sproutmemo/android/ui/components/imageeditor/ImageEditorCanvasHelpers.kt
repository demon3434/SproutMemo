package com.sproutmemo.android.ui.components.imageeditor

import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.hypot

internal enum class TextHandleAction { DELETE, EDIT, RESIZE }

internal fun hitTestTextHandle(pos: Offset, box: RectF, hitRadius: Float): TextHandleAction? {
    fun near(x: Float, y: Float): Boolean =
        hypot((pos.x - x).toDouble(), (pos.y - y).toDouble()) <= hitRadius
    if (near(box.right, box.top)) return TextHandleAction.DELETE
    if (near(box.left, box.top)) return TextHandleAction.EDIT
    if (near(box.right, box.bottom)) return TextHandleAction.RESIZE
    return null
}

internal fun isDrawableTool(tool: EditorTool): Boolean = when (tool) {
    EditorTool.DOODLE, EditorTool.REDACT_BRUSH, EditorTool.REDACT_BOX,
    EditorTool.RECT, EditorTool.OVAL, EditorTool.LINE, EditorTool.ARROW -> true
    else -> false
}

internal fun buildDraftAnnotation(
    tool: EditorTool,
    points: List<NormPoint>,
    endPoint: NormPoint,
    colorArgb: Int,
    weight: StrokeWeight
): ImageAnnotation? {
    val start = points.firstOrNull() ?: return null
    return when (tool) {
        EditorTool.DOODLE -> ImageAnnotation.DoodlePath(points = points.toList(), colorArgb = colorArgb, strokeRatio = weight.ratio)
        EditorTool.REDACT_BRUSH -> ImageAnnotation.RedactPath(points = points.toList(), colorArgb = colorArgb, strokeRatio = weight.redactRatio)
        EditorTool.REDACT_BOX -> ImageAnnotation.RedactRect(start = start, end = endPoint, colorArgb = colorArgb)
        EditorTool.RECT -> ImageAnnotation.RectShape(start = start, end = endPoint, colorArgb = colorArgb, strokeRatio = weight.ratio)
        EditorTool.OVAL -> ImageAnnotation.OvalShape(start = start, end = endPoint, colorArgb = colorArgb, strokeRatio = weight.ratio)
        EditorTool.LINE -> ImageAnnotation.LineShape(start = start, end = endPoint, colorArgb = colorArgb, strokeRatio = weight.ratio)
        EditorTool.ARROW -> ImageAnnotation.ArrowShape(start = start, end = endPoint, colorArgb = colorArgb, strokeRatio = weight.ratio)
        else -> null
    }
}

internal fun shouldCommitAnnotation(annotation: ImageAnnotation, movedBeyondSlop: Boolean): Boolean = when (annotation) {
    is ImageAnnotation.DoodlePath -> annotation.points.isNotEmpty()
    is ImageAnnotation.RedactPath -> annotation.points.isNotEmpty()
    is ImageAnnotation.RedactRect -> movedBeyondSlop &&
        abs(annotation.end.x - annotation.start.x) > 0.015f &&
        abs(annotation.end.y - annotation.start.y) > 0.015f
    is ImageAnnotation.RectShape -> movedBeyondSlop &&
        (abs(annotation.end.x - annotation.start.x) > 0.015f || abs(annotation.end.y - annotation.start.y) > 0.015f)
    is ImageAnnotation.OvalShape -> movedBeyondSlop &&
        (abs(annotation.end.x - annotation.start.x) > 0.015f || abs(annotation.end.y - annotation.start.y) > 0.015f)
    is ImageAnnotation.LineShape -> movedBeyondSlop && distNorm(annotation.start, annotation.end) > 0.02f
    is ImageAnnotation.ArrowShape -> movedBeyondSlop && distNorm(annotation.start, annotation.end) > 0.02f
    is ImageAnnotation.TextItem -> annotation.text.isNotBlank()
}

internal fun hitTestTextItem(
    norm: NormPoint,
    annotations: List<ImageAnnotation>,
    canvasWidth: Float,
    canvasHeight: Float
): ImageAnnotation.TextItem? {
    val padding = 0.02f
    return annotations.filterIsInstance<ImageAnnotation.TextItem>().asReversed().firstOrNull { item ->
        val bounds = ImageEditorRenderer.measureTextNormalizedRect(item, canvasWidth, canvasHeight)
        norm.x in (bounds.left - padding)..(bounds.right + padding) &&
            norm.y in (bounds.top - padding)..(bounds.bottom + padding)
    }
}

internal fun computeImageDisplayRect(container: IntSize, imgW: Int, imgH: Int): Rect {
    if (container.width <= 0 || container.height <= 0 || imgW <= 0 || imgH <= 0) return Rect.Zero
    val cw = container.width.toFloat()
    val ch = container.height.toFloat()
    val scale = minOf(cw / imgW.toFloat(), ch / imgH.toFloat())
    val dispW = imgW * scale
    val dispH = imgH * scale
    val left = (cw - dispW) / 2f
    val top = (ch - dispH) / 2f
    return Rect(left, top, left + dispW, top + dispH)
}

internal fun screenToCanvasPx(screenPos: Offset, containerSize: IntSize, zoomScale: Float, panOffset: Offset): Offset {
    val cx = containerSize.width / 2f
    val cy = containerSize.height / 2f
    return Offset(cx + (screenPos.x - cx - panOffset.x) / zoomScale, cy + (screenPos.y - cy - panOffset.y) / zoomScale)
}

internal fun canvasPxToNormalized(canvasPx: Offset, displayRect: Rect): NormPoint {
    val nx = ((canvasPx.x - displayRect.left) / displayRect.width).coerceIn(0f, 1f)
    val ny = ((canvasPx.y - displayRect.top) / displayRect.height).coerceIn(0f, 1f)
    return NormPoint(nx, ny)
}

internal fun clampPan(pan: Offset, containerSize: IntSize, scale: Float): Offset {
    if (scale <= 1f) return Offset.Zero
    val maxX = ((containerSize.width * (scale - 1f)) / 2f).coerceAtLeast(0f)
    val maxY = ((containerSize.height * (scale - 1f)) / 2f).coerceAtLeast(0f)
    return Offset(pan.x.coerceIn(-maxX, maxX), pan.y.coerceIn(-maxY, maxY))
}

internal fun distNorm(a: NormPoint, b: NormPoint): Float =
    hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()).toFloat()

