package com.sproutmemo.android.ui.components.imageeditor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs

@Composable
internal fun ImageEditorCropOverlay(
    imageDisplayRect: Rect,
    cropRect: NormalizedCropRect,
    aspectRatio: CropAspectRatio?,
    imageAspect: Float,
    onCropChange: (NormalizedCropRect) -> Unit,
    onCropDragStart: () -> Unit = {},
    onCropDragEnd: (changed: Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    if (imageDisplayRect.width <= 1f || imageDisplayRect.height <= 1f) return

    val currentCrop by rememberUpdatedState(cropRect)
    val currentAspectRatio by rememberUpdatedState(aspectRatio)
    val currentImageAspect by rememberUpdatedState(imageAspect)
    val currentDisplayRect by rememberUpdatedState(imageDisplayRect)
    val currentOnCropChange by rememberUpdatedState(onCropChange)
    val currentOnCropDragStart by rememberUpdatedState(onCropDragStart)
    val currentOnCropDragEnd by rememberUpdatedState(onCropDragEnd)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                val cornerSlop = 28.dp.toPx()
                val edgeSlop = 22.dp.toPx()

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val rect = currentDisplayRect
                    if (rect.width <= 1f || rect.height <= 1f) return@awaitEachGesture

                    val handle = hitTestCropHandle(
                        pos = down.position,
                        displayRect = rect,
                        crop = currentCrop,
                        cornerSlop = cornerSlop,
                        edgeSlop = edgeSlop
                    ) ?: return@awaitEachGesture

                    down.consume()
                    var prevPos = down.position
                    var didChange = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        val delta = change.position - prevPos
                        prevPos = change.position
                        change.consume()

                        if (delta != Offset.Zero) {
                            val ndx = delta.x / rect.width
                            val ndy = delta.y / rect.height
                            val lockedRatio = currentAspectRatio?.targetPixelRatio()
                            val updated = currentCrop.resize(
                                handle = handle,
                                dx = ndx,
                                dy = ndy,
                                lockedPixelRatio = lockedRatio,
                                imageAspect = currentImageAspect
                            )
                            if (updated != currentCrop) {
                                if (!didChange) {
                                    didChange = true
                                    currentOnCropDragStart()
                                }
                                currentOnCropChange(updated)
                            }
                        }
                    }
                    currentOnCropDragEnd(didChange)
                }
            }
    ) {
        val leftPx = imageDisplayRect.left + cropRect.left * imageDisplayRect.width
        val topPx = imageDisplayRect.top + cropRect.top * imageDisplayRect.height
        val rightPx = imageDisplayRect.left + cropRect.right * imageDisplayRect.width
        val bottomPx = imageDisplayRect.top + cropRect.bottom * imageDisplayRect.height
        val cropW = (rightPx - leftPx).coerceAtLeast(1f)
        val cropH = (bottomPx - topPx).coerceAtLeast(1f)

        val scrimColor = Color.Black.copy(alpha = 0.58f)
        // Top scrim
        if (topPx > imageDisplayRect.top) {
            drawRect(
                color = scrimColor,
                topLeft = Offset(imageDisplayRect.left, imageDisplayRect.top),
                size = Size(imageDisplayRect.width, topPx - imageDisplayRect.top)
            )
        }
        // Bottom scrim
        if (bottomPx < imageDisplayRect.bottom) {
            drawRect(
                color = scrimColor,
                topLeft = Offset(imageDisplayRect.left, bottomPx),
                size = Size(imageDisplayRect.width, imageDisplayRect.bottom - bottomPx)
            )
        }
        // Left scrim
        if (leftPx > imageDisplayRect.left) {
            drawRect(
                color = scrimColor,
                topLeft = Offset(imageDisplayRect.left, topPx),
                size = Size(leftPx - imageDisplayRect.left, cropH)
            )
        }
        // Right scrim
        if (rightPx < imageDisplayRect.right) {
            drawRect(
                color = scrimColor,
                topLeft = Offset(rightPx, topPx),
                size = Size(imageDisplayRect.right - rightPx, cropH)
            )
        }

        // Rule-of-thirds gridlines
        val gridColor = Color.White.copy(alpha = 0.42f)
        val gridStroke = 1.dp.toPx()
        for (i in 1..2) {
            val gx = leftPx + cropW * (i / 3f)
            val gy = topPx + cropH * (i / 3f)
            drawLine(gridColor, Offset(gx, topPx), Offset(gx, bottomPx), strokeWidth = gridStroke)
            drawLine(gridColor, Offset(leftPx, gy), Offset(rightPx, gy), strokeWidth = gridStroke)
        }

        // Outer crop border
        drawRect(
            color = Color.White,
            topLeft = Offset(leftPx, topPx),
            size = Size(cropW, cropH),
            style = Stroke(width = 1.6.dp.toPx())
        )

        // Corner L-brackets
        val arm = minOf(20.dp.toPx(), cropW * 0.35f, cropH * 0.35f)
        val cornerStroke = 3.5.dp.toPx()
        val corners = listOf(
            Triple(Offset(leftPx, topPx), Offset(leftPx + arm, topPx), Offset(leftPx, topPx + arm)),
            Triple(Offset(rightPx, topPx), Offset(rightPx - arm, topPx), Offset(rightPx, topPx + arm)),
            Triple(Offset(leftPx, bottomPx), Offset(leftPx + arm, bottomPx), Offset(leftPx, bottomPx - arm)),
            Triple(Offset(rightPx, bottomPx), Offset(rightPx - arm, bottomPx), Offset(rightPx, bottomPx - arm))
        )
        corners.forEach { (vertex, hEnd, vEnd) ->
            drawLine(Color.White, vertex, hEnd, strokeWidth = cornerStroke, cap = StrokeCap.Round)
            drawLine(Color.White, vertex, vEnd, strokeWidth = cornerStroke, cap = StrokeCap.Round)
        }

        // Mid-edge grip bars
        val edgeArm = minOf(12.dp.toPx(), cropW * 0.2f, cropH * 0.2f)
        val midX = (leftPx + rightPx) / 2f
        val midY = (topPx + bottomPx) / 2f
        drawLine(Color.White, Offset(midX - edgeArm, topPx), Offset(midX + edgeArm, topPx), strokeWidth = cornerStroke, cap = StrokeCap.Round)
        drawLine(Color.White, Offset(midX - edgeArm, bottomPx), Offset(midX + edgeArm, bottomPx), strokeWidth = cornerStroke, cap = StrokeCap.Round)
        drawLine(Color.White, Offset(leftPx, midY - edgeArm), Offset(leftPx, midY + edgeArm), strokeWidth = cornerStroke, cap = StrokeCap.Round)
        drawLine(Color.White, Offset(rightPx, midY - edgeArm), Offset(rightPx, midY + edgeArm), strokeWidth = cornerStroke, cap = StrokeCap.Round)
    }
}

