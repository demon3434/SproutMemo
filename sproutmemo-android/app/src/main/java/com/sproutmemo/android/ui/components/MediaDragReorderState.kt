package com.sproutmemo.android.ui.components

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.zIndex
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * 通用多媒体卡片长按拖拽排序状态控制器，同时支持 3 列网格与纵向列表。
 */
internal class MediaDragReorderState {
    var draggingIndex by mutableStateOf<Int?>(null)
        private set
    var hoverTargetIndex by mutableStateOf<Int?>(null)
        private set
    var dragOffset by mutableStateOf(Offset.Zero)
        private set

    private val itemBounds = mutableMapOf<Int, Rect>()

    fun updateBounds(index: Int, bounds: Rect) {
        itemBounds[index] = bounds
    }

    fun pruneBounds(validSize: Int) {
        itemBounds.keys.removeAll { it >= validSize }
    }

    fun startDrag(index: Int, haptic: HapticFeedback) {
        draggingIndex = index
        hoverTargetIndex = index
        dragOffset = Offset.Zero
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    fun updateDrag(dragAmount: Offset) {
        val currentIdx = draggingIndex ?: return
        dragOffset += dragAmount
        val origin = itemBounds[currentIdx] ?: return
        val currentCenter = origin.center + dragOffset
        val hit = itemBounds.entries.firstOrNull { (_, rect) -> rect.contains(currentCenter) }?.key
        if (hit != null) {
            hoverTargetIndex = hit
        }
    }

    fun endDrag(onReorder: (fromIndex: Int, toIndex: Int) -> Unit) {
        val from = draggingIndex
        val to = hoverTargetIndex
        reset()
        if (from != null && to != null && from != to) {
            onReorder(from, to)
        }
    }

    fun cancelDrag() {
        reset()
    }

    private fun reset() {
        draggingIndex = null
        hoverTargetIndex = null
        dragOffset = Offset.Zero
    }
}

@Composable
internal fun rememberMediaDragReorderState(itemCount: Int): MediaDragReorderState {
    val state = remember { MediaDragReorderState() }
    LaunchedEffect(itemCount) {
        state.pruneBounds(itemCount)
    }
    return state
}

internal fun Modifier.mediaDragReorderItem(
    key: Any,
    groupIndex: Int,
    state: MediaDragReorderState,
    haptic: HapticFeedback,
    highlightColor: Color,
    onReorder: (fromIndex: Int, toIndex: Int) -> Unit
): Modifier {
    val isDragging = state.draggingIndex == groupIndex
    val isHoverTarget = state.hoverTargetIndex == groupIndex && state.draggingIndex != null && !isDragging
    return this
        .zIndex(if (isDragging) 10f else 0f)
        .onGloballyPositioned { coords ->
            state.updateBounds(groupIndex, coords.boundsInRoot())
        }
        .graphicsLayer {
            if (isDragging) {
                translationX = state.dragOffset.x
                translationY = state.dragOffset.y
                scaleX = 1.05f
                scaleY = 1.05f
                alpha = 0.92f
            }
        }
        .then(
            if (isDragging || isHoverTarget) {
                Modifier.border(
                    width = 2.dp,
                    color = if (isDragging) highlightColor else highlightColor.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(10.dp)
                )
            } else {
                Modifier
            }
        )
        .pointerInput(key, groupIndex) {
            detectDragGesturesAfterLongPress(
                onDragStart = { state.startDrag(groupIndex, haptic) },
                onDrag = { change, dragAmount ->
                    change.consume()
                    state.updateDrag(dragAmount)
                },
                onDragEnd = { state.endDrag(onReorder) },
                onDragCancel = { state.cancelDrag() }
            )
        }
}

