package com.visionoffline.next.ui.island

import android.content.Context
import android.os.Build
import android.view.DisplayCutout
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure screen-coordinate cutout metrics so centering calculations are fully
 * deterministic and unit-testable on JVM without an Android device.
 */
data class CutoutMetrics(
    val centerX: Int,
    val centerY: Int,
    val width: Int,
    val height: Int,
    val hasCutout: Boolean
)

/**
 * Target WindowManager offset coordinates for [android.view.Gravity.TOP] |
 * [android.view.Gravity.CENTER_HORIZONTAL].
 */
data class AnchorPosition(
    val xOffset: Int,
    val y: Int
)

/**
 * Computes exact Dynamic Island anchor positions around the physical camera
 * cutout across diverse screen sizes, densities, and HyperOS inset quirks.
 */
object CutoutPositionHelper {

    /**
     * Pure calculation of horizontal and vertical window position so that the
     * capsule center matches the camera cutout center.
     *
     * @param screenWidthPx current display width in pixels.
     * @param density display density (`resources.displayMetrics.density`).
     * @param cutout detected camera cutout metrics, or `null` if unavailable.
     * @param statusBarHeightPx fallback status bar height if cutout is absent.
     * @param pillHeightPx target compact pill height in pixels.
     * @param userOffsetXDp optional user fine-tuning horizontal offset in dp.
     * @param userOffsetYDp optional user fine-tuning vertical offset in dp.
     * @param windowTopInsetPx observed screen-Y shift applied by WindowManager
     *   (non-zero when OS pushes `TYPE_APPLICATION_OVERLAY` below the status bar).
     */
    fun computeAnchor(
        screenWidthPx: Int,
        density: Float,
        cutout: CutoutMetrics?,
        statusBarHeightPx: Int,
        pillHeightPx: Int,
        userOffsetXDp: Int = 0,
        userOffsetYDp: Int = 0,
        windowTopInsetPx: Int = 0
    ): AnchorPosition {
        val userOffsetXPx = (userOffsetXDp * density).roundToInt()
        val userOffsetYPx = (userOffsetYDp * density).roundToInt()

        val targetCenterX = if (cutout != null && cutout.hasCutout) {
            cutout.centerX
        } else {
            screenWidthPx / 2
        }

        val targetCenterY = if (cutout != null && cutout.hasCutout) {
            cutout.centerY
        } else {
            (statusBarHeightPx / 2).coerceAtLeast((pillHeightPx / 2))
        }

        val xOffset = (targetCenterX - screenWidthPx / 2) + userOffsetXPx
        val rawY = targetCenterY - (pillHeightPx / 2) + userOffsetYPx - windowTopInsetPx
        return AnchorPosition(
            xOffset = xOffset,
            y = rawY.coerceAtLeast(-windowTopInsetPx)
        )
    }

    /**
     * Reads the top camera cutout rect closest to screen center.
     */
    fun resolveCutoutMetrics(
        context: Context,
        windowManager: WindowManager?,
        attachedView: View? = null
    ): CutoutMetrics? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val density = context.resources.displayMetrics.density
        val screenWidth = context.resources.displayMetrics.widthPixels

        val displayCutout: DisplayCutout = runCatching {
            val fromMetrics = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                windowManager?.currentWindowMetrics?.windowInsets?.displayCutout
            } else {
                null
            }
            fromMetrics ?: attachedView?.rootWindowInsets?.displayCutout
        }.getOrNull() ?: return null

        val maxTopPx = (80 * density).roundToInt()
        val topRect = displayCutout.boundingRects
            .filter { it.top <= maxTopPx && it.width() > 0 && it.height() > 0 }
            .minByOrNull { abs(it.centerX() - screenWidth / 2) + it.top * 2 }
            ?: return null

        return CutoutMetrics(
            centerX = topRect.centerX(),
            centerY = topRect.centerY(),
            width = topRect.width(),
            height = topRect.height(),
            hasCutout = true
        )
    }

    /**
     * Reads system status bar height cleanly for no-cutout fallback centering.
     */
    fun resolveStatusBarHeightPx(context: Context, windowManager: WindowManager?): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val inset = runCatching {
                windowManager?.currentWindowMetrics?.windowInsets
                    ?.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.statusBars())
                    ?.top
            }.getOrNull()
            if (inset != null && inset > 0) return inset
        }
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        if (resId > 0) {
            val px = context.resources.getDimensionPixelSize(resId)
            if (px > 0) return px
        }
        return (32 * context.resources.displayMetrics.density).roundToInt()
    }

    /**
     * Applies layout flags that let the overlay draw directly into the status bar
     * and around the camera cutout while keeping outside touches non-blocking.
     */
    fun applyOverlayFlags(params: WindowManager.LayoutParams) {
        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    /**
     * Chooses the highest-capability window type available:
     * `TYPE_ACCESSIBILITY_OVERLAY` when [useAccessibilityOverlay] is true so the
     * island sits directly inside the status bar on HyperOS; otherwise falls back
     * to `TYPE_APPLICATION_OVERLAY`.
     */
    fun resolveWindowType(useAccessibilityOverlay: Boolean): Int {
        return if (useAccessibilityOverlay) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }
    }
}
