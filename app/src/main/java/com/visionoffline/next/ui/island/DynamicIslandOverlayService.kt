package com.visionoffline.next.ui.island

import android.Manifest

import android.animation.ValueAnimator
import android.app.Notification
import android.app.ActivityManager
import android.os.BatteryManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.content.IntentFilter
import android.provider.CalendarContract
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import android.app.NotificationChannel
import android.app.AlertDialog
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.content.ComponentName
import android.app.NotificationManager
import android.provider.Settings
import android.app.RemoteInput
import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.content.Intent
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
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
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.ProgressBar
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
class DynamicIslandOverlayService : AccessibilityService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var root: FrameLayout? = null
    private var header: LinearLayout? = null
    private var motionView: IslandMotionView? = null
    private var motionAnimator: ValueAnimator? = null
    private var titleView: TextView? = null
    private var appIconView: ImageView? = null
    private var notificationIconView: ImageView? = null
    private var notificationCountView: TextView? = null
    private var downloadProgressView: DownloadProgressView? = null
    private var weatherText: TextView? = null
    private var weatherStatus: TextView? = null
    private var weatherRequestActive = false
    private var weatherLocationListener: LocationListener? = null
    private var weatherTimeout: Runnable? = null
    private var lastMediaActive = false
    private val notificationTimerTicker = object : Runnable {
        override fun run() {
            updateNotificationTimer()
        }
    }
    private var headerDownX = 0f
    private var headerDownY = 0f
    private var headerSwipeStarted = false
    private var panel: LinearLayout? = null
    private var bodyView: TextView? = null
    private var timerView: TextView? = null
    private var replyButton: Button? = null
    private var unavailableView: TextView? = null
    private var notificationActionsView: LinearLayout? = null
    private var replyInput: EditText? = null
    private var sendButton: Button? = null
    private var cancelButton: Button? = null
    private var replyActions: LinearLayout? = null
    private var glanceContainer: LinearLayout? = null
    private var glanceDashboard: LinearLayout? = null
    private var glanceCalendar: LinearLayout? = null
    private var glanceWater: LinearLayout? = null
    private var waterAmountText: TextView? = null
    private var waterProgress: ProgressBar? = null
    private var glancePage = 0
    private var glanceMonth: YearMonth = YearMonth.now()
    private var glanceSelectedDate: LocalDate = LocalDate.now()
    private var glanceDots: TextView? = null
    private var dashboardDateView: TextView? = null
    private var dashboardClockView: TextView? = null
    private var dashboardBatteryView: TextView? = null
    private var dashboardMemoryView: TextView? = null
    private val dashboardClockTicker = object : Runnable {
        override fun run() {
            updateDashboardClock()
            if (dashboardDateView != null || dashboardClockView != null) {
                mainHandler.postDelayed(this, 30_000L)
            }
        }
    }
    private var dashboardPrefsListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var islandSizePrefsListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var themePrefsListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var currentEvent: NotificationEvent? = null
    private var expanded = false
    private val notificationCollapse = Runnable { if (!replyMode && currentEvent != null) setExpanded(false) }
    private var replyMode = false
    private var sizeAnimator: ValueAnimator? = null
    private var sizeAnimationGeneration = 0
    private var mediaManager: MediaSessionManager? = null
    private var mediaController: MediaController? = null
    private var mediaCard: LinearLayout? = null
    private var mediaTitle: TextView? = null
    private var mediaArtist: TextView? = null
    private var mediaPlayPause: TextView? = null
    private var mediaArtwork: ImageView? = null
    private var mediaProgress: SeekBar? = null
    private var mediaElapsed: TextView? = null
    private var mediaDuration: TextView? = null
    private var mediaVisualizer: MediaSpectrumView? = null
    private var userSeekingMedia = false
    private val mediaProgressTicker = object : Runnable {
        override fun run() {
            updateMediaProgress()
            if (mediaCard?.visibility == View.VISIBLE) mainHandler.postDelayed(this, 1000L)
        }
    }
    private var mediaCallback: MediaController.Callback? = null
    private var sessionListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var mediaSessionRetryCount = 0
    private var mediaSessionListenerRegistered = false
    private val notificationListenerRetry = object : Runnable {
        override fun run() {
            if (!com.visionoffline.next.notification.VisionNotificationListener.isConnected()) {
                com.visionoffline.next.notification.VisionNotificationListener.requestReconnect(this@DynamicIslandOverlayService)
                mainHandler.postDelayed(this, 2500L)
            }
        }
    }
    private val mediaSessionRetry = object : Runnable {
        override fun run() {
            registerMediaSessionListener()
            refreshMediaSessions()
            if (mediaController == null && mediaSessionRetryCount < 60) {
                mediaSessionRetryCount++
                mainHandler.postDelayed(this, 1200L)
            }
        }
    }

    private val observer = NotificationEventStore.Observer { update ->
        mainHandler.post { applyUpdate(update) }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WindowManager::class.java)
        createOverlay()
        mainHandler.removeCallbacks(dashboardClockTicker)
        mainHandler.post(dashboardClockTicker)
        val themePrefs = getSharedPreferences("vision_theme", MODE_PRIVATE)
        themePrefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> mainHandler.post { applyIslandTheme() } }
            .also { themePrefs.registerOnSharedPreferenceChangeListener(it) }
        applyIslandTheme()
        connectMediaSessions()
        mainHandler.removeCallbacks(notificationListenerRetry)
        mainHandler.post(notificationListenerRetry)
        NotificationEventStore.addObserver(observer)
        currentEvent = preferredNotificationEvent()
        renderEvent()
        restoreWeatherCache()
        if (hasApproximateLocationPermission()) refreshWeather()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val foregroundPackage = event?.packageName?.toString() ?: return

        // Hide every Vision overlay while a recognized banking app is foregrounded.
        // This is a temporary visual suspension only; it does not stop or modify the bank app.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val shouldHide = isBankingApp(foregroundPackage)
            if (shouldHide != bankingAppForeground) {
                bankingAppForeground = shouldHide
                mainHandler.post {
                    if (shouldHide) {
                        mainHandler.removeCallbacks(notificationCollapse)
                        sizeAnimator?.cancel()
                        expanded = false
                        replyMode = false
                        panel?.visibility = View.GONE
                        replyInput?.visibility = View.GONE
                        replyActions?.visibility = View.GONE
                        root?.visibility = View.GONE
                        motionAnimator?.pause()
                        windowParams?.let { params ->
                            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            runCatching { windowManager?.updateViewLayout(root, params) }
                        }
                    } else {
                        windowParams?.let { params ->
                            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                            runCatching { windowManager?.updateViewLayout(root, params) }
                        }
                        root?.visibility = View.VISIBLE
                        motionAnimator?.resume()
                        renderEvent()
                    }
                }
            }
        }

        // A tap on another app's clickable control is treated as an outside tap.
        if (!bankingAppForeground && expanded && !replyMode &&
            event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED &&
            foregroundPackage != packageName) {
            mainHandler.post { if (expanded && !replyMode) setExpanded(false) }
        }
    }

    private var bankingAppForeground = false

    private fun isBankingApp(foregroundPackage: String): Boolean {
        if (foregroundPackage == packageName) return false
        val packageId = foregroundPackage.lowercase(Locale.ROOT)
        val protectedBankPackages = setOf(
            "com.bca.mybca",
            "com.bca",
            "id.co.bankbkemobile.digitalbank"
        )
        if (packageId in protectedBankPackages) return true
        val knownPackageHints = listOf(
            "mbank", "mobilebank", "mobile_banking", "bca", "bri", "bni",
            "mandiri", "btn", "bsi", "cimb", "niaga", "ocbc", "permata",
            "danamon", "jago", "seabank", "blu", "bank"
        )
        if (knownPackageHints.any { packageId.contains(it) }) return true

        val appLabel = runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getApplicationInfo(foregroundPackage, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getApplicationInfo(foregroundPackage, 0)
            }
            packageManager.getApplicationLabel(info).toString().lowercase(Locale.ROOT)
        }.getOrDefault("")

        val knownBankLabels = listOf(
            "bca mobile", "mybca", "bri", "brimo", "bni", "wondr",
            "livin", "mandiri", "bsi", "bank syariah", "btn mobile",
            "cimb", "octo", "ocbc", "permata", "danamon", "d-bank",
            "bank jago", "seabank", "blu by bca", "mobile banking",
            "m-banking", "mbanking"
        )
        return knownBankLabels.any { appLabel.contains(it) }
    }

    override fun onInterrupt() = Unit

    private fun createOverlay() {
        val frame = AccessibleOverlayFrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }

        val heading = AccessibleIslandHeaderLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), 0, dp(10), 0)
            background = islandShape(topOnly = false)
            elevation = dp(8).toFloat()
        }

        val title = TextView(this).apply {
            text = ""
            setTextColor(Color.WHITE)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        // The app icon fades into the pill when a notification or media session is active.
        val appIcon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            contentDescription = "Buka aplikasi dari notifikasi"
            setOnClickListener {
                when {
                    currentEvent != null -> openCurrentNotification()
                    !mediaController?.packageName.isNullOrBlank() -> openPackage(mediaController?.packageName.orEmpty())
                    else -> setExpanded(!expanded)
                }
            }
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(8) }
        }
        // Keep the idle island visually clean; notification titles appear here when needed.
        title.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        val notificationIcon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            contentDescription = "Buka aplikasi media"
            setOnClickListener {
                val mediaPackage = mediaController?.packageName
                if (!mediaPackage.isNullOrBlank()) openPackage(mediaPackage)
            }
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { leftMargin = dp(4); rightMargin = dp(3) }
        }
        val notificationCount = TextView(this).apply {
            text = ""
            setTextColor(Color.WHITE)
            textSize = 10f
            typeface = Typeface.create("sans-serif-bold", Typeface.NORMAL)
            gravity = Gravity.CENTER
            background = rounded(0xFF343943.toInt(), dp(10).toFloat(), 0xFF596170.toInt())
            minWidth = dp(18)
            minHeight = dp(18)
            setPadding(dp(4), 0, dp(4), 0)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(18)).apply {
                leftMargin = dp(5)
            }
        }
        val downloadProgress = DownloadProgressView(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { leftMargin = dp(5); rightMargin = dp(2) }
        }
        downloadProgressView = downloadProgress
        heading.addView(appIcon)
        heading.addView(title)
        heading.addView(downloadProgress)
        heading.addView(notificationIcon)
        heading.addView(notificationCount)
        notificationCountView = notificationCount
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
                MotionEvent.ACTION_DOWN -> {
                    headerDownX = event.rawX
                    headerDownY = event.rawY
                    headerSwipeStarted = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - headerDownX
                    val dy = event.rawY - headerDownY
                    if (!replyMode && currentEvent != null &&
                        kotlin.math.abs(dx) > dp(12) && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.15f) {
                        headerSwipeStarted = true
                        view.translationX = dx * 0.62f
                        view.alpha = (1f - kotlin.math.abs(dx) / dp(240).toFloat()).coerceIn(0.45f, 1f)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - headerDownX
                    if (headerSwipeStarted && kotlin.math.abs(dx) > dp(64)) {
                        dismissCurrentNotification(dx)
                    } else {
                        view.animate().translationX(0f).alpha(1f).setDuration(190L)
                            .setInterpolator(PathInterpolator(0.2f, 0.8f, 0.2f, 1f)).start()
                        if (!headerSwipeStarted) view.performClick()
                    }
                    headerSwipeStarted = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    headerSwipeStarted = false
                    view.animate().translationX(0f).alpha(1f).setDuration(180L).start()
                    true
                }
                else -> true
            }
        }
        title.isClickable = true
        title.setOnClickListener { toggleIsland() }

        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = DashboardGlassDrawable(dp(30).toFloat(), "nexa_glass")
            elevation = dp(10).toFloat()
            // The notification card itself is an open target, not just its
            // app icon or text. Child controls (reply/action buttons) keep their
            // own click handlers and take precedence over this card-level action.
            isClickable = true
            isFocusable = true
            setOnClickListener { openCurrentNotification() }
            visibility = View.GONE
        }

        val body = TextView(this).apply {
            setTextColor(0xFFE9EDF4.toInt())
            textSize = 13f
            maxLines = 4
            ellipsize = android.text.TextUtils.TruncateAt.END
            isClickable = true
            isFocusable = true
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "Ketuk untuk membuka notifikasi di aplikasi asal"
            isClickable = true
            isFocusable = true
            setOnClickListener { openCurrentNotification() }
        }

        val timer = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 30f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, dp(4), 0, dp(8))
        }

        val reply = Button(this).apply {
            text = "Balas"
            isAllCaps = false
            styleGlassActionButton(this)
            setOnClickListener { enterReplyMode() }
        }

        val unavailable = TextView(this).apply {
            text = "Aplikasi ini tidak menyediakan balasan teks langsung."
            setTextColor(0xFF9AA3B2.toInt())
            textSize = 11f
            visibility = View.GONE
        }

        val notificationActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START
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
            styleGlassActionButton(this)
            setOnClickListener { exitReplyMode() }
        }
        val send = Button(this).apply {
            text = "Kirim"
            isAllCaps = false
            styleGlassActionButton(this, 16)
            setOnClickListener { sendReply() }
        }

        actions.addView(cancel)
        actions.addView(send)
        val glance = object : LinearLayout(this) {
            private var downX = 0f
            private var downY = 0f
            private var swipeTarget = 0

            init {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                setPadding(0, 0, 0, dp(4))
            }

            override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.x
                        downY = event.y
                        swipeTarget = glancePage
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.x - downX
                        val dy = event.y - downY
                        if (kotlin.math.abs(dx) > dp(38) && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.2f) {
                            return true
                        }
                    }
                }
                return super.onInterceptTouchEvent(event)
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> return true
                    MotionEvent.ACTION_UP -> {
                        val dx = event.x - downX
                        if (kotlin.math.abs(dx) > dp(38)) showGlancePage(if (dx < 0) (glancePage + 1) % 3 else (glancePage + 2) % 3)
                        performClick()
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> return true
                }
                return true
            }

            override fun performClick(): Boolean {
                super.performClick()
                return true
            }
        }
        val dash = buildDashboardPage()
        val calendar = buildCalendarPage().apply { visibility = View.GONE }
        val water = buildWaterPage().apply { visibility = View.GONE }
        glance.addView(dash, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        glance.addView(calendar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        glance.addView(water, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val dots = TextView(this).apply {
            text = "●   ○   ○"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(0, dp(5), 0, 0)
            setOnClickListener { showGlancePage((glancePage + 1) % 3) }
        }
        glance.addView(dots)
        glanceContainer = glance
        glanceDashboard = dash
        glanceCalendar = calendar
        glanceWater = water
        glanceDots = dots

        val music = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = DashboardGlassDrawable(dp(20).toFloat(), "nexa_glass")
            visibility = View.GONE
        }
        val musicTop = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val artwork = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(0xFF343943.toInt(), dp(10).toFloat(), 0xFF343943.toInt())
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(10) }
        }
        val musicInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        val track = TextView(this).apply { text = "Tidak ada musik"; setTextColor(Color.WHITE); textSize = 14f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val artist = TextView(this).apply { text = ""; setTextColor(0xFFB7BBC5.toInt()); textSize = 11f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        musicInfo.addView(track); musicInfo.addView(artist)
        val play = TextView(this).apply {
            text = "Ⅱ"; textSize = 23f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(dp(12), dp(5), dp(12), dp(5))
            setOnClickListener { toggleMediaPlayback() }
        }
        musicTop.addView(artwork); musicTop.addView(musicInfo); musicTop.addView(play)
        music.addView(musicTop)
        val spectrum = MediaSpectrumView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(30)).apply { topMargin = dp(8) }
        }
        mediaVisualizer = spectrum
        music.addView(spectrum)
        val transport = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }
        val previous = TextView(this).apply { text = "◀◀"; textSize = 16f; setTextColor(Color.WHITE); setPadding(dp(22), dp(4), dp(22), dp(4)); setOnClickListener { mediaController?.transportControls?.skipToPrevious() } }
        val nextTrack = TextView(this).apply { text = "▶▶"; textSize = 16f; setTextColor(Color.WHITE); setPadding(dp(22), dp(4), dp(22), dp(4)); setOnClickListener { mediaController?.transportControls?.skipToNext() } }
        transport.addView(previous); transport.addView(nextTrack); music.addView(transport)
        val progressRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val elapsed = TextView(this).apply { text = "0:00"; textSize = 10f; setTextColor(0xFFB7BBC5.toInt()) }
        val seek = SeekBar(this).apply {
            max = 1000
            progress = 0
            layoutParams = LinearLayout.LayoutParams(0, dp(24), 1f).apply { leftMargin = dp(6); rightMargin = dp(6) }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) { userSeekingMedia = true }
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (fromUser) mediaElapsed?.text = formatMediaTime((mediaController?.metadata?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION) ?: 0L) * value / 1000L)
                }
                override fun onStopTrackingTouch(bar: SeekBar) {
                    val duration = mediaController?.metadata?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION) ?: 0L
                    if (duration > 0) mediaController?.transportControls?.seekTo(duration * bar.progress / 1000L)
                    userSeekingMedia = false
                }
            })
        }
        val duration = TextView(this).apply { text = "0:00"; textSize = 10f; setTextColor(0xFFB7BBC5.toInt()) }
        progressRow.addView(elapsed); progressRow.addView(seek); progressRow.addView(duration); music.addView(progressRow)
        mediaCard = music; mediaTitle = track; mediaArtist = artist; mediaPlayPause = play
        mediaArtwork = artwork; mediaProgress = seek; mediaElapsed = elapsed; mediaDuration = duration

        details.addView(music)
        details.addView(glance)
        details.addView(timer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        details.addView(body)
        details.addView(notificationActions, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })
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
            dp(islandExpandedWidthDp()), ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = dp(islandCollapsedHeightDp()) })

        frame.addView(heading, FrameLayout.LayoutParams(
            dp(islandCollapsedWidthDp()), dp(islandCollapsedHeightDp()),
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ))

        val motion = IslandMotionView(this).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        frame.addView(motion, FrameLayout.LayoutParams(
            dp(islandCollapsedWidthDp()), dp(islandCollapsedHeightDp()),
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ))

        val params = WindowManager.LayoutParams(
            dp(islandCollapsedWidthDp()),
            dp(islandCollapsedHeightDp()),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(8)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            // Do not enable FLAG_BLUR_BEHIND: on some Android/OEM builds it
            // blurs the entire content behind this overlay. Nexa Glass is rendered
            // locally by its translucent gradients, highlights and edge strokes.
        }

        // Keep the root container passive. Only the visible pill and dashboard
        // controls should handle taps; a transparent parent must not swallow them.
        // The window only covers the pill or the visible dashboard bounds.
        // Keep the root clickable so ACTION_OUTSIDE reaches its listener on Android;
        // child controls still receive normal in-window touches first.
        frame.isClickable = true
        frame.isFocusable = false
        frame.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && expanded && !replyMode) {
                setExpanded(false)
                true
            } else false
        }

        root = frame
        header = heading
        motionView = motion
        titleView = title
        appIconView = appIcon
        notificationIconView = notificationIcon
        panel = details
        bodyView = body
        timerView = timer
        replyButton = reply
        unavailableView = unavailable
        notificationActionsView = notificationActions
        replyInput = input
        sendButton = send
        cancelButton = cancel
        replyActions = actions
        windowParams = params

        runCatching { windowManager?.addView(frame, params) }
            .onSuccess {
                motionAnimator?.cancel()
                motionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    this.duration = 3600L
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = android.view.animation.LinearInterpolator()
                    addUpdateListener { animator ->
                        val phase = animator.animatedValue as Float
                        motionView?.setPhase(phase, themeAccentColor())
                        mediaVisualizer?.setPhase(phase)
                    }
                    start()
                }
            }
            .onSuccess {
                val prefs = getSharedPreferences("vision_dashboard_layout", MODE_PRIVATE)
                dashboardPrefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                    if (key?.startsWith("tile_") == true || key?.startsWith("icon_") == true || key == "theme_color") mainHandler.post { refreshDashboardTheme() }
                }.also { prefs.registerOnSharedPreferenceChangeListener(it) }
                val sizePrefs = getSharedPreferences("vision_island_size", MODE_PRIVATE)
                islandSizePrefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                    mainHandler.post {
                        val paramsNow = windowParams ?: return@post
                        paramsNow.width = dp(if (expanded) islandExpandedWidthDp() else islandCollapsedWidthDp())
                        paramsNow.height = dp(if (expanded) expandedContentHeightDp() else islandCollapsedHeightDp())
                        header?.layoutParams = (header?.layoutParams as? FrameLayout.LayoutParams)?.apply {
                            width = dp(islandCollapsedWidthDp())
                            height = dp(islandCollapsedHeightDp())
                        }
                        panel?.layoutParams = (panel?.layoutParams as? FrameLayout.LayoutParams)?.apply {
                            width = dp(islandExpandedWidthDp())
                            topMargin = dp(islandCollapsedHeightDp())
                        }
                        runCatching { windowManager?.updateViewLayout(root, paramsNow) }
                    }
                }.also { sizePrefs.registerOnSharedPreferenceChangeListener(it) }
            }
            .onFailure {
                root = null
                stopSelf()
            }
    }

    private fun hasApproximateLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun restoreWeatherCache() {
        val prefs = getSharedPreferences("nexa_weather_cache", MODE_PRIVATE)
        weatherText?.text = prefs.getString("summary", null) ?: "Ketuk untuk memuat cuaca"
        weatherStatus?.text = prefs.getString("details", null) ?: "Lokasi perkiraan · tidak disimpan"
    }

    private fun refreshWeather() {
        if (weatherRequestActive) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            weatherText?.text = "Izinkan lokasi perkiraan"
            weatherStatus?.text = "Buka pengaturan Nexa untuk memberi izin"
            Toast.makeText(this, "Izinkan lokasi perkiraan di pengaturan aplikasi", Toast.LENGTH_SHORT).show()
            runCatching {
                startActivity(Intent(this, com.visionoffline.next.MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return
        }

        val locationManager = getSystemService(LOCATION_SERVICE) as? LocationManager
        if (locationManager == null || !locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
            weatherText?.text = "Lokasi perangkat tidak aktif"
            weatherStatus?.text = "Ketuk untuk membuka pengaturan lokasi"
            weatherText?.setOnClickListener {
                runCatching { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            weatherStatus?.setOnClickListener {
                runCatching { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            return
        }

        weatherText?.setOnClickListener { refreshWeather() }
        weatherStatus?.setOnClickListener { refreshWeather() }
        weatherText?.text = "Memuat cuaca sekitar…"
        weatherStatus?.text = "Meminta lokasi perkiraan dari Android"
        weatherRequestActive = true

        val onLocation: (Location) -> Unit = { location ->
            weatherTimeout?.let(mainHandler::removeCallbacks)
            weatherTimeout = null
            weatherLocationListener?.let { listener -> runCatching { locationManager.removeUpdates(listener) } }
            weatherLocationListener = null
            fetchWeatherForCoordinates(location.latitude, location.longitude)
        }

        val freshCached = runCatching {
            locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }.getOrNull()?.takeIf { System.currentTimeMillis() - it.time < 15L * 60L * 1000L }

        if (freshCached != null) {
            onLocation(freshCached)
            return
        }

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                onLocation(location)
            }
            @Deprecated("Deprecated in Android")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) {
                weatherRequestActive = false
                weatherText?.text = "Lokasi perangkat tidak aktif"
                weatherStatus?.text = "Aktifkan lokasi lalu ketuk untuk mencoba lagi"
            }
        }
        weatherLocationListener = listener
        weatherTimeout = Runnable {
            runCatching { locationManager.removeUpdates(listener) }
            weatherLocationListener = null
            weatherRequestActive = false
            weatherText?.text = "Lokasi belum ditemukan"
            weatherStatus?.text = "Periksa lokasi perangkat lalu ketuk untuk mencoba lagi"
        }.also { mainHandler.postDelayed(it, 15_000L) }

        @Suppress("DEPRECATION")
        runCatching {
            locationManager.requestSingleUpdate(LocationManager.NETWORK_PROVIDER, listener, Looper.getMainLooper())
        }.onFailure {
            weatherTimeout?.let(mainHandler::removeCallbacks)
            weatherTimeout = null
            weatherRequestActive = false
            weatherText?.text = "Tidak bisa membaca lokasi"
            weatherStatus?.text = "Coba aktifkan layanan lokasi perangkat"
        }
    }

    private fun fetchWeatherForCoordinates(latitude: Double, longitude: Double) {
        // Round to roughly kilometre-scale precision before the direct weather request.
        val roundedLatitude = String.format(Locale.US, "%.2f", latitude)
        val roundedLongitude = String.format(Locale.US, "%.2f", longitude)
        Thread({
            var connection: HttpURLConnection? = null
            try {
                val endpoint = "https://api.open-meteo.com/v1/forecast" +
                    "?latitude=$roundedLatitude&longitude=$roundedLongitude" +
                    "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code" +
                    "&timezone=auto"
                connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Accept", "application/json")
                }
                val payload = connection.inputStream.bufferedReader().use { it.readText() }
                val current = JSONObject(payload).optJSONObject("current")
                    ?: throw IllegalStateException("Current weather missing")
                val temperature = current.optDouble("temperature_2m", Double.NaN)
                val feelsLike = current.optDouble("apparent_temperature", Double.NaN)
                val humidity = current.optInt("relative_humidity_2m", -1)
                val code = current.optInt("weather_code", -1)
                if (temperature.isNaN()) throw IllegalStateException("Temperature missing")
                val summary = "${weatherEmoji(code)}  ${temperature.toInt()}° · ${weatherDescription(code)}"
                val details = buildString {
                    if (!feelsLike.isNaN()) append("Terasa ${feelsLike.toInt()}°")
                    if (humidity >= 0) {
                        if (isNotEmpty()) append("  ·  ")
                        append("Kelembapan $humidity%")
                    }
                    if (isNotEmpty()) append("  ·  ")
                    append("Open-Meteo")
                }
                getSharedPreferences("nexa_weather_cache", MODE_PRIVATE).edit()
                    .putString("summary", summary)
                    .putString("details", details)
                    .putLong("updated_at", System.currentTimeMillis())
                    .apply()
                mainHandler.post {
                    weatherRequestActive = false
                    weatherText?.text = summary
                    weatherStatus?.text = details
                }
            } catch (_: Exception) {
                mainHandler.post {
                    weatherRequestActive = false
                    restoreWeatherCache()
                    if (getSharedPreferences("nexa_weather_cache", MODE_PRIVATE).getString("summary", null) == null) {
                        weatherText?.text = "Cuaca belum tersedia"
                        weatherStatus?.text = "Periksa koneksi lalu ketuk untuk mencoba lagi"
                    } else {
                        weatherStatus?.text = "Data terakhir · Open-Meteo"
                    }
                }
            } finally {
                connection?.disconnect()
            }
        }, "NexaWeather").start()
    }

    private fun weatherDescription(code: Int): String = when (code) {
        0 -> "Cerah"
        1 -> "Cerah berawan"
        2 -> "Berawan sebagian"
        3 -> "Mendung"
        45, 48 -> "Berkabut"
        in 51..55 -> "Gerimis"
        in 56..57 -> "Gerimis beku"
        in 61..65 -> "Hujan"
        in 66..67 -> "Hujan beku"
        in 71..77 -> "Salju"
        in 80..82 -> "Hujan lokal"
        in 85..86 -> "Salju lokal"
        95, 96, 99 -> "Badai petir"
        else -> "Cuaca saat ini"
    }

    private fun weatherEmoji(code: Int): String = when (code) {
        0 -> "☀"
        1, 2 -> "🌤"
        3 -> "☁"
        45, 48 -> "🌫"
        in 51..67, in 80..82 -> "🌧"
        in 71..86 -> "❄"
        95, 96, 99 -> "⛈"
        else -> "🌡"
    }

    private fun updateDashboardClock() {
        val now = java.util.Date()
        dashboardClockView?.text = java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        dashboardDateView?.text = LocalDate.now().format(
            DateTimeFormatter.ofPattern("EEEE, dd MMM", Locale.getDefault())
        )

        val batteryIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        dashboardBatteryView?.text = if (level >= 0 && scale > 0) "▰  ${level * 100 / scale}%" else "BATTERY"

        val manager = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        dashboardMemoryView?.text = "▦  " + String.format(
            Locale.getDefault(), "%.1f GB RAM tersedia",
            memoryInfo.availMem / (1024.0 * 1024 * 1024)
        )
    }

    private fun buildDashboardPage(): LinearLayout {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(17), dp(20), dp(14))
            background = DashboardGlassDrawable(dp(34).toFloat(), "nexa_glass")
            clipToPadding = false
        }

        // A single uninterrupted surface: hierarchy comes from spacing and typography,
        // not a stack of outlined cards.
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val date = TextView(this).apply {
            text = LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, dd MMM", Locale.getDefault()))
            setTextColor(0xFFD8D5E8.toInt())
            textSize = 12f
            letterSpacing = 0.035f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(0, dp(28), 1f)
        }
        dashboardDateView = date
        val batteryIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val batteryLevel = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val batteryScale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val battery = TextView(this).apply {
            text = if (batteryLevel >= 0 && batteryScale > 0) "▰  ${batteryLevel * 100 / batteryScale}%" else "BATTERY"
            setTextColor(0xFFE8E5F4.toInt())
            textSize = 11f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = rounded(0x332C3150, dp(18).toFloat(), 0x226F77A8)
        }
        dashboardBatteryView = battery
        val activeStatus = TextView(this).apply {
            text = "● ACTIVE"
            setTextColor(0xFFD5C9FF.toInt())
            textSize = 9f
            letterSpacing = 0.045f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(7), dp(5), dp(7), dp(5))
            background = rounded(0x332C3150, dp(16).toFloat(), 0x226F77A8)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { rightMargin = dp(6) }
        }
        top.addView(date)
        top.addView(activeStatus)
        top.addView(battery)
        page.addView(top)

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(5))
        }
        val heroInfo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, dp(116), 1f)
        }
        val greeting = TextView(this).apply {
            text = "YOUR SPACE, YOUR MOMENT"
            setTextColor(0xFFB8A9E7.toInt())
            textSize = 9f
            letterSpacing = 0.14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val clock = TextView(this).apply {
            text = java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(java.util.Date())
            setTextColor(Color.WHITE)
            textSize = 53f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            includeFontPadding = false
            setPadding(0, dp(1), 0, 0)
        }
        dashboardClockView = clock
        val memory = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo().also { memory.getMemoryInfo(it) }
        val ram = TextView(this).apply {
            text = "▦  " + String.format(Locale.getDefault(), "%.1f GB RAM tersedia", memInfo.availMem / (1024.0 * 1024 * 1024))
            setTextColor(0xFFBFC0D0.toInt())
            textSize = 11f
        }
        dashboardMemoryView = ram
        heroInfo.addView(greeting)
        heroInfo.addView(clock)
        heroInfo.addView(ram)
        hero.addView(heroInfo)

        val mascotColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(112), dp(116))
        }
        val mascot = NexaMascotView(this).apply {
            contentDescription = "Maskot kucing Nexa dengan headphone"
            layoutParams = LinearLayout.LayoutParams(dp(94), dp(82))
        }
        // NexaMascotView owns its lightweight breathing/blink animation and pauses
        // automatically when detached, avoiding an orphaned animator in the overlay.
        val mascotCaption = TextView(this).apply {
            text = "NEXA COMPANION  ✦"
            textSize = 8f
            letterSpacing = 0.08f
            setTextColor(0xFFC8B8F3.toInt())
            gravity = Gravity.CENTER
        }
        mascotColumn.addView(mascot)
        mascotColumn.addView(mascotCaption)
        hero.addView(mascotColumn)
        page.addView(hero)

        val eventRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = DashboardGlassDrawable(dp(20).toFloat(), dashboardSurfaceStyle())
            isClickable = true
            isFocusable = true
            setOnClickListener { openAppForCalendarPermission() }
        }
        val calendarIcon = TextView(this).apply {
            text = "▦"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(0xFFD6C8FF.toInt())
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply { rightMargin = dp(12) }
        }
        val eventInfo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val eventLabel = TextView(this).apply {
            text = "UP NEXT"
            textSize = 9f
            letterSpacing = 0.13f
            setTextColor(0xFFB9A9E7.toInt())
        }
        val event = TextView(this).apply {
            val allowed = ContextCompat.checkSelfPermission(this@DynamicIslandOverlayService, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
            text = if (!allowed) "Hubungkan kalender" else nextCalendarEvent() ?: "Belum ada agenda"
            setTextColor(0xFFF0EDF8.toInt())
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        eventInfo.addView(eventLabel)
        eventInfo.addView(event)
        val eventArrow = TextView(this).apply {
            text = "›"
            textSize = 25f
            setTextColor(0xFF9E91C8.toInt())
        }
        eventRow.addView(calendarIcon)
        eventRow.addView(eventInfo)
        eventRow.addView(eventArrow)
        val eventLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64))
        eventLp.topMargin = dp(3)
        page.addView(eventRow, eventLp)

        val shortcutHeading = TextView(this).apply {
            text = "QUICK ACCESS"
            textSize = 9f
            letterSpacing = 0.14f
            setTextColor(0xFFB9A9E7.toInt())
            setPadding(dp(2), dp(7), 0, dp(8))
        }
        page.addView(shortcutHeading)
        val shortcuts = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        repeat(4) { index ->
            val tile = createDashboardTile(index)
            val tileLp = LinearLayout.LayoutParams(0, dp(72), 1f)
            if (index > 0) tileLp.leftMargin = dp(9)
            shortcuts.addView(tile, tileLp)
        }
        page.addView(shortcuts, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(72)))

        // The shared page indicator is rendered once below the swipeable page container.
        return page
    }

    private data class DashboardTile(val id: String, val icon: String, val label: String)

    private val dashboardTileOptions = listOf(
        DashboardTile("dnd", "☾", "DND"),
        DashboardTile("wifi", "◉", "Wi-Fi"),
        DashboardTile("bluetooth", "ᛒ", "Bluetooth"),
        DashboardTile("calendar", "▦", "Kalender"),
        DashboardTile("display", "☼", "Layar"),
        DashboardTile("sound", "♫", "Suara"),
        DashboardTile("battery", "▰", "Baterai"),
        DashboardTile("location", "⌖", "Lokasi"),
        DashboardTile("airplane", "✈", "Pesawat"),
        DashboardTile("apps", "▣", "Aplikasi"),
        DashboardTile("notifications", "♧", "Notifikasi"),
        DashboardTile("accessibility", "◉", "Aksesibilitas"),
        DashboardTile("date_time", "◷", "Waktu"),
        DashboardTile("screenshot", "▧", "Screenshot"),
        DashboardTile("screen_record", "●", "Rekam layar"),
        DashboardTile("hotspot", "⌁", "Hotspot")
    )

    private fun selectedDashboardTile(index: Int): DashboardTile {
        val id = getSharedPreferences("vision_dashboard_layout", MODE_PRIVATE)
            .getString("tile_$index", listOf("dnd", "screen_record", "screenshot", "hotspot")[index])
        return dashboardTileOptions.firstOrNull { it.id == id } ?: dashboardTileOptions[index]
    }

    private fun createDashboardTile(index: Int): TextView {
        val tile = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 12f
            setTextColor(0xFFF4F0FF.toInt())
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setLineSpacing(dp(2).toFloat(), 1f)
            includeFontPadding = false
            background = DashboardShortcutDrawable(dp(22).toFloat(), false)
            isClickable = true
            isFocusable = true
            setOnClickListener { performDashboardTileAction(selectedDashboardTile(index)) }
            setOnLongClickListener {
                showDashboardTilePicker(index)
                true
            }
        }
        bindDashboardTile(tile, index)
        return tile
    }

    private fun bindDashboardTile(tile: TextView, index: Int) {
        val item = selectedDashboardTile(index)
        val status = if (item.id == "dnd") {
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            if (manager.isNotificationPolicyAccessGranted &&
                manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE) "Aktif" else ""
        } else ""
        val customIconUri = getSharedPreferences("vision_dashboard_layout", MODE_PRIVATE)
            .getString("icon_$index", "").orEmpty()
        val customDrawable = if (customIconUri.isNotBlank()) runCatching {
            contentResolver.openInputStream(Uri.parse(customIconUri))?.use { stream ->
                BitmapFactory.decodeStream(stream)?.let { bitmap ->
                    BitmapDrawable(resources, bitmap).apply { setBounds(0, 0, dp(31), dp(31)) }
                }
            }
        }.getOrNull() else null
        val tileLabel = if (status.isNotEmpty()) "${item.label}\nAktif" else item.label
        if (customDrawable != null) {
            tile.text = tileLabel
            tile.setCompoundDrawables(null, customDrawable, null, null)
        } else {
            val tileText = "${item.icon}\n$tileLabel"
            val styled = android.text.SpannableString(tileText)
            styled.setSpan(android.text.style.RelativeSizeSpan(1.75f), 0, item.icon.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            styled.setSpan(android.text.style.RelativeSizeSpan(0.76f), item.icon.length + 1, tileText.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            tile.text = styled
            tile.setCompoundDrawables(null, null, null, null)
        }
        tile.contentDescription = "${item.label}${if (status.isNotEmpty()) ", aktif" else ""}. Ketuk untuk membuka atau mengaktifkan. Tekan lama untuk mengubah widget."
        tile.background = DashboardShortcutDrawable(dp(22).toFloat(), status.isNotEmpty())
    }

    private fun pillSurfaceStyle(): String =
        getSharedPreferences("vision_theme", MODE_PRIVATE).getString("pill_style", "classic") ?: "classic"

    private fun motionPreset(): String =
        getSharedPreferences("vision_theme", MODE_PRIVATE).getString("motion_style", "silk") ?: "silk"

    private fun dashboardSurfaceStyle(): String =
        getSharedPreferences("vision_theme", MODE_PRIVATE).getString("dashboard_style", "nexa_glass") ?: "nexa_glass"

    private fun themeSkin(): String =
        getSharedPreferences("vision_theme", MODE_PRIVATE).getString("theme_id", "glass") ?: "glass"

    private fun themeStyle(): String = when (themeSkin()) {
        "cyberpunk", "neon", "matrix" -> "cyberpunk"
        "glass", "frost", "crystal", "liquid" -> "glass"
        "premium", "midnight", "titanium", "gold", "silver", "mono" -> "premium"
        "aurora", "sunset", "ocean", "forest", "lavender", "rose" -> "aurora"
        "minimalist", "compact", "rounded", "outline", "soft" -> "minimalist"
        else -> "minimalist"
    }

    private fun themeAccentColor(): Int = when (themeSkin()) {
        "cyberpunk" -> 0xFFFF4FD8.toInt()
        "glass" -> 0xFF72D7FF.toInt()
        "premium" -> 0xFFD7C39A.toInt()
        "aurora" -> 0xFF8B83FF.toInt()
        "compact" -> 0xFFB8C4D8.toInt()
        "rounded" -> 0xFF9CA9BC.toInt()
        "outline" -> 0xFFE5EAF2.toInt()
        "soft" -> 0xFF9AB7D8.toInt()
        "neon" -> 0xFF45F3FF.toInt()
        "matrix" -> 0xFF55FF88.toInt()
        "frost" -> 0xFF9DEBFF.toInt()
        "crystal" -> 0xFFD0F4FF.toInt()
        "liquid" -> 0xFF6BCBFF.toInt()
        "midnight" -> 0xFF7E8CA8.toInt()
        "titanium" -> 0xFFD7C39A.toInt()
        "gold" -> 0xFFFFD36E.toInt()
        "silver" -> 0xFFC7D0DC.toInt()
        "mono" -> 0xFFBDBDBD.toInt()
        "sunset" -> 0xFFFF8A72.toInt()
        "ocean" -> 0xFF45B9D6.toInt()
        "forest" -> 0xFF65C98A.toInt()
        "lavender" -> 0xFFB49BFF.toInt()
        "rose" -> 0xFFFF83B5.toInt()
        else -> 0xFFB8C4D8.toInt()
    }

    private fun themeGlowEnabled(): Boolean =
        getSharedPreferences("vision_theme", MODE_PRIVATE).getBoolean("glow", true)

    private fun themeGradientEnabled(): Boolean =
        getSharedPreferences("vision_theme", MODE_PRIVATE).getBoolean("gradient", true)

    private fun dashboardAccentColor(): Int = themeAccentColor()

    private fun applyIslandTheme() {
        val accent = themeAccentColor()
        val glow = themeGlowEnabled()
        motionView?.setAccent(accent)
        motionView?.setPreset(motionPreset())
        header?.background = if (expanded) islandShape(topOnly = true) else islandShape(topOnly = false)
        panel?.background = islandShape(topOnly = false)
        header?.elevation = dp(if (glow) 12 else 5).toFloat()
        panel?.elevation = dp(if (glow) 12 else 5).toFloat()
        mediaCard?.background = DashboardGlassDrawable(dp(20).toFloat(), "nexa_glass")
        replyInput?.background = DashboardGlassDrawable(dp(14).toFloat(), "nexa_glass")
        refreshDashboardTheme()
    }

    private fun refreshDashboardTheme() {
        val surfaceStyle = dashboardSurfaceStyle()
        glanceDashboard?.background = DashboardGlassDrawable(dp(32).toFloat(), surfaceStyle)
        glanceCalendar?.background = DashboardGlassDrawable(dp(30).toFloat(), surfaceStyle)
        glanceWater?.background = DashboardGlassDrawable(dp(30).toFloat(), surfaceStyle)
        glanceDashboard?.getChildAt(2)?.background = DashboardGlassDrawable(dp(20).toFloat(), surfaceStyle)
        val page = glanceDashboard ?: return
        // Dashboard child order: top, hero, agenda, section label, shortcuts.
        // The shared page indicator is outside this page, below the swipe container.
        val row = page.getChildAt(4) as? LinearLayout ?: return
        for (index in 0 until minOf(4, row.childCount)) {
            (row.getChildAt(index) as? TextView)?.let { bindDashboardTile(it, index) }
        }
        page.getChildAt(0)?.let { top ->
            (top as? LinearLayout)?.getChildAt(0)?.let { (it as? TextView)?.setTextColor(dashboardAccentColor()) }
        }
    }

    private fun refreshDashboardTiles() = refreshDashboardTheme()

    private fun showDashboardTilePicker(index: Int) {
        val current = selectedDashboardTile(index)
        val labels = dashboardTileOptions.map { "${it.icon}  ${it.label}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Ubah widget ${index + 1}")
            .setItems(labels) { _, which ->
                getSharedPreferences("vision_dashboard_layout", MODE_PRIVATE)
                    .edit().putString("tile_$index", dashboardTileOptions[which].id).apply()
                refreshDashboardTiles()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun performDashboardTileAction(tile: DashboardTile) {
        when (tile.id) {
            "dnd" -> {
                val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                if (!manager.isNotificationPolicyAccessGranted) {
                    Toast.makeText(this, "Izinkan akses Jangan Ganggu terlebih dahulu", Toast.LENGTH_SHORT).show()
                    runCatching {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                } else {
                    val enabled = manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE
                    manager.setInterruptionFilter(
                        if (enabled) NotificationManager.INTERRUPTION_FILTER_ALL
                        else NotificationManager.INTERRUPTION_FILTER_NONE
                    )
                    refreshDashboardTiles()
                }
            }
            "wifi" -> openSystemPanel(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS)
            "bluetooth" -> openSystemPanel(Settings.ACTION_BLUETOOTH_SETTINGS)
            "calendar" -> showGlancePage(1)
            "display" -> openSystemPanel(Settings.ACTION_DISPLAY_SETTINGS)
            "sound" -> openSystemPanel(Settings.ACTION_SOUND_SETTINGS)
            "battery" -> openSystemPanel(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            "location" -> openSystemPanel(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "airplane" -> openSystemPanel(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            "apps" -> openSystemPanel(Settings.ACTION_APPLICATION_SETTINGS)
            "notifications" -> openSystemPanel(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            "accessibility" -> openSystemPanel(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "date_time" -> openSystemPanel(Settings.ACTION_DATE_SETTINGS)
            "screenshot" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
                } else {
                    Toast.makeText(this, "Screenshot langsung memerlukan Android 9 atau lebih baru", Toast.LENGTH_SHORT).show()
                }
            }
            "screen_record" -> {
                Toast.makeText(this, "Pilih Rekam layar dari panel cepat Android", Toast.LENGTH_SHORT).show()
                performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            }
            "hotspot" -> openSystemPanel(Settings.ACTION_WIRELESS_SETTINGS)
        }
    }

    private fun openSystemPanel(action: String) {
        runCatching {
            startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(this, "Pengaturan tidak tersedia di perangkat ini", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildCalendarPage(): LinearLayout {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(5), dp(8), dp(4))
            background = DashboardGlassDrawable(dp(30).toFloat(), dashboardSurfaceStyle())
        }
        val heading = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val monthLabel = TextView(this).apply {
            text = glanceMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))
            setTextColor(Color.WHITE); textSize = 17f; tag = "month"
            layoutParams = LinearLayout.LayoutParams(0, dp(30), 1f)
        }
        val previous = TextView(this).apply {
            text = "‹"; textSize = 28f; setTextColor(Color.LTGRAY); setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { glanceMonth = glanceMonth.minusMonths(1); refreshCalendarPage() }
        }
        val next = TextView(this).apply {
            text = "›"; textSize = 28f; setTextColor(Color.LTGRAY); setPadding(dp(10), 0, dp(5), 0)
            setOnClickListener { glanceMonth = glanceMonth.plusMonths(1); refreshCalendarPage() }
        }
        heading.addView(monthLabel); heading.addView(previous); heading.addView(next); page.addView(heading)
        val days = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("M","T","W","T","F","S","S").forEach { label ->
            days.addView(TextView(this).apply {
                text = label; textSize = 11f; gravity = Gravity.CENTER; setTextColor(0xFF888B94.toInt())
            }, LinearLayout.LayoutParams(0, dp(22), 1f))
        }
        page.addView(days)
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "grid" }
        page.addView(grid)
        val agenda = TextView(this).apply {
            text = "▦  Tap to allow calendar access"
            textSize = 12f; setTextColor(0xFFB8BBC5.toInt()); tag = "agenda"
            setPadding(0, dp(8), 0, 0)
            setOnClickListener { openAppForCalendarPermission() }
        }
        page.addView(agenda)
        refreshCalendarPage()
        return page
    }

    private fun dailyWaterIntake(): Int {
        val prefs = getSharedPreferences("nexa_water_tracker", MODE_PRIVATE)
        val today = LocalDate.now().toString()
        if (prefs.getString("day", null) != today) {
            prefs.edit().putString("day", today).putInt("amount_ml", 0).apply()
            return 0
        }
        return prefs.getInt("amount_ml", 0).coerceAtLeast(0)
    }

    private fun changeWaterIntake(deltaMl: Int) {
        val prefs = getSharedPreferences("nexa_water_tracker", MODE_PRIVATE)
        val next = (dailyWaterIntake() + deltaMl).coerceIn(0, 10000)
        prefs.edit().putString("day", LocalDate.now().toString()).putInt("amount_ml", next).apply()
        refreshWaterPage()
    }

    private fun buildWaterPage(): LinearLayout {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(16))
            background = DashboardGlassDrawable(dp(30).toFloat(), dashboardSurfaceStyle())
        }
        val heading = TextView(this).apply {
            text = "WATER TRACKER"
            textSize = 12f
            letterSpacing = 0.12f
            setTextColor(0xFFB9C3D6.toInt())
        }
        page.addView(heading)
        val amount = TextView(this).apply {
            text = "${dailyWaterIntake()} ml"
            textSize = 36f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            tag = "water_amount"
            setPadding(0, dp(8), 0, dp(2))
        }
        waterAmountText = amount
        page.addView(amount)
        val goal = TextView(this).apply {
            text = "Target harian 2.000 ml"
            textSize = 12f
            setTextColor(0xFFB9C3D6.toInt())
        }
        page.addView(goal)
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 2000
            progress = dailyWaterIntake().coerceAtMost(2000)
            progressTintList = android.content.res.ColorStateList.valueOf(themeAccentColor())
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x554E596B)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply {
                topMargin = dp(14)
                bottomMargin = dp(16)
            }
        }
        waterProgress = progress
        page.addView(progress)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun waterAction(label: String, amountMl: Int): TextView = TextView(this).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(0x553A4352, dp(17).toFloat(), 0x665D6A80)
            isClickable = true
            isFocusable = true
            setPadding(dp(10), dp(11), dp(10), dp(11))
            setOnClickListener { changeWaterIntake(amountMl) }
        }
        actions.addView(waterAction("+250 ml", 250), LinearLayout.LayoutParams(0, dp(42), 1f))
        actions.addView(waterAction("+500 ml", 500), LinearLayout.LayoutParams(0, dp(42), 1f).apply {
            leftMargin = dp(8)
            rightMargin = dp(8)
        })
        val reset = TextView(this).apply {
            text = "Reset"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFFB9C3D6.toInt())
            background = rounded(0x33252D3A, dp(17).toFloat(), 0x445D6A80)
            isClickable = true
            setOnClickListener { changeWaterIntake(-dailyWaterIntake()) }
        }
        actions.addView(reset, LinearLayout.LayoutParams(0, dp(42), 0.72f))
        page.addView(actions)
        return page
    }

    private fun refreshWaterPage() {
        val amount = dailyWaterIntake()
        waterAmountText?.text = "${amount} ml"
        waterProgress?.progress = amount.coerceAtMost(2000)
        waterProgress?.progressTintList = android.content.res.ColorStateList.valueOf(themeAccentColor())
    }

    private fun refreshCalendarPage() {
        val page = glanceCalendar ?: return
        (page.findViewWithTag<TextView>("month"))?.text =
            glanceMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))
        val grid = page.findViewWithTag<LinearLayout>("grid") ?: return
        grid.removeAllViews()
        val offset = glanceMonth.atDay(1).dayOfWeek.value - 1
        val cells = List(offset) { 0 } + (1..glanceMonth.lengthOfMonth()).toList()
        cells.chunked(7).forEach { week ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            week.forEach { day ->
                val cell = TextView(this).apply {
                    gravity = Gravity.CENTER
                    textSize = 13f
                    if (day == 0) text = "" else {
                        val date = glanceMonth.atDay(day)
                        text = day.toString()
                        setTextColor(if (date == glanceSelectedDate) Color.WHITE else if (date.dayOfWeek.value >= 6) 0xFF777B85.toInt() else Color.WHITE)
                        if (date == glanceSelectedDate) background = rounded(0xFF1685F8.toInt(), dp(24).toFloat(), 0xFF1685F8.toInt())
                        setOnClickListener {
                            glanceSelectedDate = date
                            refreshCalendarPage()
                        }
                    }
                }
                row.addView(cell, LinearLayout.LayoutParams(0, dp(30), 1f))
            }
            repeat(7 - week.size) { row.addView(View(this), LinearLayout.LayoutParams(0, dp(30), 1f)) }
            grid.addView(row)
        }
        page.findViewWithTag<TextView>("agenda")?.text =
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED)
                "▦  Agenda ${glanceSelectedDate.format(DateTimeFormatter.ofPattern("dd MMM", Locale.getDefault()))}"
            else "▦  Tap to allow calendar access"
    }

    private fun showGlancePage(index: Int) {
        val nextPage = index.coerceIn(0, 2)
        if (nextPage == glancePage) return
        val direction = if (nextPage > glancePage) -1f else 1f
        val container = glanceContainer
        if (container == null) {
            applyGlancePage(nextPage)
            return
        }
        container.animate().cancel()
        container.animate().translationX(direction * dp(34)).alpha(0f).setDuration(115L)
            .setInterpolator(PathInterpolator(0.35f, 0f, 0.7f, 0.2f))
            .withEndAction {
                applyGlancePage(nextPage)
                container.translationX = -direction * dp(34).toFloat()
                container.animate().translationX(0f).alpha(1f).setDuration(230L)
                    .setInterpolator(PathInterpolator(0.18f, 0.78f, 0.22f, 1f)).start()
            }.start()
    }

    private fun applyGlancePage(page: Int) {
        glancePage = page.coerceIn(0, 2)
        glanceDashboard?.visibility = if (glancePage == 0) View.VISIBLE else View.GONE
        glanceCalendar?.visibility = if (glancePage == 1) View.VISIBLE else View.GONE
        glanceWater?.visibility = if (glancePage == 2) View.VISIBLE else View.GONE
        glanceDots?.text = when (glancePage) {
            1 -> "○   ●   ○"
            2 -> "○   ○   ●"
            else -> "●   ○   ○"
        }
        when (glancePage) {
            1 -> refreshCalendarPage()
            2 -> refreshWaterPage()
        }
    }

    private fun nextCalendarEvent(): String? {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return null
        return runCatching {
            val now = System.currentTimeMillis()
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().apply {
                appendPath(now.toString()); appendPath((now + 90L * 86400000L).toString())
            }.build()
            contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN),
                "${CalendarContract.Instances.BEGIN} >= ?", arrayOf(now.toString()), "${CalendarContract.Instances.BEGIN} ASC")?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
    }

    private fun openAppForCalendarPermission() {
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
        Toast.makeText(this, "Izinkan akses kalender dari aplikasi", Toast.LENGTH_SHORT).show()
    }

    private fun connectMediaSessions() {
        mediaManager = getSystemService(MEDIA_SESSION_SERVICE) as? MediaSessionManager
        if (sessionListener == null) {
            sessionListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
                mainHandler.post {
                    attachMediaController(controllers?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: controllers?.firstOrNull())
                }
            }
        }
        registerMediaSessionListener()
        mediaSessionRetryCount = 0
        mainHandler.removeCallbacks(mediaSessionRetry)
        mainHandler.post(mediaSessionRetry)
    }

    private fun registerMediaSessionListener() {
        val manager = mediaManager ?: return
        val listener = sessionListener ?: return
        if (mediaSessionListenerRegistered) return
        val component = ComponentName(this, com.visionoffline.next.notification.VisionNotificationListener::class.java)
        val registered = runCatching {
            manager.addOnActiveSessionsChangedListener(listener, component)
            true
        }.getOrDefault(false)
        if (registered) {
            mediaSessionListenerRegistered = true
            refreshMediaSessions()
        }
    }

    private fun refreshMediaSessions() {
        val component = ComponentName(this, com.visionoffline.next.notification.VisionNotificationListener::class.java)
        val controllers = runCatching { mediaManager?.getActiveSessions(component) }.getOrNull().orEmpty()
        attachMediaController(controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: controllers.firstOrNull())
    }

    private fun attachMediaController(controller: MediaController?) {
        mediaCallback?.let { callback -> runCatching { mediaController?.unregisterCallback(callback) } }
        mediaController = controller
        if (controller != null) {
            mediaSessionRetryCount = 0
            mainHandler.removeCallbacks(mediaSessionRetry)
        }
        if (controller == null) {
            mediaCard?.visibility = View.GONE
            return
        }
        val callback = object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: android.media.MediaMetadata?) = renderMedia()
            override fun onPlaybackStateChanged(state: PlaybackState?) = renderMedia()
            override fun onSessionDestroyed() { attachMediaController(null) }
        }
        mediaCallback = callback
        runCatching { controller.registerCallback(callback, mainHandler) }
        renderMedia()
    }

    private fun renderMedia() {
        val controller = mediaController ?: run {
            updateMotionMode(currentEvent, false)
            lastMediaActive = false
            mediaCard?.visibility = View.GONE
            updateNotificationAppIcon(null)
            return
        }
        val metadata = controller.metadata
        val title = metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata?.getString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: controller.packageName
        val artist = metadata?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty()
        val state = controller.playbackState?.state
        // A paused/stopped player is no longer an active media island.
        // Treat only playing/buffering sessions as active so the dashboard returns after playback ends.
        val active = state == PlaybackState.STATE_PLAYING ||
            state == PlaybackState.STATE_BUFFERING
        val wasActive = lastMediaActive
        updateMotionMode(currentEvent, active)
        lastMediaActive = active
        val card = mediaCard
        if (active) {
            if (card?.visibility != View.VISIBLE) {
                card?.alpha = 0f
                card?.visibility = View.VISIBLE
                card?.animate()?.alpha(1f)?.setDuration(220L)
                    ?.setInterpolator(PathInterpolator(0.18f, 0.75f, 0.22f, 1f))?.start()
            }
        } else if (card?.visibility == View.VISIBLE) {
            card.animate().alpha(0f).setDuration(170L)
                .setInterpolator(PathInterpolator(0.4f, 0f, 1f, 1f))
                .withEndAction { card.visibility = View.GONE; card.alpha = 1f }.start()
        }
        // Keep notification identity visible on the right while media owns the left side.
        glanceContainer?.visibility = if (active) View.GONE else if (currentEvent == null) View.VISIBLE else View.GONE
        bodyView?.visibility = if (active) View.GONE else if (currentEvent != null) View.VISIBLE else View.GONE
        replyButton?.visibility = if (active) View.GONE else replyButton?.visibility ?: View.GONE
        unavailableView?.visibility = if (active) View.GONE else unavailableView?.visibility ?: View.GONE
        updateIslandAppIcon(if (active) controller.packageName else currentEvent?.packageName)
        updateNotificationAppIcon(if (active) currentEvent?.packageName else null)
        updateNotificationTimer()
        mediaTitle?.text = title
        mediaArtist?.text = artist
        mediaPlayPause?.text = if (state == PlaybackState.STATE_PLAYING) "Ⅱ" else "▶"
        val art = metadata?.getBitmap(android.media.MediaMetadata.METADATA_KEY_ART)
            ?: metadata?.getBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART)
        mediaArtwork?.setImageBitmap(art)
        mediaArtwork?.setBackgroundColor(if (art == null) 0xFF343943.toInt() else Color.TRANSPARENT)
        updateMediaProgress()
        if (active) mainHandler.removeCallbacks(mediaProgressTicker)
        if (active) mainHandler.post(mediaProgressTicker)
        if (wasActive && !active && expanded && !replyMode) {
            mainHandler.postDelayed({
                if (!isMediaSessionActive() && expanded && !replyMode) setExpanded(false)
            }, 170L)
        } else if (expanded) resizeExpandedPanel()
    }

    private fun updateMediaProgress() {
        val controller = mediaController ?: return
        val duration = controller.metadata?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val state = controller.playbackState
        val position = state?.position ?: 0L
        if (!userSeekingMedia) {
            mediaProgress?.progress = if (duration > 0) ((position.coerceAtLeast(0L) * 1000L) / duration).toInt().coerceIn(0, 1000) else 0
            mediaElapsed?.text = formatMediaTime(position)
        }
        mediaDuration?.text = formatMediaTime(duration)
    }

    private fun formatMediaTime(milliseconds: Long): String {
        val totalSeconds = (milliseconds.coerceAtLeast(0L) / 1000L)
        return String.format(Locale.getDefault(), "%d:%02d", totalSeconds / 60L, totalSeconds % 60L)
    }

    private fun toggleMediaPlayback() {
        val controller = mediaController ?: return
        val state = controller.playbackState?.state
        if (state == PlaybackState.STATE_PLAYING) controller.transportControls.pause()
        else controller.transportControls.play()
    }

    private fun applyUpdate(update: NotificationUpdate) {
        updateNotificationCount()
        when (update.change) {
            NotificationChange.POSTED -> {
                currentEvent = preferredNotificationEvent()
                if (replyMode) exitReplyMode()
                renderEvent()
                // Keep the island compact until the user taps it. Progress updates
                // refresh the download ring in place without opening the panel.
                mainHandler.removeCallbacks(notificationCollapse)
                if (expanded) resizeExpandedPanel()
            }
            NotificationChange.REMOVED -> {
                if (currentEvent?.key == update.event.key) {
                    currentEvent = preferredNotificationEvent()
                    mainHandler.removeCallbacks(notificationCollapse)
                    if (replyMode) exitReplyMode()
                    renderEvent()
                    if (currentEvent == null && expanded) setExpanded(false)
                }
            }
        }
    }

    private fun openCurrentNotification() {
        val event = currentEvent ?: return
        // Prefer the exact destination supplied by the notification (e.g. a Gmail thread).
        // If an app omits contentIntent, fall back to its launcher activity.
        val opened = NotificationActionStore.openContent(event.key) || openPackage(event.packageName)
        if (!opened) {
            Toast.makeText(this, "Aplikasi tidak menyediakan tujuan untuk notifikasi ini", Toast.LENGTH_SHORT).show()
        } else {
            mainHandler.removeCallbacks(notificationCollapse)
            mainHandler.postDelayed({
                if (expanded && !replyMode) setExpanded(false)
            }, 180L)
        }
    }

    private fun openPackage(packageName: String): Boolean {
        if (packageName.isBlank()) return false
        val launchIntent = runCatching { packageManager.getLaunchIntentForPackage(packageName) }.getOrNull()
            ?: return false
        return runCatching {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }


    private fun updateMotionMode(event: NotificationEvent?, mediaActive: Boolean) {
        val activityType = event?.let(LiveActivityClassifier::classify)
        val mode = when {
            activityType == LiveActivityType.CALL -> IslandMotionView.MODE_CALL
            activityType == LiveActivityType.NAVIGATION -> IslandMotionView.MODE_NAVIGATION
            activityType == LiveActivityType.ALARM -> IslandMotionView.MODE_ALARM
            activityType == LiveActivityType.TIMER -> IslandMotionView.MODE_TIMER
            activityType == LiveActivityType.SCREEN_RECORDING -> IslandMotionView.MODE_SCREEN
            activityType == LiveActivityType.VOICE_RECORDING -> IslandMotionView.MODE_VOICE
            mediaActive -> IslandMotionView.MODE_MEDIA
            activityType == LiveActivityType.DOWNLOAD -> IslandMotionView.MODE_DOWNLOAD
            else -> IslandMotionView.MODE_IDLE
        }
        motionView?.setMode(mode)
    }

    private fun renderEvent() {
        val event = currentEvent
        updateNotificationCount()
        val mediaActive = isMediaSessionActive()
        updateMotionMode(event, mediaActive)
        // Communication notifications own the main/left icon. Active media is
        // shown as the secondary bubble on the right.
        updateIslandAppIcon(event?.packageName ?: if (mediaActive) mediaController?.packageName else null)
        // Keep the collapsed pill icon-only; only a real notification chronometer
        // (when the source app exposes one) is allowed to occupy the center.
        updateNotificationTimer()
        updateNotificationAppIcon(if (mediaActive) mediaController?.packageName else null)
        updateDownloadProgress(event)

        glanceContainer?.visibility = if (mediaActive || event != null) View.GONE else View.VISIBLE
        bodyView?.visibility = if (event == null) View.GONE else View.VISIBLE
        bodyView?.text = event?.let { item ->
            val heading = item.senderName?.takeIf { it.isNotBlank() }
                ?: item.title?.takeIf { it.isNotBlank() }
            val message = listOfNotNull(heading, item.text?.takeIf { it.isNotBlank() })
                .distinct().joinToString("\n")
                .ifBlank { "Notifikasi dari ${item.packageName}" }
            val activity = LiveActivityClassifier.classify(item)
            if (LiveActivityClassifier.shouldTakeMainSlot(activity)) {
                "${activity.glyph}  ${activity.label}\n$message"
            } else message
        } ?: "Tidak ada notifikasi"

        val canReply = event?.let { NotificationActionStore.get(it.key) }?.remoteInputs
            ?.any { it.allowFreeFormInput } == true

        replyButton?.visibility = if (canReply && !replyMode) View.VISIBLE else View.GONE
        unavailableView?.visibility = if (event != null && !canReply && !replyMode) View.VISIBLE else View.GONE
        renderNotificationActions(event)
    }

    private fun styleGlassActionButton(button: Button, radiusDp: Int = 14) {
        button.setTextColor(0xFFE9EDF4.toInt())
        button.background = DashboardGlassDrawable(dp(radiusDp).toFloat(), "nexa_glass")
        button.backgroundTintList = null
        button.stateListAnimator = null
        button.elevation = 0f
        button.minimumHeight = dp(40)
        button.setPadding(dp(14), dp(6), dp(14), dp(6))
    }

    private fun renderNotificationActions(event: NotificationEvent?) {
        val container = notificationActionsView ?: return
        container.removeAllViews()
        val actions = event?.let { NotificationActionStore.getActions(it.key) }.orEmpty()
        if (actions.isEmpty() || replyMode) {
            container.visibility = View.GONE
            return
        }
        actions.forEach { action ->
            val label = action.title?.toString()?.trim().orEmpty()
            if (label.isNotEmpty()) {
                val button = Button(this).apply {
                    text = label
                    isAllCaps = false
                    textSize = 11f
                    styleGlassActionButton(this, 13)
                    setOnClickListener {
                        runCatching { action.actionIntent.send() }
                            .onSuccess { mainHandler.postDelayed({ renderEvent() }, 250L) }
                            .onFailure {
                                Toast.makeText(this@DynamicIslandOverlayService, "Aksi dari aplikasi tidak tersedia", Toast.LENGTH_SHORT).show()
                            }
                    }
                }
                container.addView(button, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)
                ).apply { rightMargin = dp(6) })
            }
        }
        container.visibility = if (container.childCount > 0) View.VISIBLE else View.GONE
    }

    private fun updateDownloadProgress(event: NotificationEvent?) {
        val view = downloadProgressView ?: return
        val progress = event?.downloadProgress
        val max = event?.downloadProgressMax
        if (event?.isDownload != true ||
            (progress == null && event.downloadProgressIndeterminate != true)) {
            view.visibility = View.GONE
            return
        }
        view.visibility = View.VISIBLE
        view.setProgress(progress ?: 0, max ?: 100, event?.downloadProgressIndeterminate == true)
    }

    private fun updateNotificationTimer() {
        val event = currentEvent
        val base = event?.chronometerBaseMillis
        if (base == null || isMediaSessionActive() || !expanded) {
            timerView?.text = ""
            timerView?.visibility = View.GONE
            mainHandler.removeCallbacks(notificationTimerTicker)
            return
        }
        val now = System.currentTimeMillis()
        val millis = if (event.chronometerCountDown) (base - now).coerceAtLeast(0L)
            else (now - base).coerceAtLeast(0L)
        val totalSeconds = millis / 1000L
        val formatted = if (totalSeconds >= 3600L) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", totalSeconds / 3600L, (totalSeconds / 60L) % 60L, totalSeconds % 60L)
        } else {
            String.format(Locale.getDefault(), "%02d:%02d", totalSeconds / 60L, totalSeconds % 60L)
        }
        timerView?.text = formatted
        timerView?.visibility = View.VISIBLE
        mainHandler.removeCallbacks(notificationTimerTicker)
        if (!event.chronometerCountDown || totalSeconds > 0L) {
            mainHandler.postDelayed(notificationTimerTicker, 1000L)
        }
    }

    private fun preferredNotificationEvent(): NotificationEvent? =
        NotificationEventStore.activeSnapshot().sortedWith(
            compareBy<NotificationEvent> { notificationPriority(it) }
                .thenByDescending { it.postedAt }
        ).firstOrNull()

    private fun notificationPriority(event: NotificationEvent): Int {
        val activity = LiveActivityClassifier.classify(event)
        if (activity == LiveActivityType.MESSAGE || activity == LiveActivityType.CALL) return 0
        if (LiveActivityClassifier.shouldTakeMainSlot(activity)) return 1
        val pkg = event.packageName.lowercase(Locale.ROOT)
        val communicationPackages = listOf(
            "whatsapp", "telegram", "signal", "messenger", "discord", "com.google.android.apps.messaging",
            "com.android.messaging", "com.samsung.android.messaging", "skype", "viber", "line"
        )
        val socialPackages = listOf("instagram", "facebook", "tiktok", "musically", "twitter", "x.android", "snapchat")
        val socialOrCommunicationCategory = event.category in setOf(
            Notification.CATEGORY_MESSAGE, Notification.CATEGORY_CALL, Notification.CATEGORY_SOCIAL
        ) || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            event.category == Notification.CATEGORY_MISSED_CALL)
        return if (socialOrCommunicationCategory ||
            communicationPackages.any { pkg.contains(it) } ||
            socialPackages.any { pkg.contains(it) }) 0 else 1
    }

    private fun dismissCurrentNotification(direction: Float) {
        val event = currentEvent ?: return
        if (event.isOngoing) {
            Toast.makeText(this, "Notifikasi ini tidak bisa dihapus dari sini", Toast.LENGTH_SHORT).show()
            header?.animate()?.translationX(0f)?.alpha(1f)?.setDuration(180L)?.start()
            return
        }
        val view = header ?: return
        view.animate().cancel()
        view.animate()
            .translationX(if (direction < 0f) -dp(190).toFloat() else dp(190).toFloat())
            .alpha(0f).scaleX(0.88f)
            .setDuration(210L)
            .setInterpolator(PathInterpolator(0.22f, 0.72f, 0.28f, 1f))
            .withEndAction {
                com.visionoffline.next.notification.VisionNotificationListener.dismiss(event.key)
                view.translationX = 0f
                view.alpha = 1f
                view.scaleX = 1f
            }.start()
    }

    private fun updateNotificationAppIcon(packageName: String?) {
        val iconView = notificationIconView ?: return
        if (packageName.isNullOrBlank()) {
            iconView.animate().cancel()
            iconView.alpha = 0f
            iconView.visibility = View.GONE
            return
        }
        val drawable = runCatching { packageManager.getApplicationIcon(packageName) }.getOrNull()
        if (drawable == null) {
            iconView.visibility = View.GONE
            return
        }
        iconView.setImageDrawable(drawable)
        if (iconView.visibility != View.VISIBLE) {
            iconView.alpha = 0f
            iconView.visibility = View.VISIBLE
            iconView.animate().alpha(1f).setDuration(200L)
                .setInterpolator(PathInterpolator(0.18f, 0.75f, 0.22f, 1f)).start()
        }
    }

    private fun isMediaSessionActive(): Boolean {
        val state = mediaController?.playbackState?.state
        return state == PlaybackState.STATE_PLAYING ||
            state == PlaybackState.STATE_BUFFERING
    }

    private fun expandedContentHeightDp(): Int {
        val requested = when {
            replyMode -> REPLY_EXPANDED_HEIGHT_DP
            currentEvent != null -> INFO_EXPANDED_HEIGHT_DP
            isMediaSessionActive() -> MEDIA_EXPANDED_HEIGHT_DP
            else -> GLANCE_EXPANDED_HEIGHT_DP
        }
        // Keep the overlay well inside the usable display area on compact phones,
        // landscape layouts and devices with large system insets.
        val displayHeightDp = (resources.displayMetrics.heightPixels / resources.displayMetrics.density).toInt()
        val safeMaximum = (displayHeightDp - 96).coerceAtLeast(220)
        return requested.coerceAtMost(safeMaximum)
    }

    private fun updateNotificationCount() {
        val activeCount = NotificationEventStore.activeSnapshot().size
        notificationCountView?.apply {
            text = if (activeCount > 1) activeCount.toString() else ""
            visibility = if (activeCount > 1) View.VISIBLE else View.GONE
            contentDescription = if (activeCount > 1) "$activeCount notifikasi aktif" else null
        }
    }

    private fun updateIslandAppIcon(packageName: String?) {
        val iconView = appIconView ?: return
        if (packageName.isNullOrBlank()) {
            iconView.animate().cancel()
            iconView.alpha = 0f
            iconView.visibility = View.GONE
            return
        }
        val icon = runCatching { packageManager.getApplicationIcon(packageName) }.getOrNull()
        if (icon == null) {
            iconView.visibility = View.GONE
            return
        }
        iconView.setImageDrawable(icon)
        if (iconView.visibility != View.VISIBLE) {
            iconView.alpha = 0f
            iconView.visibility = View.VISIBLE
            iconView.animate().alpha(1f).setDuration(180L).start()
        }
    }

    private fun resizeExpandedPanel() {
        if (!expanded || replyMode) return
        val params = windowParams ?: return
        val target = dp(expandedContentHeightDp())
        if (params.height != target) {
            params.height = target
            runCatching { windowManager?.updateViewLayout(root, params) }
        }
    }

    private fun setExpanded(value: Boolean) {
        if (expanded == value) return
        if (!value && replyMode) exitReplyMode()

        expanded = value
        updateNotificationTimer()
        val frame = root ?: return
        val heading = header ?: return
        val details = panel ?: return
        val params = windowParams ?: return

        // Invalidate the previous transition before cancelling it. Android may still
        // deliver onAnimationEnd after cancel(); a generation guard prevents an old
        // close/open animation from overwriting the newest layout dimensions.
        val animationGeneration = ++sizeAnimationGeneration
        sizeAnimator?.cancel()
        details.animate().cancel()

        val targetWidth = dp(if (value) islandExpandedWidthDp() else islandCollapsedWidthDp())
        val targetHeight = dp(if (value) expandedContentHeightDp() else islandCollapsedHeightDp())
        // Keep the top pill compact and centered while the glass dashboard grows
        // beneath it. Expanding the header to the dashboard width makes the island
        // look like a wide black bar instead of the intended pill-to-panel layout.
        val targetHeaderWidth = dp(islandCollapsedWidthDp())
        // The motion layer draws the animated pill surface only. It must never
        // stretch across the dashboard, otherwise its rounded fill can cover the
        // glass panel during expansion.
        val targetMotionWidth = dp(islandCollapsedWidthDp())

        heading.background = if (value) islandShape(topOnly = true) else rounded(Color.BLACK, dp(28).toFloat(), 0xFF30343B.toInt())

        if (value) {
            details.visibility = View.VISIBLE
            details.alpha = 0f
            details.translationY = dp(10).toFloat()
            details.scaleY = 0.97f
            details.scaleX = 0.96f
        }

        val startHeaderWidth = (heading.layoutParams as FrameLayout.LayoutParams).width
        val motionLp = motionView?.layoutParams as? FrameLayout.LayoutParams
        val detailsLp = details.layoutParams as FrameLayout.LayoutParams
        val startDetailsWidth = detailsLp.width

        // Grow the touch window once before opening; animate only its child views.
        // Repeated WindowManager relayouts on every frame can stall touch dispatch on OEM ROMs.
        if (value) {
            params.width = targetWidth
            params.height = targetHeight
            runCatching { windowManager?.updateViewLayout(frame, params) }
        }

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
                val lp = heading.layoutParams as FrameLayout.LayoutParams
                lp.width = (startHeaderWidth + (targetHeaderWidth - startHeaderWidth) * fraction).toInt()
                heading.layoutParams = lp
                motionLp?.let {
                    if (it.width != targetMotionWidth) {
                        it.width = targetMotionWidth
                        motionView?.layoutParams = it
                    }
                }
                detailsLp.width = (startDetailsWidth + (targetWidth - startDetailsWidth) * fraction).toInt()
                details.layoutParams = detailsLp
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (animationGeneration != sizeAnimationGeneration) return
                    params.width = targetWidth
                    params.height = targetHeight
                    val lp = heading.layoutParams as FrameLayout.LayoutParams
                    lp.width = targetHeaderWidth
                    heading.layoutParams = lp
                    motionLp?.let { it.width = targetMotionWidth; motionView?.layoutParams = it }
                    detailsLp.width = targetWidth
                    details.layoutParams = detailsLp
                    runCatching { windowManager?.updateViewLayout(frame, params) }
                    if (!value) {
                        details.visibility = View.GONE
                        heading.background = islandShape(topOnly = false)
                    }
                }
            })
            start()
        }

        if (value) {
            details.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleY(1f)
                .scaleX(1f)
                .setStartDelay(35L)
                .setDuration(290L)
                .setInterpolator(PathInterpolator(0.18f, 0.72f, 0.22f, 1f))
                .start()
        } else {
            details.animate()
                .alpha(0f)
                .translationY(dp(8).toFloat())
                .scaleY(0.985f)
                .scaleX(0.98f)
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
        notificationActionsView?.visibility = View.GONE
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
            RemoteInput.setResultsSource(fillInIntent, RemoteInput.SOURCE_FREE_FORM_INPUT)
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

    private fun islandShape(topOnly: Boolean): GradientDrawable {
        val radius = dp(when (pillSurfaceStyle()) { "crystal" -> 30; "outline" -> 18; else -> when (themeSkin()) { "compact" -> 18; "rounded", "soft" -> 30; else -> 25 } }).toFloat()
        val accent = themeAccentColor()
        return GradientDrawable().apply {
            val corners = if (topOnly) {
                floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
            } else {
                floatArrayOf(0f, 0f, 0f, 0f, radius, radius, radius, radius)
            }
            cornerRadii = corners
            when (themeStyle()) {
                "cyberpunk" -> {
                    colors = if (themeGradientEnabled()) intArrayOf(0xFF090611.toInt(), blendThemeColor(0xFF090611.toInt(), accent, 0.28f))
                        else intArrayOf(0xFF090611.toInt(), 0xFF090611.toInt())
                    orientation = GradientDrawable.Orientation.TL_BR
                }
                "glass" -> {
                    colors = intArrayOf(0xE625303C.toInt(), 0xE6101824.toInt())
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                }
                "premium" -> {
                    colors = intArrayOf(0xFF17191D.toInt(), 0xFF050607.toInt())
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                }
                "aurora" -> {
                    colors = if (themeGradientEnabled()) intArrayOf(0xFF101022.toInt(), blendThemeColor(0xFF101022.toInt(), accent, 0.38f))
                        else intArrayOf(0xFF08090D.toInt(), 0xFF08090D.toInt())
                    orientation = GradientDrawable.Orientation.TL_BR
                }
                else -> {
                    colors = intArrayOf(0xF0201933.toInt(), 0xE80A1020.toInt())
                    orientation = GradientDrawable.Orientation.TL_BR
                }
            }
            val strokeWidth = if (pillSurfaceStyle() == "outline" || themeStyle() == "cyberpunk") dp(2) else dp(1)
            val stroke = if (pillSurfaceStyle() == "outline") 0xFFE5EAF2.toInt() else if (themeGlowEnabled() || themeStyle() == "cyberpunk" || pillSurfaceStyle() == "crystal") accent else 0xFF30343B.toInt()
            setStroke(strokeWidth, stroke)
        }
    }

    private fun rounded(color: Int, radius: Float, strokeColor: Int) =
        GradientDrawable().apply {
            val accent = themeAccentColor()
            val isDarkSurface = color == Color.BLACK || color == 0xFF08090D.toInt() || color == 0xFF20232B.toInt() ||
                color == 0xFF242832.toInt() || color == 0xFF191C24.toInt() ||
                color == 0xFF1A1D25.toInt() || color == 0xFF172A22.toInt()
            when (themeStyle()) {
                "glass" -> {
                    colors = intArrayOf(0xE6323D49.toInt(), 0xE617202B.toInt())
                    orientation = GradientDrawable.Orientation.TL_BR
                }
                "premium" -> {
                    colors = intArrayOf(0xFF25272B.toInt(), 0xFF101114.toInt())
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                }
                "cyberpunk" -> {
                    colors = intArrayOf(0xFF160D20.toInt(), blendThemeColor(0xFF160D20.toInt(), accent, 0.20f))
                    orientation = GradientDrawable.Orientation.TL_BR
                }
                "aurora" -> {
                    colors = if (themeGradientEnabled()) intArrayOf(color, blendThemeColor(color, accent, 0.24f))
                        else intArrayOf(color, color)
                    orientation = GradientDrawable.Orientation.TL_BR
                }
                else -> if (themeGradientEnabled() && isDarkSurface) {
                    colors = intArrayOf(color, blendThemeColor(color, accent, 0.08f))
                    orientation = GradientDrawable.Orientation.TL_BR
                } else setColor(color)
            }
            cornerRadius = radius
            val strokeWidth = if ((themeStyle() == "cyberpunk" || themeSkin() == "outline") && isDarkSurface) dp(2) else dp(1)
            val stroke = if ((themeGlowEnabled() || themeStyle() == "cyberpunk" || themeSkin() == "outline") && isDarkSurface) accent else strokeColor
            setStroke(strokeWidth, stroke)
        }

    private fun blendThemeColor(base: Int, accent: Int, amount: Float): Int {
        val inverse = 1f - amount
        return Color.rgb(
            (Color.red(base) * inverse + Color.red(accent) * amount).toInt().coerceIn(0, 255),
            (Color.green(base) * inverse + Color.green(accent) * amount).toInt().coerceIn(0, 255),
            (Color.blue(base) * inverse + Color.blue(accent) * amount).toInt().coerceIn(0, 255)
        )
    }

    private fun islandCollapsedWidthDp(): Int =
        getSharedPreferences("vision_island_size", MODE_PRIVATE).getInt("collapsed_width", COLLAPSED_WIDTH_DP).coerceIn(110, 220)

    private fun islandCollapsedHeightDp(): Int =
        getSharedPreferences("vision_island_size", MODE_PRIVATE).getInt("collapsed_height", HEADER_HEIGHT_DP).coerceIn(30, 60)

    private fun islandExpandedWidthDp(): Int {
        val displayWidthDp = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        val safeMaximum = (displayWidthDp - 24).coerceAtLeast(200)
        val requested = getSharedPreferences("vision_island_size", MODE_PRIVATE)
            .getInt("expanded_width", MAX_WIDTH_DP)
        return requested.coerceIn(200, minOf(390, safeMaximum))
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        sizeAnimator?.cancel()
        motionAnimator?.cancel()
        motionAnimator = null
        motionView = null
        mainHandler.removeCallbacks(notificationCollapse)
        if (replyMode) exitReplyMode()
        NotificationEventStore.removeObserver(observer)
        dashboardPrefsListener?.let { listener ->
            getSharedPreferences("vision_dashboard_layout", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(listener)
        }
        dashboardPrefsListener = null
        islandSizePrefsListener?.let { listener -> getSharedPreferences("vision_island_size", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(listener) }
        islandSizePrefsListener = null
        themePrefsListener?.let { listener -> getSharedPreferences("vision_theme", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(listener) }
        themePrefsListener = null
        mainHandler.removeCallbacks(notificationListenerRetry)
        sessionListener?.let { listener ->
            runCatching { mediaManager?.removeOnActiveSessionsChangedListener(listener) }
        }
        mediaSessionListenerRegistered = false
        mediaCallback?.let { callback -> runCatching { mediaController?.unregisterCallback(callback) } }
        mainHandler.removeCallbacks(mediaProgressTicker)
        mainHandler.removeCallbacks(mediaSessionRetry)
        mainHandler.removeCallbacks(notificationTimerTicker)
        mainHandler.removeCallbacks(dashboardClockTicker)
        dashboardDateView = null
        dashboardClockView = null
        dashboardBatteryView = null
        dashboardMemoryView = null
        weatherTimeout?.let(mainHandler::removeCallbacks)
        weatherLocationListener?.let { listener ->
            runCatching { (getSystemService(LOCATION_SERVICE) as? LocationManager)?.removeUpdates(listener) }
        }
        weatherLocationListener = null
        root?.let { view -> runCatching { windowManager?.removeView(view) } }
        root = null
        header = null
        panel = null
        replyActions = null
        notificationActionsView = null
        windowParams = null
        windowManager = null
        super.onDestroy()
    }


    private companion object {
        const val CHANNEL_ID = "vision_dynamic_island"
        const val FOREGROUND_ID = 7001
        const val COLLAPSED_WIDTH_DP = 168
        const val MAX_WIDTH_DP = 352
        const val HEADER_HEIGHT_DP = 44
        const val INFO_EXPANDED_HEIGHT_DP = 220
        const val GLANCE_EXPANDED_HEIGHT_DP = 410
        const val MEDIA_EXPANDED_HEIGHT_DP = 190
        const val REPLY_EXPANDED_HEIGHT_DP = 300
    }
}


/**
 * Lightweight native motion layer for the island. It recreates the visual language
 * of the supplied Lottie references without playing a video or running a heavy renderer.
 */
private class IslandMotionView(context: android.content.Context) : View(context) {
    companion object {
        const val MODE_IDLE = 0
        const val MODE_MEDIA = 1
        const val MODE_VOICE = 2
        const val MODE_DOWNLOAD = 3
        const val MODE_SCREEN = 4
        const val MODE_CALL = 5
        const val MODE_NAVIGATION = 6
        const val MODE_ALARM = 7
        const val MODE_TIMER = 8
    }

    private val density = resources.displayMetrics.density
    private val bounds = RectF()
    private val pillRect = RectF()
    private val ovalRect = RectF()
    private val clipPath = android.graphics.Path()
    private val wavePath = android.graphics.Path()
    private val arrowPath = android.graphics.Path()
    private val shaderMatrix = android.graphics.Matrix()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; strokeCap = Paint.Cap.ROUND }
    private var silkShader: LinearGradient? = null
    private var fallbackShader: LinearGradient? = null
    private var lightShader: LinearGradient? = null
    private var phase = 0f
    private var accent = 0xFF72D7FF.toInt()
    private var mode = MODE_IDLE
    private var preset = "silk"

    fun setPreset(value: String) { preset = value; invalidate() }

    fun setPhase(value: Float, color: Int) {
        phase = value
        if (accent != color) {
            accent = color
            rebuildShaders(width, height)
        }
        invalidate()
    }

    fun setAccent(color: Int) {
        if (accent != color) {
            accent = color
            rebuildShaders(width, height)
            invalidate()
        }
    }

    fun setMode(value: Int) {
        if (mode != value) { mode = value; invalidate() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        pillRect.set(w * 0.035f, h * 0.10f, w * 0.965f, h * 0.90f)
        clipPath.reset()
        val radius = h / 2f
        clipPath.addRoundRect(pillRect, radius * 0.9f, radius * 0.9f, android.graphics.Path.Direction.CW)
        rebuildShaders(w, h)
    }

    private fun rebuildShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        silkShader = LinearGradient(
            0f, 0f, w * 0.55f, h.toFloat(),
            intArrayOf(0x00FFFFFF.toInt(), 0x88FFFFFF.toInt(), accent, 0x00FFFFFF.toInt()),
            floatArrayOf(0f, 0.38f, 0.58f, 1f), Shader.TileMode.CLAMP
        )
        fallbackShader = LinearGradient(
            0f, 0f, w * 0.48f, h.toFloat(),
            intArrayOf(0x00FFFFFF.toInt(), 0x66FFFFFF.toInt(), accent, 0x00FFFFFF.toInt()),
            null, Shader.TileMode.CLAMP
        )
        lightShader = LinearGradient(
            -24f * density, 0f, 18f * density, 0f,
            intArrayOf(0x00FFFFFF.toInt(), Color.WHITE, accent), null, Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val inset = 2.2f * density
        bounds.set(inset, inset, width - inset, height - inset)
        val radius = height / 2f
        val wave = ((kotlin.math.sin(phase * Math.PI * 2.0) + 1.0) / 2.0).toFloat()
        val pulse = 0.55f + 0.45f * wave

        glowPaint.color = accent
        glowPaint.strokeWidth = 5.2f * density
        glowPaint.alpha = (48 + 65 * pulse).toInt().coerceIn(0, 120)
        canvas.drawRoundRect(bounds, radius, radius, glowPaint)

        borderPaint.strokeWidth = 2.0f * density
        borderPaint.color = accent
        borderPaint.alpha = (145 + 105 * pulse).toInt().coerceIn(0, 250)
        canvas.drawRoundRect(bounds, radius, radius, borderPaint)

        val save = canvas.save()
        canvas.clipPath(clipPath)
        when (preset) {
            "silk" -> {
                val sweepX = -width * 0.55f + width * 2.1f * phase
                shaderMatrix.setTranslate(sweepX, 0f)
                silkShader?.setLocalMatrix(shaderMatrix)
                fillPaint.shader = silkShader
                fillPaint.alpha = 190
                canvas.drawRoundRect(pillRect, radius, radius, fillPaint)
                fillPaint.shader = null
                for (waveIndex in 0..2) {
                    wavePath.reset()
                    val baseY = height * (0.34f + waveIndex * 0.16f)
                    wavePath.moveTo(0f, baseY)
                    for (x in 0..width step 4) {
                        val y = baseY + kotlin.math.sin(x * 0.035 + phase * Math.PI * 2.0 + waveIndex).toFloat() * (3.5f + waveIndex) * density
                        wavePath.lineTo(x.toFloat(), y)
                    }
                    glowPaint.color = accent
                    glowPaint.alpha = 65 + waveIndex * 25
                    glowPaint.strokeWidth = (3.5f - waveIndex * 0.6f) * density
                    canvas.drawPath(wavePath, glowPaint)
                }
            }
            "iris" -> {
                val cx = width * (0.28f + 0.44f * ((kotlin.math.sin(phase * Math.PI * 2.0) + 1.0) / 2.0).toFloat())
                val cy = height * 0.5f
                for (ring in 0..3) {
                    borderPaint.color = accent
                    borderPaint.alpha = 210 - ring * 38
                    borderPaint.strokeWidth = (2.8f - ring * 0.45f) * density
                    val r = (7f + ring * 6f + pulse * 3f) * density
                    canvas.drawCircle(cx, cy, r, borderPaint)
                }
                fillPaint.color = Color.WHITE
                fillPaint.alpha = 245
                canvas.drawCircle(cx, cy, 3.2f * density, fillPaint)
            }
            "black_hole" -> {
                val cx = width * 0.5f
                val cy = height * 0.5f
                fillPaint.color = Color.BLACK
                fillPaint.alpha = 250
                canvas.drawCircle(cx, cy, 10f * density, fillPaint)
                for (ring in 0..2) {
                    borderPaint.color = if (ring == 0) 0xFFE8D8FF.toInt() else accent
                    borderPaint.alpha = 235 - ring * 55
                    borderPaint.strokeWidth = (2.6f - ring * 0.45f) * density
                    canvas.save()
                    canvas.rotate((phase * 360f + ring * 48f), cx, cy)
                    val rx = (13f + ring * 4f) * density
                    val ry = (5f + ring * 2f) * density
                    ovalRect.set(cx - rx, cy - ry, cx + rx, cy + ry)
                    canvas.drawOval(ovalRect, borderPaint)
                    canvas.restore()
                }
                fillPaint.color = accent
                fillPaint.alpha = 230
                canvas.drawCircle(cx, cy, 2.4f * density, fillPaint)
            }
            "lightspeed" -> {
                for (i in 0 until 8) {
                    val progress = (phase * 1.8f + i * 0.137f) % 1f
                    val x = progress * (width + 45f * density) - 22f * density
                    val y = height * (0.18f + (i % 5) * 0.16f)
                    shaderMatrix.setTranslate(x, y)
                    lightShader?.setLocalMatrix(shaderMatrix)
                    fillPaint.shader = lightShader
                    fillPaint.alpha = 225
                    canvas.drawRoundRect(x - 23f * density, y, x + 17f * density, y + 1.8f * density,
                        2f * density, 2f * density, fillPaint)
                }
                fillPaint.shader = null
            }
            else -> {
                val sweepX = -width * 0.55f + width * 2.1f * phase
                shaderMatrix.setTranslate(sweepX, 0f)
                fallbackShader?.setLocalMatrix(shaderMatrix)
                fillPaint.shader = fallbackShader
                fillPaint.alpha = 175
                canvas.drawRoundRect(pillRect, radius, radius, fillPaint)
                fillPaint.shader = null
            }
        }
        canvas.restoreToCount(save)

        when (mode) {
            MODE_MEDIA, MODE_VOICE -> {
                val count = if (mode == MODE_MEDIA) 9 else 11
                val barWidth = 2.0f * density
                val gap = 1.9f * density
                val total = count * barWidth + (count - 1) * gap
                val startX = width - total - 11f * density
                val centerY = height / 2f
                for (i in 0 until count) {
                    val primary = kotlin.math.abs(kotlin.math.sin(phase * Math.PI * 2.0 * 1.8 + i * 0.72))
                    val secondary = kotlin.math.abs(kotlin.math.sin(phase * Math.PI * 2.0 * 1.15 + i * 0.43))
                    val amplitude = if (mode == MODE_MEDIA) 5f + 17f * primary.toFloat()
                        else 4f + 15f * (0.55 * primary + 0.45 * secondary).toFloat()
                    fillPaint.color = accent
                    fillPaint.alpha = 235
                    val x = startX + i * (barWidth + gap)
                    canvas.drawRoundRect(x, centerY - amplitude / 2f, x + barWidth,
                        centerY + amplitude / 2f, barWidth, barWidth, fillPaint)
                }
            }
            MODE_DOWNLOAD -> {
                val dotRadius = 2.5f * density
                for (i in 0 until 3) {
                    val angle = (phase * 360f + i * 120f) * Math.PI / 180.0
                    val x = width - 16f * density + kotlin.math.cos(angle).toFloat() * 6f * density
                    val y = height / 2f + kotlin.math.sin(angle).toFloat() * 6f * density
                    fillPaint.color = accent
                    fillPaint.alpha = 125 + i * 60
                    canvas.drawCircle(x, y, dotRadius, fillPaint)
                }
            }
            MODE_SCREEN -> {
                fillPaint.color = 0xFFFF4545.toInt()
                fillPaint.alpha = (130 + 125 * pulse).toInt().coerceIn(0, 255)
                canvas.drawCircle(width - 14f * density, height / 2f, 4.2f * density, fillPaint)
                fillPaint.alpha = (65 + 80 * pulse).toInt()
                canvas.drawCircle(width - 14f * density, height / 2f, 7.2f * density, fillPaint)
            }
            MODE_CALL -> {
                val cx = width - 15f * density
                val cy = height / 2f
                fillPaint.color = 0xFF58E39A.toInt()
                fillPaint.alpha = (150 + 105 * pulse).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, (4.5f + pulse * 2.0f) * density, fillPaint)
                borderPaint.color = 0xFF58E39A.toInt()
                borderPaint.alpha = (90 + 100 * pulse).toInt().coerceIn(0, 220)
                borderPaint.strokeWidth = 1.5f * density
                canvas.drawCircle(cx, cy, (8f + pulse * 3f) * density, borderPaint)
            }
            MODE_NAVIGATION -> {
                val cx = width - 15f * density
                val cy = height / 2f
                arrowPath.reset()
                arrowPath.moveTo(cx, cy - 8f * density)
                arrowPath.lineTo(cx + 6f * density, cy + 7f * density)
                arrowPath.lineTo(cx, cy + 4f * density)
                arrowPath.lineTo(cx - 6f * density, cy + 7f * density)
                arrowPath.close()
                canvas.save()
                canvas.rotate((phase - 0.5f) * 18f, cx, cy)
                fillPaint.color = 0xFF72D7A2.toInt()
                fillPaint.alpha = 235
                canvas.drawPath(arrowPath, fillPaint)
                canvas.restore()
            }
            MODE_ALARM, MODE_TIMER -> {
                val cx = width - 15f * density
                val cy = height / 2f
                borderPaint.color = if (mode == MODE_ALARM) 0xFFFFB45C.toInt() else accent
                borderPaint.alpha = (175 + 70 * pulse).toInt().coerceIn(0, 245)
                borderPaint.strokeWidth = 2f * density
                canvas.drawCircle(cx, cy, 8f * density, borderPaint)
                fillPaint.color = borderPaint.color
                fillPaint.alpha = 245
                canvas.drawLine(cx, cy, cx, cy - 4.5f * density, fillPaint)
                canvas.drawLine(cx, cy, cx + 4f * density, cy + 2f * density, fillPaint)
            }
            else -> {
                fillPaint.color = Color.WHITE
                fillPaint.alpha = 220
                val x = 12f * density + (width - 24f * density) * phase
                canvas.drawCircle(x, height / 2f, 2.1f * density, fillPaint)
                canvas.drawCircle(x - 5f * density, height / 2f, 1.0f * density, fillPaint)
            }
        }
    }
}

/** A small animated spectrum that follows the active media session without a video renderer. */
private class MediaSpectrumView(context: android.content.Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val density = resources.displayMetrics.density
    private var phase = 0f

    fun setPhase(value: Float) {
        phase = value
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val count = 25
        val gap = 2.2f * density
        val barWidth = (width - gap * (count - 1)) / count
        val centerY = height / 2f
        for (i in 0 until count) {
            val waveA = kotlin.math.abs(kotlin.math.sin(phase * Math.PI * 2.0 * 1.7 + i * 0.46))
            val waveB = kotlin.math.abs(kotlin.math.sin(phase * Math.PI * 2.0 * 0.83 + i * 0.21))
            val amplitude = (4f + (waveA * 0.68 + waveB * 0.32).toFloat() * height * 0.78f)
                .coerceAtMost(height.toFloat())
            val left = i * (barWidth + gap)
            paint.color = if (i in 9..15) 0xFFB9A7FF.toInt() else 0xFF75CFF2.toInt()
            paint.alpha = (135 + 120 * (amplitude / height)).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(
                left, centerY - amplitude / 2f, left + barWidth, centerY + amplitude / 2f,
                barWidth / 2f, barWidth / 2f, paint
            )
        }
    }
}

/** Lightweight circular download indicator drawn in the collapsed island. */
private class DownloadProgressView(context: android.content.Context) : View(context) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF414854.toInt(); style = Paint.Style.STROKE; strokeWidth = 2.4f }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2.4f; strokeCap = Paint.Cap.ROUND }
    private val percentText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 7f * resources.displayMetrics.density
        typeface = Typeface.create("sans-serif-bold", Typeface.BOLD)
    }
    private val bounds = RectF()
    private var fraction = 0f
    private var indeterminate = false
    fun setProgress(progress: Int, max: Int, isIndeterminate: Boolean) {
        fraction = if (max > 0) (progress.toFloat() / max).coerceIn(0f, 1f) else 0f
        indeterminate = isIndeterminate
        invalidate()
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inset = arc.strokeWidth + 1f
        bounds.set(inset, inset, width - inset, height - inset)
        canvas.drawArc(bounds, 0f, 360f, false, track)
        canvas.drawArc(bounds, -90f, if (indeterminate) 105f else 360f * fraction, false, arc)
        if (!indeterminate) {
            val label = "${(fraction * 100f).toInt()}%"
            val metrics = percentText.fontMetrics
            val baseline = height / 2f - (metrics.ascent + metrics.descent) / 2f
            canvas.drawText(label, width / 2f, baseline, percentText)
        }
    }
}



