package com.visionoffline.next.ui.island

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.visionoffline.next.notification.NotificationChange
import com.visionoffline.next.notification.NotificationEvent
import com.visionoffline.next.notification.NotificationEventStore
import com.visionoffline.next.notification.NotificationUpdate

/**
 * First external-app overlay milestone.
 *
 * This deliberately uses a small native TextView instead of ComposeView so a Service
 * does not need synthetic ViewTree lifecycle owners. Rich island rendering will replace
 * this presentation after the window lifecycle and device positioning are validated.
 */
class DynamicIslandOverlayService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var islandView: TextView? = null
    private var latestEvent: NotificationEvent? = null
    private var expanded = false

    private val observer = NotificationEventStore.Observer { update ->
        mainHandler.post { applyUpdate(update) }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        createOverlayView()
        NotificationEventStore.addObserver(observer)
        latestEvent = NotificationEventStore.activeSnapshot().lastOrNull()
        renderLatest()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        START_NOT_STICKY

    private fun createOverlayView() {
        val density = resources.displayMetrics.density
        val view = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 2
            minWidth = (112 * density).toInt()
            maxWidth = (320 * density).toInt()
            ellipsize = TextUtils.TruncateAt.END
            setPadding((20 * density).toInt(), (11 * density).toInt(),
                (20 * density).toInt(), (11 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.rgb(18, 18, 22))
                cornerRadius = 28 * density
                setStroke((1 * density).toInt(), Color.rgb(65, 65, 72))
            }
            elevation = 12 * density
            isClickable = true
            contentDescription = "Vision Offline Dynamic Island"
            setOnClickListener {
                expanded = !expanded
                renderLatest()
            }
            visibility = View.GONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (12 * density).toInt()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        islandView = view
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            view.setOnApplyWindowInsetsListener { targetView, insets ->
                val cutout = insets.displayCutout
                val displayWidth = resources.displayMetrics.widthPixels
                val cameraCutout = cutout?.boundingRects
                    ?.filter { it.top <= (64 * density).toInt() }
                    ?.minByOrNull { rect ->
                        kotlin.math.abs(rect.centerX() - displayWidth / 2) + rect.top * 2
                    }

                if (cameraCutout != null) {
                    targetView.post {
                        val currentParams = targetView.layoutParams as? WindowManager.LayoutParams
                            ?: return@post
                        val centeredY = (cameraCutout.centerY() - targetView.height / 2)
                            .coerceAtLeast(0)
                        if (currentParams.y != centeredY) {
                            currentParams.y = centeredY
                            runCatching {
                                windowManager?.updateViewLayout(targetView, currentParams)
                            }
                        }
                    }
                }
                insets
            }
        }

        runCatching {
            windowManager?.addView(view, params)
            view.requestApplyInsets()
        }.onFailure {
            islandView = null
            stopSelf()
        }
    }

    private fun applyUpdate(update: NotificationUpdate) {
        when (update.change) {
            NotificationChange.POSTED -> latestEvent = update.event
            NotificationChange.REMOVED -> {
                if (latestEvent?.key == update.event.key) {
                    latestEvent = NotificationEventStore.activeSnapshot().lastOrNull()
                    expanded = false
                }
            }
        }
        renderLatest()
    }

    private fun renderLatest() {
        val view = islandView ?: return
        val event = latestEvent
        if (event == null) {
            view.visibility = View.GONE
            return
        }

        val title = event.title?.takeIf { it.isNotBlank() } ?: event.packageName
        val body = event.text?.takeIf { it.isNotBlank() }
        view.text = if (expanded && body != null) "$title\n$body" else {
            if (body != null) "$title  ·  $body" else title
        }
        view.maxLines = if (expanded) 5 else 2
        view.visibility = View.VISIBLE
    }

    override fun onDestroy() {
        NotificationEventStore.removeObserver(observer)
        islandView?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        islandView = null
        windowManager = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
