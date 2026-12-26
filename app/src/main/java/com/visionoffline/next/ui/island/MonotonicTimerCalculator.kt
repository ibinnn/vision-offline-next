package com.visionoffline.next.ui.island

import android.content.Context
import android.os.SystemClock
import java.util.Locale

/**
 * Pure monotonic-time timer math avoiding wall-clock NTP drift.
 * Suitable for both external Clock/Timer notifications anchored at receipt time
 * and Nexa's optional local focus/countdown timer persisted across restarts.
 */
data class TimerSnapshot(
    val id: String,
    val label: String,
    val countDown: Boolean,
    val totalDurationMs: Long,
    /** Monotonic `elapsedRealtime()` timestamp of end (countdown) or start (stopwatch). */
    val elapsedAnchorMs: Long,
    val isPaused: Boolean = false,
    val pausedRemainingMs: Long = 0L
)

object MonotonicTimerCalculator {

    /**
     * Converts a wall-clock `notification.when` timestamp into a monotonic
     * `elapsedRealtime()` anchor at observation time so subsequent ticks never
     * drift if system wall-clock shifts.
     */
    fun wallClockToElapsedAnchor(
        wallClockTargetMs: Long,
        nowWallClockMs: Long = System.currentTimeMillis(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Long {
        val delta = wallClockTargetMs - nowWallClockMs
        return nowElapsedMs + delta
    }

    /**
     * Computes remaining (for countdown) or elapsed (for stopwatch) milliseconds.
     */
    fun computeCurrentMillis(
        snapshot: TimerSnapshot,
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Long {
        if (snapshot.isPaused) {
            return snapshot.pausedRemainingMs.coerceAtLeast(0L)
        }
        return if (snapshot.countDown) {
            (snapshot.elapsedAnchorMs - nowElapsedMs).coerceAtLeast(0L)
        } else {
            (nowElapsedMs - snapshot.elapsedAnchorMs).coerceAtLeast(0L)
        }
    }

    /**
     * Returns progress fraction in `0f..1f` for countdown timers with known duration.
     * Returns `-1f` when total duration is unknown (e.g., open-ended stopwatch).
     */
    fun computeProgressFraction(
        snapshot: TimerSnapshot,
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Float {
        if (!snapshot.countDown || snapshot.totalDurationMs <= 0L) return -1f
        val remaining = computeCurrentMillis(snapshot, nowElapsedMs)
        return (remaining.toFloat() / snapshot.totalDurationMs.toFloat()).coerceIn(0f, 1f)
    }

    fun pause(
        snapshot: TimerSnapshot,
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): TimerSnapshot {
        if (snapshot.isPaused) return snapshot
        return snapshot.copy(
            isPaused = true,
            pausedRemainingMs = computeCurrentMillis(snapshot, nowElapsedMs)
        )
    }

    fun resume(
        snapshot: TimerSnapshot,
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): TimerSnapshot {
        if (!snapshot.isPaused) return snapshot
        val newAnchor = if (snapshot.countDown) {
            nowElapsedMs + snapshot.pausedRemainingMs.coerceAtLeast(0L)
        } else {
            nowElapsedMs - snapshot.pausedRemainingMs.coerceAtLeast(0L)
        }
        return snapshot.copy(
            isPaused = false,
            elapsedAnchorMs = newAnchor,
            pausedRemainingMs = 0L
        )
    }

    fun formatDuration(millis: Long): String {
        val totalSeconds = ((millis + 500L) / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    /**
     * Exact truncation formatting used for compact display so countdown shows
     * whole remaining seconds without prematurely rounding up past duration.
     */
    fun formatCountdownFloor(millis: Long): String {
        val totalSeconds = (millis / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }
}

/**
 * Lightweight local persistence for Nexa's built-in quick timer so it survives
 * app backgrounding, screen locking, and process recreation without resets.
 */
object LocalTimerStore {
    private const val FILE_NAME = "nexa_local_timer"
    private const val KEY_ACTIVE = "active"
    private const val KEY_LABEL = "label"
    private const val KEY_TOTAL_MS = "total_ms"
    private const val KEY_END_WALL_MS = "end_wall_ms"
    private const val KEY_PAUSED = "paused"
    private const val KEY_PAUSED_REMAINING_MS = "paused_remaining_ms"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun save(context: Context, snapshot: TimerSnapshot) {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val endWall = if (snapshot.isPaused) 0L else nowWall + (snapshot.elapsedAnchorMs - nowElapsed)
        prefs(context).edit()
            .putBoolean(KEY_ACTIVE, true)
            .putString(KEY_LABEL, snapshot.label)
            .putLong(KEY_TOTAL_MS, snapshot.totalDurationMs)
            .putLong(KEY_END_WALL_MS, endWall)
            .putBoolean(KEY_PAUSED, snapshot.isPaused)
            .putLong(KEY_PAUSED_REMAINING_MS, snapshot.pausedRemainingMs)
            .apply()
    }

    fun load(context: Context): TimerSnapshot? {
        val p = prefs(context)
        if (!p.getBoolean(KEY_ACTIVE, false)) return null
        val isPaused = p.getBoolean(KEY_PAUSED, false)
        val totalMs = p.getLong(KEY_TOTAL_MS, 0L)
        val pausedRem = p.getLong(KEY_PAUSED_REMAINING_MS, 0L)
        val endWall = p.getLong(KEY_END_WALL_MS, 0L)
        val label = p.getString(KEY_LABEL, "Timer") ?: "Timer"

        val elapsedAnchor = if (isPaused) {
            0L
        } else {
            MonotonicTimerCalculator.wallClockToElapsedAnchor(endWall)
        }
        val snapshot = TimerSnapshot(
            id = "nexa_local_timer",
            label = label,
            countDown = true,
            totalDurationMs = totalMs,
            elapsedAnchorMs = elapsedAnchor,
            isPaused = isPaused,
            pausedRemainingMs = pausedRem
        )
        if (!isPaused && MonotonicTimerCalculator.computeCurrentMillis(snapshot) <= 0L) {
            clear(context)
            return null
        }
        return snapshot
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
