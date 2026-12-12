package com.sproutmemo.android.ui.components.imageeditor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

object ImageEditorRenderer {

    fun drawAnnotations(
        canvas: Canvas,
        width: Float,
        height: Float,
        annotations: List<ImageAnnotation>,
        originX: Float = 0f,
        originY: Float = 0f,
        selectedTextId: String? = null,
        handleRadiusPx: Float = 0f
    ) {
        if (width <= 0f || height <= 0f || annotations.isEmpty()) return
        val baseDim = min(width, height)

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        annotations.forEach { item ->
            when (item) {
                is ImageAnnotation.DoodlePath -> drawSmoothPath(
                    canvas, item.points, item.colorArgb, item.strokeRatio * baseDim,
                    originX, originY, width, height, strokePaint, fillPaint
                )
                is ImageAnnotation.RedactPath -> drawSmoothPath(
                    canvas, item.points, item.colorArgb, item.strokeRatio * baseDim,
                    originX, originY, width, height, strokePaint, fillPaint
                )
                is ImageAnnotation.RedactRect -> {
                    fillPaint.color = item.colorArgb
                    val rect = rectFromPoints(item.start, item.end, originX, originY, width, height)
                    canvas.drawRect(rect, fillPaint)
                }
                is ImageAnnotation.RectShape -> {
                    strokePaint.color = item.colorArgb
                    strokePaint.strokeWidth = (item.strokeRatio * baseDim).coerceAtLeast(2f)
                    val rect = rectFromPoints(item.start, item.end, originX, originY, width, height)
                    canvas.drawRect(rect, strokePaint)
                }
                is ImageAnnotation.OvalShape -> {
                    strokePaint.color = item.colorArgb
                    strokePaint.strokeWidth = (item.strokeRatio * baseDim).coerceAtLeast(2f)
                    val rect = rectFromPoints(item.start, item.end, originX, originY, width, height)
                    canvas.drawOval(rect, strokePaint)
                }
                is ImageAnnotation.LineShape -> {
                    strokePaint.color = item.colorArgb
                    strokePaint.strokeWidth = (item.strokeRatio * baseDim).coerceAtLeast(2f)
                    canvas.drawLine(
                        originX + item.start.x * width,
                        originY + item.start.y * height,
                        originX + item.end.x * width,
                        originY + item.end.y * height,
                        strokePaint
                    )
                }
                is ImageAnnotation.ArrowShape -> drawArrow(
                    canvas, item, baseDim, originX, originY, width, height, strokePaint, fillPaint
                )
                is ImageAnnotation.TextItem -> drawTextItem(
                    canvas, item, baseDim, originX, originY, width, height,
                    isSelected = item.id == selectedTextId,
                    handleRadiusPx = handleRadiusPx
                )
            }
        }
    }

    private fun drawSmoothPath(
        canvas: Canvas,
        points: List<NormPoint>,
        colorArgb: Int,
        strokePx: Float,
        originX: Float,
        originY: Float,
        width: Float,
        height: Float,
        strokePaint: Paint,
        fillPaint: Paint
    ) {
        if (points.isEmpty()) return
        val sw = strokePx.coerceAtLeast(2f)
        if (points.size == 1) {
            fillPaint.color = colorArgb
            canvas.drawCircle(
                originX + points[0].x * width,
                originY + points[0].y * height,
                sw / 2f,
                fillPaint
            )
            return
        }
        val path = Path()
        var prevX = originX + points[0].x * width
        var prevY = originY + points[0].y * height
        path.moveTo(prevX, prevY)
        for (i in 1 until points.size) {
            val curX = originX + points[i].x * width
            val curY = originY + points[i].y * height
            val midX = (prevX + curX) / 2f
            val midY = (prevY + curY) / 2f
            path.quadTo(prevX, prevY, midX, midY)
            prevX = curX
            prevY = curY
        }
        path.lineTo(prevX, prevY)
        strokePaint.color = colorArgb
        strokePaint.strokeWidth = sw
        canvas.drawPath(path, strokePaint)
    }

