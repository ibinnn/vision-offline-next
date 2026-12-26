package com.visionoffline.next.ui.island

import android.content.Context
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/**
 * HyperOS-safe gesture listener supporting:
 * - Single tap (`onSingleTap`)
 * - Long press (`onLongPress`) with subtle haptic tick
 * - Horizontal & vertical fling swipes (`onSwipe`)
 *
 * Prevents double-firing single tap after a long press or swipe gesture.
 */
internal class IslandGestureDetector(
    context: Context,
    private val onSingleTap: () -> Unit,
    private val onLongPress: () -> Unit,
    private val onSwipe: (SwipeDirection) -> Unit
) : View.OnTouchListener {

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val density = context.resources.displayMetrics.density
    private val swipeDistanceThreshold = (36f * density).coerceAtLeast(touchSlop * 2f)
    private val swipeVelocityThreshold = 260f * density
    private var attachedView: View? = null
    private var gestureHandled = false

    private val detector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                gestureHandled = false
                return true
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (!gestureHandled) {
                    gestureHandled = true
                    onSingleTap()
                }
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (!gestureHandled) {
                    gestureHandled = true
                    attachedView?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onLongPress()
                }
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (e1 == null || gestureHandled) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                val absX = abs(dx)
                val absY = abs(dy)

                if (absX > absY &&
                    absX > swipeDistanceThreshold &&
                    abs(velocityX) > swipeVelocityThreshold
                ) {
                    gestureHandled = true
                    onSwipe(if (dx < 0) SwipeDirection.LEFT else SwipeDirection.RIGHT)
                    return true
                }

                if (absY > absX &&
                    dy < -swipeDistanceThreshold &&
                    abs(velocityY) > swipeVelocityThreshold
                ) {
                    gestureHandled = true
                    onSwipe(SwipeDirection.UP)
                    return true
                }
                return false
            }
        }
    ).apply {
        setIsLongpressEnabled(true)
    }

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        attachedView = v
        val handled = detector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            gestureHandled = false
        }
        return handled
    }
}
