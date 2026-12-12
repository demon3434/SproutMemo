package com.sproutmemo.android.ui.components.imageeditor

import java.util.UUID
import kotlin.math.abs

enum class EditorPrimaryCategory(val label: String, val iconName: String) {
    CROP("裁剪", "crop"),
    TRANSFORM("旋转", "rotate-cw"),
    DOODLE("涂鸦", "pen"),
    REDACT("涂改", "eraser"),
    SHAPE("图形", "shapes"),
    TEXT("文字", "type")
}

enum class EditorTool(val label: String) {
    NONE("浏览"),
    CROP("裁剪"),
    DOODLE("涂鸦"),
    REDACT_BRUSH("涂改"),
    REDACT_BOX("遮挡框"),
    RECT("方框"),
    OVAL("圆圈"),
    LINE("直线"),
    ARROW("箭头"),
    TEXT("文字")
}

enum class CropAspectRatio(
    val label: String,
    val ratio: Float,
    val isPortrait: Boolean = false,
    val isSquare: Boolean = false
) {
    SQUARE("1:1", 1f, isPortrait = false, isSquare = true),
    RATIO_3_4("3:4", 3f / 4f, isPortrait = true),
    RATIO_4_3("4:3", 4f / 3f, isPortrait = false),
    RATIO_9_16("9:16", 9f / 16f, isPortrait = true),
    RATIO_16_9("16:9", 16f / 9f, isPortrait = false);

    fun targetPixelRatio(): Float = ratio
}

enum class CropHandle {
    TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT,
    LEFT, TOP, RIGHT, BOTTOM,
    INTERIOR
}

enum class StrokeWeight(val label: String, val ratio: Float, val redactRatio: Float) {
    THIN("细", 0.004f, 0.022f),
    MEDIUM("中", 0.008f, 0.042f),
    THICK("粗", 0.014f, 0.072f)
}

object TextScaleBounds {
    const val MIN_RATIO = 0.020f
    const val MAX_RATIO = 0.140f
    const val DEFAULT_RATIO = 0.046f

    fun clamp(ratio: Float): Float = ratio.coerceIn(MIN_RATIO, MAX_RATIO)
}

enum class TextSizeLevel(val label: String, val ratio: Float) {
    SMALL("小", 0.032f),
    MEDIUM("中", 0.046f),
    LARGE("大", 0.064f)
}

enum class TextBadgeStyle(val label: String) {
    OUTLINE("无底"),
    LIGHT_PILL("浅底"),
    DARK_PILL("深底")
}

object EditorPalette {
    val RED = 0xFFEF4444.toInt()
    val BLUE = 0xFF2563EB.toInt()
    val GREEN = 0xFF10B981.toInt()
    val AMBER = 0xFFF59E0B.toInt()
    val INK = 0xFF1F2937.toInt()
    val PAPER_WHITE = 0xFFFFFFFF.toInt()

    val drawColors = listOf(RED, BLUE, GREEN, AMBER, INK, PAPER_WHITE)
    val redactColors = listOf(PAPER_WHITE, 0xFFFAF6EE.toInt(), INK, 0xFF9CA3AF.toInt())

    val extendedColors = listOf(
        0xFFEF4444.toInt(), 0xFFDC2626.toInt(), 0xFFF97316.toInt(), 0xFFF59E0B.toInt(),
        0xFFEAB308.toInt(), 0xFF84CC16.toInt(), 0xFF10B981.toInt(), 0xFF06B6D4.toInt(),
        0xFF3B82F6.toInt(), 0xFF2563EB.toInt(), 0xFF6366F1.toInt(), 0xFF8B5CF6.toInt(),
        0xFFD946EF.toInt(), 0xFFEC4899.toInt(), 0xFFF43F5E.toInt(), 0xFF78716C.toInt(),
        0xFFFFFFFF.toInt(), 0xFFFAF6EE.toInt(), 0xFFE5E7EB.toInt(), 0xFF9CA3AF.toInt(),
        0xFF4B5563.toInt(), 0xFF1F2937.toInt(), 0xFF111827.toInt(), 0xFF000000.toInt()
    )
}

data class NormPoint(val x: Float, val y: Float)

