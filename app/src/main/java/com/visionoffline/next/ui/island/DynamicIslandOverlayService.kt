package com.visionoffline.next.ui.island

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.animation.ValueAnimator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.visionoffline.next.MainActivity
import com.visionoffline.next.R
import com.visionoffline.next.dashboard.CalendarHelper
import com.visionoffline.next.dashboard.DeviceStatusHelper
import com.visionoffline.next.dashboard.QuickTileHelper
import com.visionoffline.next.notification.NotificationChange
import com.visionoffline.next.notification.NotificationEvent
import com.visionoffline.next.notification.NotificationEventStore
import com.visionoffline.next.notification.NotificationKind
import com.visionoffline.next.notification.NotificationUpdate
import com.visionoffline.next.theme.CutoutCalibration
import com.visionoffline.next.theme.NexaLiveSettings
import com.visionoffline.next.theme.NexaPreferences
import com.visionoffline.next.theme.NexaSettingsBus
import com.visionoffline.next.theme.NexaThemeSpec
import com.visionoffline.next.theme.NexaThemes
import kotlin.math.abs

/**
 * Universal Android (API 26–35+) Nexa Dynamic Island overlay service featuring:
 * - Single persistent capsule with smooth spring morphing (width, height, radius)
 *   using zero window relayouts between compact modes.
 * - Automatic Dual / Split Bubble when two live activities run together (e.g. Music + Timer).
 * - Full native gestures: tap-to-open app, long-press-to-expand, swipe-up-to-dismiss,
 *   swipe-left/right to cycle activities, and outside-touch auto-collapse.
 * - Inline RemoteInput Quick Reply with temporary focusability only while typing.
 * - Universal DisplayCutout detection + live per-device calibration (fits Poco X8 Pro & any phone).
 * - Optional Android 14+ compliant specialUse Foreground Service mode.
 */
class DynamicIslandOverlayService : Service() {
    private enum class IslandMode {
        IDLE,
        NOTIF,
        MEDIA,
        TIMER,
        DASHBOARD,
        STACKED
    }

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var rootFrame: FrameLayout? = null
    private var islandRow: LinearLayout? = null
    private var mainCapsule: FrameLayout? = null
    private var splitBubble: FrameLayout? = null
    private var capsuleBg: GradientDrawable? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var baseAnchorY: Int = 0

    private var morphAnimator: ValueAnimator? = null
    private var gestureDetector: GestureDetector? = null

    private var currentTheme: NexaThemeSpec = NexaThemes.AuroraBlue
    private var animationsEnabled = true
    private var showIdleIcon = true
    private var splitBubbleEnabled = true
    private var calibration = CutoutCalibration.AutoUniversal
    private var persistentMode = true

    private var mode: IslandMode = IslandMode.IDLE
    private var flashEvent: NotificationEvent? = null
    private var lastCompactWindow = true
    private var currentRadiusPx = 0f
    private var activeReplyKey: String? = null
    private var replyInputView: EditText? = null
    private var isWindowFocusable = false
    private var foregroundStarted = false
    private var lastMeasuredCompactX = 0
    private var lastMeasuredCompactY = 0
    private var cutoutRefinedFromAttach = false

    private val autoReturnRunnable = Runnable {
        if (mode == IslandMode.NOTIF && activeReplyKey == null) {
            flashEvent = null
            mode = resolveRestingCompactMode()
            render(animateMorph = true)
        }
    }

    private val clockTicker = object : Runnable {
        override fun run() {
            if ((mode == IslandMode.TIMER || mode == IslandMode.DASHBOARD || getSecondaryActivity() == NotificationKind.TIMER) &&
                activeReplyKey == null
            ) {
                if (mode == IslandMode.TIMER || mode == IslandMode.DASHBOARD) {
                    render(animateMorph = false)
                } else {
                    updateSplitBubble(animate = false)
                }
                handler.postDelayed(this, 1_000L)
            }
        }
    }

    private val notificationObserver = NotificationEventStore.Observer { update ->
        handler.post { onNotificationUpdate(update) }
    }

    private val settingsListener = NexaSettingsBus.Listener { settings: NexaLiveSettings ->
        handler.post {
            val calChanged = settings.calibration != calibration
            currentTheme = settings.theme
            animationsEnabled = settings.animationsEnabled
            showIdleIcon = settings.showIdleIcon
            splitBubbleEnabled = settings.splitBubbleEnabled
            calibration = settings.calibration
            if (calChanged) {
                applyWindowPosition(force = true)
            }
            render(animateMorph = calChanged)
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        currentTheme = NexaPreferences.getTheme(this)
        animationsEnabled = NexaPreferences.isAnimationsEnabled(this)
        showIdleIcon = NexaPreferences.isShowIdleIcon(this)
        splitBubbleEnabled = NexaPreferences.isSplitBubbleEnabled(this)
        calibration = NexaPreferences.getCalibration(this)
        persistentMode = NexaPreferences.isPersistentMode(this)
        NexaPreferences.setOverlayRunning(this, true)

        if (persistentMode) {
            startPersistentForeground()
        }

        baseAnchorY = calculateBaseCutoutAnchorY()
        setupGestureDetector()
        buildWindowHost()

        NotificationEventStore.addObserver(notificationObserver)
        NexaSettingsBus.addListener(settingsListener)

        flashEvent = NotificationEventStore.latestStandard()
        mode = if (flashEvent != null) IslandMode.NOTIF else resolveRestingCompactMode()
        render(animateMorph = false)
        if (mode == IslandMode.NOTIF) scheduleAutoReturn()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_OPEN_DASHBOARD -> {
                handler.removeCallbacks(autoReturnRunnable)
                clearReplyFocus()
                mode = IslandMode.DASHBOARD
                render(animateMorph = true)
                startClockTickerIfNeeded()
            }
            ACTION_OPEN_STACKED -> {
                handler.removeCallbacks(autoReturnRunnable)
                clearReplyFocus()
                mode = IslandMode.STACKED
                render(animateMorph = true)
            }
            ACTION_COLLAPSE -> {
                collapseToResting()
            }
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_FGS -> {
                val wantPersistent = NexaPreferences.isPersistentMode(this)
                persistentMode = wantPersistent
                if (wantPersistent && !foregroundStarted) {
                    startPersistentForeground()
                } else if (!wantPersistent && foregroundStarted) {
                    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                    foregroundStarted = false
                }
            }
        }
        return if (persistentMode) START_STICKY else START_NOT_STICKY
    }

