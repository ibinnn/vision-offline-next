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
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.TextView
import com.visionoffline.next.notification.NotificationChange
import com.visionoffline.next.notification.NotificationEvent
import com.visionoffline.next.notification.NotificationEventStore
import com.visionoffline.next.notification.NotificationUpdate
import kotlin.math.abs

/**
 * Native overlay for the external-app Dynamic Island.
 * The window is aligned from the display's physical cutout geometry where available.
 */
class DynamicIslandOverlayService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var islandView: TextView? = null
    private var latestEvent: NotificationEvent? = null
    private var expanded = false
    private var overlayParams: WindowManager.LayoutParams? = null

    private val autoHide = Runnable {
        expanded = false
        latestEvent = null
        animateOut()
    }

    private val observer = NotificationEventStore.Observer { update ->
        mainHandler.post { applyUpdate(update) }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        createOverlayView()
        NotificationEventStore.addObserver(observer)
        latestEvent = NotificationEventStore.activeSnapshot().lastOrNull()
        renderLatest(animate = latestEvent != null)
        if (latestEvent != null) scheduleAutoHide()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        START_NOT_STICKY

    private fun createOverlayView() {
        val density = resources.displayMetrics.density
        val view = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 2
            minWidth = (164 * density).toInt()
            maxWidth = (280 * density).toInt()
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding((18 * density).toInt(), (9 * density).toInt(),
                (18 * density).toInt(), (9 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                cornerRadius = 32 * density
            }
            elevation = 10 * density
            alpha = 0f
            scaleX = 0.88f
            scaleY = 0.88f
            isClickable = true
            contentDescription = "Vision Offline Dynamic Island"
            setOnClickListener {
                expanded = !expanded
                renderLatest(animate = true)
                scheduleAutoHide()
            }
            visibility = View.GONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        islandView = view
        overlayParams = params

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            view.setOnApplyWindowInsetsListener { target, insets ->
                insets.displayCutout?.let { updatePositionFromCutout(it, target) }
                insets
            }
        }

        runCatching {
            windowManager?.addView(view, params)
            // On Android 11+, query the display window metrics directly. Overlay windows
            // on some OEM builds do not receive a DisplayCutout through view insets.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                windowManager?.currentWindowMetrics?.windowInsets?.displayCutout
                    ?.let { updatePositionFromCutout(it, view) }
            }
            view.requestApplyInsets()
        }.onFailure {
            islandView = null
            overlayParams = null
            stopSelf()
        }
    }

    private fun updatePositionFromCutout(cutout: android.view.DisplayCutout, view: View) {
        val density = resources.displayMetrics.density
        val screenWidth = resources.displayMetrics.widthPixels
        val rect = cutout.boundingRects
            .filter { it.top <= (72 * density).toInt() }
            .minByOrNull { abs(it.centerX() - screenWidth / 2) + it.top * 2 }
            ?: return

        view.post {
            val params = overlayParams ?: return@post
            val centeredY = (rect.centerY() - view.height / 2).coerceAtLeast(0)
            // A wider black capsule visually joins the camera cutout instead of sitting
            // below it like a notification toast.
            val capsuleWidth = maxOf((164 * density).toInt(), rect.width() + (64 * density).toInt())
                .coerceAtMost((280 * density).toInt())
            val changed = params.y != centeredY || params.width != capsuleWidth
            if (changed) {
                params.y = centeredY
                params.width = capsuleWidth
                runCatching { windowManager?.updateViewLayout(view, params) }
            }
        }
    }

    private fun applyUpdate(update: NotificationUpdate) {
        when (update.change) {
            NotificationChange.POSTED -> {
                latestEvent = update.event
                expanded = false
                renderLatest(animate = true)
                scheduleAutoHide()
            }
            NotificationChange.REMOVED -> {
                if (latestEvent?.key == update.event.key) {
                    latestEvent = NotificationEventStore.activeSnapshot().lastOrNull()
                    expanded = false
                    if (latestEvent != null) {
                        renderLatest(animate = true)
                        scheduleAutoHide()
                    } else {
                        mainHandler.removeCallbacks(autoHide)
                        animateOut()
                    }
                }
            }
        }
    }

    private fun scheduleAutoHide() {
        mainHandler.removeCallbacks(autoHide)
        mainHandler.postDelayed(autoHide, AUTO_HIDE_MS)
    }

    private fun renderLatest(animate: Boolean) {
        val view = islandView ?: return
        val event = latestEvent ?: run {
            animateOut()
            return
        }

        val title = event.title?.takeIf { it.isNotBlank() } ?: event.packageName
        val body = event.text?.takeIf { it.isNotBlank() }
        view.text = if (expanded && body != null) "$title\n$body" else {
            if (body != null) "$title  ·  $body" else title
        }
        view.maxLines = if (expanded) 4 else 1
        view.visibility = View.VISIBLE
        view.animate().cancel()
        if (animate) {
            view.alpha = 0f
            view.scaleX = 0.88f
            view.scaleY = 0.88f
            view.animate()
                .alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(260)
                .setInterpolator(android.view.animation.OvershootInterpolator(0.8f))
                .start()
        } else {
            view.alpha = 1f
            view.scaleX = 1f
            view.scaleY = 1f
        }
        view.post { overlayParams?.let { runCatching { windowManager?.updateViewLayout(view, it) } } }
    }

    private fun animateOut() {
        val view = islandView ?: return
        if (view.visibility != View.VISIBLE) return
        view.animate().cancel()
        view.animate()
            .alpha(0f).scaleX(0.88f).scaleY(0.88f)
            .setDuration(180)
            .withEndAction { view.visibility = View.GONE }
            .start()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(autoHide)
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
    }
}
