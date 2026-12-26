package com.visionoffline.next.ui.island

import org.junit.Assert.assertEquals
import org.junit.Test

class CutoutPositionHelperTest {

    @Test
    fun centersPillDirectlyOnPhysicalCameraCutout() {
        // Example POCO 1080x2400 @ 2.75x density, camera punch-hole centered at (540, 56)
        val cutout = CutoutMetrics(centerX = 540, centerY = 56, width = 76, height = 76, hasCutout = true)
        val anchor = CutoutPositionHelper.computeAnchor(
            screenWidthPx = 1080,
            density = 2.75f,
            cutout = cutout,
            statusBarHeightPx = 102,
            pillHeightPx = 94
        )
        assertEquals(0, anchor.xOffset)
        assertEquals(56 - 47, anchor.y)
    }

    @Test
    fun compensatesForWindowTopInsetShiftOnHyperOS() {
        val cutout = CutoutMetrics(centerX = 540, centerY = 56, width = 76, height = 76, hasCutout = true)
        val anchor = CutoutPositionHelper.computeAnchor(
            screenWidthPx = 1080,
            density = 2.75f,
            cutout = cutout,
            statusBarHeightPx = 102,
            pillHeightPx = 94,
            windowTopInsetPx = 102
        )
        assertEquals(0, anchor.xOffset)
        assertEquals(9 - 102, anchor.y)
    }

    @Test
    fun handlesOffCenterCameraAndUserOffsets() {
        val cutout = CutoutMetrics(centerX = 510, centerY = 50, width = 72, height = 72, hasCutout = true)
        val anchor = CutoutPositionHelper.computeAnchor(
            screenWidthPx = 1080,
            density = 3.0f,
            cutout = cutout,
            statusBarHeightPx = 96,
            pillHeightPx = 102,
            userOffsetXDp = 4,
            userOffsetYDp = 2
        )
        assertEquals(-30 + 12, anchor.xOffset)
        assertEquals(0 + 5, anchor.y)
    }

    @Test
    fun fallsBackToStatusBarCenterWhenNoCutoutPresent() {
        val anchor = CutoutPositionHelper.computeAnchor(
            screenWidthPx = 1080,
            density = 3.0f,
            cutout = null,
            statusBarHeightPx = 96,
            pillHeightPx = 72
        )
        assertEquals(0, anchor.xOffset)
        assertEquals(48 - 36, anchor.y)
    }
}