    private fun startPersistentForeground() {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                FGS_CHANNEL_ID,
                "Layanan Dynamic Island",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "Menjaga overlay Nexa tetap aktif di latar belakang."
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)

            val openIntent = PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val stopIntent = PendingIntent.getService(
                this,
                1,
                Intent(this, DynamicIslandOverlayService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notif = Notification.Builder(this, FGS_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_nexa_sparkle)
                .setContentTitle("Nexa Dynamic Island aktif")
                .setContentText("Ketuk untuk mengatur tampilan atau kalibrasi kamera")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openIntent)
                .addAction(
                    Notification.Action.Builder(null, "Hentikan", stopIntent).build()
                )
                .build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    FGS_NOTIFICATION_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(FGS_NOTIFICATION_ID, notif)
            }
            foregroundStarted = true
        }
    }

    private fun setupGestureDetector() {
        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                handleCapsuleTap()
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (isCompactMode(mode)) {
                    mainCapsule?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    handler.removeCallbacks(autoReturnRunnable)
                    mode = if (mode == IslandMode.NOTIF || hasActiveStandardNotifs()) {
                        IslandMode.STACKED
                    } else {
                        IslandMode.DASHBOARD
                    }
                    render(animateMorph = true)
                }
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                val start = e1 ?: return false
                val diffY = e2.y - start.y
                val diffX = e2.x - start.x

                // Swipe UP to hide/collapse
                if (abs(diffY) > abs(diffX) && diffY < -dp(24) && velocityY < -450f) {
                    collapseToResting(forceIdle = isCompactMode(mode) && mode != IslandMode.IDLE)
                    return true
                }

                // Swipe LEFT / RIGHT on compact capsule cycles active modes
                if (isCompactMode(mode) && abs(diffX) > dp(28) && abs(velocityX) > 450f) {
                    cycleCompactMode(forward = diffX < 0)
                    return true
                }
                return false
            }
        })
    }

    private fun buildWindowHost() {
        val screenWidth = resources.displayMetrics.widthPixels

        val outer = object : FrameLayout(this) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.action == MotionEvent.ACTION_OUTSIDE && !isCompactMode(mode) && activeReplyKey == null) {
                    collapseToResting()
                    return true
                }
                return super.onTouchEvent(event)
            }
        }.apply {
            clipChildren = false
            clipToPadding = false
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    if (!cutoutRefinedFromAttach && Build.VERSION.SDK_INT in Build.VERSION_CODES.P..Build.VERSION_CODES.Q) {
                        val refined = runCatching { v.rootWindowInsets?.displayCutout }.getOrNull()
                        if (refined != null) {
                            cutoutRefinedFromAttach = true
                            baseAnchorY = anchorFromCutout(refined)
                            applyWindowPosition(force = true)
                        }
                    }
                }
                override fun onViewDetachedFromWindow(v: View) = Unit
            })
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }

        val bg = GlassDrawableFactory.idlePill(currentTheme, dp(calibration.idleHeightDp / 2).toFloat(), dp(1))
        currentRadiusPx = dp(calibration.idleHeightDp / 2).toFloat()

        val capsule = FrameLayout(this).apply {
            background = bg
            clipChildren = true
            clipToPadding = false
            isClickable = true
            isFocusable = false
            elevation = dp(6).toFloat()
            setOnTouchListener { _, event ->
                if (isCompactMode(mode)) {
                    gestureDetector?.onTouchEvent(event) ?: false
                } else {
                    false
                }
            }
        }

        val secondary = FrameLayout(this).apply {
            visibility = View.GONE
            clipChildren = true
            isClickable = true
            elevation = dp(6).toFloat()
            setOnClickListener {
                when (getSecondaryActivity()) {
                    NotificationKind.TIMER -> {
                        mode = IslandMode.TIMER
                        render(animateMorph = true)
                        startClockTickerIfNeeded()
                    }
                    NotificationKind.MEDIA -> {
                        mode = IslandMode.MEDIA
                        render(animateMorph = true)
                    }
                    else -> Unit
                }
            }
        }

        row.addView(capsule, LinearLayout.LayoutParams(dp(calibration.idleWidthDp), dp(calibration.idleHeightDp)))
        row.addView(secondary, LinearLayout.LayoutParams(dp(SPLIT_BUBBLE_DP), dp(SPLIT_BUBBLE_DP)).apply {
            marginStart = dp(8)
        })

        outer.addView(
            row,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            )
        )

        val params = WindowManager.LayoutParams(
            dp(COMPACT_STAGE_WIDTH_DP).coerceAtMost(screenWidth - dp(12)),
            dp(COMPACT_STAGE_HEIGHT_DP),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            baseOverlayFlags(watchOutside = false, focusable = false),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = dp(calibration.offsetXdp)
            y = (baseAnchorY + dp(calibration.offsetYdp)).coerceAtLeast(0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        lastMeasuredCompactX = params.x
        lastMeasuredCompactY = params.y

        rootFrame = outer
        islandRow = row
        mainCapsule = capsule
        splitBubble = secondary
        capsuleBg = bg
        windowParams = params

        val added = runCatching { windowManager?.addView(outer, params) }.isSuccess
        if (!added) {
            NexaPreferences.setOverlayRunning(this, false)
            stopSelf()
        }
    }

    private fun baseOverlayFlags(watchOutside: Boolean, focusable: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (!focusable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (watchOutside) flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        return flags
    }

    private fun updateWindowFlags(watchOutside: Boolean, focusable: Boolean) {
        val frame = rootFrame ?: return
        val params = windowParams ?: return
        val newFlags = baseOverlayFlags(watchOutside, focusable)
        if (params.flags != newFlags || isWindowFocusable != focusable) {
            params.flags = newFlags
            isWindowFocusable = focusable
            runCatching { windowManager?.updateViewLayout(frame, params) }
        }
    }

    private fun handleCapsuleTap() {
        when (mode) {
            IslandMode.IDLE -> {
                handler.removeCallbacks(autoReturnRunnable)
                mode = if (hasActiveStandardNotifs()) IslandMode.STACKED else IslandMode.DASHBOARD
                render(animateMorph = true)
            }
            IslandMode.NOTIF -> {
                val event = flashEvent ?: NotificationEventStore.latestStandard()
                if (event?.contentIntent != null) {
                    runCatching { event.contentIntent.send() }
                    collapseToResting()
                } else {
                    handler.removeCallbacks(autoReturnRunnable)
                    mode = IslandMode.STACKED
                    render(animateMorph = true)
                }
            }
            IslandMode.MEDIA -> {
                val media = NotificationEventStore.latestOfKind(NotificationKind.MEDIA)
                if (media?.contentIntent != null) {
                    runCatching { media.contentIntent.send() }
                } else {
                    mode = IslandMode.DASHBOARD
                    render(animateMorph = true)
                }
            }
            IslandMode.TIMER -> {
                val timer = NotificationEventStore.latestOfKind(NotificationKind.TIMER)
                if (timer?.contentIntent != null) {
                    runCatching { timer.contentIntent.send() }
                } else {
                    mode = IslandMode.DASHBOARD
                    render(animateMorph = true)
                }
            }
            IslandMode.DASHBOARD, IslandMode.STACKED -> Unit
        }
    }

    private fun cycleCompactMode(forward: Boolean) {
        val available = mutableListOf<IslandMode>()
        available.add(IslandMode.IDLE)
        if (NotificationEventStore.latestStandard() != null) available.add(IslandMode.NOTIF)
        if (NotificationEventStore.latestOfKind(NotificationKind.MEDIA) != null) available.add(IslandMode.MEDIA)
        if (NotificationEventStore.latestOfKind(NotificationKind.TIMER) != null) available.add(IslandMode.TIMER)
        if (available.size <= 1) return

        val idx = available.indexOf(mode).coerceAtLeast(0)
        val nextIdx = if (forward) (idx + 1) % available.size else (idx - 1 + available.size) % available.size
        mode = available[nextIdx]
        if (mode == IslandMode.NOTIF) {
            flashEvent = NotificationEventStore.latestStandard()
            scheduleAutoReturn()
        } else {
            handler.removeCallbacks(autoReturnRunnable)
        }
        mainCapsule?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        render(animateMorph = true)
        startClockTickerIfNeeded()
    }

    private fun onNotificationUpdate(update: NotificationUpdate) {
        when (update.change) {
            NotificationChange.POSTED -> {
                val event = update.event
                when {
                    mode == IslandMode.STACKED && activeReplyKey == null -> render(animateMorph = false)
                    mode == IslandMode.DASHBOARD -> render(animateMorph = false)
                    mode == IslandMode.STACKED && activeReplyKey != null -> Unit
                    else -> {
                        when (event.kind) {
                            NotificationKind.STANDARD, NotificationKind.PROGRESS -> {
                                flashEvent = event
                                mode = IslandMode.NOTIF
                                render(animateMorph = true)
                                scheduleAutoReturn()
                            }
                            NotificationKind.TIMER -> {
                                if (mode == IslandMode.IDLE) {
                                    mode = IslandMode.TIMER
                                    render(animateMorph = true)
                                } else {
                                    updateSplitBubble(animate = true)
                                }
                                startClockTickerIfNeeded()
                            }
                            NotificationKind.MEDIA -> {
                                if (mode == IslandMode.IDLE && event.isPlaying) {
                                    mode = IslandMode.MEDIA
                                    render(animateMorph = true)
                                } else {
                                    updateSplitBubble(animate = true)
                                }
                            }
                        }
                    }
                }
            }
            NotificationChange.REMOVED -> {
                if (flashEvent?.key == update.event.key) flashEvent = null
                if (activeReplyKey == update.event.key) clearReplyFocus()
                when (mode) {
                    IslandMode.STACKED -> render(animateMorph = false)
                    IslandMode.DASHBOARD -> Unit
                    else -> {
                        val next = resolveRestingCompactMode()
                        if (mode == IslandMode.NOTIF && flashEvent == null) {
                            mode = next
                            render(animateMorph = true)
                        } else if ((mode == IslandMode.MEDIA && NotificationEventStore.latestOfKind(NotificationKind.MEDIA) == null) ||
                            (mode == IslandMode.TIMER && NotificationEventStore.latestOfKind(NotificationKind.TIMER) == null)
                        ) {
                            mode = next
                            render(animateMorph = true)
                        } else {
                            updateSplitBubble(animate = true)
                        }
                    }
                }
            }
        }
    }

    private fun hasActiveStandardNotifs(): Boolean =
        NotificationEventStore.activeSnapshot()
            .any { it.kind == NotificationKind.STANDARD || it.kind == NotificationKind.PROGRESS }

    private fun resolveRestingCompactMode(): IslandMode {
        val timer = NotificationEventStore.latestOfKind(NotificationKind.TIMER)
        val media = NotificationEventStore.latestOfKind(NotificationKind.MEDIA)
        return when {
            media != null && media.isPlaying -> IslandMode.MEDIA
            timer != null -> IslandMode.TIMER
            else -> IslandMode.IDLE
        }
    }

    private fun getSecondaryActivity(): NotificationKind? {
        if (!splitBubbleEnabled || !isCompactMode(mode)) return null
        val hasMedia = NotificationEventStore.latestOfKind(NotificationKind.MEDIA)?.isPlaying == true
        val hasTimer = NotificationEventStore.latestOfKind(NotificationKind.TIMER) != null
        return when (mode) {
            IslandMode.MEDIA -> if (hasTimer) NotificationKind.TIMER else null
            IslandMode.TIMER -> if (hasMedia) NotificationKind.MEDIA else null
            IslandMode.NOTIF -> when {
                hasTimer -> NotificationKind.TIMER
                hasMedia -> NotificationKind.MEDIA
                else -> null
            }
            else -> null
        }
    }

    private fun collapseToResting(forceIdle: Boolean = false) {
        handler.removeCallbacks(autoReturnRunnable)
        handler.removeCallbacks(clockTicker)
        clearReplyFocus()
        flashEvent = null
        mode = if (forceIdle) IslandMode.IDLE else resolveRestingCompactMode()
        render(animateMorph = true)
        startClockTickerIfNeeded()
    }

    private fun clearReplyFocus() {
        replyInputView?.let { input ->
            val imm = getSystemService(InputMethodManager::class.java)
            imm?.hideSoftInputFromWindow(input.windowToken, 0)
        }
        replyInputView = null
        activeReplyKey = null
        if (isWindowFocusable) {
            updateWindowFlags(watchOutside = !isCompactMode(mode), focusable = false)
        }
    }

    private fun scheduleAutoReturn() {
        handler.removeCallbacks(autoReturnRunnable)
        handler.postDelayed(autoReturnRunnable, NexaPreferences.getAutoHideMs(this))
    }

    private fun startClockTickerIfNeeded() {
        handler.removeCallbacks(clockTicker)
        if (mode == IslandMode.TIMER || mode == IslandMode.DASHBOARD || getSecondaryActivity() == NotificationKind.TIMER) {
            handler.postDelayed(clockTicker, 1_000L)
        }
    }

    private fun isCompactMode(m: IslandMode): Boolean =
        m == IslandMode.IDLE || m == IslandMode.NOTIF || m == IslandMode.MEDIA || m == IslandMode.TIMER

    private fun applyWindowPosition(force: Boolean) {
        val frame = rootFrame ?: return
        val params = windowParams ?: return
        val isCompact = isCompactMode(mode)
        val screenWidth = resources.displayMetrics.widthPixels

        val targetW: Int
        val targetH: Int
        val targetX: Int
        val targetY: Int

        if (isCompact) {
            targetW = dp(COMPACT_STAGE_WIDTH_DP).coerceAtMost(screenWidth - dp(12))
            targetH = dp(COMPACT_STAGE_HEIGHT_DP)
            targetX = dp(calibration.offsetXdp)
            targetY = (baseAnchorY + dp(calibration.offsetYdp)).coerceAtLeast(0)
            lastMeasuredCompactX = targetX
            lastMeasuredCompactY = targetY
        } else {
            targetW = dp(PANEL_WIDTH_DP).coerceAtMost(screenWidth - dp(20))
            targetH = WindowManager.LayoutParams.WRAP_CONTENT
            targetX = 0
            targetY = (baseAnchorY + dp(calibration.offsetYdp) + dp(4)).coerceAtLeast(dp(12))
        }

        val flags = baseOverlayFlags(
            watchOutside = !isCompact && activeReplyKey == null,
            focusable = activeReplyKey != null
        )

        if (!force && lastCompactWindow == isCompact && params.x == targetX && params.y == targetY && params.flags == flags) {
            return
        }

        params.width = targetW
        params.height = targetH
        params.x = targetX
        params.y = targetY
        params.flags = flags
        lastCompactWindow = isCompact
        isWindowFocusable = activeReplyKey != null
        runCatching { windowManager?.updateViewLayout(frame, params) }
    }

    private fun render(animateMorph: Boolean) {
        val capsule = mainCapsule ?: return
        val isCompact = isCompactMode(mode)
        val screenWidth = resources.displayMetrics.widthPixels

        applyWindowPosition(force = false)

        val secondaryKind = getSecondaryActivity()
        val hasSplit = secondaryKind != null
        val splitReserve = if (hasSplit) dp(SPLIT_BUBBLE_DP + 10) else 0
        val maxCompactW = (dp(COMPACT_STAGE_WIDTH_DP).coerceAtMost(screenWidth - dp(16)) - splitReserve)
            .coerceAtLeast(dp(180))

        val contentView = when (mode) {
            IslandMode.IDLE -> buildIdleContent()
            IslandMode.NOTIF -> buildNotifContent(flashEvent ?: NotificationEventStore.latestStandard())
            IslandMode.MEDIA -> buildMediaContent(NotificationEventStore.latestOfKind(NotificationKind.MEDIA))
            IslandMode.TIMER -> buildTimerContent(NotificationEventStore.latestOfKind(NotificationKind.TIMER))
            IslandMode.DASHBOARD -> buildDashboardPanel()
            IslandMode.STACKED -> buildStackedNotificationsPanel()
        }

        // Compute exact target dimensions for single-capsule morphing
        val targetW: Int
        val targetH: Int
        val targetRadius: Float
        val targetBg: GradientDrawable

        when (mode) {
            IslandMode.IDLE -> {
                targetW = dp(calibration.idleWidthDp).coerceAtMost(maxCompactW)
                targetH = dp(calibration.idleHeightDp)
                targetRadius = targetH / 2f
                targetBg = GlassDrawableFactory.idlePill(currentTheme, targetRadius, dp(1))
            }
            IslandMode.NOTIF -> {
                targetW = dp(264).coerceAtMost(maxCompactW)
                targetH = dp(44)
                targetRadius = targetH / 2f
                targetBg = GlassDrawableFactory.compactPill(currentTheme, targetRadius, dp(1))
            }
            IslandMode.MEDIA -> {
                targetW = dp(274).coerceAtMost(maxCompactW)
                targetH = dp(44)
                targetRadius = targetH / 2f
                targetBg = GlassDrawableFactory.compactPill(currentTheme, targetRadius, dp(1))
            }
            IslandMode.TIMER -> {
                targetW = dp(212).coerceAtMost(maxCompactW)
                targetH = dp(42)
                targetRadius = targetH / 2f
                targetBg = GlassDrawableFactory.compactPill(currentTheme, targetRadius, dp(1))
            }
            IslandMode.DASHBOARD, IslandMode.STACKED -> {
                targetW = dp(PANEL_WIDTH_DP).coerceAtMost(screenWidth - dp(20))
                contentView.measure(
                    View.MeasureSpec.makeMeasureSpec(targetW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                targetH = contentView.measuredHeight.coerceAtLeast(dp(120))
                targetRadius = dp(26).toFloat()
                targetBg = GlassDrawableFactory.glassPanel(currentTheme, targetRadius, dp(1))
            }
        }

        // Update capsule style & crossfade content inside the single persistent container
        capsuleBg = targetBg
        capsule.background = targetBg
        capsule.removeAllViews()
        capsule.addView(
            contentView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        morphCapsuleTo(capsule, targetW, targetH, targetRadius, animateMorph && animationsEnabled)

        if (animateMorph && animationsEnabled) {
            contentView.alpha = 0f
            contentView.scaleX = if (isCompact) 0.94f else 0.96f
            contentView.scaleY = if (isCompact) 0.94f else 0.96f
            contentView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(if (isCompact) 40L else 20L)
                .setDuration(190L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        updateSplitBubble(animate = animateMorph)
        startClockTickerIfNeeded()
    }

    private fun morphCapsuleTo(
        capsule: FrameLayout,
        targetW: Int,
        targetH: Int,
        targetRadius: Float,
        animate: Boolean
    ) {
        morphAnimator?.cancel()
        val lp = capsule.layoutParams as? LinearLayout.LayoutParams ?: return
        val startW = lp.width.takeIf { it > 0 } ?: targetW
        val startH = lp.height.takeIf { it > 0 } ?: targetH
        val startR = currentRadiusPx.takeIf { it > 0f } ?: targetRadius

        if (!animate || (startW == targetW && startH == targetH && abs(startR - targetRadius) < 1f)) {
            lp.width = targetW
            lp.height = targetH
            capsule.layoutParams = lp
            currentRadiusPx = targetRadius
            capsuleBg?.cornerRadius = targetRadius
            return
        }

        morphAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 280L
            interpolator = OvershootInterpolator(0.75f)
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val w = (startW + (targetW - startW) * f).toInt().coerceAtLeast(dp(40))
                val h = (startH + (targetH - startH) * f).toInt().coerceAtLeast(dp(24))
                val r = (startR + (targetRadius - startR) * f).coerceAtLeast(dp(12).toFloat())
                lp.width = w
                lp.height = h
                capsule.layoutParams = lp
                currentRadiusPx = r
                capsuleBg?.cornerRadius = r
            }
            start()
        }
    }

    private fun updateSplitBubble(animate: Boolean) {
        val bubble = splitBubble ?: return
        val secondary = getSecondaryActivity()
        if (secondary == null) {
            if (bubble.visibility != View.GONE) {
                if (animate && animationsEnabled) {
                    bubble.animate().alpha(0f).scaleX(0.4f).scaleY(0.4f).setDuration(150L)
                        .withEndAction { bubble.visibility = View.GONE }
                        .start()
                } else {
                    bubble.visibility = View.GONE
                }
            }
            return
        }

        bubble.removeAllViews()
        val accentStroke = if (secondary == NotificationKind.TIMER) {
            Color.argb(175, 255, 179, 71)
        } else {
            GlassDrawableFactory.withAlpha(currentTheme.glowInt, 180)
        }
        bubble.background = GlassDrawableFactory.circleButton(
            Color.argb(242, 10, 14, 28),
            accentStroke,
            dp(1)
        )

        val icon = ImageView(this).apply {
            if (secondary == NotificationKind.TIMER) {
                setImageResource(R.drawable.ic_timer)
            } else {
                val media = NotificationEventStore.latestOfKind(NotificationKind.MEDIA)
                val appIcon = media?.let { AppIconCache.load(this@DynamicIslandOverlayService, it.packageName) }
                if (appIcon != null) setImageDrawable(appIcon) else setImageResource(R.drawable.ic_music)
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        bubble.addView(icon, FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))

        val wasGone = bubble.visibility != View.VISIBLE
        bubble.visibility = View.VISIBLE
        if (wasGone && animate && animationsEnabled) {
            bubble.alpha = 0f
            bubble.scaleX = 0.4f
            bubble.scaleY = 0.4f
            bubble.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(240L)
                .setInterpolator(OvershootInterpolator(1.1f))
                .start()
        } else {
            bubble.alpha = 1f
            bubble.scaleX = 1f
            bubble.scaleY = 1f
        }
    }

    // region Compact Content Views

    private fun buildIdleContent(): View {
        val wrap = FrameLayout(this)
        if (showIdleIcon) {
            val sparkleSize = (calibration.idleHeightDp * 0.56f).toInt().coerceIn(15, 24)
            val sparkle = ImageView(this).apply {
                setImageResource(R.drawable.ic_nexa_sparkle)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            wrap.addView(sparkle, FrameLayout.LayoutParams(dp(sparkleSize), dp(sparkleSize), Gravity.CENTER))
        }
        return wrap
    }

    private fun buildNotifContent(event: NotificationEvent?): View {
        if (event == null) return buildIdleContent()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(8), dp(4))
        }

        val iconView = ImageView(this).apply {
            val appIcon = AppIconCache.load(this@DynamicIslandOverlayService, event.packageName)
            if (appIcon != null) setImageDrawable(appIcon) else setImageResource(R.drawable.ic_chat_badge)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        row.addView(iconView, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(9) })

        val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textCol.addView(TextView(this).apply {
            text = event.title?.takeIf { it.isNotBlank() } ?: event.packageName
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        textCol.addView(TextView(this).apply {
            text = event.text?.takeIf { it.isNotBlank() } ?: event.packageName
            setTextColor(currentTheme.whiteMutedInt)
            textSize = 10f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })

        val badgeCount = maxOf(event.messageCount, NotificationEventStore.countForPackage(event.packageName))
        val badge = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GlassDrawableFactory.badgePill(currentTheme, dp(14).toFloat())
            setPadding(dp(7), dp(3), dp(5), dp(3))
        }
        badge.addView(TextView(this).apply {
            text = badgeCount.toString()
            setTextColor(Color.WHITE)
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
        })
        badge.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_chevron_right)
            setPadding(dp(1), 0, 0, 0)
        }, LinearLayout.LayoutParams(dp(12), dp(12)))
        row.addView(badge)

        return row
    }

    private fun buildMediaContent(event: NotificationEvent?): View {
        if (event == null) return buildIdleContent()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(8), dp(4))
        }

        val iconView = ImageView(this).apply {
            val icon = AppIconCache.load(this@DynamicIslandOverlayService, event.packageName)
            if (icon != null) setImageDrawable(icon) else setImageResource(R.drawable.ic_music)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        row.addView(iconView, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) })

        val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textCol.addView(TextView(this).apply {
            text = event.title?.takeIf { it.isNotBlank() } ?: "Sedang Diputar"
            setTextColor(Color.WHITE)
            textSize = 11.2f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        textCol.addView(TextView(this).apply {
            text = event.mediaArtist ?: event.text ?: event.packageName
            setTextColor(currentTheme.whiteMutedInt)
            textSize = 9.8f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(6)
        })

        val eq = EqualizerView(this).apply {
            configure(currentTheme.accentStartInt, currentTheme.accentEndInt, event.isPlaying, animationsEnabled)
        }
        row.addView(eq, LinearLayout.LayoutParams(dp(24), dp(17)).apply { marginEnd = dp(7) })

        val playPauseBtn = ImageView(this).apply {
            setImageResource(if (event.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = GlassDrawableFactory.circleButton(
                Color.argb(60, 255, 255, 255),
                GlassDrawableFactory.withAlpha(Color.WHITE, 90),
                dp(1)
            )
            setOnClickListener { runCatching { event.primaryActionIntent?.send() } }
        }
        row.addView(playPauseBtn, LinearLayout.LayoutParams(dp(26), dp(26)))

        return row
    }

    private fun buildTimerContent(event: NotificationEvent?): View {
        if (event == null) return buildIdleContent()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(4), dp(8), dp(4))
        }

        val timerBadge = FrameLayout(this).apply {
            background = GlassDrawableFactory.circleButton(
                Color.argb(55, 255, 179, 71),
                Color.argb(140, 255, 179, 71),
                dp(1)
            )
        }
        timerBadge.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_timer)
        }, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        row.addView(timerBadge, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(8) })

        val formatted = if (event.chronometerBase > 0L) {
            DeviceStatusHelper.formatChronometer(event.chronometerBase, event.chronometerCountDown)
        } else {
            event.title ?: "Timer"
        }

        row.addView(TextView(this).apply {
            text = formatted
            setTextColor(Color.parseColor("#FFC466"))
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.04f
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val pauseBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_pause)
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = GlassDrawableFactory.circleButton(
                Color.argb(55, 255, 255, 255),
                GlassDrawableFactory.withAlpha(Color.WHITE, 90),
                dp(1)
            )
            setOnClickListener { runCatching { event.primaryActionIntent?.send() } }
        }
        row.addView(pauseBtn, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginStart = dp(8) })

        return row
    }

    // endregion

    // region Expanded Glass Panels

    private fun buildPanelHeader(isDashboardActive: Boolean): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GlassDrawableFactory.glassCard(currentTheme, dp(14).toFloat(), dp(1))
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }

        val notifCount = NotificationEventStore.activeSnapshot()
            .count { it.kind == NotificationKind.STANDARD || it.kind == NotificationKind.PROGRESS }

        val dashTab = TextView(this).apply {
            text = "Dashboard"
            setTextColor(if (isDashboardActive) Color.WHITE else currentTheme.whiteMutedInt)
            textSize = 10.5f
            typeface = if (isDashboardActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            background = GlassDrawableFactory.tabPill(isDashboardActive, currentTheme, dp(11).toFloat())
            setPadding(dp(11), dp(4), dp(11), dp(4))
            setOnClickListener {
                if (mode != IslandMode.DASHBOARD) {
                    clearReplyFocus()
                    mode = IslandMode.DASHBOARD
                    render(animateMorph = true)
                }
            }
        }

        val notifTab = TextView(this).apply {
            text = if (notifCount > 0) "Notifikasi ($notifCount)" else "Notifikasi"
            setTextColor(if (!isDashboardActive) Color.WHITE else currentTheme.whiteMutedInt)
            textSize = 10.5f
            typeface = if (!isDashboardActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            background = GlassDrawableFactory.tabPill(!isDashboardActive, currentTheme, dp(11).toFloat())
            setPadding(dp(11), dp(4), dp(11), dp(4))
            setOnClickListener {
                if (mode != IslandMode.STACKED) {
                    clearReplyFocus()
                    mode = IslandMode.STACKED
                    render(animateMorph = true)
                }
            }
        }

        tabs.addView(dashTab)
        tabs.addView(notifTab)
        bar.addView(tabs, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        val closeBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = GlassDrawableFactory.circleButton(
                Color.argb(42, 255, 255, 255),
                Color.argb(55, 255, 255, 255),
                dp(1)
            )
            setOnClickListener { collapseToResting() }
        }
        bar.addView(closeBtn, LinearLayout.LayoutParams(dp(26), dp(26)))
        return bar
    }

    private fun buildDashboardPanel(): View {
        val status = DeviceStatusHelper.snapshot(this)
        val event = CalendarHelper.nextEvent(this)
        val dndActive = QuickTileHelper.isDndActive(this)

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }

        panel.addView(buildPanelHeader(isDashboardActive = true))

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        headerRow.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_nexa_mascot)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) })

        val greetingCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        greetingCol.addView(TextView(this).apply {
            text = status.greeting
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        greetingCol.addView(TextView(this).apply {
            text = status.subtitle
            setTextColor(currentTheme.whiteMutedInt)
            textSize = 10.5f
        })
        headerRow.addView(greetingCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val statusCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        statusCol.addView(TextView(this).apply {
            text = status.clockText
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        statusCol.addView(TextView(this).apply {
            text = status.dateText
            setTextColor(currentTheme.whiteMutedInt)
            textSize = 9.5f
        })
        statusCol.addView(TextView(this).apply {
            text = if (status.isCharging) "${status.batteryPercent}% ⚡" else "${status.batteryPercent}%"
            setTextColor(currentTheme.glowInt)
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        headerRow.addView(statusCol)
        panel.addView(headerRow)

        val tilesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(10))
        }
        val tiles = listOf(
            Triple("DND", R.drawable.ic_tile_dnd, dndActive) to {
                QuickTileHelper.toggleDnd(this)
                render(animateMorph = false)
            },
            Triple("Rekam\nLayar", R.drawable.ic_tile_record, false) to {
                QuickTileHelper.openScreenRecordShortcut(this)
                collapseToResting()
            },
            Triple("Screenshot", R.drawable.ic_tile_screenshot, false) to {
                QuickTileHelper.openScreenshotShortcut(this)
                collapseToResting()
            },
            Triple("Hotspot", R.drawable.ic_tile_hotspot, false) to {
                QuickTileHelper.openHotspotSettings(this)
                collapseToResting()
            }
        )
        tiles.forEachIndexed { index, (meta, action) ->
            val (label, iconRes, active) = meta
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = GlassDrawableFactory.glassCard(currentTheme, dp(16).toFloat(), dp(1), active)
                setPadding(dp(4), dp(10), dp(4), dp(10))
                setOnClickListener { action() }
            }
            tile.addView(ImageView(this).apply { setImageResource(iconRes) }, LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                bottomMargin = dp(5)
            })
            tile.addView(TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 9.5f
                gravity = Gravity.CENTER
                maxLines = 2
            })
            tilesRow.addView(tile, LinearLayout.LayoutParams(0, dp(68), 1f).apply {
                if (index < tiles.lastIndex) marginEnd = dp(7)
            })
        }
        panel.addView(tilesRow)

        val eventCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GlassDrawableFactory.glassCard(currentTheme, dp(16).toFloat(), dp(1))
            setPadding(dp(11), dp(10), dp(10), dp(10))
            setOnClickListener {
                QuickTileHelper.openCalendarApp(this@DynamicIslandOverlayService)
                collapseToResting()
            }
        }
        val calIconWrap = FrameLayout(this).apply {
            background = GlassDrawableFactory.circleButton(
                GlassDrawableFactory.withAlpha(currentTheme.accentStartInt, 90),
                GlassDrawableFactory.withAlpha(currentTheme.glassBorderInt, 120),
                dp(1)
            )
        }
        calIconWrap.addView(ImageView(this).apply { setImageResource(R.drawable.ic_calendar) }, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        eventCard.addView(calIconWrap, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(10) })

        val eventCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        eventCol.addView(TextView(this).apply {
            text = "Acara Mendatang"
            setTextColor(currentTheme.whiteDimInt)
            textSize = 9.2f
        })
        eventCol.addView(TextView(this).apply {
            text = event.title
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        eventCol.addView(TextView(this).apply {
            text = event.timeLabel
            setTextColor(currentTheme.whiteMutedInt)
            textSize = 9.5f
            maxLines = 1
        })
        eventCard.addView(eventCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        eventCard.addView(ImageView(this).apply { setImageResource(R.drawable.ic_chevron_right) }, LinearLayout.LayoutParams(dp(16), dp(16)))
        panel.addView(eventCard)

        return panel
    }

    private fun buildStackedNotificationsPanel(): View {
        val items = NotificationEventStore.activeSnapshot()
            .filter { it.kind == NotificationKind.STANDARD || it.kind == NotificationKind.PROGRESS }
            .asReversed()

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }

        panel.addView(buildPanelHeader(isDashboardActive = false))

        if (items.isEmpty()) {
            panel.addView(TextView(this).apply {
                text = "Tidak ada notifikasi aktif"
                setTextColor(currentTheme.whiteMutedInt)
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(0, dp(24), 0, dp(24))
            })
            return panel
        }

        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        items.take(6).forEachIndexed { idx, event ->
            val wrapper = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = GlassDrawableFactory.glassCard(currentTheme, dp(16).toFloat(), dp(1))
                setPadding(dp(10), dp(9), dp(10), dp(9))
            }

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener {
                    runCatching { event.contentIntent?.send() }
                    collapseToResting()
                }
            }

            val iconView = ImageView(this).apply {
                val appIcon = AppIconCache.load(this@DynamicIslandOverlayService, event.packageName)
                when {
                    appIcon != null -> setImageDrawable(appIcon)
                    event.kind == NotificationKind.PROGRESS -> setImageResource(R.drawable.ic_download)
                    else -> setImageResource(R.drawable.ic_chat_badge)
                }
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            card.addView(iconView, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(10) })

            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(this).apply {
                text = event.title?.takeIf { it.isNotBlank() } ?: event.packageName
                setTextColor(Color.WHITE)
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val subtitleText = when {
                event.kind == NotificationKind.PROGRESS && event.progressPercent >= 0 ->
                    event.text?.takeIf { it.isNotBlank() } ?: "Sedang mengunduh..."
                event.messageCount > 1 ->
                    event.text?.takeIf { it.isNotBlank() } ?: "${event.messageCount} notifikasi baru"
                else -> event.text?.takeIf { it.isNotBlank() } ?: event.packageName
            }
            col.addView(TextView(this).apply {
                text = subtitleText
                setTextColor(currentTheme.whiteMutedInt)
                textSize = 10.2f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            card.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })

            if (event.kind == NotificationKind.PROGRESS && event.progressPercent >= 0) {
                val ring = ProgressRingView(this).apply {
                    setProgress(event.progressPercent, currentTheme.glowInt)
                }
                card.addView(ring, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(6) })
                card.addView(TextView(this).apply {
                    text = "${event.progressPercent}%"
                    setTextColor(Color.WHITE)
                    textSize = 10.5f
                    typeface = Typeface.DEFAULT_BOLD
                })
            } else {
                val rightCol = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                rightCol.addView(TextView(this).apply {
                    text = DeviceStatusHelper.formatRelativeTime(event.postedAt)
                    setTextColor(currentTheme.whiteDimInt)
                    textSize = 9.5f
                })
                rightCol.addView(View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(currentTheme.glowInt)
                    }
                }, LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginStart = dp(6) })
                if (event.isClearable) {
                    rightCol.addView(ImageView(this).apply {
                        setImageResource(R.drawable.ic_close)
                        setPadding(dp(4), dp(4), dp(2), dp(4))
                        setOnClickListener { NotificationEventStore.requestDismiss(event.key) }
                    }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(4) })
                }
                card.addView(rightCol)
            }
            wrapper.addView(card)

            // Inline Reply ("Balas") for messaging notifications exposing RemoteInput
            val replyAction = event.replyAction
            if (replyAction != null) {
                if (activeReplyKey == event.key) {
                    val replyRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(8), 0, 0)
                    }
                    val input = EditText(this).apply {
                        hint = "Tulis balasan..."
                        setHintTextColor(Color.argb(130, 220, 230, 255))
                        setTextColor(Color.WHITE)
                        textSize = 11.5f
                        maxLines = 2
                        background = GlassDrawableFactory.glassCard(currentTheme, dp(12).toFloat(), dp(1))
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                    }
                    replyInputView = input
                    val sendBtn = TextView(this).apply {
                        text = "Kirim"
                        setTextColor(Color.WHITE)
                        textSize = 11f
                        typeface = Typeface.DEFAULT_BOLD
                        background = GlassDrawableFactory.badgePill(currentTheme, dp(12).toFloat())
                        setPadding(dp(12), dp(7), dp(12), dp(7))
                        setOnClickListener {
                            val replyText = input.text?.toString()?.trim().orEmpty()
                            if (replyText.isNotEmpty()) {
                                sendInlineReply(replyAction.pendingIntent, replyAction.remoteInput, replyText)
                                clearReplyFocus()
                                render(animateMorph = false)
                            }
                        }
                    }
                    replyRow.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(6)
                    })
                    replyRow.addView(sendBtn)
                    wrapper.addView(replyRow)

                    handler.postDelayed({
                        input.requestFocus()
                        val imm = getSystemService(InputMethodManager::class.java)
                        imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
                    }, 80L)
                } else {
                    val replyChip = TextView(this).apply {
                        text = "↩ ${replyAction.label}"
                        setTextColor(currentTheme.glowInt)
                        textSize = 10.2f
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        setPadding(dp(40), dp(6), dp(4), 0)
                        setOnClickListener {
                            activeReplyKey = event.key
                            updateWindowFlags(watchOutside = false, focusable = true)
                            render(animateMorph = true)
                        }
                    }
                    wrapper.addView(replyChip)
                }
            }

            listContainer.addView(wrapper, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (idx > 0) topMargin = dp(7)
            })
        }

        val scroll = ScrollView(this).apply {
            addView(listContainer)
            isVerticalScrollBarEnabled = false
        }
        panel.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            if (items.size > 3) dp(220) else LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val clearBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GlassDrawableFactory.glassCard(currentTheme, dp(18).toFloat(), dp(1))
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener {
                NotificationEventStore.requestDismissAll()
                collapseToResting()
            }
        }
        clearBtn.addView(ImageView(this).apply { setImageResource(R.drawable.ic_trash) }, LinearLayout.LayoutParams(dp(14), dp(14)).apply {
            marginEnd = dp(6)
        })
        clearBtn.addView(TextView(this).apply {
            text = "Hapus Semua"
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        panel.addView(clearBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(10)
        })

        return panel
    }

    private fun sendInlineReply(pendingIntent: PendingIntent, remoteInput: RemoteInput, text: String) {
        val sent = runCatching {
            val replyBundle = Bundle().apply { putCharSequence(remoteInput.resultKey, text) }
            val fillIn = Intent()
            RemoteInput.addResultsToIntent(arrayOf(remoteInput), fillIn, replyBundle)
            pendingIntent.send(this, 0, fillIn)
        }.isSuccess
        Toast.makeText(
            this,
            if (sent) "Balasan terkirim" else "Gagal mengirim balasan",
            Toast.LENGTH_SHORT
        ).show()
    }

    // endregion

    /** Universal cutout detection across Android 9–15+ with safe Android 8 fallback. */
    private fun calculateBaseCutoutAnchorY(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return dp(8)
        val cutout = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                windowManager?.currentWindowMetrics?.windowInsets?.displayCutout
            } else {
                null
            }
        }.getOrNull() ?: return dp(8)
        return anchorFromCutout(cutout)
    }

    private fun anchorFromCutout(cutout: android.view.DisplayCutout): Int {
        val screenWidth = resources.displayMetrics.widthPixels
        val rect = cutout.boundingRects
            .filter { it.top <= dp(80) }
            .minByOrNull { abs(it.centerX() - screenWidth / 2) + it.top * 2 }
            ?: return dp(8)
        return (rect.centerY() - dp(calibration.idleHeightDp) / 2).coerceAtLeast(0)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        morphAnimator?.cancel()
        morphAnimator = null
        handler.removeCallbacks(autoReturnRunnable)
        handler.removeCallbacks(clockTicker)
        clearReplyFocus()
        NotificationEventStore.removeObserver(notificationObserver)
        NexaSettingsBus.removeListener(settingsListener)
        rootFrame?.let { view -> runCatching { windowManager?.removeView(view) } }
        rootFrame = null
        islandRow = null
        mainCapsule = null
        splitBubble = null
        capsuleBg = null
        windowParams = null
        windowManager = null
        AppIconCache.clear()
        NexaPreferences.setOverlayRunning(this, false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_OPEN_DASHBOARD = "com.visionoffline.next.action.OPEN_DASHBOARD"
        const val ACTION_OPEN_STACKED = "com.visionoffline.next.action.OPEN_STACKED"
        const val ACTION_COLLAPSE = "com.visionoffline.next.action.COLLAPSE"
        const val ACTION_STOP = "com.visionoffline.next.action.STOP"
        const val ACTION_UPDATE_FGS = "com.visionoffline.next.action.UPDATE_FGS"

        private const val FGS_CHANNEL_ID = "nexa_overlay_channel"
        private const val FGS_NOTIFICATION_ID = 4109
        private const val COMPACT_STAGE_WIDTH_DP = 340
        private const val COMPACT_STAGE_HEIGHT_DP = 64
        private const val SPLIT_BUBBLE_DP = 40
        private const val PANEL_WIDTH_DP = 336
    }
}
