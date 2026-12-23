package com.visionoffline.next.ui.island

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.RemoteInput
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.visionoffline.next.notification.NotificationActionStore
import com.visionoffline.next.notification.NotificationChange
import com.visionoffline.next.notification.NotificationEvent
import com.visionoffline.next.notification.NotificationEventStore
import com.visionoffline.next.notification.NotificationUpdate

/**
 * Native overlay with a compact pill and an independently animated detail card.
 * WindowManager dimensions change only at animation boundaries; animation frames
 * resize child Views instead of repeatedly relaying out the system window.
 */
class DynamicIslandOverlayService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var root: FrameLayout? = null
    private var header: LinearLayout? = null
    private var titleView: TextView? = null
    private var panel: LinearLayout? = null
    private var bodyView: TextView? = null
    private var replyButton: Button? = null
    private var unavailableView: TextView? = null
    private var replyInput: EditText? = null
    private var sendButton: Button? = null
    private var cancelButton: Button? = null
    private var replyActions: LinearLayout? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var currentEvent: NotificationEvent? = null
    private var expanded = false
    private var replyMode = false
    private var sizeAnimator: ValueAnimator? = null

    private val observer = NotificationEventStore.Observer { update ->
        mainHandler.post { applyUpdate(update) }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        startAsForegroundService()
        createOverlay()
        NotificationEventStore.addObserver(observer)
        currentEvent = NotificationEventStore.activeSnapshot().lastOrNull()
        renderEvent()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        START_STICKY

    private fun startAsForegroundService() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Vision Offline overlay", NotificationManager.IMPORTANCE_LOW)
            )
        }

        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Vision Offline aktif")
                .setContentText("Dynamic Island sedang berjalan")
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Vision Offline aktif")
                .setContentText("Dynamic Island sedang berjalan")
                .setOngoing(true)
                .build()
        }

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                FOREGROUND_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(FOREGROUND_ID, notification)
        }
    }

    private fun createOverlay() {
        val frame = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }

        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), 0, dp(10), 0)
            background = rounded(Color.BLACK, dp(30).toFloat(), 0xFF30343B.toInt())
            elevation = dp(8).toFloat()
        }

        val title = TextView(this).apply {
            text = "VISION OFFLINE"
            setTextColor(Color.WHITE)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }

        val close = TextView(this).apply {
            text = "×"
            textSize = 22f
            setTextColor(0xFFBFC5D0.toInt())
            gravity = Gravity.CENTER
            contentDescription = "Tutup Dynamic Island"
            layoutParams = LinearLayout.LayoutParams(dp(32), ViewGroup.LayoutParams.MATCH_PARENT)
            setOnClickListener { setExpanded(false) }
        }

        heading.addView(title)
        heading.addView(close)
        val toggleIsland = {
            if (!replyMode) setExpanded(!expanded)
        }
        heading.isClickable = true
        heading.isFocusable = true
        heading.setOnClickListener { toggleIsland() }
        // Explicitly consume taps on the empty/header area. Some customized ROMs
        // dispatch overlay taps unreliably when the window is only the pill height.
        heading.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> true
                MotionEvent.ACTION_UP -> {
                    view.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> true
            }
        }
        title.isClickable = true
        title.setOnClickListener { toggleIsland() }

        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(0xFF111318.toInt(), dp(22).toFloat(), 0xFF343943.toInt())
            elevation = dp(8).toFloat()
            visibility = View.GONE
        }

        val body = TextView(this).apply {
            setTextColor(0xFFE9EDF4.toInt())
            textSize = 13f
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
        }

        val reply = Button(this).apply {
            text = "Balas"
            isAllCaps = false
            setOnClickListener { enterReplyMode() }
        }

        val unavailable = TextView(this).apply {
            text = "Aplikasi ini tidak menyediakan balasan teks langsung."
            setTextColor(0xFF9AA3B2.toInt())
            textSize = 11f
            visibility = View.GONE
        }

        val input = EditText(this).apply {
            hint = "Tulis balasan..."
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF9299A5.toInt())
            textSize = 14f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = rounded(0xFF242832.toInt(), dp(14).toFloat(), 0xFF454C59.toInt())
            visibility = View.GONE
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendReply()
                    true
                } else false
            }
        }

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            visibility = View.GONE
        }

        val cancel = Button(this).apply {
            text = "Batal"
            isAllCaps = false
            setOnClickListener { exitReplyMode() }
        }
        val send = Button(this).apply {
            text = "Kirim"
            isAllCaps = false
            setOnClickListener { sendReply() }
        }

        actions.addView(cancel)
        actions.addView(send)
        details.addView(body)
        details.addView(reply, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        details.addView(unavailable, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        details.addView(input, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        details.addView(actions)

        frame.addView(details, FrameLayout.LayoutParams(
            dp(MAX_WIDTH_DP), ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = dp(HEADER_HEIGHT_DP + 8) })

        frame.addView(heading, FrameLayout.LayoutParams(
            dp(COLLAPSED_WIDTH_DP), dp(HEADER_HEIGHT_DP),
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ))

        val params = WindowManager.LayoutParams(
            dp(COLLAPSED_WIDTH_DP),
            dp(HEADER_HEIGHT_DP),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(8)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        root = frame
        header = heading
        titleView = title
        panel = details
        bodyView = body
        replyButton = reply
        unavailableView = unavailable
        replyInput = input
        sendButton = send
        cancelButton = cancel
        replyActions = actions
        windowParams = params

        runCatching { windowManager?.addView(frame, params) }
            .onFailure {
                root = null
                stopSelf()
            }
    }

    private fun applyUpdate(update: NotificationUpdate) {
        when (update.change) {
            NotificationChange.POSTED -> {
                currentEvent = update.event
                if (replyMode) exitReplyMode()
                if (expanded) setExpanded(false)
                renderEvent()
            }
            NotificationChange.REMOVED -> {
                if (currentEvent?.key == update.event.key) {
                    currentEvent = NotificationEventStore.activeSnapshot().lastOrNull()
                    if (replyMode) exitReplyMode()
                    if (expanded) setExpanded(false)
                    renderEvent()
                }
            }
        }
    }

    private fun renderEvent() {
        val event = currentEvent
        titleView?.text = event?.title?.takeIf { it.isNotBlank() }
            ?: event?.packageName
            ?: "VISION OFFLINE"

        bodyView?.text = event?.text?.takeIf { it.isNotBlank() }
            ?: "Notifikasi dari " + (event?.packageName ?: "aplikasi")

        val canReply = event?.let { NotificationActionStore.get(it.key) }?.remoteInputs
            ?.any { it.allowFreeFormInput } == true

        replyButton?.visibility = if (canReply && !replyMode) View.VISIBLE else View.GONE
        unavailableView?.visibility =
            if (event != null && !canReply && !replyMode) View.VISIBLE else View.GONE
    }

    private fun setExpanded(value: Boolean) {
        if (expanded == value) return
        if (!value && replyMode) exitReplyMode()

        expanded = value
        val frame = root ?: return
        val heading = header ?: return
        val details = panel ?: return
        val params = windowParams ?: return

        sizeAnimator?.cancel()
        details.animate().cancel()

        val targetWidth = dp(if (value) MAX_WIDTH_DP else COLLAPSED_WIDTH_DP)
        val targetHeight = dp(if (value) INFO_EXPANDED_HEIGHT_DP else HEADER_HEIGHT_DP)
        val targetHeaderWidth = targetWidth

        if (value) {
            details.visibility = View.VISIBLE
            details.alpha = 0f
            details.translationY = dp(10).toFloat()
            details.scaleY = 0.97f
        }

        val startWidth = params.width
        val startHeight = params.height
        val startHeaderWidth = (heading.layoutParams as FrameLayout.LayoutParams).width

        sizeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (value) 360L else 260L
            interpolator = PathInterpolator(
                if (value) 0.16f else 0.4f,
                if (value) 1.0f else 0f,
                if (value) 0.3f else 1f,
                1f
            )
            addUpdateListener { animator ->
                val fraction = animator.animatedValue as Float
                params.width = (startWidth + (targetWidth - startWidth) * fraction).toInt()
                params.height = (startHeight + (targetHeight - startHeight) * fraction).toInt()
                val lp = heading.layoutParams as FrameLayout.LayoutParams
                lp.width = (startHeaderWidth + (targetHeaderWidth - startHeaderWidth) * fraction).toInt()
                heading.layoutParams = lp
                runCatching { windowManager?.updateViewLayout(frame, params) }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    params.width = targetWidth
                    params.height = targetHeight
                    val lp = heading.layoutParams as FrameLayout.LayoutParams
                    lp.width = targetHeaderWidth
                    heading.layoutParams = lp
                    runCatching { windowManager?.updateViewLayout(frame, params) }
                    if (!value) details.visibility = View.GONE
                }
            })
            start()
        }

        if (value) {
            details.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleY(1f)
                .setStartDelay(35L)
                .setDuration(290L)
                .setInterpolator(PathInterpolator(0.18f, 0.72f, 0.22f, 1f))
                .start()
        } else {
            details.animate()
                .alpha(0f)
                .translationY(dp(8).toFloat())
                .scaleY(0.985f)
                .setDuration(190L)
                .setInterpolator(PathInterpolator(0.4f, 0f, 1f, 1f))
                .start()
        }
    }

    private fun enterReplyMode() {
        val event = currentEvent ?: return
        val action = NotificationActionStore.get(event.key)
        if (action?.remoteInputs?.any { it.allowFreeFormInput } != true) {
            Toast.makeText(this, "Balasan langsung tidak tersedia", Toast.LENGTH_SHORT).show()
            return
        }

        if (!expanded) setExpanded(true)
        replyMode = true
        replyButton?.visibility = View.GONE
        unavailableView?.visibility = View.GONE
        replyInput?.visibility = View.VISIBLE
        replyActions?.visibility = View.VISIBLE
        cancelButton?.visibility = View.VISIBLE
        sendButton?.visibility = View.VISIBLE

        windowParams?.let { params ->
            params.height = dp(REPLY_EXPANDED_HEIGHT_DP)
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            runCatching { windowManager?.updateViewLayout(root, params) }
        }

        replyInput?.requestFocus()
        mainHandler.postDelayed({
            replyInput?.let { input ->
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
        }, 120L)
    }

    private fun exitReplyMode() {
        val input = replyInput
        if (input != null) {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(input.windowToken, 0)
            input.clearFocus()
            input.text?.clear()
            input.visibility = View.GONE
        }
        replyMode = false
        replyActions?.visibility = View.GONE
        cancelButton?.visibility = View.GONE
        sendButton?.visibility = View.GONE
        windowParams?.let { params ->
            if (expanded) params.height = dp(INFO_EXPANDED_HEIGHT_DP)
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            runCatching { windowManager?.updateViewLayout(root, params) }
        }
        renderEvent()
    }

    private fun sendReply() {
        val event = currentEvent ?: return
        val action = NotificationActionStore.get(event.key)
        val inputs = action?.remoteInputs
        if (action == null || inputs.isNullOrEmpty()) {
            Toast.makeText(this, "Aksi balasan sudah tidak tersedia", Toast.LENGTH_SHORT).show()
            exitReplyMode()
            return
        }

        val message = replyInput?.text?.toString()?.trim().orEmpty()
        if (message.isEmpty()) {
            Toast.makeText(this, "Tulis balasan terlebih dahulu", Toast.LENGTH_SHORT).show()
            return
        }

        val results = Bundle()
        inputs.filter { it.allowFreeFormInput }.forEach { input ->
            results.putCharSequence(input.resultKey, message)
        }
        if (results.size() == 0) {
            Toast.makeText(this, "Aplikasi tidak mendukung balasan teks", Toast.LENGTH_SHORT).show()
            return
        }

        val fillInIntent = Intent()
        RemoteInput.addResultsToIntent(inputs, fillInIntent, results)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            RemoteInput.setResultsSource(fillInIntent, 0)
        }

        runCatching {
            action.actionIntent.send(this, 0, fillInIntent)
            Toast.makeText(this, "Balasan diteruskan ke aplikasi", Toast.LENGTH_SHORT).show()
            exitReplyMode()
            setExpanded(false)
        }.onFailure {
            Toast.makeText(this, "Aplikasi menolak aksi balasan", Toast.LENGTH_LONG).show()
        }
    }

    private fun rounded(color: Int, radius: Float, strokeColor: Int) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
            setStroke(dp(1), strokeColor)
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        sizeAnimator?.cancel()
        if (replyMode) exitReplyMode()
        NotificationEventStore.removeObserver(observer)
        root?.let { view -> runCatching { windowManager?.removeView(view) } }
        root = null
        header = null
        panel = null
        replyActions = null
        windowParams = null
        windowManager = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private companion object {
        const val CHANNEL_ID = "vision_dynamic_island"
        const val FOREGROUND_ID = 7001
        const val COLLAPSED_WIDTH_DP = 168
        const val MAX_WIDTH_DP = 292
        const val HEADER_HEIGHT_DP = 44
        const val INFO_EXPANDED_HEIGHT_DP = 220
        const val REPLY_EXPANDED_HEIGHT_DP = 300
    }
}