data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    fun isFullImage(epsilon: Float = 0.005f): Boolean {
        return left <= epsilon && top <= epsilon && right >= 1f - epsilon && bottom >= 1f - epsilon
    }

    fun moveBy(dx: Float, dy: Float): NormalizedCropRect {
        val w = width
        val h = height
        val newLeft = (left + dx).coerceIn(0f, (1f - w).coerceAtLeast(0f))
        val newTop = (top + dy).coerceIn(0f, (1f - h).coerceAtLeast(0f))
        return NormalizedCropRect(newLeft, newTop, (newLeft + w).coerceAtMost(1f), (newTop + h).coerceAtMost(1f))
    }

    fun resize(
        handle: CropHandle,
        dx: Float,
        dy: Float,
        lockedPixelRatio: Float?,
        imageAspect: Float,
        minSpan: Float = 0.08f
    ): NormalizedCropRect {
        if (handle == CropHandle.INTERIOR) return moveBy(dx, dy)
        if (lockedPixelRatio == null || imageAspect <= 0f) {
            return resizeFreeform(handle, dx, dy, minSpan)
        }
        return resizeLockedRatio(handle, dx, dy, lockedPixelRatio / imageAspect, minSpan)
    }

    private fun resizeFreeform(handle: CropHandle, dx: Float, dy: Float, minSpan: Float): NormalizedCropRect {
        val maxLeft = (right - minSpan).coerceAtLeast(0f)
        val maxTop = (bottom - minSpan).coerceAtLeast(0f)
        val minRight = (left + minSpan).coerceAtMost(1f)
        val minBottom = (top + minSpan).coerceAtMost(1f)
        return when (handle) {
            CropHandle.TOP_LEFT -> copy(
                left = (left + dx).coerceIn(0f, maxLeft),
                top = (top + dy).coerceIn(0f, maxTop)
            )
            CropHandle.TOP_RIGHT -> copy(
                right = (right + dx).coerceIn(minRight, 1f),
                top = (top + dy).coerceIn(0f, maxTop)
            )
            CropHandle.BOTTOM_LEFT -> copy(
                left = (left + dx).coerceIn(0f, maxLeft),
                bottom = (bottom + dy).coerceIn(minBottom, 1f)
            )
            CropHandle.BOTTOM_RIGHT -> copy(
                right = (right + dx).coerceIn(minRight, 1f),
                bottom = (bottom + dy).coerceIn(minBottom, 1f)
            )
            CropHandle.LEFT -> copy(left = (left + dx).coerceIn(0f, maxLeft))
            CropHandle.RIGHT -> copy(right = (right + dx).coerceIn(minRight, 1f))
            CropHandle.TOP -> copy(top = (top + dy).coerceIn(0f, maxTop))
            CropHandle.BOTTOM -> copy(bottom = (bottom + dy).coerceIn(minBottom, 1f))
            CropHandle.INTERIOR -> this
        }
    }

    private fun resizeLockedRatio(
        handle: CropHandle,
        dx: Float,
        dy: Float,
        normRatio: Float,
        minSpan: Float
    ): NormalizedCropRect {
        val safeRatio = normRatio.coerceIn(0.05f, 20f)
        val minW = if (safeRatio >= 1f) (minSpan * safeRatio).coerceAtMost(0.9f) else minSpan
        val minH = (minW / safeRatio).coerceAtLeast(minSpan).coerceAtMost(0.9f)
        val effectiveMinW = minH * safeRatio

        return when (handle) {
            CropHandle.TOP_LEFT -> {
                val maxW = minOf(right, bottom * safeRatio)
                val targetW = desiredCornerWidth(dx, dy, -1, -1, safeRatio)
                    .coerceIn(minOf(effectiveMinW, maxW), maxW)
                val targetH = targetW / safeRatio
                NormalizedCropRect(right - targetW, bottom - targetH, right, bottom)
            }
            CropHandle.TOP_RIGHT -> {
                val maxW = minOf(1f - left, bottom * safeRatio)
                val targetW = desiredCornerWidth(dx, dy, +1, -1, safeRatio)
                    .coerceIn(minOf(effectiveMinW, maxW), maxW)
                val targetH = targetW / safeRatio
                NormalizedCropRect(left, bottom - targetH, left + targetW, bottom)
            }
            CropHandle.BOTTOM_LEFT -> {
                val maxW = minOf(right, (1f - top) * safeRatio)
                val targetW = desiredCornerWidth(dx, dy, -1, +1, safeRatio)
                    .coerceIn(minOf(effectiveMinW, maxW), maxW)
                val targetH = targetW / safeRatio
                NormalizedCropRect(right - targetW, top, right, top + targetH)
            }
            CropHandle.BOTTOM_RIGHT -> {
                val maxW = minOf(1f - left, (1f - top) * safeRatio)
                val targetW = desiredCornerWidth(dx, dy, +1, +1, safeRatio)
                    .coerceIn(minOf(effectiveMinW, maxW), maxW)
                val targetH = targetW / safeRatio
                NormalizedCropRect(left, top, left + targetW, top + targetH)
            }
            CropHandle.RIGHT -> {
                val maxW = minOf(1f - left, safeRatio)
                val newW = (width + dx).coerceIn(minOf(effectiveMinW, maxW), maxW)
                val newH = newW / safeRatio
                val newTop = ((top + bottom) / 2f - newH / 2f).coerceIn(0f, (1f - newH).coerceAtLeast(0f))
                NormalizedCropRect(left, newTop, left + newW, newTop + newH)
            }
            CropHandle.LEFT -> {
                val maxW = minOf(right, safeRatio)
                val newW = (width - dx).coerceIn(minOf(effectiveMinW, maxW), maxW)
                val newH = newW / safeRatio
                val newTop = ((top + bottom) / 2f - newH / 2f).coerceIn(0f, (1f - newH).coerceAtLeast(0f))
                NormalizedCropRect(right - newW, newTop, right, newTop + newH)
            }
            CropHandle.BOTTOM -> {
                val maxH = minOf(1f - top, 1f / safeRatio)
                val minEdgeH = minOf(minH, maxH)
                val newH = (height + dy).coerceIn(minEdgeH, maxH)
                val newW = newH * safeRatio
                val newLeft = ((left + right) / 2f - newW / 2f).coerceIn(0f, (1f - newW).coerceAtLeast(0f))
                NormalizedCropRect(newLeft, top, newLeft + newW, top + newH)
            }
            CropHandle.TOP -> {
                val maxH = minOf(bottom, 1f / safeRatio)
                val minEdgeH = minOf(minH, maxH)
                val newH = (height - dy).coerceIn(minEdgeH, maxH)
                val newW = newH * safeRatio
                val newLeft = ((left + right) / 2f - newW / 2f).coerceIn(0f, (1f - newW).coerceAtLeast(0f))
                NormalizedCropRect(newLeft, bottom - newH, newLeft + newW, bottom)
            }
            CropHandle.INTERIOR -> this
        }
    }

    private fun desiredCornerWidth(
        dx: Float,
        dy: Float,
        signX: Int,
        signY: Int,
        normRatio: Float
    ): Float {
        val candW = width + signX * dx
        val candH = height + signY * dy
        return if (abs(dx) >= abs(dy * normRatio)) candW else candH * normRatio
    }

    companion object {
        fun fitAspectRatio(targetPixelRatio: Float, imageAspect: Float): NormalizedCropRect {
            val safeAspect = imageAspect.coerceAtLeast(0.05f)
            val normRatio = (targetPixelRatio / safeAspect).coerceIn(0.05f, 20f)
            val w: Float
            val h: Float
            if (normRatio >= 1f) {
                w = 1f
                h = 1f / normRatio
            } else {
                h = 1f
                w = normRatio
            }
            val l = (1f - w) / 2f
            val t = (1f - h) / 2f
            return NormalizedCropRect(l, t, l + w, t + h)
        }
    }
}

