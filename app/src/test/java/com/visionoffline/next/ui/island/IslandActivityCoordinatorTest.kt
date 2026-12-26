package com.visionoffline.next.ui.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandActivityCoordinatorTest {

    @Test
    fun idleByDefault() {
        val c = IslandActivityCoordinator()
        val state = c.syncWith(ActiveActivitiesSnapshot())
        assertEquals(IslandActivityType.IDLE, state.primary)
        assertNull(state.secondary)
        assertFalse(state.isExpanded)
    }

    @Test
    fun musicAndTimerCoexistInSplitMode() {
        val c = IslandActivityCoordinator()
        val snap = ActiveActivitiesSnapshot(
            hasMedia = true,
            isMediaPlaying = true,
            hasTimer = true,
            isTimerRunning = true
        )
        val state = c.syncWith(snap)
        assertEquals(IslandActivityType.TIMER, state.primary)
        assertEquals(IslandActivityType.MEDIA, state.secondary)
        assertTrue(state.isSplit)
    }

    @Test
    fun incomingNotificationDoesNotReplaceOngoingMusicOrTimer() {
        val c = IslandActivityCoordinator()
        val base = ActiveActivitiesSnapshot(
            hasMedia = true,
            isMediaPlaying = true,
            hasTimer = false
        )
        c.syncWith(base)

        val withNotif = base.copy(hasNotification = true, notificationKey = "wa_1")
        val notifState = c.onIncomingNotification("wa_1", withNotif)
        assertEquals(IslandActivityType.NOTIF, notifState.primary)
        assertEquals(IslandActivityType.MEDIA, notifState.secondary)

        val restored = c.onNotificationTimeoutOrDismiss(base)
        assertEquals(IslandActivityType.MEDIA, restored.primary)
        assertNull(restored.secondary)
    }

    @Test
    fun defaultSingleTapOpensAppWhileLongPressExpands() {
        val c = IslandActivityCoordinator()
        val snap = ActiveActivitiesSnapshot(hasMedia = true, isMediaPlaying = true)
        c.syncWith(snap)

        val tapEffect = c.onPrimarySingleTap(tapToExpand = false, snapshot = snap)
        assertEquals(InteractionEffect.OpenActivity(IslandActivityType.MEDIA), tapEffect)
        assertFalse(c.state.isExpanded)

        val longEffect = c.onLongPress(snap)
        assertEquals(InteractionEffect.ExpandActivity(IslandActivityType.MEDIA), longEffect)
        assertTrue(c.state.isExpanded)
        assertEquals(IslandActivityType.MEDIA, c.state.expandedActivity)
    }

    @Test
    fun tapToExpandCompatibilityModeExpandsOnSingleTap() {
        val c = IslandActivityCoordinator()
        val snap = ActiveActivitiesSnapshot(hasMedia = true, isMediaPlaying = true)
        c.syncWith(snap)

        val tapEffect = c.onPrimarySingleTap(tapToExpand = true, snapshot = snap)
        assertEquals(InteractionEffect.ExpandActivity(IslandActivityType.MEDIA), tapEffect)
        assertTrue(c.state.isExpanded)
    }

    @Test
    fun swipeCyclesPrimaryAndSecondaryInCompactMode() {
        val c = IslandActivityCoordinator()
        val snap = ActiveActivitiesSnapshot(
            hasMedia = true,
            isMediaPlaying = true,
            hasTimer = true,
            isTimerRunning = true
        )
        c.syncWith(snap)
        assertEquals(IslandActivityType.TIMER, c.state.primary)
        assertEquals(IslandActivityType.MEDIA, c.state.secondary)

        c.onSwipe(SwipeDirection.LEFT, snap)
        assertEquals(IslandActivityType.MEDIA, c.state.primary)
        assertEquals(IslandActivityType.TIMER, c.state.secondary)
    }

    @Test
    fun swipeCyclesExpandedPanelsIncludingDashboardAndStacked() {
        val c = IslandActivityCoordinator()
        val snap = ActiveActivitiesSnapshot(hasMedia = true, isMediaPlaying = true)
        c.expandTo(IslandActivityType.MEDIA)

        c.onSwipe(SwipeDirection.LEFT, snap)
        assertEquals(IslandActivityType.DASHBOARD, c.state.expandedActivity)
        assertEquals(IslandActivityType.DASHBOARD, c.state.primary)

        c.onSwipe(SwipeDirection.LEFT, snap)
        assertEquals(IslandActivityType.STACKED, c.state.expandedActivity)
        assertEquals(IslandActivityType.STACKED, c.state.primary)

        c.onSwipe(SwipeDirection.UP, snap)
        assertFalse(c.state.isExpanded)
        assertEquals(IslandActivityType.MEDIA, c.state.primary)
    }

    @Test
    fun rapidRepeatedTapsAndDismissNeverCorruptState() {
        val c = IslandActivityCoordinator()
        val snap = ActiveActivitiesSnapshot(hasTimer = true, isTimerRunning = true)
        c.syncWith(snap)
        repeat(10) {
            c.onLongPress(snap)
        }
        assertFalse(c.state.isExpanded)
        assertEquals(IslandActivityType.TIMER, c.state.primary)
    }

    @Test
    fun expandedLiveActivityCollapsesCleanlyWhenActivityDisappears() {
        val c = IslandActivityCoordinator()
        val withMedia = ActiveActivitiesSnapshot(hasMedia = true, isMediaPlaying = true)
        c.syncWith(withMedia)
        c.expandTo(IslandActivityType.MEDIA)

        val empty = c.syncWith(ActiveActivitiesSnapshot())
        assertFalse(empty.isExpanded)
        assertEquals(IslandActivityType.IDLE, empty.primary)
    }

    @Test
    fun secondaryBubbleTapSwapsIntoPrimary() {
        val c = IslandActivityCoordinator()
        val snap = ActiveActivitiesSnapshot(
            hasMedia = true,
            isMediaPlaying = true,
            hasTimer = true,
            isTimerRunning = true
        )
        c.syncWith(snap)
        val effect = c.onSecondaryTap(tapToExpand = false, snapshot = snap)
        assertTrue(effect is InteractionEffect.StateChanged)
        assertEquals(IslandActivityType.MEDIA, c.state.primary)
        assertEquals(IslandActivityType.TIMER, c.state.secondary)
    }
}
