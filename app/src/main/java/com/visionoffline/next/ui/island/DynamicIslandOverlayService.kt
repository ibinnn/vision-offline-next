package com.visionoffline.next.ui.island

import android.app.Service
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.visionoffline.next.R
import com.visionoffline.next.dashboard.CalendarHelper
import com.visionoffline.next.dashboard.DeviceStatusHelper
import com.visionoffline.next.dashboard.QuickTileHelper
import com.visionoffline.next.notification.NotificationChange
import com.visionoffline.next.notification.NotificationEvent
import com.visionoffline.next.notification.NotificationEventStore
import com.visionoffline.next.notification.NotificationKind
import com.visionoffline.next.notification.NotificationUpdate
import com.visionoffline.next.theme.NexaPreferences
import com.visionoffline.next.theme.NexaSettingsBus
import com.visionoffline.next.theme.NexaThemeSpec

/**
 * Nexa Dynamic Island overlay service with Android & HyperOS-safe window management:
 * - Uses `TYPE_APPLICATION_OVERLAY` strictly outside the system status bar and
 *   display cutout (no `FLAG_LAYOUT_IN_SCREEN` / `FLAG_LAYOUT_NO_LIMITS`), so touches
 *   are never swallowed by `TYPE_STATUS_BAR` on Android 12-15 / HyperOS.
 * - Matches overlay window dimensions 1:1 with the active compact pill or expanded
 *   glass panel so unrelated screen regions and status bar gestures stay usable.
 * - Supports single tap (expand/collapse), long press (quick controls + haptic),
 *   horizontal swipe (cycle notifications/modes/panels), upward swipe collapse,
 *   and outside-tap dismissal via `FLAG_WATCH_OUTSIDE_TOUCH` while expanded.
 * - Updates live timer/clock TextViews in place instead of rebuilding the view tree
 *   every second, avoiding mid-gesture `ACTION_CANCEL` drops.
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
    private var rootFrame: IslandTouchFrameLayout? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var anchorY: Int = 0

    private var currentTheme: NexaThemeSpec = NexaThemeSpec(
        "aurora_blue", "Aurora Blue",
        0xFF0A1026, 0xFF142156, 0xFF080B1A, 0xCC162148,
        0x557AA8FF, 0xFF4F8CFF, 0xFF8B5CF6, 0x334F8CFF, 0xFF60A5FA
    )
    private var animationsEnabled = true
    private var showIdleIcon = true

    private var mode: IslandMode = IslandMode.IDLE
    private var flashEvent: NotificationEvent? = null
    private var selectedNotifKey: String? = null
    private var lastAppliedWidth: Int = -1
    private var lastAppliedExpanded: Boolean? = null
    private var lastAppliedAnchorY: Int = -1
    private var loggedBoundsOnce = false

    // Dynamic TextView refs updated in place by clockTicker so active touches aren't canceled.
    private var timerTextView: TextView? = null
    private var dashboardTimerTextView: TextView? = null
    private var dashboardClockView: TextView? = null
    private var dashboardDateView: TextView? = null
    private var dashboardBatteryView: TextView? = null
    private var dashboardGreetingView: TextView? = null
    private var dashboardSubtitleView: TextView? = null

    private val autoReturnRunnable = Runnable {
        if (mode == IslandMode.NOTIF) {
            flashEvent = null
            selectedNotifKey = null
            mode = resolveRestingCompactMode()
            render(animateEntrance = true)
        }
    }

    private val clockTicker = object : Runnable {
        override fun run() {
            if (mode == IslandMode.TIMER || mode == IslandMode.DASHBOARD) {
                updateLiveTextInPlace()
                handler.postDelayed(this, 1_000L)
            }
        }
    }

    private val notificationObserver = NotificationEventStore.Observer { update ->
        handler.post { onNotificationUpdate(update) }
    }

    private val settingsListener = NexaSettingsBus.Listener { theme, animations, showIdle ->
        handler.post {
            currentTheme = theme
            animationsEnabled = animations
            showIdleIcon = showIdle
            render(animateEntrance = false)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            NexaPreferences.setOverlayRunning(this, false)
            stopSelf()
            return
        }

        windowManager = getSystemService(WindowManager::class.java)
        currentTheme = NexaPreferences.getTheme(this)
        animationsEnabled = NexaPreferences.isAnimationsEnabled(this)
        showIdleIcon = NexaPreferences.isShowIdleIcon(this)
        NexaPreferences.setOverlayRunning(this, true)

        val density = resources.displayMetrics.density
        val screenWidth = resources.displayMetrics.widthPixels
        anchorY = IslandWindowSpec.computeTopOffsetPx(density)

        val container = IslandTouchFrameLayout(this).apply {
            setPadding(0, 0, 0, 0)
            clipChildren = false
            clipToPadding = false
            onSwipe = { direction -> handleOverlaySwipe(direction) }
            onOutsideTouch = {
                if (!isCompactMode(mode)) {
                    collapseToResting()
                }
            }
            setOnApplyWindowInsetsListener { view, insets ->
                if (!loggedBoundsOnce) {
                    loggedBoundsOnce = true
                    view.post { logWindowBounds() }
                }
                insets
            }
        }

        val initialKind = CompactPillKind.IDLE
        val initialWidth = IslandWindowSpec.computeWindowWidthPx(
            isExpanded = false,
            compactKind = initialKind,
            screenWidthPx = screenWidth,
            density = density
        )
        val params = WindowManager.LayoutParams(
            initialWidth,
            IslandWindowSpec.computeWindowHeight(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            IslandWindowSpec.buildWindowFlags(isExpanded = false),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = anchorY
            IslandWindowSpec.applySystemBarSafety(this)
        }

        rootFrame = container
        windowParams = params
        lastAppliedWidth = initialWidth
        lastAppliedExpanded = false
        lastAppliedAnchorY = anchorY

        val added = runCatching { windowManager?.addView(container, params) }.isSuccess
        if (!added) {
            NexaPreferences.setOverlayRunning(this, false)
            stopSelf()
            return
        }

        NotificationEventStore.addObserver(notificationObserver)
        NexaSettingsBus.addListener(settingsListener)

        flashEvent = NotificationEventStore.latestStandard()
        selectedNotifKey = flashEvent?.key
        mode = if (flashEvent != null) IslandMode.NOTIF else resolveRestingCompactMode()
        render(animateEntrance = true)
        if (mode == IslandMode.NOTIF) scheduleAutoReturn()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            NexaPreferences.setOverlayRunning(this, false)
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_OPEN_DASHBOARD -> {
                handler.removeCallbacks(autoReturnRunnable)
                mode = IslandMode.DASHBOARD
                render(animateEntrance = true)
                startClockTickerIfNeeded()
            }
            ACTION_OPEN_STACKED -> {
                handler.removeCallbacks(autoReturnRunnable)
                mode = IslandMode.STACKED
                render(animateEntrance = true)
            }
            ACTION_COLLAPSE -> {
                collapseToResting()
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        anchorY = IslandWindowSpec.computeTopOffsetPx(resources.displayMetrics.density)
        loggedBoundsOnce = false
        resizeWindowForMode(mode, force = true)
    }

    private fun isCompactMode(target: IslandMode): Boolean =
        target == IslandMode.IDLE ||
            target == IslandMode.NOTIF ||
            target == IslandMode.MEDIA ||
            target == IslandMode.TIMER

    private fun toCompactKind(target: IslandMode): CompactPillKind = when (target) {
        IslandMode.NOTIF -> CompactPillKind.NOTIF
        IslandMode.MEDIA -> CompactPillKind.MEDIA
        IslandMode.TIMER -> CompactPillKind.TIMER
        else -> CompactPillKind.IDLE
    }

    private fun activeStandardNotifications(): List<NotificationEvent> =
        NotificationEventStore.activeSnapshot()
            .filter { it.kind == NotificationKind.STANDARD || it.kind == NotificationKind.PROGRESS }
            .asReversed()

    private fun availableCompactKinds(): List<CompactPillKind> {
        val kinds = ArrayList<CompactPillKind>(3)
        if (activeStandardNotifications().isNotEmpty()) kinds.add(CompactPillKind.NOTIF)
        if (NotificationEventStore.latestOfKind(NotificationKind.MEDIA) != null) {
            kinds.add(CompactPillKind.MEDIA)
        }
        if (NotificationEventStore.latestOfKind(NotificationKind.TIMER) != null) {
            kinds.add(CompactPillKind.TIMER)
        }
        return kinds
    }

    private fun resolveActiveNotifEvent(): NotificationEvent? {
        val list = activeStandardNotifications()
        if (list.isEmpty()) return null
        val key = selectedNotifKey ?: flashEvent?.key
        return list.firstOrNull { it.key == key } ?: list.first()
    }

    private fun handleOverlaySwipe(direction: IslandSwipeDirection) {
        when (mode) {
            IslandMode.DASHBOARD -> {
                when (direction) {
                    IslandSwipeDirection.LEFT, IslandSwipeDirection.RIGHT -> {
                        handler.removeCallbacks(autoReturnRunnable)
                        mode = IslandMode.STACKED
                        render(animateEntrance = true, slideFromRight = direction == IslandSwipeDirection.LEFT)
                    }
                    IslandSwipeDirection.UP -> collapseToResting()
                }
            }
            IslandMode.STACKED -> {
                when (direction) {
                    IslandSwipeDirection.LEFT, IslandSwipeDirection.RIGHT -> {
                        handler.removeCallbacks(autoReturnRunnable)
                        mode = IslandMode.DASHBOARD
                        render(animateEntrance = true, slideFromRight = direction == IslandSwipeDirection.LEFT)
                    }
                    IslandSwipeDirection.UP -> collapseToResting()
                }
            }
            IslandMode.NOTIF -> {
                if (direction == IslandSwipeDirection.UP) return
                val notifs = activeStandardNotifications()
                if (notifs.size > 1) {
                    val currentKey = resolveActiveNotifEvent()?.key
                    val currentIdx = notifs.indexOfFirst { it.key == currentKey }.coerceAtLeast(0)
                    val nextIdx = IslandWindowSpec.cycleIndex(currentIdx, notifs.size, direction)
                    val nextEvent = notifs[nextIdx]
                    selectedNotifKey = nextEvent.key
                    flashEvent = nextEvent
                    scheduleAutoReturn()
                    render(animateEntrance = true, slideFromRight = direction == IslandSwipeDirection.LEFT)
                } else {
                    cycleCompactMode(direction)
                }
            }
            IslandMode.MEDIA, IslandMode.TIMER -> {
                if (direction != IslandSwipeDirection.UP) {
                    cycleCompactMode(direction)
                }
            }
            IslandMode.IDLE -> {
                if (direction == IslandSwipeDirection.UP) return
                val available = availableCompactKinds()
                if (available.isNotEmpty()) {
                    cycleCompactMode(direction)
                } else {
                    handler.removeCallbacks(autoReturnRunnable)
                    mode = if (direction == IslandSwipeDirection.LEFT) {
                        IslandMode.STACKED
                    } else {
                        IslandMode.DASHBOARD
                    }
                    render(animateEntrance = true, slideFromRight = direction == IslandSwipeDirection.LEFT)
                }
            }
        }
    }

    private fun cycleCompactMode(direction: IslandSwipeDirection) {
        val available = availableCompactKinds()
        if (available.isEmpty()) return
        val nextKind = IslandWindowSpec.cycleCompactKind(
            availableKinds = available,
            current = toCompactKind(mode),
            direction = direction
        )
        val nextMode = when (nextKind) {
            CompactPillKind.NOTIF -> IslandMode.NOTIF
            CompactPillKind.MEDIA -> IslandMode.MEDIA
            CompactPillKind.TIMER -> IslandMode.TIMER
            CompactPillKind.IDLE -> IslandMode.IDLE
        }
        if (nextMode == mode) return

        handler.removeCallbacks(autoReturnRunnable)
        mode = nextMode
        if (nextMode == IslandMode.NOTIF) {
            val notif = resolveActiveNotifEvent()
            selectedNotifKey = notif?.key
            flashEvent = notif
            scheduleAutoReturn()
        }
        render(animateEntrance = true, slideFromRight = direction == IslandSwipeDirection.LEFT)
    }

    private fun onNotificationUpdate(update: NotificationUpdate) {
        when (update.change) {
            NotificationChange.POSTED -> {
                val event = update.event
                when (mode) {
                    IslandMode.STACKED, IslandMode.DASHBOARD -> {
                        if (event.kind == NotificationKind.TIMER &&
                            mode == IslandMode.DASHBOARD &&
                            dashboardTimerTextView != null
                        ) {
                            updateLiveTextInPlace()
                        } else {
                            render(animateEntrance = false)
                        }
                    }
                    else -> {
                        when (event.kind) {
                            NotificationKind.STANDARD, NotificationKind.PROGRESS -> {
                                flashEvent = event
                                selectedNotifKey = event.key
                                mode = IslandMode.NOTIF
                                render(animateEntrance = true)
                                scheduleAutoReturn()
                            }
                            NotificationKind.TIMER -> {
                                val alreadyShowingTimer = mode == IslandMode.TIMER && timerTextView != null
                                mode = IslandMode.TIMER
                                if (alreadyShowingTimer) {
                                    updateLiveTextInPlace()
                                } else {
                                    render(animateEntrance = true)
                                }
                                startClockTickerIfNeeded()
                            }
                            NotificationKind.MEDIA -> {
                                if (flashEvent == null) {
                                    val nextMode = if (event.isPlaying) {
                                        IslandMode.MEDIA
                                    } else {
                                        resolveRestingCompactMode()
                                    }
                                    mode = nextMode
                                    render(animateEntrance = nextMode != IslandMode.MEDIA)
                                }
                            }
                        }
                    }
                }
            }
            NotificationChange.REMOVED -> {
                if (flashEvent?.key == update.event.key) {
                    flashEvent = null
                }
                if (selectedNotifKey == update.event.key) {
                    selectedNotifKey = null
                }
                if (mode == IslandMode.STACKED) {
                    render(animateEntrance = false)
                } else if (mode != IslandMode.DASHBOARD) {
                    mode = resolveRestingCompactMode()
                    render(animateEntrance = false)
                }
            }
        }
    }

    private fun resolveRestingCompactMode(): IslandMode {
        val timer = NotificationEventStore.latestOfKind(NotificationKind.TIMER)
        if (timer != null) return IslandMode.TIMER
        val media = NotificationEventStore.latestOfKind(NotificationKind.MEDIA)
        if (media != null && media.isPlaying) return IslandMode.MEDIA
        return IslandMode.IDLE
    }

    private fun collapseToResting() {
        handler.removeCallbacks(autoReturnRunnable)
        handler.removeCallbacks(clockTicker)
        flashEvent = null
        selectedNotifKey = null
        mode = resolveRestingCompactMode()
        render(animateEntrance = true)
        startClockTickerIfNeeded()
    }

    private fun scheduleAutoReturn() {
        handler.removeCallbacks(autoReturnRunnable)
        handler.postDelayed(autoReturnRunnable, NexaPreferences.getAutoHideMs(this))
    }

    private fun startClockTickerIfNeeded() {
        handler.removeCallbacks(clockTicker)
        if (mode == IslandMode.TIMER || mode == IslandMode.DASHBOARD) {
            handler.postDelayed(clockTicker, 1_000L)
        }
    }

    private fun updateLiveTextInPlace() {
        when (mode) {
            IslandMode.TIMER -> {
                val timer = NotificationEventStore.latestOfKind(NotificationKind.TIMER) ?: return
                timerTextView?.text = formatTimerDisplay(timer)
            }
            IslandMode.DASHBOARD -> {
                val status = DeviceStatusHelper.snapshot(this)
                dashboardGreetingView?.text = status.greeting
                dashboardSubtitleView?.text = status.subtitle
                dashboardClockView?.text = status.clockText
                dashboardDateView?.text = status.dateText
                dashboardBatteryView?.text =
                    if (status.isCharging) "${status.batteryPercent}% ⚡" else "${status.batteryPercent}%"
                val timer = NotificationEventStore.latestOfKind(NotificationKind.TIMER)
                if (timer != null) {
                    dashboardTimerTextView?.text = formatTimerDisplay(timer)
                }
            }
            else -> Unit
        }
    }

    private fun clearDynamicRefs() {
        timerTextView = null
        dashboardTimerTextView = null
        dashboardClockView = null
        dashboardDateView = null
        dashboardBatteryView = null
        dashboardGreetingView = null
        dashboardSubtitleView = null
    }

    private fun resizeWindowForMode(targetMode: IslandMode, force: Boolean = false) {
        val frame = rootFrame ?: return
        val params = windowParams ?: return
        val wm = windowManager ?: return

        val isExpanded = !isCompactMode(targetMode)
        val density = resources.displayMetrics.density
        val screenWidth = resources.displayMetrics.widthPixels
        val targetWidth = IslandWindowSpec.computeWindowWidthPx(
            isExpanded = isExpanded,
            compactKind = toCompactKind(targetMode),
            screenWidthPx = screenWidth,
            density = density
        )
        val targetY = IslandWindowSpec.computeTopOffsetPx(density)

        if (!force &&
            targetWidth == lastAppliedWidth &&
            isExpanded == lastAppliedExpanded &&
            targetY == lastAppliedAnchorY
        ) {
            return
        }

        params.width = targetWidth
        params.height = IslandWindowSpec.computeWindowHeight()
        params.y = targetY
        params.flags = IslandWindowSpec.buildWindowFlags(isExpanded = isExpanded)
        IslandWindowSpec.applySystemBarSafety(params)

        lastAppliedWidth = targetWidth
        lastAppliedExpanded = isExpanded
        lastAppliedAnchorY = targetY
        runCatching { wm.updateViewLayout(frame, params) }
        frame.post { logWindowBounds() }
    }

    private fun logWindowBounds() {
        val frame = rootFrame ?: return
        if (!frame.isAttachedToWindow) return
        val loc = IntArray(2)
        frame.getLocationOnScreen(loc)
        Log.d(
            TAG,
            "mode=$mode window=(${loc[0]},${loc[1]}) size=${frame.width}x${frame.height}"
        )
    }

    private fun render(animateEntrance: Boolean, slideFromRight: Boolean? = null) {
        val frame = rootFrame ?: return
        val isCompact = isCompactMode(mode)

        frame.allowVerticalCollapseSwipe = (mode == IslandMode.DASHBOARD)
        resizeWindowForMode(mode)

        for (i in 0 until frame.childCount) {
            frame.getChildAt(i)?.animate()?.cancel()
        }
        clearDynamicRefs()
        frame.removeAllViews()

        val view = when (mode) {
            IslandMode.IDLE -> buildIdlePill()
            IslandMode.NOTIF -> buildNotifPill(resolveActiveNotifEvent())
            IslandMode.MEDIA -> buildMediaPill(NotificationEventStore.latestOfKind(NotificationKind.MEDIA))
            IslandMode.TIMER -> buildTimerPill(NotificationEventStore.latestOfKind(NotificationKind.TIMER))
            IslandMode.DASHBOARD -> buildDashboardPanel()
            IslandMode.STACKED -> buildStackedNotificationsPanel()
        }

        // Fill the exact WindowManager window width so visible UI and touch hitbox match 1:1.
        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        )
        frame.addView(view, lp)

        if (animateEntrance && animationsEnabled) {
            if (slideFromRight != null) {
                val shift = dp(if (slideFromRight) 18 else -18).toFloat()
                view.alpha = 0.65f
                view.translationX = shift
                view.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(200L)
                    .setInterpolator(OvershootInterpolator(0.8f))
                    .start()
            } else {
                view.alpha = 0.6f
                view.scaleX = 0.94f
                view.scaleY = 0.94f
                view.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(220L)
                    .setInterpolator(OvershootInterpolator(0.85f))
                    .start()
            }
        }

        if (isCompact) {
            frame.post { logWindowBounds() }
        }
        startClockTickerIfNeeded()
    }

    // region Compact Pills

    private fun buildIdlePill(): View {
        val pill = FrameLayout(this).apply {
            background = GlassDrawableFactory.idlePill(currentTheme, dp(32).toFloat(), dp(1))
            minimumWidth = dp(IslandWindowSpec.IDLE_WIDTH_DP)
            minimumHeight = dp(IslandWindowSpec.PILL_HEIGHT_DP)
            contentDescription = "Nexa Dynamic Island idle"
            isClickable = true
            isLongClickable = true
            setOnClickListener {
                handler.removeCallbacks(autoReturnRunnable)
                val hasNotifs = activeStandardNotifications().isNotEmpty()
                mode = if (hasNotifs) IslandMode.STACKED else IslandMode.DASHBOARD
                render(animateEntrance = true)
            }
            setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                handler.removeCallbacks(autoReturnRunnable)
                mode = IslandMode.DASHBOARD
                render(animateEntrance = true)
                true
            }
        }

        if (showIdleIcon) {
            val sparkle = ImageView(this).apply {
                setImageResource(R.drawable.ic_nexa_sparkle)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            pill.addView(
                sparkle,
                FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
            )
        }
        return pill
    }

    private fun buildNotifPill(event: NotificationEvent?): View {
        if (event == null) return buildIdlePill()

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GlassDrawableFactory.compactPill(currentTheme, dp(32).toFloat(), dp(1))
            setPadding(dp(10), dp(5), dp(8), dp(5))
            minimumHeight = dp(IslandWindowSpec.PILL_HEIGHT_DP + 4)
            isClickable = true
            isLongClickable = true
            contentDescription = "Nexa notification pill"
            setOnClickListener {
                handler.removeCallbacks(autoReturnRunnable)
                mode = IslandMode.STACKED
                render(animateEntrance = true)
            }
            setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                handler.removeCallbacks(autoReturnRunnable)
                mode = IslandMode.STACKED
                render(animateEntrance = true)
                true
            }
        }

        val iconView = ImageView(this).apply {
            val appIcon = AppIconCache.load(this@DynamicIslandOverlayService, event.packageName)
            if (appIcon != null) setImageDrawable(appIcon) else setImageResource(R.drawable.ic_chat_badge)
            scaleType = ImageView.ScaleType.FIT_CENTER
            isClickable = true
            setOnClickListener {
                runCatching { event.contentIntent?.send() }
                collapseToResting()
            }
        }
        row.addView(iconView, LinearLayout.LayoutParams(dp(24), dp(24)).apply {
            marginEnd = dp(9)
        })
        row.expandChildTouchTarget(iconView, dp(8))

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val titleText = TextView(this).apply {
            text = event.title?.takeIf { it.isNotBlank() } ?: event.packageName
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val bodyText = TextView(this).apply {
            text = event.text?.takeIf { it.isNotBlank() } ?: event.packageName
            setTextColor(currentTheme.whiteMutedInt)
            textSize = 10f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(titleText)
        textCol.addView(bodyText)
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

    private fun buildMediaPill(event: NotificationEvent?): View {
        if (event == null) return buildIdlePill()

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GlassDrawableFactory.compactPill(currentTheme, dp(32).toFloat(), dp(1))
            setPadding(dp(10), dp(5), dp(8), dp(5))
            minimumHeight = dp(IslandWindowSpec.PILL_HEIGHT_DP + 4)
            isClickable = true
            isLongClickable = true
            contentDescription = "Nexa media player pill"
            setOnClickListener {
                mode = IslandMode.DASHBOARD
                render(animateEntrance = true)
            }
            setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                mode = IslandMode.DASHBOARD
                render(animateEntrance = true)
                true
            }
        }

        val iconView = ImageView(this).apply {
            val icon = AppIconCache.load(this@DynamicIslandOverlayService, event.packageName)
            if (icon != null) setImageDrawable(icon) else setImageResource(R.drawable.ic_music)
            scaleType = ImageView.ScaleType.FIT_CENTER
            isClickable = true
            setOnClickListener {
                runCatching { event.contentIntent?.send() }
                collapseToResting()
            }
        }
        row.addView(iconView, LinearLayout.LayoutParams(dp(24), dp(24)).apply {
            marginEnd = dp(8)
        })
        row.expandChildTouchTarget(iconView, dp(8))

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
        row.addView(eq, LinearLayout.LayoutParams(dp(26), dp(18)).apply {
            marginEnd = dp(8)
        })

        val playPauseBtn = ImageView(this).apply {
            setImageResource(if (event.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            setPadding(dp(5), dp(5), dp(5), dp(5))
            contentDescription = if (event.isPlaying) "Pause" else "Play"
            isClickable = true
            background = GlassDrawableFactory.circleButton(
                Color.argb(60, 255, 255, 255),
                GlassDrawableFactory.withAlpha(Color.WHITE, 90),
                dp(1)
            )
            setOnClickListener {
                runCatching { event.primaryActionIntent?.send() }
            }
        }
        row.addView(playPauseBtn, LinearLayout.LayoutParams(dp(26), dp(26)))
        row.expandChildTouchTarget(playPauseBtn, dp(10))

        return row
    }

    private fun buildTimerPill(event: NotificationEvent?): View {
        if (event == null) return buildIdlePill()

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GlassDrawableFactory.compactPill(currentTheme, dp(32).toFloat(), dp(1))
            setPadding(dp(10), dp(5), dp(8), dp(5))
            minimumHeight = dp(IslandWindowSpec.PILL_HEIGHT_DP + 4)
            isClickable = true
            isLongClickable = true
            contentDescription = "Nexa timer pill"
            setOnClickListener {
                mode = IslandMode.DASHBOARD
                render(animateEntrance = true)
            }
            setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                mode = IslandMode.DASHBOARD
                render(animateEntrance = true)
                true
            }
        }

        val timerBadge = FrameLayout(this).apply {
            background = GlassDrawableFactory.circleButton(
                Color.argb(55, 255, 179, 71),
                Color.argb(140, 255, 179, 71),
                dp(1)
            )
            isClickable = true
            setOnClickListener {
                runCatching { event.contentIntent?.send() }
                collapseToResting()
            }
        }
        timerBadge.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_timer)
        }, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        row.addView(timerBadge, LinearLayout.LayoutParams(dp(26), dp(26)).apply {
            marginEnd = dp(10)
        })
        row.expandChildTouchTarget(timerBadge, dp(8))

        val tv = TextView(this).apply {
            text = formatTimerDisplay(event)
            setTextColor(Color.parseColor("#FFC466"))
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.04f
            gravity = Gravity.CENTER
        }
        timerTextView = tv
        row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val pauseBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_pause)
            setPadding(dp(5), dp(5), dp(5), dp(5))
            contentDescription = "Pause timer"
            isClickable = true
            background = GlassDrawableFactory.circleButton(
                Color.argb(55, 255, 255, 255),
                GlassDrawableFactory.withAlpha(Color.WHITE, 90),
                dp(1)
            )
            setOnClickListener {
                runCatching { event.primaryActionIntent?.send() }
            }
        }
        row.addView(pauseBtn, LinearLayout.LayoutParams(dp(26), dp(26)).apply {
            marginStart = dp(10)
        })
        row.expandChildTouchTarget(pauseBtn, dp(10))

        return row
    }

    private fun formatTimerDisplay(event: NotificationEvent): String =
        if (event.chronometerBase > 0L) {
            DeviceStatusHelper.formatChronometer(event.chronometerBase, event.chronometerCountDown)
        } else {
            event.title ?: "Timer"
        }

    // endregion

    // region Expanded Glass Panels

    private fun buildPanelHeader(isDashboardActive: Boolean): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
            isClickable = true
            isLongClickable = true
            setOnClickListener { collapseToResting() }
            setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                collapseToResting()
                true
            }
        }

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GlassDrawableFactory.glassCard(currentTheme, dp(14).toFloat(), dp(1))
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }

        val notifCount = activeStandardNotifications().size

        val dashTab = TextView(this).apply {
            text = "Dashboard"
            setTextColor(if (isDashboardActive) Color.WHITE else currentTheme.whiteMutedInt)
            textSize = 10.5f
            typeface = if (isDashboardActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            background = GlassDrawableFactory.tabPill(isDashboardActive, currentTheme, dp(11).toFloat())
            setPadding(dp(11), dp(4), dp(11), dp(4))
            isClickable = true
            setOnClickListener {
                if (mode != IslandMode.DASHBOARD) {
                    mode = IslandMode.DASHBOARD
                    render(animateEntrance = false)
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
            isClickable = true
            setOnClickListener {
                if (mode != IslandMode.STACKED) {
                    mode = IslandMode.STACKED
                    render(animateEntrance = false)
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
            contentDescription = "Tutup panel"
            isClickable = true
            background = GlassDrawableFactory.circleButton(
                Color.argb(42, 255, 255, 255),
                Color.argb(55, 255, 255, 255),
                dp(1)
            )
            setOnClickListener { collapseToResting() }
        }
        bar.addView(closeBtn, LinearLayout.LayoutParams(dp(26), dp(26)))
        bar.expandChildTouchTarget(closeBtn, dp(10))
        return bar
    }

    private fun buildDashboardPanel(): View {
        val status = DeviceStatusHelper.snapshot(this)
        val event = CalendarHelper.nextEvent(this)
        val dndActive = QuickTileHelper.isDndActive(this)

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassDrawableFactory.glassPanel(currentTheme, dp(26).toFloat(), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }

        panel.addView(buildPanelHeader(isDashboardActive = true))

        // Greeting + Mascot + Clock/Date/Battery
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }

        val mascot = ImageView(this).apply {
            setImageResource(R.drawable.ic_nexa_mascot)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        headerRow.addView(mascot, LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            marginEnd = dp(10)
        })

        val greetingCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val greetingTv = TextView(this).apply {
            text = status.greeting
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        val subtitleTv = TextView(this).apply {
            text = status.subtitle
            setTextColor(currentTheme.whiteMutedInt)
            textSize = 10.5f
        }
        dashboardGreetingView = greetingTv
        dashboardSubtitleView = subtitleTv
        greetingCol.addView(greetingTv)
        greetingCol.addView(subtitleTv)
        headerRow.addView(greetingCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val statusCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        val clockTv = TextView(this).apply {
            text = status.clockText
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        val dateTv = TextView(this).apply {
            text = status.dateText
            setTextColor(currentTheme.whiteMutedInt)
            textSize = 9.5f
        }
        val battLabel = if (status.isCharging) "${status.batteryPercent}% ⚡" else "${status.batteryPercent}%"
        val battTv = TextView(this).apply {
            text = battLabel
            setTextColor(currentTheme.glowInt)
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
        }
        dashboardClockView = clockTv
        dashboardDateView = dateTv
        dashboardBatteryView = battTv
        statusCol.addView(clockTv)
        statusCol.addView(dateTv)
        statusCol.addView(battTv)
        headerRow.addView(statusCol)
        panel.addView(headerRow)

        // 4 Quick Tiles: DND, Rekam Layar, Screenshot, Hotspot
        val tilesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(10))
        }

        val tiles = listOf(
            Triple("DND", R.drawable.ic_tile_dnd, dndActive) to {
                QuickTileHelper.toggleDnd(this)
                render(animateEntrance = false)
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
                isClickable = true
                setOnClickListener { action() }
            }
            tile.addView(ImageView(this).apply {
                setImageResource(iconRes)
            }, LinearLayout.LayoutParams(dp(20), dp(20)).apply {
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

        // Optional live media / timer quick-control strip when active
        NotificationEventStore.latestOfKind(NotificationKind.MEDIA)?.let { mediaEvent ->
            panel.addView(buildExpandedMediaControl(mediaEvent), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            })
        }
        NotificationEventStore.latestOfKind(NotificationKind.TIMER)?.let { timerEvent ->
            panel.addView(buildExpandedTimerControl(timerEvent), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            })
        }

        // Upcoming event card
        val eventCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GlassDrawableFactory.glassCard(currentTheme, dp(16).toFloat(), dp(1))
            setPadding(dp(11), dp(10), dp(10), dp(10))
            isClickable = true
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
        calIconWrap.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_calendar)
        }, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        eventCard.addView(calIconWrap, LinearLayout.LayoutParams(dp(30), dp(30)).apply {
            marginEnd = dp(10)
        })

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
        eventCard.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_chevron_right)
        }, LinearLayout.LayoutParams(dp(16), dp(16)))
        panel.addView(eventCard)

        return panel
    }

    private fun buildExpandedMediaControl(event: NotificationEvent): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GlassDrawableFactory.glassCard(currentTheme, dp(16).toFloat(), dp(1))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isClickable = true
            setOnClickListener {
                runCatching { event.contentIntent?.send() }
                collapseToResting()
            }
        }
        val iconView = ImageView(this).apply {
            val icon = AppIconCache.load(this@DynamicIslandOverlayService, event.packageName)
            if (icon != null) setImageDrawable(icon) else setImageResource(R.drawable.ic_music)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        card.addView(iconView, LinearLayout.LayoutParams(dp(26), dp(26)).apply {
            marginEnd = dp(9)
        })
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
            textSize = 9.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        card.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })
        val playPauseBtn = ImageView(this).apply {
            setImageResource(if (event.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            contentDescription = if (event.isPlaying) "Pause" else "Play"
            isClickable = true
            background = GlassDrawableFactory.circleButton(
                Color.argb(60, 255, 255, 255),
                GlassDrawableFactory.withAlpha(Color.WHITE, 90),
                dp(1)
            )
            setOnClickListener {
                runCatching { event.primaryActionIntent?.send() }
            }
        }
        card.addView(playPauseBtn, LinearLayout.LayoutParams(dp(28), dp(28)))
        card.expandChildTouchTarget(playPauseBtn, dp(10))
        return card
    }

    private fun buildExpandedTimerControl(event: NotificationEvent): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GlassDrawableFactory.glassCard(currentTheme, dp(16).toFloat(), dp(1))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isClickable = true
            setOnClickListener {
                runCatching { event.contentIntent?.send() }
                collapseToResting()
            }
        }
        val badge = FrameLayout(this).apply {
            background = GlassDrawableFactory.circleButton(
                Color.argb(55, 255, 179, 71),
                Color.argb(140, 255, 179, 71),
                dp(1)
            )
        }
        badge.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_timer)
        }, FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER))
        card.addView(badge, LinearLayout.LayoutParams(dp(26), dp(26)).apply {
            marginEnd = dp(9)
        })
        val tv = TextView(this).apply {
            text = formatTimerDisplay(event)
            setTextColor(Color.parseColor("#FFC466"))
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.04f
        }
        dashboardTimerTextView = tv
        card.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val pauseBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_pause)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            contentDescription = "Pause timer"
            isClickable = true
            background = GlassDrawableFactory.circleButton(
                Color.argb(55, 255, 255, 255),
                GlassDrawableFactory.withAlpha(Color.WHITE, 90),
                dp(1)
            )
            setOnClickListener {
                runCatching { event.primaryActionIntent?.send() }
            }
        }
        card.addView(pauseBtn, LinearLayout.LayoutParams(dp(28), dp(28)))
        card.expandChildTouchTarget(pauseBtn, dp(10))
        return card
    }

    private fun buildStackedNotificationsPanel(): View {
        val items = activeStandardNotifications()

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassDrawableFactory.glassPanel(currentTheme, dp(26).toFloat(), dp(1))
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

        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        items.take(6).forEachIndexed { idx, event ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GlassDrawableFactory.glassCard(currentTheme, dp(16).toFloat(), dp(1))
                setPadding(dp(10), dp(9), dp(10), dp(9))
                isClickable = true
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
            card.addView(iconView, LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                marginEnd = dp(10)
            })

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
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            card.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            })

            if (event.kind == NotificationKind.PROGRESS && event.progressPercent >= 0) {
                val ring = ProgressRingView(this).apply {
                    setProgress(event.progressPercent, currentTheme.glowInt)
                }
                card.addView(ring, LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                    marginEnd = dp(6)
                })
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
                }, LinearLayout.LayoutParams(dp(6), dp(6)).apply {
                    marginStart = dp(6)
                })
                if (event.isClearable) {
                    val dismissBtn = ImageView(this).apply {
                        setImageResource(R.drawable.ic_close)
                        setPadding(dp(4), dp(4), dp(2), dp(4))
                        contentDescription = "Hapus notifikasi"
                        isClickable = true
                        setOnClickListener {
                            NotificationEventStore.requestDismiss(event.key)
                        }
                    }
                    rightCol.addView(dismissBtn, LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                        marginStart = dp(4)
                    })
                    card.addView(rightCol)
                    card.expandChildTouchTarget(dismissBtn, dp(12))
                } else {
                    card.addView(rightCol)
                }
            }

            listContainer.addView(card, LinearLayout.LayoutParams(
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
            if (items.size > 3) dp(200) else LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val clearBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GlassDrawableFactory.glassCard(currentTheme, dp(18).toFloat(), dp(1))
            setPadding(dp(14), dp(8), dp(14), dp(8))
            isClickable = true
            setOnClickListener {
                NotificationEventStore.requestDismissAll()
                collapseToResting()
            }
        }
        clearBtn.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_trash)
        }, LinearLayout.LayoutParams(dp(14), dp(14)).apply {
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

    // endregion

    private fun dp(value: Int): Int =
        IslandWindowSpec.dpToPx(value, resources.displayMetrics.density)

    override fun onDestroy() {
        handler.removeCallbacks(autoReturnRunnable)
        handler.removeCallbacks(clockTicker)
        NotificationEventStore.removeObserver(notificationObserver)
        NexaSettingsBus.removeListener(settingsListener)
        clearDynamicRefs()
        rootFrame?.let { view ->
            for (i in 0 until view.childCount) {
                view.getChildAt(i)?.animate()?.cancel()
            }
            view.onSwipe = null
            view.onOutsideTouch = null
            runCatching { windowManager?.removeView(view) }
        }
        rootFrame = null
        windowParams = null
        windowManager = null
        AppIconCache.clear()
        NexaPreferences.setOverlayRunning(this, false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "NexaIslandOverlay"

        const val ACTION_OPEN_DASHBOARD = "com.visionoffline.next.action.OPEN_DASHBOARD"
        const val ACTION_OPEN_STACKED = "com.visionoffline.next.action.OPEN_STACKED"
        const val ACTION_COLLAPSE = "com.visionoffline.next.action.COLLAPSE"
    }
}