/** Translucent dashboard surface with restrained purple/blue ambient light. */
private class NexaMascotView(context: android.content.Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val face = RectF(15f, 22f, 85f, 86f)
    private val auraShader = android.graphics.RadialGradient(
        50f, 53f, 49f,
        intArrayOf(0x997E65D8.toInt(), 0x447E65D8, 0x007E65D8),
        null, Shader.TileMode.CLAMP
    )
    private val faceShader = LinearGradient(
        18f, 22f, 82f, 88f,
        intArrayOf(0xFFD6C8F4.toInt(), 0xFF9187BD.toInt(), 0xFF514B76.toInt()),
        null, Shader.TileMode.CLAMP
    )
    private val ears = android.graphics.Path().apply {
        moveTo(20f, 43f); lineTo(24f, 7f); lineTo(47f, 28f)
        lineTo(53f, 28f); lineTo(76f, 7f); lineTo(80f, 43f); close()
    }
    private val innerEars = android.graphics.Path().apply {
        moveTo(27f, 31f); lineTo(28f, 16f); lineTo(41f, 29f); close()
        moveTo(59f, 29f); lineTo(72f, 16f); lineTo(73f, 31f); close()
    }
    private val headphoneOuter = RectF(12f, 10f, 88f, 83f)
    private val headphoneInner = RectF(14f, 12f, 86f, 81f)
    private val leftCup = RectF(8f, 43f, 24f, 70f)
    private val rightCup = RectF(76f, 43f, 92f, 70f)
    private val leftCupInset = RectF(12f, 47f, 20f, 66f)
    private val rightCupInset = RectF(80f, 47f, 88f, 66f)
    private val leftEye = RectF(30f, 49f, 44f, 58f)
    private val rightEye = RectF(56f, 49f, 70f, 58f)
    private val mouthLeft = RectF(45f, 63f, 50f, 70f)
    private val mouthRight = RectF(50f, 63f, 55f, 70f)
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 3600L
        repeatCount = ValueAnimator.INFINITE
        interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }
    private var phase = 0f

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
        if (visibility != View.VISIBLE || windowVisibility != View.VISIBLE) animator.pause()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (!isAttachedToWindow) return
        if (visibility == View.VISIBLE && windowVisibility == View.VISIBLE) {
            if (!animator.isStarted) animator.start() else animator.resume()
        } else if (animator.isStarted && !animator.isPaused) {
            animator.pause()
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (!isAttachedToWindow) return
        if (visibility == View.VISIBLE && this.visibility == View.VISIBLE) {
            if (!animator.isStarted) animator.start() else animator.resume()
        } else if (animator.isStarted && !animator.isPaused) {
            animator.pause()
        }
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = minOf(width, height).toFloat()
        if (side <= 0f) return
        val scale = side / 100f
        val breath = (kotlin.math.sin(phase * Math.PI * 2.0).toFloat() + 1f) * 0.5f
        val blinkPhase = (phase * 3f) % 1f
        val blink = if (blinkPhase > 0.91f && blinkPhase < 0.97f)
            (1f - kotlin.math.abs(blinkPhase - 0.94f) / 0.03f).coerceIn(0f, 1f) else 0f
        canvas.save()
        canvas.translate((width - side) / 2f, (height - side) / 2f)
        canvas.scale(scale, scale)
        canvas.translate(0f, -breath * 1.4f)

        // Breathing ambient halo makes the mascot feel alive without adding
        // another animation surface or intercepting dashboard touch input.
        paint.style = Paint.Style.FILL
        paint.shader = auraShader
        paint.alpha = (168f + breath * 78f).toInt().coerceIn(0, 255)
        canvas.drawCircle(50f, 53f, 49f + breath * 1.8f, paint)
        paint.shader = null
        paint.alpha = 255

        // A restrained orbit highlight adds visible motion while staying inside
        // the mascot's own drawing bounds.
        canvas.save()
        canvas.rotate(phase * 360f, 50f, 53f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.9f
        paint.color = 0x668FDFFF
        paint.alpha = (72f + breath * 55f).toInt()
        canvas.drawOval(RectF(7f, 19f, 93f, 87f), paint)
        canvas.restore()
        paint.style = Paint.Style.FILL
        paint.alpha = 255

        paint.color = 0xFF29263F.toInt()
        canvas.drawPath(ears, paint)
        paint.color = 0xFF8E83B9.toInt()
        canvas.drawPath(innerEars, paint)

        paint.shader = faceShader
        canvas.drawRoundRect(face, 31f, 31f, paint)
        paint.shader = null

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 7f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = 0xFF332D4F.toInt()
        canvas.drawArc(headphoneOuter, 195f, 150f, false, paint)
        paint.strokeWidth = 2f
        paint.color = 0xFFE9E0FF.toInt()
        canvas.drawArc(headphoneInner, 198f, 143f, false, paint)

        paint.style = Paint.Style.FILL
        paint.color = 0xFFC7B4FF.toInt()
        canvas.drawRoundRect(leftCup, 7f, 7f, paint)
        canvas.drawRoundRect(rightCup, 7f, 7f, paint)
        paint.color = 0xFF7666B3.toInt()
        canvas.drawRoundRect(leftCupInset, 4f, 4f, paint)
        canvas.drawRoundRect(rightCupInset, 4f, 4f, paint)

        paint.color = 0xFF302944.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.8f
        val eyeHeight = 9f * (1f - blink * 0.82f)
        leftEye.bottom = 49f + eyeHeight
        rightEye.bottom = 49f + eyeHeight
        canvas.drawArc(leftEye, 12f, 156f, false, paint)
        canvas.drawArc(rightEye, 12f, 156f, false, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0x77F4A9D8
        canvas.drawCircle(28f, 63f, 5f, paint)
        canvas.drawCircle(72f, 63f, 5f, paint)
        paint.color = 0xFF342B4A.toInt()
        canvas.drawCircle(50f, 63f, 2.4f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.7f
        canvas.drawArc(mouthLeft, 0f, 90f, false, paint)
        canvas.drawArc(mouthRight, 90f, 90f, false, paint)

        paint.style = Paint.Style.FILL
        paint.color = 0xFFEDE5FF.toInt()
        val sparkleX = 13f + ((phase * 1.6f) % 1f) * 74f
        val sparkleY = 24f + kotlin.math.sin(phase * Math.PI * 2.0).toFloat() * 4f
        canvas.drawCircle(sparkleX, sparkleY, 1.7f + breath * 0.7f, paint)
        canvas.drawCircle(88f - sparkleX * 0.18f, 31f + breath * 5f, 1.5f, paint)
        canvas.drawCircle(80f, 88f, 1.2f + breath * 0.5f, paint)
        canvas.restore()
    }
}

private class DashboardShortcutDrawable(
    private val radius: Float,
    private val active: Boolean
) : android.graphics.drawable.Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val rect = RectF()
    private var surfaceShader: LinearGradient? = null
    private var highlightShader: android.graphics.RadialGradient? = null

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        super.onBoundsChange(bounds)
        rect.set(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            surfaceShader = null
            highlightShader = null
            return
        }
        val colors = if (active) intArrayOf(0x665D4A91, 0x553D4777, 0x66304467)
            else intArrayOf(0x554C456F, 0x44343D62, 0x55304460)
        surfaceShader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom, colors, null, Shader.TileMode.CLAMP)
        highlightShader = android.graphics.RadialGradient(
            rect.centerX(), rect.top, rect.width() * 0.8f,
            intArrayOf(0x22FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas) {
        fill.shader = surfaceShader
        canvas.drawRoundRect(rect, radius, radius, fill)
        fill.shader = highlightShader
        canvas.drawRoundRect(rect, radius, radius, fill)
        edge.color = if (active) 0x668D8AE0 else 0x336E79A9
        canvas.drawRoundRect(rect, radius, radius, edge)
        fill.shader = null
    }
    override fun setAlpha(alpha: Int) { fill.alpha = alpha; edge.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { fill.colorFilter = colorFilter; edge.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Android")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

private class DashboardGlassDrawable(private val radius: Float, private val style: String) : android.graphics.drawable.Drawable() {
    private val base = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.25f }
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.8f }
    private val rect = RectF()
    private var baseShader: LinearGradient? = null
    private var purpleGlowShader: android.graphics.RadialGradient? = null
    private var blueGlowShader: android.graphics.RadialGradient? = null
    private var reflectionShader: LinearGradient? = null
    private var rimShader: LinearGradient? = null
    private var lowerReflectionShader: LinearGradient? = null
    private var topSheenShader: LinearGradient? = null

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        super.onBoundsChange(bounds)
        rect.set(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            baseShader = null
            purpleGlowShader = null
            blueGlowShader = null
            reflectionShader = null
            rimShader = null
            lowerReflectionShader = null
            topSheenShader = null
            return
        }
        val surfaceColors = when (style) {
            "smoke_glass" -> intArrayOf(0xD43A3D46.toInt(), 0xC4232731.toInt(), 0xE00B0D13.toInt())
            "crystal_glass" -> intArrayOf(0xDDEAF6FF.toInt(), 0xC34B6078.toInt(), 0xE0101B2A.toInt())
            "nexa_glass" -> intArrayOf(0xCC29223F.toInt(), 0xB8182038.toInt(), 0xD90A0D19.toInt())
            else -> intArrayOf(0xD02D244B.toInt(), 0xBD1B263D.toInt(), 0xE00C101D.toInt())
        }
        baseShader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
            surfaceColors, floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP)
        val bottom = rect.bottom
        val purple = when (style) { "smoke_glass" -> 0x66535A72; "crystal_glass" -> 0x6677C7F2; else -> 0xBB873BDB.toInt() }
        val blue = when (style) { "smoke_glass" -> 0x665B687A; "crystal_glass" -> 0xBB8BDFFF.toInt(); else -> 0xBB329FEA.toInt() }
        purpleGlowShader = android.graphics.RadialGradient(
            rect.left + rect.width() * 0.29f, bottom - rect.height() * 0.02f,
            rect.width() * 0.68f, intArrayOf(purple, 0x445D2A9D, 0x003B246F), null, Shader.TileMode.CLAMP)
        blueGlowShader = android.graphics.RadialGradient(
            rect.left + rect.width() * 0.82f, bottom - rect.height() * 0.06f,
            rect.width() * 0.62f, intArrayOf(blue, 0x44509EDC, 0x00305F9A), null, Shader.TileMode.CLAMP)
        reflectionShader = LinearGradient(rect.left, rect.top, rect.left, rect.top + rect.height() * 0.48f,
            intArrayOf(0x35FFFFFF, 0x13FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.28f, 1f), Shader.TileMode.CLAMP)
        lowerReflectionShader = LinearGradient(rect.left, bottom - rect.height() * 0.24f, rect.right, bottom,
            intArrayOf(0x003F8DFF, 0x187B63D9, 0x003F8DFF), null, Shader.TileMode.CLAMP)
        rimShader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(0x66D8D8FF, 0x2278A8E8, 0x447D65C9, 0x55D8E8FF),
            floatArrayOf(0f, 0.34f, 0.72f, 1f), Shader.TileMode.CLAMP)
        // Build the narrow specular highlight with the other size-dependent shaders.
        // Creating a new Shader in draw() caused avoidable allocations on every redraw.
        topSheenShader = LinearGradient(rect.left + radius, rect.top + 1f,
            rect.right - radius, rect.top + 1f,
            intArrayOf(0x00FFFFFF, 0x55FFFFFF, 0x22D7D5FF, 0x00FFFFFF),
            null, Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        base.shader = baseShader
        canvas.drawRoundRect(rect, radius, radius, base)
        glow.shader = purpleGlowShader
        canvas.drawRoundRect(rect, radius, radius, glow)
        glow.shader = blueGlowShader
        canvas.drawRoundRect(rect, radius, radius, glow)
        base.shader = lowerReflectionShader
        canvas.drawRoundRect(rect, radius, radius, base)
        base.shader = reflectionShader
        canvas.drawRoundRect(rect, radius, radius, base)

        // Fine rim light and a narrow top reflection create a glass edge without
        // requesting system-wide backdrop blur from WindowManager.
        stroke.shader = rimShader
        stroke.strokeWidth = 1.25f
        canvas.drawRoundRect(rect, radius, radius, stroke)
        sheen.shader = topSheenShader
        canvas.drawLine(rect.left + radius, rect.top + 1f, rect.right - radius, rect.top + 1f, sheen)

        base.shader = null
        glow.shader = null
        stroke.shader = null
        sheen.shader = null
    }
    override fun setAlpha(alpha: Int) { base.alpha = alpha; glow.alpha = alpha; stroke.alpha = alpha; sheen.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { base.colorFilter = colorFilter; glow.colorFilter = colorFilter; stroke.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Android")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

private class AccessibleIslandHeaderLayout(context: android.content.Context) : LinearLayout(context) {
    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

private class AccessibleOverlayFrameLayout(context: android.content.Context) : FrameLayout(context) {
    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
