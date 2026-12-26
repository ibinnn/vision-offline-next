package com.visionoffline.next.ui.island

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.view.MotionEvent
import android.view.TouchDelegate
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import kotlin.math.abs

/** Direction recognized by the Dynamic Island overlay gesture recognizer. */
internal enum class IslandSwipeDirection {
    LEFT,
    RIGHT,
    UP
}

/** Compact pill state categories that can be cycled via horizontal swipe. */
internal enum class CompactPillKind {
    IDLE,
    NOTIF,
    MEDIA,
    TIMER
}

/**
 * Pure, unit-testable WindowManager layout and gesture rules for Nexa Dynamic Island.
 *
 * Key invariants:
 * - Never sets [WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE],
 *   [WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN], or
 *   [WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS] on the overlay window.
 * - Keeps the overlay frame strictly outside the system status bar and display cutout
 *   so touches are never swallowed by `TYPE_STATUS_BAR` on Android 12-15 / HyperOS.
 * - Matches overlay window dimensions to the active pill/panel bounds so unrelated
 *   areas of the screen remain touchable.
 */
internal object IslandWindowSpec {
    const val IDLE_WIDTH_DP = 148
    const val TIMER_WIDTH_DP = 216
    const val NOTIF_WIDTH_DP = 264
    const val MEDIA_WIDTH_DP = 276
    const val PANEL_WIDTH_DP = 336
    const val PILL_HEIGHT_DP = 38
    const val BELOW_STATUS_BAR_GAP_DP = 4
    const val COMPACT_HORIZONTAL_MARGIN_DP = 16
    const val EXPANDED_HORIZONTAL_MARGIN_DP = 20
    const val MIN_SWIPE_DISTANCE_DP = 36
    const val DIRECTION_DOMINANCE_RATIO = 1.25f

    /**
     * Returns safe `WindowManager.LayoutParams.flags` for `TYPE_APPLICATION_OVERLAY`.
     *
     * When expanded, adds [WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH] so
     * tapping outside the panel collapses it without blocking touches to underlying apps.
     */
    fun buildWindowFlags(isExpanded: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        if (isExpanded) {
            flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        }
        return flags
    }

    /**
     * Returns the exact target width (in px) for the active pill or panel so the
     * window hitbox matches the visible UI bounds 1:1.
     */
    fun computeWindowWidthPx(
        isExpanded: Boolean,
        compactKind: CompactPillKind,
        screenWidthPx: Int,
        density: Float
    ): Int {
        val marginDp = if (isExpanded) EXPANDED_HORIZONTAL_MARGIN_DP else COMPACT_HORIZONTAL_MARGIN_DP
        val targetDp = if (isExpanded) {
            PANEL_WIDTH_DP
        } else {
            when (compactKind) {
                CompactPillKind.IDLE -> IDLE_WIDTH_DP
                CompactPillKind.TIMER -> TIMER_WIDTH_DP
                CompactPillKind.NOTIF -> NOTIF_WIDTH_DP
                CompactPillKind.MEDIA -> MEDIA_WIDTH_DP
            }
        }
        val targetPx = dpToPx(targetDp, density)
        val maxPx = (screenWidthPx - dpToPx(marginDp, density)).coerceAtLeast(1)
        return targetPx.coerceAtMost(maxPx).coerceAtLeast(1)
    }

    /** Window height always wraps the active pill/panel with zero transparent dead space. */
    fun computeWindowHeight(): Int = ViewGroup.LayoutParams.WRAP_CONTENT

    /**
     * Vertical offset (in px) relative to the top of the WindowManager post-inset frame
     * (i.e., immediately below the status bar and display cutout).
     */
    fun computeTopOffsetPx(density: Float, gapDp: Int = BELOW_STATUS_BAR_GAP_DP): Int =
        dpToPx(gapDp, density).coerceAtLeast(0)

    /**
     * Computes a safe Y screen coordinate below both the status bar and display cutout,
     * useful for diagnostics and verification against `getLocationOnScreen`.
     */
    fun computeSafeScreenTopPx(
        statusBarHeightPx: Int,
        cutoutBottomPx: Int,
        gapPx: Int
    ): Int = maxOf(statusBarHeightPx.coerceAtLeast(0), cutoutBottomPx.coerceAtLeast(0)) +
        gapPx.coerceAtLeast(0)