sealed class ImageAnnotation {
    abstract val id: String

    data class DoodlePath(
        override val id: String = UUID.randomUUID().toString(),
        val points: List<NormPoint>,
        val colorArgb: Int,
        val strokeRatio: Float
    ) : ImageAnnotation()

    data class RedactPath(
        override val id: String = UUID.randomUUID().toString(),
        val points: List<NormPoint>,
        val colorArgb: Int,
        val strokeRatio: Float
    ) : ImageAnnotation()

    data class RedactRect(
        override val id: String = UUID.randomUUID().toString(),
        val start: NormPoint,
        val end: NormPoint,
        val colorArgb: Int
    ) : ImageAnnotation()

    data class RectShape(
        override val id: String = UUID.randomUUID().toString(),
        val start: NormPoint,
        val end: NormPoint,
        val colorArgb: Int,
        val strokeRatio: Float
    ) : ImageAnnotation()

    data class OvalShape(
        override val id: String = UUID.randomUUID().toString(),
        val start: NormPoint,
        val end: NormPoint,
        val colorArgb: Int,
        val strokeRatio: Float
    ) : ImageAnnotation()

    data class LineShape(
        override val id: String = UUID.randomUUID().toString(),
        val start: NormPoint,
        val end: NormPoint,
        val colorArgb: Int,
        val strokeRatio: Float
    ) : ImageAnnotation()

    data class ArrowShape(
        override val id: String = UUID.randomUUID().toString(),
        val start: NormPoint,
        val end: NormPoint,
        val colorArgb: Int,
        val strokeRatio: Float
    ) : ImageAnnotation()

    data class TextItem(
        override val id: String = UUID.randomUUID().toString(),
        val text: String,
        val position: NormPoint,
        val colorArgb: Int,
        val fontSizeRatio: Float,
        val style: TextBadgeStyle
    ) : ImageAnnotation()
}

