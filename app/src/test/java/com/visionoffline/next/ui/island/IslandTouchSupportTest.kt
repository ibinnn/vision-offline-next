package com.visionoffline.next.ui.island

import android.view.ViewGroup
import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandTouchSupportTest {

    @Test
    fun compactWindowFlags_neverBlockTouchesOrEnterStatusBar() {
        val flags = IslandWindowSpec.buildWindowFlags(isExpanded = false)

        assertTrue(flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertTrue(flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL != 0)
        assertEquals(0, flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertEquals(0, flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
        assertEquals(0, flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        assertEquals(0, flags and WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)
    }

    @Test
    fun expandedWindowFlags_enableOutsideTouchDismissWithoutBlockingApps() {
        val flags = IslandWindowSpec.buildWindowFlags(isExpanded = true)

        assertTrue(flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertTrue(flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL != 0)
        assertTrue(flags and WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH != 0)
        assertEquals(0, flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertEquals(0, flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
        assertEquals(0, flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
    }

    @Test
    fun windowWidths_matchEachCompactPillAndExpandedPanel() {
        val density = 2.75f // typical POCO FHD+ density
        val screenWidth = 1080

        val idleWidth = IslandWindowSpec.computeWindowWidthPx(
            isExpanded = false,
            compactKind = CompactPillKind.IDLE,
            screenWidthPx = screenWidth,
            density = density
        )
        val timerWidth = IslandWindowSpec.computeWindowWidthPx(
            isExpanded = false,
            compactKind = CompactPillKind.TIMER,
            screenWidthPx = screenWidth,
            density = density
        )
        val notifWidth = IslandWindowSpec.computeWindowWidthPx(
            isExpanded = false,
            compactKind = CompactPillKind.NOTIF,
            screenWidthPx = screenWidth,
            density = density
        )
        val mediaWidth = IslandWindowSpec.computeWindowWidthPx(
            isExpanded = false,
            compactKind = CompactPillKind.MEDIA,
            screenWidthPx = screenWidth,
            density = density
        )
        val expandedWidth = IslandWindowSpec.computeWindowWidthPx(
            isExpanded = true,
            compactKind = CompactPillKind.IDLE,
            screenWidthPx = screenWidth,
            density = density
        )

        assertEquals((IslandWindowSpec.IDLE_WIDTH_DP * density).toInt(), idleWidth)
        assertEquals((IslandWindowSpec.TIMER_WIDTH_DP * density).toInt(), timerWidth)
        assertEquals((IslandWindowSpec.NOTIF_WIDTH_DP * density).toInt(), notifWidth)
        assertEquals((IslandWindowSpec.MEDIA_WIDTH_DP * density).toInt(), mediaWidth)
        assertEquals((IslandWindowSpec.PANEL_WIDTH_DP * density).toInt(), expandedWidth)
        assertNotEquals(idleWidth, notifWidth)
        assertTrue(idleWidth < timerWidth)
        assertTrue(timerWidth < notifWidth)
        assertTrue(notifWidth < mediaWidth)
        assertTrue(mediaWidth < expandedWidth)
    }

    @Test
    fun windowWidth_clampsToSmallScreens() {
        val width = IslandWindowSpec.computeWindowWidthPx(
            isExpanded = true,
            compactKind = CompactPillKind.IDLE,
            screenWidthPx = 480,
            density = 2f
        )
        assertEquals(440, width)
    }

    @Test
    fun windowHeight_wrapsContent() {
        assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, IslandWindowSpec.computeWindowHeight())
    }

    @Test
    fun safeScreenTop_clearsBothStatusBarAndCutout() {
        assertEquals(115, IslandWindowSpec.computeSafeScreenTopPx(statusBarHeightPx = 104, cutoutBottomPx = 92, gapPx = 11))
        assertEquals(131, IslandWindowSpec.computeSafeScreenTopPx(statusBarHeightPx = 104, cutoutBottomPx = 120, gapPx = 11))
        assertEquals(10, IslandWindowSpec.computeSafeScreenTopPx(statusBarHeightPx = -5, cutoutBottomPx = 0, gapPx = 10))
    }

    @Test
    fun topOffset_isPositiveBelowStatusBar() {
        assertEquals(11, IslandWindowSpec.computeTopOffsetPx(density = 2.75f))
        assertEquals(0, IslandWindowSpec.computeTopOffsetPx(density = 2.75f, gapDp = -4))
    }

    @Test
    fun classifySwipe_distinguishesHorizontalUpwardTapAndDiagonal() {
        val slop = 24f
        val minSwipe = 90f

        assertEquals(
            IslandSwipeDirection.LEFT,
            IslandWindowSpec.classifySwipe(dx = -140f, dy = 15f, touchSlopPx = slop, minSwipeDistancePx = minSwipe)
        )
        assertEquals(
            IslandSwipeDirection.RIGHT,
            IslandWindowSpec.classifySwipe(dx = 140f, dy = -20f, touchSlopPx = slop, minSwipeDistancePx = minSwipe)
        )
        assertEquals(
            IslandSwipeDirection.UP,
            IslandWindowSpec.classifySwipe(dx = 10f, dy = -120f, touchSlopPx = slop, minSwipeDistancePx = minSwipe)
        )
        // Small tap / jitter should not trigger swipe.
        assertNull(
            IslandWindowSpec.classifySwipe(dx = 12f, dy = -4f, touchSlopPx = slop, minSwipeDistancePx = minSwipe)
        )
        // Ambiguous diagonal drag should not trigger swipe.
        assertNull(
            IslandWindowSpec.classifySwipe(dx = -110f, dy = -105f, touchSlopPx = slop, minSwipeDistancePx = minSwipe)
        )
        // Downward pull should not trigger upward collapse.
        assertNull(
            IslandWindowSpec.classifySwipe(dx = 5f, dy = 150f, touchSlopPx = slop, minSwipeDistancePx = minSwipe)
        )
    }

    @Test
    fun cycleIndex_wrapsCleanlyAcrossNotifications() {
        assertEquals(1, IslandWindowSpec.cycleIndex(currentIndex = 0, size = 3, direction = IslandSwipeDirection.LEFT))
        assertEquals(0, IslandWindowSpec.cycleIndex(currentIndex = 2, size = 3, direction = IslandSwipeDirection.LEFT))
        assertEquals(2, IslandWindowSpec.cycleIndex(currentIndex = 0, size = 3, direction = IslandSwipeDirection.RIGHT))
        assertEquals(1, IslandWindowSpec.cycleIndex(currentIndex = 2, size = 3, direction = IslandSwipeDirection.RIGHT))
        assertEquals(0, IslandWindowSpec.cycleIndex(currentIndex = 0, size = 1, direction = IslandSwipeDirection.LEFT))
        assertEquals(0, IslandWindowSpec.cycleIndex(currentIndex = 0, size = 0, direction = IslandSwipeDirection.RIGHT))
    }

    @Test
    fun cycleCompactKind_cyclesActivePillsOnly() {
        val available = listOf(CompactPillKind.NOTIF, CompactPillKind.MEDIA, CompactPillKind.TIMER)
        assertEquals(
            CompactPillKind.MEDIA,
            IslandWindowSpec.cycleCompactKind(available, CompactPillKind.NOTIF, IslandSwipeDirection.LEFT)
        )
        assertEquals(
            CompactPillKind.TIMER,
            IslandWindowSpec.cycleCompactKind(available, CompactPillKind.NOTIF, IslandSwipeDirection.RIGHT)
        )
        assertEquals(
            CompactPillKind.IDLE,
            IslandWindowSpec.cycleCompactKind(emptyList(), CompactPillKind.IDLE, IslandSwipeDirection.LEFT)
        )
    }
}