    /**
     * Applies Android-supported inset fitting and cutout mode to `params` so the window
     * remains strictly outside the status bar and camera cutout on API 26-35 / HyperOS.
     */
    fun applySystemBarSafety(params: WindowManager.LayoutParams) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.fitInsetsTypes =
                WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
            params.fitInsetsSides =
                WindowInsets.Side.TOP or WindowInsets.Side.LEFT or WindowInsets.Side.RIGHT
            params.isFitInsetsIgnoringVisibility = false
        }
    }

    /**
     * Classifies a drag delta into [IslandSwipeDirection], returning `null` for taps,
     * jitter below `touchSlopPx`/`minSwipeDistancePx`, or ambiguous diagonal drags.
     */
    fun classifySwipe(
        dx: Float,
        dy: Float,
        touchSlopPx: Float,
        minSwipeDistancePx: Float
    ): IslandSwipeDirection? {
        val absDx = abs(dx)
        val absDy = abs(dy)
        val threshold = maxOf(touchSlopPx, minSwipeDistancePx)

        if (absDx >= threshold && absDx > absDy * DIRECTION_DOMINANCE_RATIO) {
            return if (dx < 0f) IslandSwipeDirection.LEFT else IslandSwipeDirection.RIGHT
        }
        if (dy < 0f && absDy >= threshold && absDy > absDx * DIRECTION_DOMINANCE_RATIO) {
            return IslandSwipeDirection.UP
        }
        return null
    }

    /** Cycles through a list of items cleanly on horizontal swipe. */
    fun cycleIndex(currentIndex: Int, size: Int, direction: IslandSwipeDirection): Int {
        if (size <= 1) return 0
        val safeCurrent = currentIndex.coerceIn(0, size - 1)
        return when (direction) {
            IslandSwipeDirection.LEFT -> (safeCurrent + 1) % size
            IslandSwipeDirection.RIGHT -> (safeCurrent - 1 + size) % size
            IslandSwipeDirection.UP -> safeCurrent
        }
    }

    /** Cycles between currently available compact pill kinds on horizontal swipe. */
    fun cycleCompactKind(
        availableKinds: List<CompactPillKind>,
        current: CompactPillKind,
        direction: IslandSwipeDirection
    ): CompactPillKind {
        if (availableKinds.isEmpty()) return CompactPillKind.IDLE
        if (availableKinds.size == 1) return availableKinds.first()
        val idx = availableKinds.indexOf(current).let { if (it < 0) 0 else it }
        return availableKinds[cycleIndex(idx, availableKinds.size, direction)]
    }

    fun dpToPx(dp: Int, density: Float): Int =
        (dp * density).toInt()
}

/**
 * Root overlay container that intercepts genuine horizontal swipes and (when allowed)
 * upward collapse swipes without breaking child taps, long-presses, or vertical scrolling.
 * Also reports [MotionEvent.ACTION_OUTSIDE] when expanded with `FLAG_WATCH_OUTSIDE_TOUCH`.
 */
internal class IslandTouchFrameLayout(context: Context) : FrameLayout(context) {
    private val touchSlop: Float = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val minSwipePx: Float =
        IslandWindowSpec.dpToPx(
            IslandWindowSpec.MIN_SWIPE_DISTANCE_DP,
            resources.displayMetrics.density
        ).toFloat()

    private var downX = 0f
    private var downY = 0f
    private var tracking = false
    private var intercepted = false

    var allowVerticalCollapseSwipe: Boolean = false
    var onSwipe: ((IslandSwipeDirection) -> Unit)? = null
    var onOutsideTouch: (() -> Unit)? = null

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                onOutsideTouch?.invoke()
                return false
            }
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                tracking = true
                intercepted = false
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking || onSwipe == null) return false
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                val absDx = abs(dx)
                val absDy = abs(dy)
                val isHorizontalDrag = absDx > touchSlop &&
                    absDx > absDy * IslandWindowSpec.DIRECTION_DOMINANCE_RATIO
                val isUpwardDrag = allowVerticalCollapseSwipe &&
                    dy < 0f &&
                    absDy > touchSlop &&
                    absDy > absDx * IslandWindowSpec.DIRECTION_DOMINANCE_RATIO
                if (isHorizontalDrag || isUpwardDrag) {
                    intercepted = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracking = false
                intercepted = false
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                onOutsideTouch?.invoke()
                return false
            }
            MotionEvent.ACTION_UP -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                val wasIntercepted = intercepted
                tracking = false
                intercepted = false
                if (wasIntercepted) {
                    val direction = IslandWindowSpec.classifySwipe(dx, dy, touchSlop, minSwipePx)
                    if (direction != null &&
                        (direction != IslandSwipeDirection.UP || allowVerticalCollapseSwipe)
                    ) {
                        onSwipe?.invoke(direction)
                    }
                    performClick()
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                tracking = false
                intercepted = false
            }
        }
        return intercepted || super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/**
 * Allows multiple small sibling buttons within the same parent container to have
 * enlarged invisible touch hitboxes without altering visual layout.
 */
internal class CompositeTouchDelegate(parentView: View) : TouchDelegate(Rect(), parentView) {
    private val delegates = ArrayList<TouchDelegate>()

    fun addDelegate(delegate: TouchDelegate) {
        delegates.add(delegate)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        var handled = false
        val x = event.x
        val y = event.y
        for (delegate in delegates) {
            event.setLocation(x, y)
            if (delegate.onTouchEvent(event)) {
                handled = true
                break
            }
        }
        return handled
    }
}

/**
 * Expands the effective touch target of small circular icon buttons inside `container`
 * without altering their visual pixels or layout spacing.
 */
internal fun ViewGroup.expandChildTouchTarget(child: View, extraPaddingPx: Int) {
    post {
        if (!isAttachedToWindow || !child.isAttachedToWindow) return@post
        val rect = Rect()
        child.getDrawingRect(rect)
        runCatching { offsetDescendantRectToMyCoords(child, rect) }.onFailure { return@post }
        rect.top -= extraPaddingPx
        rect.bottom += extraPaddingPx
        rect.left -= extraPaddingPx
        rect.right += extraPaddingPx

        val current = touchDelegate
        val composite = if (current is CompositeTouchDelegate) {
            current
        } else {
            CompositeTouchDelegate(this).also {
                if (current != null) it.addDelegate(current)
                touchDelegate = it
            }
        }
        composite.addDelegate(TouchDelegate(rect, child))
    }
}
