package com.visionoffline.next.ui.island

import android.animation.ValueAnimator
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import com.visionoffline.next.notification.NotificationChange
import com.visionoffline.next.notification.NotificationEvent
import com.visionoffline.next.notification.NotificationEventStore
import com.visionoffline.next.notification.NotificationUpdate
import kotlin.math.abs

/**
 * Stable, cutout-anchored Dynamic Island overlay.
 *
 * The idle capsule remains visible over the camera area. Notifications only animate
 * the capsule dimensions; its top anchor never follows the changing content height.
 */
class DynamicIslandOverlayService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var islandView: TextView? = null
    private var latestEvent: NotificationEvent? = null
    private var expanded = false
    private var overlayParams: WindowManager.LayoutParams? = null
    private var idleWidthPx = 164
    private var anchorY = 0
    private var sizeAnimator: ValueAnimator? = null

    private val autoHide = Runnable {
        latestEvent = null
        expanded = false
        renderIdle(animate = true)
    }

    private val observer = NotificationEventStore.Observer { update ->
        mainHandler.post { applyUpdate(update) }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        idleWidthPx = dp(IDLE_FALLBACK_WIDTH_DP)
        createOverlayView()
        NotificationEventStore.addObserver(observer)
        latestEvent = NotificationEventStore.activeSnapshot().lastOrNull()
        if (latestEvent != null) {
            renderEvent(animate = false)
            scheduleAutoHide()
        } else {
            renderIdle(animate = false)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        START_NOT_STICKY

    private fun createOverlayView() {
        val view = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                cornerRadius = dp(32).toFloat()
            }
            elevation = dp(10).toFloat()
            alpha = 1f
            scaleX = 1f
            scaleY = 1f
            isClickable = true
            contentDescription = "Vision Offline Dynamic Island"
            setOnClickListener {
                if (latestEvent != null) {
                    expanded = !expanded
                    renderEvent(animate = true)
                    scheduleAutoHide()
                }
            }
            visibility = View.VISIBLE
        }

        val params = WindowManager.LayoutParams(
            idleWidthPx,
            dp(IDLE_HEIGHT_DP),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = anchorY
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        islandView = view
        overlayParams = params

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            view.setOnApplyWindowInsetsListener { _, insets ->
                insets.displayCutout?.let { updatePositionFromCutout(it) }
                insets
            }
        }

        runCatching {
            windowManager?.addView(view, params)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                windowManager?.currentWindowMetrics?.windowInsets?.displayCutout
                    ?.let { updatePositionFromCutout(it) }
            }
            view.requestApplyInsets()
        }.onFailure {
            islandView = null
            overlayParams = null
            stopSelf()
        }
    }

    private fun updatePositionFromCutout(cutout: android.view.DisplayCutout) {
        val density = resources.displayMetrics.density
        val screenWidth = resources.displayMetrics.widthPixels
        val rect = cutout.boundingRects
            .filter { it.top <= dp(72) }
            .minByOrNull { abs(it.centerX() - screenWidth / 2) + it.top * 2 }
            ?: return

        val nextIdleWidth = maxOf(dp(IDLE_FALLBACK_WIDTH_DP), rect.width() + dp(52))
            .coerceAtMost(dp(MAX_WIDTH_DP))
        val nextAnchorY = (rect.centerY() - dp(IDLE_HEIGHT_DP) / 2).coerceAtLeast(0)
        val changed = idleWidthPx != nextIdleWidth || anchorY != nextAnchorY
        idleWidthPx = nextIdleWidth
        anchorY = nextAnchorY

        if (changed) {
            val view = islandView ?: return
            val params = overlayParams ?: return
            params.y = anchorY
            if (latestEvent == null) params.width = idleWidthPx
            runCatching { windowManager?.updateViewLayout(view, params) }
        }
    }

    private fun applyUpdate(update: NotificationUpdate) {
        when (update.change) {
            NotificationChange.POSTED -> {
                latestEvent = update.event
                expanded = false
                renderEvent(animate = true)
                scheduleAutoHide()
            }
            NotificationChange.REMOVED -> {
                if (latestEvent?.key == update.event.key) {
                    latestEvent = NotificationEventStore.activeSnapshot().lastOrNull()
                    expanded = false
                    if (latestEvent != null) {
                        renderEvent(animate = true)
                        scheduleAutoHide()
                    } else {
                        mainHandler.removeCallbacks(autoHide)
                        renderIdle(animate = true)
                    }
                }
            }
        }
    }

    private fun scheduleAutoHide() {
        mainHandler.removeCallbacks(autoHide)
        mainHandler.postDelayed(autoHide, AUTO_HIDE_MS)
    }

    private fun renderIdle(animate: Boolean) {
        val view = islandView ?: return
        view.text = ""
        view.maxLines = 1
        view.contentDescription = "Vision Offline Dynamic Island standby"
        view.visibility = View.VISIBLE
        animateSize(
            targetWidth = idleWidthPx,
            targetHeight = dp(IDLE_HEIGHT_DP),
            animate = animate
        )
    }

    private fun renderEvent(animate: Boolean) {
        val view = islandView ?: return
        val event = latestEvent ?: run {
            renderIdle(animate)
            return
        }
        val title = event.title?.takeIf { it.isNotBlank() } ?: event.packageName
        val body = event.text?.takeIf { it.isNotBlank() }
        view.text = if (expanded && body != null) "$title\n$body" else {
            if (body != null) "$title  ·  $body" else title
        }
        view.maxLines = if (expanded) 3 else 1
        view.contentDescription = "Notification: $title"
        view.visibility = View.VISIBLE

        val targetWidth = if (expanded) dp(MAX_WIDTH_DP)
            else maxOf(idleWidthPx, dp(NOTIFICATION_WIDTH_DP)).coerceAtMost(dp(MAX_WIDTH_DP))
        val targetHeight = if (expanded) dp(EXPANDED_HEIGHT_DP) else dp(NOTIFICATION_HEIGHT_DP)
        animateSize(targetWidth, targetHeight, animate)
    }

    /**
     * Animate only width/height. No scale, alpha, overshoot, or content-height based
     * y recalculation: the capsule stays anchored at the camera cutout.
     */
    private fun animateSize(targetWidth: Int, targetHeight: Int, animate: Boolean) {
        val view = islandView ?: return
        val params = overlayParams ?: return
        sizeAnimator?.cancel()

        val startWidth = params.width
        val startHeight = params.height
        params.y = anchorY

        if (!animate || (startWidth == targetWidth && startHeight == targetHeight)) {
            params.width = targetWidth
            params.height = targetHeight
            runCatching { windowManager?.updateViewLayout(view, params) }
            return
        }

        sizeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = RESIZE_DURATION_MS
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { animator ->
                val fraction = animator.animatedValue as Float
                params.width = (startWidth + (targetWidth - startWidth) * fraction).toInt()
                params.height = (startHeight + (targetHeight - startHeight) * fraction).toInt()
                params.y = anchorY
                runCatching { windowManager?.updateViewLayout(view, params) }
            }
            start()
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        mainHandler.removeCallbacks(autoHide)
        sizeAnimator?.cancel()
        NotificationEventStore.removeObserver(observer)
        islandView?.let { view ->
            view.animate().cancel()
            runCatching { windowManager?.removeView(view) }
        }
        islandView = null
        overlayParams = null
        windowManager = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private companion object {
        const val AUTO_HIDE_MS = 5_000L
        const val RESIZE_DURATION_MS = 240L
        const val IDLE_FALLBACK_WIDTH_DP = 164
        const val IDLE_HEIGHT_DP = 34
        const val NOTIFICATION_WIDTH_DP = 232
        const val NOTIFICATION_HEIGHT_DP = 42
        const val EXPANDED_HEIGHT_DP = 78
        const val MAX_WIDTH_DP = 280
    }
}
