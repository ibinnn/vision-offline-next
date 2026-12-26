package com.visionoffline.next.ui.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MonotonicTimerCalculatorTest {

    @Test
    fun wallClockConversionStaysAnchoredToMonotonicTime() {
        val nowWall = 1_700_000_000_000L
        val nowElapsed = 500_000L
        val targetWall = nowWall + 90_000L

        val anchor = MonotonicTimerCalculator.wallClockToElapsedAnchor(targetWall, nowWall, nowElapsed)
        assertEquals(590_000L, anchor)

        val snap = TimerSnapshot(
            id = "t1",
            label = "Pasta",
            countDown = true,
            totalDurationMs = 120_000L,
            elapsedAnchorMs = anchor
        )
        assertEquals(60_000L, MonotonicTimerCalculator.computeCurrentMillis(snap, nowElapsedMs = 530_000L))
        assertEquals(0.5f, MonotonicTimerCalculator.computeProgressFraction(snap, nowElapsedMs = 530_000L), 0.001f)
    }

    @Test
    fun pauseAndResumePreserveExactRemainingTimeWithoutDrift() {
        val startElapsed = 10_000L
        val snap = TimerSnapshot(
            id = "t2",
            label = "Focus",
            countDown = true,
            totalDurationMs = 300_000L,
            elapsedAnchorMs = startElapsed + 300_000L
        )
        val paused = MonotonicTimerCalculator.pause(snap, nowElapsedMs = 70_000L)
        assertTrue(paused.isPaused)
        assertEquals(240_000L, paused.pausedRemainingMs)

        // Even 1 hour later while paused, remaining time stays frozen at 240s
        assertEquals(240_000L, MonotonicTimerCalculator.computeCurrentMillis(paused, nowElapsedMs = 3_670_000L))

        val resumed = MonotonicTimerCalculator.resume(paused, nowElapsedMs = 3_670_000L)
        assertEquals(240_000L, MonotonicTimerCalculator.computeCurrentMillis(resumed, nowElapsedMs = 3_670_000L))
        assertEquals(230_000L, MonotonicTimerCalculator.computeCurrentMillis(resumed, nowElapsedMs = 3_680_000L))
    }

    @Test
    fun countdownClampsAtZeroAndFormatsProperly() {
        val snap = TimerSnapshot(
            id = "t3",
            label = "Done",
            countDown = true,
            totalDurationMs = 60_000L,
            elapsedAnchorMs = 100_000L
        )
        assertEquals(0L, MonotonicTimerCalculator.computeCurrentMillis(snap, nowElapsedMs = 150_000L))
        assertEquals("00:00", MonotonicTimerCalculator.formatCountdownFloor(0L))
        assertEquals("04:59", MonotonicTimerCalculator.formatCountdownFloor(299_900L))
        assertEquals("1:02:03", MonotonicTimerCalculator.formatCountdownFloor(3_723_000L))
        assertEquals("05:00", MonotonicTimerCalculator.formatDuration(299_900L))
    }

    @Test
    fun stopwatchCountsUpAndReportsUnknownProgress() {
        val snap = TimerSnapshot(
            id = "sw1",
            label = "Stopwatch",
            countDown = false,
            totalDurationMs = 0L,
            elapsedAnchorMs = 1_000L
        )
        assertEquals(65_000L, MonotonicTimerCalculator.computeCurrentMillis(snap, nowElapsedMs = 66_000L))
        assertEquals(-1f, MonotonicTimerCalculator.computeProgressFraction(snap, nowElapsedMs = 66_000L), 0.001f)
    }
}