    internal fun computeArrowHeadLength(
        strokeWidthPx: Float,
        baseDim: Float,
        lineLengthPx: Float
    ): Float {
        val maxHeadLen = min(baseDim * 0.09f, lineLengthPx * 0.65f).coerceAtLeast(1f)
        val minHeadLen = min(14f, maxHeadLen)
        return (strokeWidthPx * 4.2f).coerceIn(minHeadLen, maxHeadLen)
    }

    private fun drawArrow(
        canvas: Canvas,
        item: ImageAnnotation.ArrowShape,
        baseDim: Float,
        originX: Float,
        originY: Float,
        width: Float,
        height: Float,
        strokePaint: Paint,
        fillPaint: Paint
    ) {
        val sx = originX + item.start.x * width
        val sy = originY + item.start.y * height
        val ex = originX + item.end.x * width
        val ey = originY + item.end.y * height
        val dx = ex - sx
        val dy = ey - sy
        val len = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val sw = (item.strokeRatio * baseDim).coerceAtLeast(2f)

        if (len < 4f) {
            fillPaint.color = item.colorArgb
            canvas.drawCircle(sx, sy, sw / 2f, fillPaint)
            return
        }

        val headLen = computeArrowHeadLength(sw, baseDim, len)
        val angle = atan2(dy.toDouble(), dx.toDouble())
        val wingAngle = Math.toRadians(28.0)

        val tipBackX = ex - (headLen * 0.65f) * cos(angle).toFloat()
        val tipBackY = ey - (headLen * 0.65f) * sin(angle).toFloat()

        strokePaint.color = item.colorArgb
        strokePaint.strokeWidth = sw
        canvas.drawLine(sx, sy, tipBackX, tipBackY, strokePaint)

        val p1x = ex - headLen * cos(angle - wingAngle).toFloat()
        val p1y = ey - headLen * sin(angle - wingAngle).toFloat()
        val p2x = ex - headLen * cos(angle + wingAngle).toFloat()
        val p2y = ey - headLen * sin(angle + wingAngle).toFloat()

        val headPath = Path().apply {
            moveTo(ex, ey)
            lineTo(p1x, p1y)
            lineTo(p2x, p2y)
            close()
        }
        fillPaint.color = item.colorArgb
        canvas.drawPath(headPath, fillPaint)
    }

    fun measureTextNormalizedRect(
        item: ImageAnnotation.TextItem,
        canvasWidth: Float,
        canvasHeight: Float
    ): RectF {
        if (canvasWidth <= 0f || canvasHeight <= 0f) return RectF()
        val layout = computeTextLayout(item, min(canvasWidth, canvasHeight), 0f, 0f, canvasWidth, canvasHeight)
        return RectF(
            layout.box.left / canvasWidth,
            layout.box.top / canvasHeight,
            layout.box.right / canvasWidth,
            layout.box.bottom / canvasHeight
        )
    }

    fun measureTextBoxPx(
        item: ImageAnnotation.TextItem,
        canvasWidth: Float,
        canvasHeight: Float,
        originX: Float = 0f,
        originY: Float = 0f
    ): RectF {
        if (canvasWidth <= 0f || canvasHeight <= 0f) return RectF()
        val layout = computeTextLayout(
            item, min(canvasWidth, canvasHeight), originX, originY, canvasWidth, canvasHeight
        )
        return RectF(layout.box).apply { inset(-8f, -8f) }
    }

    private data class ComputedTextLayout(
        val lines: List<String>,
        val fontSizePx: Float,
        val lineHeight: Float,
        val padH: Float,
        val padV: Float,
        val box: RectF,
        val textPaint: TextPaint
    )

