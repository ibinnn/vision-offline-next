package com.visionoffline.next.ui.island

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
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.visionoffline.next.notification.NotificationChange
import com.visionoffline.next.notification.NotificationEvent
import com.visionoffline.next.notification.NotificationEventStore
import com.visionoffline.next.notification.NotificationUpdate

/**
 * Fixed-frame overlay: the WindowManager window is positioned and measured once.
 * Incoming notifications update only child text/visibility, never window coordinates
 * or dimensions. This avoids repeated relayout/animation work on HyperOS.
 */
class DynamicIslandOverlayService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var capsule: TextView? = null
    private var detail: TextView? = null
    private var latestEvent: NotificationEvent? = null
    private var expanded = false
    private var windowParams: WindowManager.LayoutParams? = null

    private val autoCollapse = Runnable {
        expanded = false
        latestEvent = null
        render()
    }

    private val observer = NotificationEventStore.Observer { update ->
        handler.post { applyUpdate(update) }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        createOverlay()
        NotificationEventStore.addObserver(observer)
        latestEvent = NotificationEventStore.activeSnapshot().lastOrNull()
        render()
        if (latestEvent != null) scheduleAutoCollapse()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY

    private fun createOverlay() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val pill = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = rounded(Color.BLACK, dp(32).toFloat())
            isClickable = true
            setOnClickListener {
                if (latestEvent != null) {
                    expanded = !expanded
                    render()
                    scheduleAutoCollapse()
                }
            }
        }

        val info = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(14), dp(9), dp(14), dp(9))
            background = rounded(Color.BLACK, dp(18).toFloat())
            visibility = android.view.View.GONE
            isClickable = true
            setOnClickListener {
                if (latestEvent != null) {
                    expanded = !expanded
                    render()
                    scheduleAutoCollapse()
                }
            }
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, 0, 0)
            addView(pill, LinearLayout.LayoutParams(dp(IDLE_WIDTH_DP), dp(PILL_HEIGHT_DP)))
            addView(info, LinearLayout.LayoutParams(dp(MAX_WIDTH_DP), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            })
        }

        // Keep a fixed transparent window; only its children change.
        val params = WindowManager.LayoutParams(
            dp(MAX_WIDTH_DP),
            dp(WINDOW_HEIGHT_DP),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = calculateCutoutAnchorY()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        root = container
        capsule = pill
        detail = info
        windowParams = params
        runCatching { windowManager?.addView(container, params) }
            .onFailure {
                root = null
                capsule = null
                detail = null
                windowParams = null
                stopSelf()
            }
    }

    /** Calculate once. Never chase inset/layout callbacks while the overlay is visible. */
    private fun calculateCutoutAnchorY(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return dp(8)
        val cutout = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                windowManager?.currentWindowMetrics?.windowInsets?.displayCutout
            } else {
                windowManager?.defaultDisplay?.let { display ->
                    val metrics = android.util.DisplayMetrics()
                    @Suppress("DEPRECATION")
                    display.getRealMetrics(metrics)
                    null
                }
            }
        }.getOrNull() ?: return dp(8)

        val screenWidth = resources.displayMetrics.widthPixels
        val rect = cutout.boundingRects
            .filter { it.top <= dp(80) }
            .minByOrNull { kotlin.math.abs(it.centerX() - screenWidth / 2) + it.top * 2 }
            ?: return dp(8)
        return (rect.centerY() - dp(PILL_HEIGHT_DP) / 2).coerceAtLeast(0)
    }

    private fun applyUpdate(update: NotificationUpdate) {
        when (update.change) {
            NotificationChange.POSTED -> {
                latestEvent = update.event
                expanded = false
                render()
                scheduleAutoCollapse()
            }
            NotificationChange.REMOVED -> {
                if (latestEvent?.key == update.event.key) {
                    latestEvent = NotificationEventStore.activeSnapshot().lastOrNull()
                    expanded = false
                    render()
                    if (latestEvent != null) scheduleAutoCollapse()
                    else handler.removeCallbacks(autoCollapse)
                }
            }
        }
    }

    private fun scheduleAutoCollapse() {
        handler.removeCallbacks(autoCollapse)
        handler.postDelayed(autoCollapse, AUTO_HIDE_MS)
    }

    private fun render() {
        val pill = capsule ?: return
        val info = detail ?: return
        val event = latestEvent
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        if (event == null) {
            pill.text = ""
            pill.contentDescription = "Vision Offline Dynamic Island standby"
            (pill.layoutParams as? LinearLayout.LayoutParams)?.let {
                it.width = dp(IDLE_WIDTH_DP)
                it.height = dp(PILL_HEIGHT_DP)
                pill.layoutParams = it
            }
            info.text = ""
            info.visibility = android.view.View.GONE
            return
        }

        val title = event.title?.takeIf { it.isNotBlank() } ?: event.packageName
        val body = event.text?.takeIf { it.isNotBlank() }
        pill.text = title
        pill.contentDescription = "Notifikasi: $title"
        (pill.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.width = dp(NOTIFICATION_WIDTH_DP)
            it.height = dp(PILL_HEIGHT_DP)
            pill.layoutParams = it
        }

        info.text = body ?: event.packageName
        info.maxLines = 4
        // Reveal the detail panel only after an explicit tap.
        info.visibility = if (expanded) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        handler.removeCallbacks(autoCollapse)
        NotificationEventStore.removeObserver(observer)
        root?.let { view -> runCatching { windowManager?.removeView(view) } }
        root = null
        capsule = null
        detail = null
        windowParams = null
        windowManager = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private companion object {
        const val AUTO_HIDE_MS = 5_000L
        const val IDLE_WIDTH_DP = 164
        const val NOTIFICATION_WIDTH_DP = 232
        const val MAX_WIDTH_DP = 280
        const val PILL_HEIGHT_DP = 38
        const val WINDOW_HEIGHT_DP = 112
    }
}