private fun hitTestCropHandle(
    pos: Offset,
    displayRect: Rect,
    crop: NormalizedCropRect,
    cornerSlop: Float,
    edgeSlop: Float
): CropHandle? {
    val l = displayRect.left + crop.left * displayRect.width
    val t = displayRect.top + crop.top * displayRect.height
    val r = displayRect.left + crop.right * displayRect.width
    val b = displayRect.top + crop.bottom * displayRect.height

    fun near(a: Offset, b: Offset): Boolean = abs(a.x - b.x) <= cornerSlop && abs(a.y - b.y) <= cornerSlop

    if (near(pos, Offset(l, t))) return CropHandle.TOP_LEFT
    if (near(pos, Offset(r, t))) return CropHandle.TOP_RIGHT
    if (near(pos, Offset(l, b))) return CropHandle.BOTTOM_LEFT
    if (near(pos, Offset(r, b))) return CropHandle.BOTTOM_RIGHT

    if (abs(pos.x - l) <= edgeSlop && pos.y in (t - edgeSlop)..(b + edgeSlop)) return CropHandle.LEFT
    if (abs(pos.x - r) <= edgeSlop && pos.y in (t - edgeSlop)..(b + edgeSlop)) return CropHandle.RIGHT
    if (abs(pos.y - t) <= edgeSlop && pos.x in (l - edgeSlop)..(r + edgeSlop)) return CropHandle.TOP
    if (abs(pos.y - b) <= edgeSlop && pos.x in (l - edgeSlop)..(r + edgeSlop)) return CropHandle.BOTTOM

    if (pos.x in l..r && pos.y in t..b) return CropHandle.INTERIOR
    return null
}