    private fun computeTextLayout(
        item: ImageAnnotation.TextItem,
        baseDim: Float,
        originX: Float,
        originY: Float,
        width: Float,
        height: Float
    ): ComputedTextLayout {
        val fontSizePx = (item.fontSizeRatio * baseDim).coerceAtLeast(16f)
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = fontSizePx
            isFakeBoldText = true
        }
        val lines = item.text.split('\n').ifEmpty { listOf("") }
        var maxLineW = 0f
        lines.forEach { line ->
            val w = textPaint.measureText(line.ifEmpty { " " })
            if (w > maxLineW) maxLineW = w
        }
        val fm = textPaint.fontMetrics
        val lineHeight = (fm.descent - fm.ascent) * 1.15f
        val padH = fontSizePx * 0.42f
        val padV = fontSizePx * 0.28f
        val boxW = maxLineW + padH * 2f
        val boxH = lineHeight * lines.size + padV * 2f
        val cx = originX + item.position.x * width
        val cy = originY + item.position.y * height
        val box = RectF(cx - boxW / 2f, cy - boxH / 2f, cx + boxW / 2f, cy + boxH / 2f)
        return ComputedTextLayout(lines, fontSizePx, lineHeight, padH, padV, box, textPaint)
    }

    private fun drawTextItem(
        canvas: Canvas,
        item: ImageAnnotation.TextItem,
        baseDim: Float,
        originX: Float,
        originY: Float,
        width: Float,
        height: Float,
        isSelected: Boolean,
        handleRadiusPx: Float
    ) {
        if (item.text.isBlank()) return
        val layout = computeTextLayout(item, baseDim, originX, originY, width, height)
        val radius = layout.fontSizePx * 0.35f

        when (item.style) {
            TextBadgeStyle.LIGHT_PILL -> {
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.argb(236, 255, 253, 248)
                }
                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = (layout.fontSizePx * 0.08f).coerceAtLeast(1.5f)
                    color = item.colorArgb
                }
                canvas.drawRoundRect(layout.box, radius, radius, bgPaint)
                canvas.drawRoundRect(layout.box, radius, radius, borderPaint)
            }
            TextBadgeStyle.DARK_PILL -> {
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.argb(220, 24, 24, 27)
                }
                canvas.drawRoundRect(layout.box, radius, radius, bgPaint)
            }
            TextBadgeStyle.OUTLINE -> Unit
        }

        val fm = layout.textPaint.fontMetrics
        var y = layout.box.top + layout.padV - fm.ascent
        val x = layout.box.left + layout.padH

        layout.lines.forEach { line ->
            if (item.style == TextBadgeStyle.OUTLINE) {
                val haloPaint = TextPaint(layout.textPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = (layout.fontSizePx * 0.18f).coerceAtLeast(2.5f)
                    strokeJoin = Paint.Join.ROUND
                    color = if (isColorLight(item.colorArgb)) Color.argb(220, 17, 24, 39) else Color.WHITE
                }
                canvas.drawText(line, x, y, haloPaint)
            }
            layout.textPaint.style = Paint.Style.FILL
            layout.textPaint.color = if (item.style == TextBadgeStyle.DARK_PILL && item.colorArgb == EditorPalette.INK) {
                Color.WHITE
            } else {
                item.colorArgb
            }
            canvas.drawText(line, x, y, layout.textPaint)
            y += layout.lineHeight
        }

        if (isSelected) {
            val selectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3f
                color = Color.rgb(59, 130, 246)
                pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
            }
            val expand = RectF(layout.box).apply { inset(-8f, -8f) }
            canvas.drawRoundRect(expand, radius + 4f, radius + 4f, selectPaint)
            if (handleRadiusPx > 0f) {
                drawTextSelectionHandles(canvas, expand, handleRadiusPx)
            }
        }
    }

    private fun drawTextSelectionHandles(canvas: Canvas, box: RectF, r: Float) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeWidth = (r * 0.14f).coerceAtLeast(1.8f)
        }
        val iconStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = (r * 0.17f).coerceAtLeast(2f)
        }
        val d = r * 0.44f

        // Top-right: delete (cross)
        fill.color = Color.rgb(239, 68, 68)
        canvas.drawCircle(box.right, box.top, r, fill)
        canvas.drawCircle(box.right, box.top, r, ring)
        canvas.drawLine(box.right - d, box.top - d, box.right + d, box.top + d, iconStroke)
        canvas.drawLine(box.right + d, box.top - d, box.right - d, box.top + d, iconStroke)

        // Top-left: edit text (pencil nib)
        fill.color = Color.rgb(38, 38, 41)
        canvas.drawCircle(box.left, box.top, r, fill)
        canvas.drawCircle(box.left, box.top, r, ring)
        canvas.drawLine(box.left - d * 0.8f, box.top + d * 0.8f, box.left + d * 0.8f, box.top - d * 0.8f, iconStroke)
        canvas.drawLine(box.left - d * 0.9f, box.top + d * 0.9f, box.left - d * 0.25f, box.top + d * 0.9f, iconStroke)

        // Bottom-right: freeform resize (diagonal double arrow)
        fill.color = Color.rgb(37, 99, 235)
        canvas.drawCircle(box.right, box.bottom, r, fill)
        canvas.drawCircle(box.right, box.bottom, r, ring)
        val ar = d * 0.92f
        val tip = d * 0.48f
        canvas.drawLine(box.right - ar, box.bottom - ar, box.right + ar, box.bottom + ar, iconStroke)
        canvas.drawLine(box.right - ar, box.bottom - ar, box.right - ar + tip, box.bottom - ar, iconStroke)
        canvas.drawLine(box.right - ar, box.bottom - ar, box.right - ar, box.bottom - ar + tip, iconStroke)
        canvas.drawLine(box.right + ar, box.bottom + ar, box.right + ar - tip, box.bottom + ar, iconStroke)
        canvas.drawLine(box.right + ar, box.bottom + ar, box.right + ar, box.bottom + ar - tip, iconStroke)
    }

    private fun isColorLight(colorArgb: Int): Boolean {
        val r = Color.red(colorArgb)
        val g = Color.green(colorArgb)
        val b = Color.blue(colorArgb)
        val lum = (0.299 * r + 0.587 * g + 0.114 * b)
        return lum >= 165.0
    }

    private fun rectFromPoints(
        a: NormPoint,
        b: NormPoint,
        originX: Float,
        originY: Float,
        width: Float,
        height: Float
    ): RectF {
        return RectF(
            originX + min(a.x, b.x) * width,
            originY + min(a.y, b.y) * height,
            originX + max(a.x, b.x) * width,
            originY + max(a.y, b.y) * height
        )
    }

    fun bakeBitmap(
        base: Bitmap,
        annotations: List<ImageAnnotation>,
        cropRect: NormalizedCropRect? = null,
        rotateDegrees: Float = 0f,
        flipHorizontal: Boolean = false,
        flipVertical: Boolean = false
    ): Bitmap {
        var result = base.copy(Bitmap.Config.ARGB_8888, true)
        if (annotations.isNotEmpty()) {
            val canvas = Canvas(result)
            drawAnnotations(canvas, result.width.toFloat(), result.height.toFloat(), annotations)
        }
        if (cropRect != null && !cropRect.isFullImage()) {
            val leftPx = (cropRect.left * result.width).roundToInt().coerceIn(0, (result.width - 16).coerceAtLeast(0))
            val topPx = (cropRect.top * result.height).roundToInt().coerceIn(0, (result.height - 16).coerceAtLeast(0))
            val rightPx = (cropRect.right * result.width).roundToInt()
                .coerceIn((leftPx + 16).coerceAtMost(result.width), result.width)
            val bottomPx = (cropRect.bottom * result.height).roundToInt()
                .coerceIn((topPx + 16).coerceAtMost(result.height), result.height)
            val cropW = (rightPx - leftPx).coerceAtLeast(1)
            val cropH = (bottomPx - topPx).coerceAtLeast(1)
            val cropped = Bitmap.createBitmap(result, leftPx, topPx, cropW, cropH)
            if (cropped !== result) {
                result.recycle()
                result = cropped
            }
        }
        val matrix = Matrix()
        if (rotateDegrees % 360f != 0f) {
            matrix.postRotate(rotateDegrees)
        }
        if (flipHorizontal || flipVertical) {
            matrix.postScale(if (flipHorizontal) -1f else 1f, if (flipVertical) -1f else 1f)
        }
        if (!matrix.isIdentity) {
            val transformed = Bitmap.createBitmap(result, 0, 0, result.width, result.height, matrix, true)
            if (transformed !== result) {
                result.recycle()
                result = transformed
            }
        }
        if (result.config != Bitmap.Config.ARGB_8888 || !result.isMutable) {
            val mutable = result.copy(Bitmap.Config.ARGB_8888, true)
            if (mutable !== result) result.recycle()
            result = mutable
        }
        return result
    }
}
