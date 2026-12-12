package com.sproutmemo.android.ui.components.imageeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageEditorModelsTest {

    @Test
    fun fitAspectRatio_producesExactPixelRatioOnPortraitAndLandscape() {
        val portraitAspect = 0.75f
        val squareOnPortrait = NormalizedCropRect.fitAspectRatio(1f, portraitAspect)
        assertEquals(1f, (squareOnPortrait.width / squareOnPortrait.height) * portraitAspect, 0.001f)
        assertTrue(squareOnPortrait.left >= 0f && squareOnPortrait.right <= 1f)
        assertTrue(squareOnPortrait.top >= 0f && squareOnPortrait.bottom <= 1f)

        val landscapeAspect = 16f / 9f
        val fourThreeOnLandscape = NormalizedCropRect.fitAspectRatio(4f / 3f, landscapeAspect)
        assertEquals(4f / 3f, (fourThreeOnLandscape.width / fourThreeOnLandscape.height) * landscapeAspect, 0.001f)
        assertEquals(0f, fourThreeOnLandscape.top, 0.001f)
        assertEquals(1f, fourThreeOnLandscape.bottom, 0.001f)
    }

    @Test
    fun freeformResize_respectsMinSpanAndBounds() {
        val initial = NormalizedCropRect(0.2f, 0.2f, 0.8f, 0.8f)

        val pushedPastOpposite = initial.resize(
            handle = CropHandle.TOP_LEFT,
            dx = 0.9f,
            dy = 0.9f,
            lockedPixelRatio = null,
            imageAspect = 1f,
            minSpan = 0.08f
        )
        assertTrue(pushedPastOpposite.width >= 0.08f - 0.0001f)
        assertTrue(pushedPastOpposite.height >= 0.08f - 0.0001f)
        assertEquals(0.8f, pushedPastOpposite.right, 0.0001f)
        assertEquals(0.8f, pushedPastOpposite.bottom, 0.0001f)

        val pushedOutOfBounds = initial.resize(
            handle = CropHandle.BOTTOM_RIGHT,
            dx = 0.5f,
            dy = 0.5f,
            lockedPixelRatio = null,
            imageAspect = 1f
        )
        assertEquals(1f, pushedOutOfBounds.right, 0.0001f)
        assertEquals(1f, pushedOutOfBounds.bottom, 0.0001f)
    }

    @Test
    fun lockedRatioResize_preservesTargetAspectAcrossCornersAndEdges() {
        val imageAspect = 1.5f
        val targetRatio = 1f
        val start = NormalizedCropRect.fitAspectRatio(targetRatio, imageAspect)

        val cornerResized = start.resize(
            handle = CropHandle.BOTTOM_RIGHT,
            dx = -0.25f,
            dy = -0.10f,
            lockedPixelRatio = targetRatio,
            imageAspect = imageAspect
        )
        assertEquals(targetRatio, (cornerResized.width / cornerResized.height) * imageAspect, 0.002f)
        assertTrue(cornerResized.left >= 0f && cornerResized.right <= 1f)
        assertTrue(cornerResized.top >= 0f && cornerResized.bottom <= 1f)

        val edgeResized = cornerResized.resize(
            handle = CropHandle.LEFT,
            dx = 0.1f,
            dy = 0f,
            lockedPixelRatio = targetRatio,
            imageAspect = imageAspect
        )
        assertEquals(targetRatio, (edgeResized.width / edgeResized.height) * imageAspect, 0.002f)
        assertFalse(edgeResized.isFullImage())
    }

    @Test
    fun moveBy_clampsInsideUnitSquareWithoutChangingSize() {
        val rect = NormalizedCropRect(0.1f, 0.2f, 0.5f, 0.6f)
        val moved = rect.moveBy(0.9f, -0.5f)
        assertEquals(0.4f, moved.width, 0.0001f)
        assertEquals(0.4f, moved.height, 0.0001f)
        assertEquals(1f, moved.right, 0.0001f)
        assertEquals(0f, moved.top, 0.0001f)
    }

    @Test
    fun cropAspectRatio_hasFivePresetsAndPortraitLockResizesCorrectly() {
        val labels = CropAspectRatio.entries.map { it.label }
        assertEquals(listOf("1:1", "3:4", "4:3", "9:16", "16:9"), labels)

        val imageAspect = 4f / 3f
        listOf(CropAspectRatio.RATIO_3_4, CropAspectRatio.RATIO_9_16).forEach { preset ->
            val target = preset.targetPixelRatio()
            val fitted = NormalizedCropRect.fitAspectRatio(target, imageAspect)
            assertEquals(target, (fitted.width / fitted.height) * imageAspect, 0.002f)

            val resizedCorner = fitted.resize(
                handle = CropHandle.TOP_LEFT,
                dx = 0.08f,
                dy = 0.08f,
                lockedPixelRatio = target,
                imageAspect = imageAspect
            )
            assertEquals(target, (resizedCorner.width / resizedCorner.height) * imageAspect, 0.002f)

            val resizedEdge = resizedCorner.resize(
                handle = CropHandle.BOTTOM,
                dx = 0f,
                dy = -0.1f,
                lockedPixelRatio = target,
                imageAspect = imageAspect
            )
            assertEquals(target, (resizedEdge.width / resizedEdge.height) * imageAspect, 0.002f)
        }
    }

    @Test
    fun textScaleBounds_clampsWithinAllowedRange() {
        assertEquals(TextScaleBounds.MIN_RATIO, TextScaleBounds.clamp(0.001f), 0.0001f)
        assertEquals(TextScaleBounds.MAX_RATIO, TextScaleBounds.clamp(0.500f), 0.0001f)
        assertEquals(0.075f, TextScaleBounds.clamp(0.075f), 0.0001f)
    }

    @Test
    fun arrowHeadLength_neverThrowsOnShortDragsOrTinyCanvas() {
        val lengths = listOf(4f, 5f, 10f, 21f, 150f)
        val baseDims = listOf(80f, 1080f)
        baseDims.forEach { baseDim ->
            lengths.forEach { len ->
                val headLen = ImageEditorRenderer.computeArrowHeadLength(
                    strokeWidthPx = 8f,
                    baseDim = baseDim,
                    lineLengthPx = len
                )
                assertTrue(headLen.isFinite())
                assertTrue(headLen >= 1f)
            }
        }
    }
}

