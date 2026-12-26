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
import android.text.TextUtils
import android.view.Gravity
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
 * Nexa Dynamic Island overlay service with HyperOS-safe window management:
 * - Compact states (Idle sparkle, Notification, Music Player, Timer) keep a slim
 *   cutout-aligned capsule.
 * - Expanded glass panels (Nexa Dashboard & Notifikasi Stacked) resize once on
 *   explicit tap — never per-frame window relayout animations.
 * - Touches outside the capsule/panel pass straight through (Sentuhan Aman).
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
    private var lastAppliedCompact = true

    private val autoReturnRunnable = Runnable {
        if (mode == IslandMode.NOTIF) {
            flashEvent = null
            mode = resolveRestingCompactMode()
            render(animateEntrance = true)
        }
    }

    private val clockTicker = object : Runnable {
        override fun run() {
            if (mode == IslandMode.TIMER || mode == IslandMode.DASHBOARD) {
                render(animateEntrance = false)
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
        windowManager = getSystemService(WindowManager::class.java)
        currentTheme = NexaPreferences.getTheme(this)
        animationsEnabled = NexaPreferences.isAnimationsEnabled(this)
        showIdleIcon = NexaPreferences.isShowIdleIcon(this)
        NexaPreferences.setOverlayRunning(this, true)

        anchorY = calculateCutoutAnchorY()
        val container = FrameLayout(this)
        val screenWidth = resources.displayMetrics.widthPixels
        val params = WindowManager.LayoutParams(
            dp(COMPACT_MAX_WIDTH_DP).coerceAtMost(screenWidth - dp(16)),
            dp(PILL_HEIGHT_DP + 6),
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

        rootFrame = container
        windowParams = params

        val added = runCatching { windowManager?.addView(container, params) }.isSuccess
        if (!added) {
            NexaPreferences.setOverlayRunning(this, false)
            stopSelf()
            return
        }

        NotificationEventStore.addObserver(notificationObserver)
        NexaSettingsBus.addListener(settingsListener)

        flashEvent = NotificationEventStore.latestStandard()
        mode = if (flashEvent != null) IslandMode.NOTIF else resolveRestingCompactMode()
        render(animateEntrance = true)
        if (mode == IslandMode.NOTIF) scheduleAutoReturn()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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

    private fun onNotificationUpdate(update: NotificationUpdate) {
        when (update.change) {
            NotificationChange.POSTED -> {
                val event = update.event
                when (mode) {
                    IslandMode.STACKED -> {
                        render(animateEntrance = false)
                    }
                    IslandMode.DASHBOARD -> {
                        render(animateEntrance = false)
                    }
                    else -> {
                        when (event.kind) {
                            NotificationKind.STANDARD, NotificationKind.PROGRESS -> {
                                flashEvent = event
                                mode = IslandMode.NOTIF
                                render(animateEntrance = true)
                                scheduleAutoReturn()
                            }
                            NotificationKind.TIMER -> {
                                mode = IslandMode.TIMER
                                render(animateEntrance = true)
                                startClockTickerIfNeeded()
                            }
                            NotificationKind.MEDIA -> {
                                if (flashEvent == null) {
                                    mode = if (event.isPlaying) IslandMode.MEDIA else resolveRestingCompactMode()
                                    render(animateEntrance = true)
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

    private fun resizeWindow(isCompact: Boolean) {
        val frame = rootFrame ?: return
        val params = windowParams ?: return
        val wm = windowManager ?: return
        if (isCompact == lastAppliedCompact) return

        val screenWidth = resources.displayMetrics.widthPixels
        if (isCompact) {
            params.width = dp(COMPACT_MAX_WIDTH_DP).coerceAtMost(screenWidth - dp(16))
            params.height = dp(PILL_HEIGHT_DP + 6)
            params.y = anchorY
        } else {
            params.width = dp(PANEL_WIDTH_DP).coerceAtMost(screenWidth - dp(20))
            params.height = WindowManager.LayoutParams.WRAP_CONTENT
            params.y = (anchorY + dp(4)).coerceAtLeast(dp(12))
        }
        lastAppliedCompact = isCompact
        runCatching { wm.updateViewLayout(frame, params) }
    }

    private fun render(animateEntrance: Boolean) {
        val frame = rootFrame ?: return
        val isCompact = mode == IslandMode.IDLE ||
            mode == IslandMode.NOTIF ||
            mode == IslandMode.MEDIA ||
            mode == IslandMode.TIMER

        resizeWindow(isCompact)
        frame.removeAllViews()

        val view = when (mode) {
            IslandMode.IDLE -> buildIdlePill()
            IslandMode.NOTIF -> buildNotifPill(flashEvent ?: NotificationEventStore.latestStandard())
            IslandMode.MEDIA -> buildMediaPill(NotificationEventStore.latestOfKind(NotificationKind.MEDIA))
            IslandMode.TIMER -> buildTimerPill(NotificationEventStore.latestOfKind(NotificationKind.TIMER))
            IslandMode.DASHBOARD -> buildDashboardPanel()
            IslandMode.STACKED -> buildStackedNotificationsPanel()
        }

        val lp = FrameLayout.LayoutParams(
            if (isCompact) FrameLayout.LayoutParams.WRAP_CONTENT else FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        )
        frame.addView(view, lp)

        if (animateEntrance && animationsEnabled) {
            view.alpha = 0.6f
            view.scaleX = 0.92f
            view.scaleY = 0.92f
            view.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(220L)
                .setInterpolator(OvershootInterpolator(1.0f))
                .start()
        }

        startClockTickerIfNeeded()
    }

    // region Compact Pills

    private fun buildIdlePill(): View {
        val pill = FrameLayout(this).apply {
            background = GlassDrawableFactory.idlePill(currentTheme, dp(32).toFloat(), dp(1))
            minimumWidth = dp(IDLE_WIDTH_DP)
            minimumHeight = dp(PILL_HEIGHT_DP)
            contentDescription = "Nexa Dynamic Island idle"
            setOnClickListener {
                handler.removeCallbacks(autoReturnRunnable)
                val hasNotifs = NotificationEventStore.activeSnapshot()
                    .any { it.kind == NotificationKind.STANDARD || it.kind == NotificationKind.PROGRESS }
                mode = if (hasNotifs) IslandMode.STACKED else IslandMode.DASHBOARD
                render(animateEntrance = true)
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
            minimumHeight = dp(PILL_HEIGHT_DP + 4)
            minimumWidth = dp(248)
            setOnClickListener {
                handler.removeCallbacks(autoReturnRunnable)
                mode = IslandMode.STACKED
                render(animateEntrance = true)
            }
        }

        // App icon
        val iconView = ImageView(this).apply {
            val appIcon = AppIconCache.load(this@DynamicIslandOverlayService, event.packageName)
            if (appIcon != null) setImageDrawable(appIcon) else setImageResource(R.drawable.ic_chat_badge)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setOnClickListener {
                runCatching { event.contentIntent?.send() }
                collapseToResting()
            }
        }
        row.addView(iconView, LinearLayout.LayoutParams(dp(24), dp(24)).apply {
            marginEnd = dp(9)
        })

        // 2-line sender + preview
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

        // Count badge + chevron ("2 >")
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
            minimumHeight = dp(PILL_HEIGHT_DP + 4)
            minimumWidth = dp(256)
            setOnClickListener {
                mode = IslandMode.DASHBOARD
                render(animateEntrance = true)
            }
        }

        val iconView = ImageView(this).apply {
            val icon = AppIconCache.load(this@DynamicIslandOverlayService, event.packageName)
            if (icon != null) setImageDrawable(icon) else setImageResource(R.drawable.ic_music)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setOnClickListener {
                runCatching { event.contentIntent?.send() }
                collapseToResting()
            }
        }
        row.addView(iconView, LinearLayout.LayoutParams(dp(24), dp(24)).apply {
            marginEnd = dp(8)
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

        return row
    }

    private fun buildTimerPill(event: NotificationEvent?): View {
        if (event == null) return buildIdlePill()

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GlassDrawableFactory.compactPill(currentTheme, dp(32).toFloat(), dp(1))
            setPadding(dp(10), dp(5), dp(8), dp(5))
            minimumHeight = dp(PILL_HEIGHT_DP + 4)
            minimumWidth = dp(216)
            setOnClickListener {
                runCatching { event.contentIntent?.send() }
                collapseToResting()
            }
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
        row.addView(timerBadge, LinearLayout.LayoutParams(dp(26), dp(26)).apply {
            marginEnd = dp(10)
        })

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
            setOnClickListener {
                runCatching { event.primaryActionIntent?.send() }
            }
        }
        row.addView(pauseBtn, LinearLayout.LayoutParams(dp(26), dp(26)).apply {
            marginStart = dp(10)
        })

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
        val battLabel = if (status.isCharging) "${status.batteryPercent}% ⚡" else "${status.batteryPercent}%"
        statusCol.addView(TextView(this).apply {
            text = battLabel
            setTextColor(currentTheme.glowInt)
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
        })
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

        // Upcoming event card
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

    private fun buildStackedNotificationsPanel(): View {
        val items = NotificationEventStore.activeSnapshot()
            .filter { it.kind == NotificationKind.STANDARD || it.kind == NotificationKind.PROGRESS }
            .asReversed()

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
                    rightCol.addView(ImageView(this).apply {
                        setImageResource(R.drawable.ic_close)
                        setPadding(dp(4), dp(4), dp(2), dp(4))
                        setOnClickListener {
                            NotificationEventStore.requestDismiss(event.key)
                        }
                    }, LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                        marginStart = dp(4)
                    })
                }
                card.addView(rightCol)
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

        // "Hapus Semua" glass button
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

    /** Calculate once. Never chase inset/layout callbacks while the overlay is visible. */
    private fun calculateCutoutAnchorY(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return dp(8)
        val cutout = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                windowManager?.currentWindowMetrics?.windowInsets?.displayCutout
            } else {
                null
            }
        }.getOrNull() ?: return dp(8)

        val screenWidth = resources.displayMetrics.widthPixels
        val rect = cutout.boundingRects
            .filter { it.top <= dp(80) }
            .minByOrNull { kotlin.math.abs(it.centerX() - screenWidth / 2) + it.top * 2 }
            ?: return dp(8)
        return (rect.centerY() - dp(PILL_HEIGHT_DP) / 2).coerceAtLeast(0)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        handler.removeCallbacks(autoReturnRunnable)
        handler.removeCallbacks(clockTicker)
        NotificationEventStore.removeObserver(notificationObserver)
        NexaSettingsBus.removeListener(settingsListener)
        rootFrame?.let { view -> runCatching { windowManager?.removeView(view) } }
        rootFrame = null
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

        private const val IDLE_WIDTH_DP = 148
        private const val COMPACT_MAX_WIDTH_DP = 328
        private const val PANEL_WIDTH_DP = 336
        private const val PILL_HEIGHT_DP = 38
    }
}
