package com.visionoffline.next.ui.island

import android.app.KeyguardManager
import android.app.Service
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.visionoffline.next.R
import com.visionoffline.next.accessibility.NexaAccessibilityService
import com.visionoffline.next.dashboard.CalendarHelper
import com.visionoffline.next.dashboard.DeviceStatusHelper
import com.visionoffline.next.dashboard.QuickTileHelper
import com.visionoffline.next.notification.NotificationChange
import com.visionoffline.next.notification.NotificationEvent
import com.visionoffline.next.notification.NotificationEventStore
import com.visionoffline.next.notification.NotificationKind
import com.visionoffline.next.notification.NotificationPrivacyHelper
import com.visionoffline.next.notification.NotificationUpdate
import com.visionoffline.next.theme.IslandAppearance
import com.visionoffline.next.theme.NexaPreferences
import com.visionoffline.next.theme.NexaSettingsBus
import com.visionoffline.next.theme.NexaSettingsSnapshot
import com.visionoffline.next.theme.NexaThemes
import kotlin.math.abs

/**
 * Nexa Dynamic Island overlay service combining:
 * - Authentic iOS-style **Classic Island** (pure black capsule, zero border/glow,
 *   camera-cutout centered, spring physics, split live activities).
 * - Full preserved **Nexa Glass** experience (4 gradient themes, Dashboard,
 *   Stacked Notifications, progress rings, quick tiles, upcoming calendar event).
 * - Seamless `TYPE_ACCESSIBILITY_OVERLAY` upgrade via [NexaAccessibilityService]
 *   so the pill renders directly inside the status bar over the front camera on
 *   Xiaomi/POCO HyperOS, with safe fallback to `TYPE_APPLICATION_OVERLAY`.
 * - Non-blocking touch bounds (*Sentuhan Aman*): resting windows tightly wrap
 *   the pill (+ bubble), expanding window bounds only while transitioning or expanded.
 */
class DynamicIslandOverlayService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var activeWindowManager: WindowManager? = null
    private var usingAccessibilityOverlay = false
    private var windowTopInsetPx = 0
    private var originCheckDone = false

    private var rootContainer: LinearLayout? = null
    private var mainPillContainer: FrameLayout? = null
    private var mainPillBackground: GradientDrawable? = null
    private var mainContentSlot: FrameLayout? = null
    private var secondaryBubbleContainer: FrameLayout? = null
    private var secondaryBubbleBackground: GradientDrawable? = null
    private var secondaryContentSlot: FrameLayout? = null
    private var windowParams: WindowManager.LayoutParams? = null

    private var settings: NexaSettingsSnapshot = NexaSettingsSnapshot(
        theme = NexaThemes.AuroraBlue,
        appearance = IslandAppearance.CLASSIC_ISLAND,
        animationsEnabled = true,
        showIdleIcon = true,
        tapToExpand = false,
        hideSensitiveOnLockScreen = true,
        offsetXDp = 0,
        offsetYDp = 0
    )

    private val coordinator = IslandActivityCoordinator()
    private lateinit var motionController: IslandMotionController
    private lateinit var mediaSessionHelper: MediaSessionHelper
    private var keyguardManager: KeyguardManager? = null

    private var liveMediaState: LiveMediaState? = null
    private var currentRenderedKey: String = ""
    private var localTimerSnapshot: TimerSnapshot? = null
    private var pendingContentSwap: Runnable? = null

    // Lightweight in-place view refs so ticks never rebuild the view tree
    private var activeTimerTextView: TextView? = null
    private var activeTimerRingView: ProgressRingView? = null
    private var activeMediaSeekBar: SeekBar? = null
    private var activeMediaElapsedView: TextView? = null
    private var activeMediaRemainingView: TextView? = null
    private var activeMediaEqView: EqualizerView? = null
    private var activeSecondaryEqView: EqualizerView? = null
    private var activeMediaPlayBtn: ImageView? = null
    private var activeMediaTitleView: TextView? = null
    private var activeMediaArtistView: TextView? = null
    private var activeMediaArtView: ImageView? = null
    private var isUserSeekingMedia = false

    private var lastAppliedWinW = -1
    private var lastAppliedWinH = -1
    private var lastAppliedWinX = Int.MIN_VALUE
    private var lastAppliedWinY = Int.MIN_VALUE

    private val autoReturnRunnable = Runnable {
        val snap = buildActiveSnapshot()
        coordinator.onNotificationTimeoutOrDismiss(snap)
        renderState(animate = true, isCollapsing = false)
    }

    private val timerTicker = object : Runnable {
        override fun run() {
            val state = coordinator.state
            val showingTimer = state.primary == IslandActivityType.TIMER ||
                state.expandedActivity == IslandActivityType.TIMER
            val showingDashboard = state.expandedActivity == IslandActivityType.DASHBOARD
            if (!showingTimer && !showingDashboard) return

            if (showingTimer) {
                updateTimerInPlace()
            } else if (showingDashboard) {
                // Only refresh dashboard clock once per minute or lightweight rebuild
                val key = currentRenderedKey
                if (key.contains("DASHBOARD")) {
                    renderState(animate = false)
                    handler.postDelayed(this, 15_000L)
                    return
                }
            }
            handler.postDelayed(this, 1_000L)
        }
    }

    private val mediaProgressTicker = object : Runnable {
        override fun run() {
            val state = coordinator.state
            val live = liveMediaState
            val event = activeMediaEvent()
            val isPlaying = live?.isPlaying ?: event?.isPlaying ?: false
            if (!state.isExpanded || state.expandedActivity != IslandActivityType.MEDIA || !isPlaying) {
                return
            }
            if (!isUserSeekingMedia) {
                updateMediaProgressInPlace()
            }
            handler.postDelayed(this, 500L)
        }
    }

    private val notificationObserver = NotificationEventStore.Observer { update ->
        handler.post { onNotificationUpdate(update) }
    }

    private val settingsListener = NexaSettingsBus.Listener { newSettings ->
        handler.post { onSettingsUpdated(newSettings) }
    }

    private val accessibilityListener = NexaAccessibilityService.ConnectionListener { _ ->
        handler.post { reattachIfWindowTypeChanged() }
    }

    override fun onCreate() {
        super.onCreate()
        keyguardManager = getSystemService(KeyguardManager::class.java)
        settings = NexaPreferences.snapshot(this)
        localTimerSnapshot = LocalTimerStore.load(this)
        NexaPreferences.setOverlayRunning(this, true)

        motionController = IslandMotionController { w, h, radius, bubbleScale, bubbleGap, contentAlpha ->
            applyAnimatedFrame(w, h, radius, bubbleScale, bubbleGap, contentAlpha)
        }

        mediaSessionHelper = MediaSessionHelper(this) { live ->
            handler.post { onLiveMediaStateChanged(live) }
        }

        buildOverlaySkeleton()
        attachOverlayWindow(useAccessibility = NexaAccessibilityService.isConnected())

        NotificationEventStore.addObserver(notificationObserver)
        NexaSettingsBus.addListener(settingsListener)
        NexaAccessibilityService.addConnectionListener(accessibilityListener)

        attachMediaTokenIfPresent()
        val snap = buildActiveSnapshot()
        if (snap.hasNotification && snap.notificationKey != null) {
            coordinator.onIncomingNotification(snap.notificationKey, snap)
            scheduleAutoReturn()
        } else {
            coordinator.syncWith(snap)
        }
        renderState(animate = false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_OPEN_DASHBOARD -> {
                handler.removeCallbacks(autoReturnRunnable)
                coordinator.expandTo(IslandActivityType.DASHBOARD)
                renderState(animate = true, isExpanding = true)
            }
            ACTION_OPEN_STACKED -> {
                handler.removeCallbacks(autoReturnRunnable)
                coordinator.expandTo(IslandActivityType.STACKED)
                renderState(animate = true, isExpanding = true)
            }
            ACTION_OPEN_MEDIA -> {
                handler.removeCallbacks(autoReturnRunnable)
                coordinator.expandTo(IslandActivityType.MEDIA)
                renderState(animate = true, isExpanding = true)
            }
            ACTION_OPEN_TIMER -> {
                handler.removeCallbacks(autoReturnRunnable)
                coordinator.expandTo(IslandActivityType.TIMER)
                renderState(animate = true, isExpanding = true)
            }
            ACTION_START_LOCAL_TIMER -> {
                val durationMs = intent.getLongExtra(EXTRA_TIMER_DURATION_MS, 5 * 60_000L)
                    .coerceAtLeast(10_000L)
                val label = intent.getStringExtra(EXTRA_TIMER_LABEL) ?: "Focus Timer"
                val snap = TimerSnapshot(
                    id = "nexa_local_timer",
                    label = label,
                    countDown = true,
                    totalDurationMs = durationMs,
                    elapsedAnchorMs = SystemClock.elapsedRealtime() + durationMs,
                    isPaused = false
                )
                localTimerSnapshot = snap
                LocalTimerStore.save(this, snap)
                coordinator.syncWith(buildActiveSnapshot())
                renderState(animate = true)
            }
            ACTION_COLLAPSE -> {
                collapseToResting()
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        originCheckDone = false
        windowTopInsetPx = 0
        repositionWindowForCurrentGeometry(force = true)
    }

    // region Window Attachment & Accessibility Upgrade

    private fun buildOverlaySkeleton() {
        val mainBg = GlassDrawableFactory.pillBackground(
            settings.appearance,
            settings.theme,
            dpF(CLASSIC_PILL_HEIGHT_DP / 2f),
            dp(1),
            isIdle = true
        )
        mainPillBackground = mainBg

        val contentSlot = FrameLayout(this)
        mainContentSlot = contentSlot

        val mainPill = FrameLayout(this).apply {
            background = mainBg
            clipToOutline = true
            isClickable = true
            isFocusable = false
            contentDescription = "Nexa Dynamic Island"
            addView(
                contentSlot,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER
                )
            )
            setOnTouchListener(
                IslandGestureDetector(
                    context = this@DynamicIslandOverlayService,
                    onSingleTap = { handlePrimarySingleTap() },
                    onLongPress = { handlePrimaryLongPress() },
                    onSwipe = { dir -> handleSwipe(dir) }
                )
            )
        }
        mainPillContainer = mainPill

        val bubbleBg = GlassDrawableFactory.pillBackground(
            settings.appearance,
            settings.theme,
            dpF(SPLIT_BUBBLE_DP / 2f),
            dp(1),
            isIdle = true
        )
        secondaryBubbleBackground = bubbleBg

        val secSlot = FrameLayout(this)
        secondaryContentSlot = secSlot

        val secBubble = FrameLayout(this).apply {
            background = bubbleBg
            clipToOutline = true
            visibility = View.GONE
            isClickable = true
            isFocusable = false
            contentDescription = "Nexa Secondary Live Activity"
            addView(
                secSlot,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER
                )
            )
            setOnTouchListener(
                IslandGestureDetector(
                    context = this@DynamicIslandOverlayService,
                    onSingleTap = { handleSecondaryTap() },
                    onLongPress = { handleSecondaryLongPress() },
                    onSwipe = { dir -> handleSwipe(dir) }
                )
            )
        }
        secondaryBubbleContainer = secBubble

        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
            addView(
                mainPill,
                LinearLayout.LayoutParams(dp(CLASSIC_IDLE_WIDTH_DP), dp(CLASSIC_PILL_HEIGHT_DP))
            )
            addView(
                secBubble,
                LinearLayout.LayoutParams(dp(SPLIT_BUBBLE_DP), dp(SPLIT_BUBBLE_DP)).apply {
                    marginStart = 0
                }
            )
        }
    }

    private fun attachOverlayWindow(useAccessibility: Boolean) {
        val root = rootContainer ?: return
        val wm = if (useAccessibility) {
            NexaAccessibilityService.instance?.overlayWindowManager()
        } else {
            getSystemService(WindowManager::class.java)
        } ?: return

        val screenWidth = resources.displayMetrics.widthPixels
        val params = WindowManager.LayoutParams(
            dp(CLASSIC_IDLE_WIDTH_DP).coerceAtMost(screenWidth - dp(12)),
            dp(CLASSIC_PILL_HEIGHT_DP),
            CutoutPositionHelper.resolveWindowType(useAccessibility),
            0,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            CutoutPositionHelper.applyOverlayFlags(this)
        }

        activeWindowManager = wm
        usingAccessibilityOverlay = useAccessibility
        windowParams = params
        windowTopInsetPx = 0
        originCheckDone = false
        lastAppliedWinW = -1
        lastAppliedWinH = -1
        lastAppliedWinX = Int.MIN_VALUE
        lastAppliedWinY = Int.MIN_VALUE

        val target = computeTargetGeometry(coordinator.state)
        val anchor = computeAnchorFor(target.heightPx)
        params.width = target.widthPx.coerceAtMost(screenWidth - dp(12))
        params.height = target.heightPx
        params.x = anchor.xOffset
        params.y = anchor.y

        val added = runCatching { wm.addView(root, params) }.isSuccess
        if (!added) {
            if (useAccessibility) {
                // Graceful fallback if accessibility token is temporarily stale
                attachOverlayWindow(useAccessibility = false)
            } else {
                NexaPreferences.setOverlayRunning(this, false)
                stopSelf()
            }
            return
        }

        lastAppliedWinW = params.width
        lastAppliedWinH = params.height
        lastAppliedWinX = params.x
        lastAppliedWinY = params.y

        // One-shot post-attach check to detect if HyperOS shifted TYPE_APPLICATION_OVERLAY
        // downward by the status bar height, and compensate automatically.
        root.post { verifyWindowOriginOnce() }
    }

    private fun reattachIfWindowTypeChanged() {
        val wantAccessibility = NexaAccessibilityService.isConnected()
        if (wantAccessibility == usingAccessibilityOverlay && activeWindowManager != null) return
        val root = rootContainer ?: return
        val oldWm = activeWindowManager
        motionController.cancel()
        runCatching { oldWm?.removeViewImmediate(root) }
            .onFailure { runCatching { oldWm?.removeView(root) } }
        activeWindowManager = null
        attachOverlayWindow(useAccessibility = wantAccessibility)
        repositionWindowForCurrentGeometry(force = true)
    }

    private fun verifyWindowOriginOnce() {
        if (originCheckDone) return
        val root = rootContainer ?: return
        val params = windowParams ?: return
        if (!root.isAttachedToWindow) return
        originCheckDone = true

        val loc = IntArray(2)
        root.getLocationOnScreen(loc)
        val actualShift = loc[1] - params.y
        if (abs(actualShift) > 1) {
            windowTopInsetPx = actualShift
            repositionWindowForCurrentGeometry(force = true)
        }
    }

    private fun computeAnchorFor(currentHeightPx: Int): AnchorPosition {
        val wm = activeWindowManager
        val root = rootContainer
        val cutout = CutoutPositionHelper.resolveCutoutMetrics(this, wm, root)
        val statusBarH = CutoutPositionHelper.resolveStatusBarHeightPx(this, wm)
        // Always anchor top edge based on compact pill center so expansion grows downward
        // smoothly out of the camera cutout instead of jumping upward.
        val compactH = dp(compactPillHeightDp())
        val baseAnchor = CutoutPositionHelper.computeAnchor(
            screenWidthPx = resources.displayMetrics.widthPixels,
            density = resources.displayMetrics.density,
            cutout = cutout,
            statusBarHeightPx = statusBarH,
            pillHeightPx = compactH,
            userOffsetXDp = settings.offsetXDp,
            userOffsetYDp = settings.offsetYDp,
            windowTopInsetPx = windowTopInsetPx
        )
        // Keep expanded top aligned with compact top (with tiny breathing room only if requested)
        val minTop = -windowTopInsetPx
        return AnchorPosition(
            xOffset = baseAnchor.xOffset,
            y = baseAnchor.y.coerceAtLeast(minTop)
        )
    }

    private fun applyWindowBounds(widthPx: Int, heightPx: Int, force: Boolean = false) {
        val root = rootContainer ?: return
        val params = windowParams ?: return
        val wm = activeWindowManager ?: return
        if (!root.isAttachedToWindow) return

        val screenWidth = resources.displayMetrics.widthPixels
        val clampedW = widthPx.coerceIn(dp(80), screenWidth - dp(12))
        val clampedH = heightPx.coerceAtLeast(dp(28))
        val anchor = computeAnchorFor(clampedH)

        if (!force &&
            clampedW == lastAppliedWinW &&
            clampedH == lastAppliedWinH &&
            anchor.xOffset == lastAppliedWinX &&
            anchor.y == lastAppliedWinY
        ) {
            return
        }

        params.width = clampedW
        params.height = clampedH
        params.x = anchor.xOffset
        params.y = anchor.y
        lastAppliedWinW = clampedW
        lastAppliedWinH = clampedH
        lastAppliedWinX = anchor.xOffset
        lastAppliedWinY = anchor.y
        runCatching { wm.updateViewLayout(root, params) }
    }

    private fun repositionWindowForCurrentGeometry(force: Boolean) {
        val target = computeTargetGeometry(coordinator.state)
        val totalW = target.widthPx + if (target.bubbleVisible) target.bubbleSizePx + target.bubbleGapPx else 0
        applyWindowBounds(totalW, target.heightPx, force = force)
    }

    // endregion

    // region Event Handling & State Coordination

    private fun onSettingsUpdated(newSettings: NexaSettingsSnapshot) {
        val offsetChanged = newSettings.offsetXDp != settings.offsetXDp ||
            newSettings.offsetYDp != settings.offsetYDp
        val appearanceChanged = newSettings.appearance != settings.appearance
        settings = newSettings

        if (offsetChanged || appearanceChanged) {
            repositionWindowForCurrentGeometry(force = true)
        }
        renderState(animate = appearanceChanged && settings.animationsEnabled, forceRebuild = true)
    }

    private fun onNotificationUpdate(update: NotificationUpdate) {
        attachMediaTokenIfPresent()
        val snap = buildActiveSnapshot()

        when (update.change) {
            NotificationChange.POSTED -> {
                when (update.event.kind) {
                    NotificationKind.STANDARD, NotificationKind.PROGRESS -> {
                        coordinator.onIncomingNotification(update.event.key, snap)
                        renderState(animate = true)
                        if (!coordinator.state.isExpanded) {
                            scheduleAutoReturn()
                        }
                    }
                    NotificationKind.TIMER -> {
                        coordinator.syncWith(snap)
                        renderState(animate = true)
                    }
                    NotificationKind.MEDIA -> {
                        coordinator.syncWith(snap)
                        renderState(animate = true)
                    }
                }
            }
            NotificationChange.REMOVED -> {
                if (update.event.key == coordinator.state.activeNotificationKey) {
                    handler.removeCallbacks(autoReturnRunnable)
                    coordinator.onNotificationTimeoutOrDismiss(snap)
                } else {
                    coordinator.syncWith(snap)
                }
                renderState(animate = true)
            }
        }
    }

    private fun onLiveMediaStateChanged(live: LiveMediaState) {
        liveMediaState = live
        val snap = buildActiveSnapshot()
        coordinator.syncWith(snap)

        // Update expanded/compact media metadata in-place if already showing media
        val state = coordinator.state
        val showingMedia = state.primary == IslandActivityType.MEDIA ||
            state.expandedActivity == IslandActivityType.MEDIA
        if (showingMedia && activeMediaPlayBtn != null) {
            activeMediaTitleView?.text = live.title ?: activeMediaEvent()?.title ?: "Sedang Diputar"
            activeMediaArtistView?.text = live.artist ?: activeMediaEvent()?.mediaArtist ?: ""
            live.albumArt?.let { art ->
                activeMediaArtView?.setImageBitmap(art)
            }
            activeMediaPlayBtn?.setImageResource(if (live.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            configureWaveform(activeMediaEqView, live.isPlaying)
            configureWaveform(activeSecondaryEqView, live.isPlaying)
            updateMediaProgressInPlace()
            restartTickersIfNeeded()
        } else {
            renderState(animate = true)
        }
    }

    private fun attachMediaTokenIfPresent() {
        val mediaEvent = activeMediaEvent()
        val token = mediaEvent?.mediaToken
        if (token != null) {
            mediaSessionHelper.attach(token)
        } else {
            mediaSessionHelper.detach()
            liveMediaState = null
        }
    }

    private fun buildActiveSnapshot(): ActiveActivitiesSnapshot {
        val standard = NotificationEventStore.latestStandard()
        val media = activeMediaEvent()
        val mediaPlaying = liveMediaState?.isPlaying ?: media?.isPlaying ?: false
        val timerEvent = activeTimerEvent()
        val localTimer = localTimerSnapshot
        val hasTimer = timerEvent != null || localTimer != null
        val timerRunning = when {
            timerEvent != null -> !timerEvent.timerIsPaused
            localTimer != null -> !localTimer.isPaused
            else -> false
        }
        return ActiveActivitiesSnapshot(
            hasNotification = standard != null,
            notificationKey = standard?.key,
            hasMedia = media != null,
            isMediaPlaying = mediaPlaying,
            hasTimer = hasTimer,
            isTimerRunning = timerRunning
        )
    }

    private fun activeMediaEvent(): NotificationEvent? =
        NotificationEventStore.latestOfKind(NotificationKind.MEDIA)

    private fun activeTimerEvent(): NotificationEvent? =
        NotificationEventStore.latestOfKind(NotificationKind.TIMER)

    private fun activeStandardEvent(): NotificationEvent? {
        val key = coordinator.state.activeNotificationKey
        if (key != null) {
            NotificationEventStore.activeSnapshot().firstOrNull { it.key == key }?.let { return it }
        }
        return NotificationEventStore.latestStandard()
    }

    private fun handlePrimarySingleTap() {
        val snap = buildActiveSnapshot()
        val prevExpanded = coordinator.state.isExpanded
        when (val effect = coordinator.onPrimarySingleTap(settings.tapToExpand, snap)) {
            is InteractionEffect.OpenActivity -> {
                val targetIntent = when (effect.type) {
                    IslandActivityType.NOTIF -> activeStandardEvent()?.contentIntent
                    IslandActivityType.MEDIA -> activeMediaEvent()?.contentIntent
                    IslandActivityType.TIMER -> activeTimerEvent()?.contentIntent
                    else -> null
                }
                if (targetIntent != null) {
                    runCatching { targetIntent.send() }
                    if (effect.type == IslandActivityType.NOTIF) {
                        collapseToResting()
                    }
                } else {
                    // Fallback: expand smoothly when no PendingIntent exists
                    coordinator.expandTo(effect.type)
                    renderState(animate = true, isExpanding = true)
                }
            }
            is InteractionEffect.ExpandActivity -> {
                handler.removeCallbacks(autoReturnRunnable)
                renderState(animate = true, isExpanding = !prevExpanded)
            }
            is InteractionEffect.Collapse -> {
                renderState(animate = true, isCollapsing = prevExpanded)
            }
            is InteractionEffect.StateChanged -> {
                renderState(animate = true)
            }
            InteractionEffect.None -> Unit
        }
    }

    private fun handlePrimaryLongPress() {
        handler.removeCallbacks(autoReturnRunnable)
        val snap = buildActiveSnapshot()
        val wasExpanded = coordinator.state.isExpanded
        val effect = coordinator.onLongPress(snap)
        when (effect) {
            is InteractionEffect.ExpandActivity -> renderState(animate = true, isExpanding = !wasExpanded)
            is InteractionEffect.Collapse -> renderState(animate = true, isCollapsing = wasExpanded)
            else -> Unit
        }
    }

    private fun handleSecondaryTap() {
        handler.removeCallbacks(autoReturnRunnable)
        val snap = buildActiveSnapshot()
        when (coordinator.onSecondaryTap(settings.tapToExpand, snap)) {
            is InteractionEffect.ExpandActivity -> renderState(animate = true, isExpanding = true)
            is InteractionEffect.StateChanged -> renderState(animate = true)
            else -> Unit
        }
    }

    private fun handleSecondaryLongPress() {
        handler.removeCallbacks(autoReturnRunnable)
        coordinator.onSecondaryLongPress()
        renderState(animate = true, isExpanding = true)
    }

    private fun handleSwipe(direction: SwipeDirection) {
        val snap = buildActiveSnapshot()
        val wasExpanded = coordinator.state.isExpanded
        when (coordinator.onSwipe(direction, snap)) {
            is InteractionEffect.Collapse -> renderState(animate = true, isCollapsing = wasExpanded)
            is InteractionEffect.StateChanged -> {
                if (coordinator.state.primary != IslandActivityType.NOTIF) {
                    handler.removeCallbacks(autoReturnRunnable)
                }
                renderState(animate = true)
            }
            else -> Unit
        }
    }

    private fun collapseToResting() {
        handler.removeCallbacks(autoReturnRunnable)
        val snap = buildActiveSnapshot()
        val wasExpanded = coordinator.state.isExpanded
        coordinator.collapse(snap)
        renderState(animate = true, isCollapsing = wasExpanded)
    }

    private fun scheduleAutoReturn() {
        handler.removeCallbacks(autoReturnRunnable)
        handler.postDelayed(autoReturnRunnable, NexaPreferences.getAutoHideMs(this))
    }

    private fun restartTickersIfNeeded() {
        handler.removeCallbacks(timerTicker)
        handler.removeCallbacks(mediaProgressTicker)
        val state = coordinator.state
        if (state.primary == IslandActivityType.TIMER ||
            state.expandedActivity == IslandActivityType.TIMER
        ) {
            handler.postDelayed(timerTicker, 1_000L)
        } else if (state.expandedActivity == IslandActivityType.DASHBOARD) {
            handler.postDelayed(timerTicker, 15_000L)
        }
        val mediaPlaying = liveMediaState?.isPlaying ?: activeMediaEvent()?.isPlaying ?: false
        if (state.isExpanded && state.expandedActivity == IslandActivityType.MEDIA && mediaPlaying) {
            handler.postDelayed(mediaProgressTicker, 500L)
        }
    }

    // endregion

    // region Geometry & Spring Rendering

    private fun compactPillHeightDp(): Int =
        if (settings.appearance == IslandAppearance.CLASSIC_ISLAND) CLASSIC_PILL_HEIGHT_DP else NEXA_PILL_HEIGHT_DP

    private fun computeTargetGeometry(state: IslandState): PillGeometry {
        val isClassic = settings.appearance == IslandAppearance.CLASSIC_ISLAND
        val screenWidthDp = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        val maxCompactW = (screenWidthDp - 24).coerceAtMost(if (isClassic) 308 else 328)
        val maxExpandedW = (screenWidthDp - 20).coerceAtMost(348)
        val bubbleSizePx = dp(SPLIT_BUBBLE_DP)
        val bubbleGapPx = dp(SPLIT_GAP_DP)
        val hasBubble = state.isSplit && state.secondary != null

        if (state.isExpanded) {
            val panelHeightDp = when (state.expandedActivity) {
                IslandActivityType.MEDIA -> 178
                IslandActivityType.TIMER -> 148
                IslandActivityType.NOTIF -> 144
                IslandActivityType.DASHBOARD -> 262
                IslandActivityType.STACKED -> {
                    val count = NotificationEventStore.activeSnapshot()
                        .count { it.kind == NotificationKind.STANDARD || it.kind == NotificationKind.PROGRESS }
                    when {
                        count == 0 -> 132
                        count == 1 -> 176
                        count == 2 -> 236
                        else -> 296
                    }
                }
                else -> 240
            }
            val radius = dpF(if (isClassic) 38f else 28f)
            return PillGeometry(
                widthPx = dp(maxExpandedW),
                heightPx = dp(panelHeightDp),
                cornerRadiusPx = radius,
                bubbleVisible = false
            )
        }

        val baseH = dp(compactPillHeightDp())
        val baseW = when (state.primary) {
            IslandActivityType.IDLE -> dp(if (isClassic) CLASSIC_IDLE_WIDTH_DP else NEXA_IDLE_WIDTH_DP)
            IslandActivityType.NOTIF -> dp(if (hasBubble) maxCompactW - 44 else maxCompactW.coerceAtMost(292))
            IslandActivityType.MEDIA -> dp(
                when {
                    isClassic && hasBubble -> 178
                    isClassic -> 206
                    hasBubble -> 228
                    else -> 264
                }
            )
            IslandActivityType.TIMER -> dp(
                when {
                    isClassic && hasBubble -> 158
                    isClassic -> 182
                    hasBubble -> 196
                    else -> 220
                }
            )
            else -> dp(CLASSIC_IDLE_WIDTH_DP)
        }

        return PillGeometry(
            widthPx = baseW,
            heightPx = baseH,
            cornerRadiusPx = baseH / 2f,
            bubbleVisible = hasBubble,
            bubbleSizePx = bubbleSizePx,
            bubbleGapPx = bubbleGapPx
        )
    }

    private fun applyAnimatedFrame(
        widthPx: Float,
        heightPx: Float,
        cornerRadiusPx: Float,
        bubbleScale: Float,
        bubbleGapPx: Float,
        contentAlpha: Float
    ) {
        val pill = mainPillContainer ?: return
        val pillLp = pill.layoutParams as? LinearLayout.LayoutParams ?: return
        pillLp.width = widthPx.toInt().coerceAtLeast(dp(40))
        pillLp.height = heightPx.toInt().coerceAtLeast(dp(24))
        pill.layoutParams = pillLp
        mainPillBackground?.cornerRadius = cornerRadiusPx
        pill.applyCapsuleOutline(cornerRadiusPx)

        val sec = secondaryBubbleContainer
        if (sec != null) {
            val visible = bubbleScale > 0.02f
            sec.visibility = if (visible) View.VISIBLE else View.GONE
            if (visible) {
                val lp = sec.layoutParams as? LinearLayout.LayoutParams
                if (lp != null) {
                    val size = dp(SPLIT_BUBBLE_DP)
                    lp.width = size
                    lp.height = size
                    lp.marginStart = bubbleGapPx.toInt().coerceAtLeast(0)
                    sec.layoutParams = lp
                }
                sec.scaleX = bubbleScale
                sec.scaleY = bubbleScale
                sec.alpha = bubbleScale.coerceIn(0f, 1f)
                secondaryBubbleBackground?.cornerRadius = dpF(SPLIT_BUBBLE_DP / 2f)
            }
        }

        mainContentSlot?.alpha = contentAlpha
    }

    private fun renderState(
        animate: Boolean,
        isExpanding: Boolean = false,
        isCollapsing: Boolean = false,
        forceRebuild: Boolean = false
    ) {
        val state = coordinator.state
        val isClassic = settings.appearance == IslandAppearance.CLASSIC_ISLAND
        val target = computeTargetGeometry(state)

        // Compute content identity key so unchanged metadata never flickers
        val eventKey = when (state.expandedActivity ?: state.primary) {
            IslandActivityType.NOTIF -> activeStandardEvent()?.let { "${it.key}:${it.text}:${it.messageCount}" }
            IslandActivityType.MEDIA -> activeMediaEvent()?.let { "${it.key}:${liveMediaState?.title ?: it.title}:${liveMediaState?.isPlaying ?: it.isPlaying}" }
            IslandActivityType.TIMER -> activeTimerEvent()?.let { "${it.key}:${it.timerIsPaused}" }
                ?: localTimerSnapshot?.let { "local:${it.isPaused}:${it.totalDurationMs}" }
            IslandActivityType.STACKED -> NotificationEventStore.activeSnapshot().joinToString(",") { "${it.key}:${it.progressPercent}" }
            else -> ""
        }
        val isRedacted = isDeviceLocked() && settings.hideSensitiveOnLockScreen
        val renderedKey = "${settings.appearance.id}|${settings.theme.id}|${settings.showIdleIcon}|$state|$eventKey|$isRedacted"

        val needsContentSwap = forceRebuild || renderedKey != currentRenderedKey
        if (needsContentSwap) {
            currentRenderedKey = renderedKey
            updateContainerChrome(state, isClassic, target.cornerRadiusPx)
            clearInPlaceRefs()
            populateMainContent(state, isClassic, isRedacted)
            populateSecondaryContent(state, isClassic)
        }

        val targetTotalW = target.widthPx + if (target.bubbleVisible) target.bubbleSizePx + target.bubbleGapPx else 0
        val currentWinW = lastAppliedWinW.coerceAtLeast(targetTotalW)
        val currentWinH = lastAppliedWinH.coerceAtLeast(target.heightPx)

        motionController.animateTo(
            target = target,
            animationsEnabled = animate && settings.animationsEnabled,
            isExpanding = isExpanding,
            isCollapsing = isCollapsing,
            onStart = {
                // Expand window bounds BEFORE spring animation so frames never clip or IPC-thrash
                val maxW = maxOf(currentWinW, targetTotalW)
                val maxH = maxOf(currentWinH, target.heightPx)
                applyWindowBounds(maxW, maxH)
            },
            onEnd = {
                // Shrink window bounds tightly AFTER settling so outside touches pass through
                applyWindowBounds(targetTotalW, target.heightPx)
            }
        )

        restartTickersIfNeeded()
    }

    private fun updateContainerChrome(state: IslandState, isClassic: Boolean, radiusPx: Float) {
        val mainBg = if (state.isExpanded) {
            GlassDrawableFactory.panelBackground(settings.appearance, settings.theme, radiusPx, dp(1))
        } else {
            GlassDrawableFactory.pillBackground(
                settings.appearance,
                settings.theme,
                radiusPx,
                dp(1),
                isIdle = state.primary == IslandActivityType.IDLE
            )
        }
        mainPillBackground = mainBg
        mainPillContainer?.background = mainBg
        mainPillContainer?.applyCapsuleOutline(radiusPx)

        val secBg = if (isClassic) {
            GlassDrawableFactory.classicCircle(Color.BLACK)
        } else {
            GlassDrawableFactory.circleButton(
                Color.argb(240, 12, 16, 32),
                GlassDrawableFactory.withAlpha(settings.theme.glassBorderInt, 145),
                dp(1)
            )
        }
        secondaryBubbleBackground = secBg
        secondaryBubbleContainer?.background = secBg
        secondaryBubbleContainer?.applyCapsuleOutline(dpF(SPLIT_BUBBLE_DP / 2f))
    }

    private fun clearInPlaceRefs() {
        activeTimerTextView = null
        activeTimerRingView = null
        activeMediaSeekBar = null
        activeMediaElapsedView = null
        activeMediaRemainingView = null
        activeMediaEqView = null
        activeSecondaryEqView = null
        activeMediaPlayBtn = null
        activeMediaTitleView = null
        activeMediaArtistView = null
        activeMediaArtView = null
        isUserSeekingMedia = false
    }

    private fun populateMainContent(state: IslandState, isClassic: Boolean, isRedacted: Boolean) {
        val slot = mainContentSlot ?: return
        slot.removeAllViews()

        val view = when {
            state.isExpanded -> when (state.expandedActivity) {
                IslandActivityType.MEDIA -> buildExpandedMediaPanel(isClassic)
                IslandActivityType.TIMER -> buildExpandedTimerPanel(isClassic)
                IslandActivityType.NOTIF -> buildExpandedNotifPanel(isClassic, isRedacted)
                IslandActivityType.DASHBOARD -> buildDashboardPanel(isClassic)
                IslandActivityType.STACKED -> buildStackedNotificationsPanel(isClassic, isRedacted)
                else -> buildDashboardPanel(isClassic)
            }
            else -> when (state.primary) {
                IslandActivityType.IDLE -> buildIdleContent(isClassic)
                IslandActivityType.NOTIF -> buildCompactNotifContent(isClassic, isRedacted)
                IslandActivityType.MEDIA -> buildCompactMediaContent(isClassic)
                IslandActivityType.TIMER -> buildCompactTimerContent(isClassic)
                else -> buildIdleContent(isClassic)
            }
        }

        slot.addView(
            view,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        )
    }

    private fun populateSecondaryContent(state: IslandState, isClassic: Boolean) {
        val slot = secondaryContentSlot ?: return
        slot.removeAllViews()
        val secondary = state.secondary ?: return
        if (state.isExpanded) return

        val view = when (secondary) {
            IslandActivityType.TIMER -> ImageView(this).apply {
                setImageResource(R.drawable.ic_timer)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            IslandActivityType.MEDIA -> {
                val event = activeMediaEvent()
                val art = liveMediaState?.albumArt ?: event?.mediaAlbumArt
                if (art != null) {
                    ImageView(this).apply {
                        setImageBitmap(art)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setPadding(dp(5), dp(5), dp(5), dp(5))
                        applyCapsuleOutline(dpF(SPLIT_BUBBLE_DP / 2f))
                    }
                } else {
                    EqualizerView(this).apply {
                        val isPlaying = liveMediaState?.isPlaying ?: event?.isPlaying ?: false
                        val startC = if (isClassic) Color.WHITE else settings.theme.accentStartInt
                        val endC = if (isClassic) Color.parseColor("#D1D5DB") else settings.theme.accentEndInt
                        configure(startC, endC, isPlaying, settings.animationsEnabled)
                        activeSecondaryEqView = this
                        setPadding(dp(7), dp(9), dp(7), dp(9))
                    }
                }
            }
            else -> ImageView(this).apply {
                setImageResource(R.drawable.ic_nexa_sparkle)
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
        }

        slot.addView(
            view,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        )
    }

    // endregion

    // region Compact Content Views

    private fun buildIdleContent(isClassic: Boolean): View {
        val frame = FrameLayout(this)
        // In Classic Island mode, pure black capsule blends with camera punch-hole
        // with minimal/no decoration unless user explicitly keeps idle icon enabled in Nexa Glass.
        if (!isClassic && settings.showIdleIcon) {
            frame.addView(
                ImageView(this).apply {
                    setImageResource(R.drawable.ic_nexa_sparkle)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                },
                FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
            )
        }
        return frame
    }

    private fun buildCompactNotifContent(isClassic: Boolean, isRedacted: Boolean): View {
        val event = activeStandardEvent() ?: return buildIdleContent(isClassic)
        val appLabel = AppIconCache.loadLabel(this, event.packageName)
        val redact = NotificationPrivacyHelper.shouldRedactContent(
            event.visibility,
            isDeviceLocked(),
            settings.hideSensitiveOnLockScreen
        ) && isRedacted

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(4), dp(9), dp(4))
        }

        val icon = ImageView(this).apply {
            val d = AppIconCache.load(this@DynamicIslandOverlayService, event.packageName)
            if (d != null) setImageDrawable(d) else setImageResource(R.drawable.ic_chat_badge)
            scaleType = ImageView.ScaleType.FIT_CENTER
            applyCapsuleOutline(dpF(7f))
        }
        row.addView(icon, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) })

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = NotificationPrivacyHelper.safeTitle(event, redact, appLabel)
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(TextView(this).apply {
            text = NotificationPrivacyHelper.safeBody(event, redact)
            setTextColor(if (isClassic) Color.argb(185, 255, 255, 255) else settings.theme.whiteMutedInt)
            textSize = 9.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(6)
        })

        if (isClassic) {
            row.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_chevron_right)
                alpha = 0.65f
            }, LinearLayout.LayoutParams(dp(12), dp(12)))
        } else {
            val badgeCount = maxOf(event.messageCount, NotificationEventStore.countForPackage(event.packageName))
            val badge = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = GlassDrawableFactory.badgePill(settings.theme, dpF(12f))
                setPadding(dp(6), dp(2), dp(4), dp(2))
            }
            badge.addView(TextView(this).apply {
                text = badgeCount.toString()
                setTextColor(Color.WHITE)
                textSize = 9.5f
                typeface = Typeface.DEFAULT_BOLD
            })
            badge.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_chevron_right)
            }, LinearLayout.LayoutParams(dp(10), dp(10)))
            row.addView(badge)
        }
        return row
    }

    private fun buildCompactMediaContent(isClassic: Boolean): View {
        val event = activeMediaEvent() ?: return buildIdleContent(isClassic)
        val live = liveMediaState
        val isPlaying = live?.isPlaying ?: event.isPlaying
        val art = live?.albumArt ?: event.mediaAlbumArt
        val title = live?.title ?: event.title ?: "Sedang Diputar"
        val artist = live?.artist ?: event.mediaArtist ?: event.text ?: ""

        if (isClassic) {
            // Authentic iPhone Dynamic Island compact music pill:
            // album art left, blank camera space center, animated playback waveform right
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(7), dp(4), dp(9), dp(4))
            }
            val artView = ImageView(this).apply {
                if (art != null) {
                    setImageBitmap(art)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                } else {
                    val icon = AppIconCache.load(this@DynamicIslandOverlayService, event.packageName)
                    if (icon != null) setImageDrawable(icon) else setImageResource(R.drawable.ic_music)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                applyCapsuleOutline(dpF(6f))
                activeMediaArtView = this
            }
            row.addView(artView, LinearLayout.LayoutParams(dp(22), dp(22)))

            // Center spacer clearing the physical punch-hole camera cutout
            row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

            val eq = EqualizerView(this).apply {
                configure(Color.parseColor("#E5E7EB"), Color.WHITE, isPlaying, settings.animationsEnabled)
                activeMediaEqView = this
            }
            row.addView(eq, LinearLayout.LayoutParams(dp(22), dp(14)))
            return row
        }

        // Nexa Glass compact media pill (preserves original title/artist/eq/play button)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(4), dp(7), dp(4))
        }
        val iconView = ImageView(this).apply {
            if (art != null) {
                setImageBitmap(art)
                scaleType = ImageView.ScaleType.CENTER_CROP
            } else {
                val icon = AppIconCache.load(this@DynamicIslandOverlayService, event.packageName)
                if (icon != null) setImageDrawable(icon) else setImageResource(R.drawable.ic_music)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            applyCapsuleOutline(dpF(7f))
            activeMediaArtView = this
        }
        row.addView(iconView, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) })

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            activeMediaTitleView = this
        })
        col.addView(TextView(this).apply {
            text = artist
            setTextColor(settings.theme.whiteMutedInt)
            textSize = 9.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            activeMediaArtistView = this
        })
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(6)
        })

        val eq = EqualizerView(this).apply {
            configure(settings.theme.accentStartInt, settings.theme.accentEndInt, isPlaying, settings.animationsEnabled)
            activeMediaEqView = this
        }
        row.addView(eq, LinearLayout.LayoutParams(dp(22), dp(16)).apply { marginEnd = dp(6) })

        val playBtn = ImageView(this).apply {
            setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = GlassDrawableFactory.circleButton(
                Color.argb(60, 255, 255, 255),
                GlassDrawableFactory.withAlpha(Color.WHITE, 90),
                dp(1)
            )
            setOnClickListener { triggerMediaPlayPause() }
            activeMediaPlayBtn = this
        }
        row.addView(playBtn, LinearLayout.LayoutParams(dp(24), dp(24)))
        return row
    }

    private fun buildCompactTimerContent(isClassic: Boolean): View {
        val timerText = formatActiveTimer() ?: return buildIdleContent(isClassic)
        val amber = Color.parseColor("#FF9F0A")

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }

        val badge = FrameLayout(this).apply {
            background = GlassDrawableFactory.circleButton(
                Color.argb(55, 255, 159, 10),
                if (isClassic) Color.TRANSPARENT else Color.argb(140, 255, 179, 71),
                if (isClassic) 0 else dp(1)
            )
        }
        badge.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_timer)
        }, FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
        row.addView(badge, LinearLayout.LayoutParams(dp(22), dp(22)))

        // Spacer around camera cutout
        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        val tv = TextView(this).apply {
            text = timerText
            setTextColor(amber)
            textSize = 13f
            fontFeatureSettings = "tnum"
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            activeTimerTextView = this
        }
        row.addView(tv)

        if (!isClassic) {
            val event = activeTimerEvent()
            val pauseBtn = ImageView(this).apply {
                val isPaused = event?.timerIsPaused ?: localTimerSnapshot?.isPaused ?: false
                setImageResource(if (isPaused) R.drawable.ic_play else R.drawable.ic_pause)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                background = GlassDrawableFactory.circleButton(
                    Color.argb(55, 255, 255, 255),
                    GlassDrawableFactory.withAlpha(Color.WHITE, 90),
                    dp(1)
                )
                setOnClickListener { triggerTimerPauseResume() }
            }
            row.addView(pauseBtn, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(8) })
        }
        return row
    }

    // endregion

    // region Expanded Activity Panels

    private fun buildExpandedMediaPanel(isClassic: Boolean): View {
        val event = activeMediaEvent()
        val live = liveMediaState
        val isPlaying = live?.isPlaying ?: event?.isPlaying ?: false
        val art = live?.albumArt ?: event?.mediaAlbumArt
        val title = live?.title ?: event?.title ?: "Tidak ada media aktif"
        val artist = live?.artist ?: event?.mediaArtist ?: event?.text ?: ""
        val durationMs = live?.durationMs ?: event?.mediaDurationMs ?: 0L
        val posMs = live?.currentPositionMs() ?: event?.mediaPositionMs ?: 0L
        val canSeek = live?.canSeek ?: false

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }

        // Top row: album art + title/artist + waveform + collapse
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val artView = ImageView(this).apply {
            if (art != null) {
                setImageBitmap(art)
                scaleType = ImageView.ScaleType.CENTER_CROP
            } else if (event != null) {
                val icon = AppIconCache.load(this@DynamicIslandOverlayService, event.packageName)
                if (icon != null) setImageDrawable(icon) else setImageResource(R.drawable.ic_music)
                scaleType = ImageView.ScaleType.FIT_CENTER
            } else {
                setImageResource(R.drawable.ic_music)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            background = GlassDrawableFactory.classicSurface(dpF(14f), 26)
            applyCapsuleOutline(dpF(14f))
            setOnClickListener {
                event?.contentIntent?.let { pi ->
                    runCatching { pi.send() }
                    collapseToResting()
                }
            }
            activeMediaArtView = this
        }
        topRow.addView(artView, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) })

        val metaCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        metaCol.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            activeMediaTitleView = this
        })
        metaCol.addView(TextView(this).apply {
            text = artist
            setTextColor(Color.argb(178, 255, 255, 255))
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            activeMediaArtistView = this
        })
        topRow.addView(metaCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(10)
        })

        val eq = EqualizerView(this).apply {
            val startC = if (isClassic) Color.WHITE else settings.theme.accentStartInt
            val endC = if (isClassic) Color.parseColor("#D1D5DB") else settings.theme.accentEndInt
            configure(startC, endC, isPlaying, settings.animationsEnabled)
            activeMediaEqView = this
        }
        topRow.addView(eq, LinearLayout.LayoutParams(dp(26), dp(18)).apply { marginEnd = dp(8) })

        topRow.addView(buildCloseCircle(isClassic), LinearLayout.LayoutParams(dp(26), dp(26)))
        panel.addView(topRow)

        // Progress bar + elapsed/remaining timestamps
        val progressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(8))
        }

        val elapsedView = TextView(this).apply {
            text = if (durationMs > 0L) MonotonicTimerCalculator.formatDuration(posMs) else "--:--"
            setTextColor(Color.argb(165, 255, 255, 255))
            textSize = 10f
            fontFeatureSettings = "tnum"
            activeMediaElapsedView = this
        }
        progressRow.addView(elapsedView, LinearLayout.LayoutParams(dp(38), LinearLayout.LayoutParams.WRAP_CONTENT))

        val seek = SeekBar(this).apply {
            max = 1000
            progress = if (durationMs > 0L) ((posMs * 1000L) / durationMs).toInt().coerceIn(0, 1000) else 0
            isEnabled = canSeek && durationMs > 0L
            progressTintList = android.content.res.ColorStateList.valueOf(
                if (isClassic) Color.WHITE else settings.theme.glowInt
            )
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(65, 255, 255, 255))
            thumbTintList = android.content.res.ColorStateList.valueOf(
                if (canSeek && durationMs > 0L) Color.WHITE else Color.TRANSPARENT
            )
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser && durationMs > 0L) {
                        val targetMs = (value.toLong() * durationMs) / 1000L
                        activeMediaElapsedView?.text = MonotonicTimerCalculator.formatDuration(targetMs)
                        activeMediaRemainingView?.text = "-${MonotonicTimerCalculator.formatDuration((durationMs - targetMs).coerceAtLeast(0L))}"
                    }
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {
                    isUserSeekingMedia = true
                }

                override fun onStopTrackingTouch(sb: SeekBar?) {
                    isUserSeekingMedia = false
                    if (durationMs > 0L && sb != null) {
                        val targetMs = (sb.progress.toLong() * durationMs) / 1000L
                        mediaSessionHelper.seekTo(targetMs)
                    }
                }
            })
            activeMediaSeekBar = this
        }
        progressRow.addView(seek, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val remView = TextView(this).apply {
            text = if (durationMs > 0L) "-${MonotonicTimerCalculator.formatDuration((durationMs - posMs).coerceAtLeast(0L))}" else "--:--"
            setTextColor(Color.argb(165, 255, 255, 255))
            textSize = 10f
            fontFeatureSettings = "tnum"
            gravity = Gravity.END
            activeMediaRemainingView = this
        }
        progressRow.addView(remView, LinearLayout.LayoutParams(dp(42), LinearLayout.LayoutParams.WRAP_CONTENT))
        panel.addView(progressRow)

        // Transport controls: Prev / Play-Pause / Next
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }

        val prevBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_skip_prev)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            alpha = if (live?.canSkipPrev == true || event?.previousActionIntent != null) 1f else 0.45f
            setOnClickListener { triggerMediaSkipPrevious() }
        }
        val playPauseBtn = ImageView(this).apply {
            setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            setPadding(dp(11), dp(11), dp(11), dp(11))
            background = GlassDrawableFactory.circleButton(
                if (isClassic) Color.argb(48, 255, 255, 255) else GlassDrawableFactory.withAlpha(settings.theme.accentStartInt, 180),
                if (isClassic) Color.TRANSPARENT else GlassDrawableFactory.withAlpha(Color.WHITE, 120),
                if (isClassic) 0 else dp(1)
            )
            setOnClickListener { triggerMediaPlayPause() }
            activeMediaPlayBtn = this
        }
        val nextBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_skip_next)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            alpha = if (live?.canSkipNext == true || event?.nextActionIntent != null) 1f else 0.45f
            setOnClickListener { triggerMediaSkipNext() }
        }

        controls.addView(prevBtn, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(18) })
        controls.addView(playPauseBtn, LinearLayout.LayoutParams(dp(46), dp(46)))
        controls.addView(nextBtn, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(18) })
        panel.addView(controls)

        return panel
    }

    private fun buildExpandedTimerPanel(isClassic: Boolean): View {
        val amber = Color.parseColor("#FF9F0A")
        val timerText = formatActiveTimer() ?: "00:00"
        val isPaused = activeTimerEvent()?.timerIsPaused ?: localTimerSnapshot?.isPaused ?: false
        val progressFraction = computeActiveTimerProgress()

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Progress ring with timer icon inside
        val ringWrap = FrameLayout(this)
        val ring = ProgressRingView(this).apply {
            setProgressFraction(if (progressFraction >= 0f) progressFraction else 1f, amber, 3.2f)
            activeTimerRingView = this
        }
        ringWrap.addView(ring, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER))
        ringWrap.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_timer)
        }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        topRow.addView(ringWrap, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) })

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = activeTimerEvent()?.title ?: localTimerSnapshot?.label ?: "Timer"
            setTextColor(Color.argb(180, 255, 255, 255))
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(TextView(this).apply {
            text = timerText
            setTextColor(amber)
            textSize = 26f
            fontFeatureSettings = "tnum"
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            activeTimerTextView = this
        })
        topRow.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(buildCloseCircle(isClassic), LinearLayout.LayoutParams(dp(26), dp(26)))
        panel.addView(topRow)

        // Actions row: Pause/Resume & Cancel
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        }

        val pauseBtn = TextView(this).apply {
            text = if (isPaused) "Lanjutkan" else "Jeda"
            setTextColor(amber)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GlassDrawableFactory.classicSurface(dpF(20f), 46)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            setOnClickListener { triggerTimerPauseResume() }
        }
        val cancelBtn = TextView(this).apply {
            text = "Batalkan"
            setTextColor(Color.WHITE)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GlassDrawableFactory.classicSurface(dpF(20f), 32)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            setOnClickListener { triggerTimerCancel() }
        }

        actionsRow.addView(pauseBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })
        actionsRow.addView(cancelBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(8)
        })
        panel.addView(actionsRow)
        return panel
    }

    private fun buildExpandedNotifPanel(isClassic: Boolean, isRedacted: Boolean): View {
        val event = activeStandardEvent() ?: return buildStackedNotificationsPanel(isClassic, isRedacted)
        val appLabel = AppIconCache.loadLabel(this, event.packageName)
        val redact = NotificationPrivacyHelper.shouldRedactContent(
            event.visibility,
            isDeviceLocked(),
            settings.hideSensitiveOnLockScreen
        ) && isRedacted

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = ImageView(this).apply {
            val d = AppIconCache.load(this@DynamicIslandOverlayService, event.packageName)
            if (d != null) setImageDrawable(d) else setImageResource(R.drawable.ic_chat_badge)
            applyCapsuleOutline(dpF(10f))
        }
        header.addView(icon, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(10) })

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = NotificationPrivacyHelper.safeTitle(event, redact, appLabel)
            setTextColor(Color.WHITE)
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(TextView(this).apply {
            text = "$appLabel · ${DeviceStatusHelper.formatRelativeTime(event.postedAt)}"
            setTextColor(Color.argb(155, 255, 255, 255))
            textSize = 10f
        })
        header.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(buildCloseCircle(isClassic), LinearLayout.LayoutParams(dp(26), dp(26)))
        panel.addView(header)

        panel.addView(TextView(this).apply {
            text = NotificationPrivacyHelper.safeBody(event, redact)
            setTextColor(Color.argb(225, 255, 255, 255))
            textSize = 12f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(10), 0, dp(12))
        })

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val openBtn = TextView(this).apply {
            text = "Buka Aplikasi"
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GlassDrawableFactory.glassCard(settings.theme, dpF(16f), dp(1), true, settings.appearance)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener {
                runCatching { event.contentIntent?.send() }
                collapseToResting()
            }
        }
        val dismissBtn = TextView(this).apply {
            text = "Tutup"
            setTextColor(Color.WHITE)
            textSize = 11.5f
            gravity = Gravity.CENTER
            background = GlassDrawableFactory.glassCard(settings.theme, dpF(16f), dp(1), false, settings.appearance)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener {
                if (event.isClearable) NotificationEventStore.requestDismiss(event.key)
                collapseToResting()
            }
        }
        buttons.addView(openBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })
        buttons.addView(dismissBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        panel.addView(buttons)
        return panel
    }

    private fun buildPanelHeader(isDashboardActive: Boolean, isClassic: Boolean): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GlassDrawableFactory.glassCard(settings.theme, dpF(14f), dp(1), false, settings.appearance)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }

        val notifCount = NotificationEventStore.activeSnapshot()
            .count { it.kind == NotificationKind.STANDARD || it.kind == NotificationKind.PROGRESS }

        val dashTab = TextView(this).apply {
            text = "Dashboard"
            setTextColor(if (isDashboardActive) Color.WHITE else Color.argb(175, 255, 255, 255))
            textSize = 10.5f
            typeface = if (isDashboardActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            background = GlassDrawableFactory.tabPill(isDashboardActive, settings.theme, dpF(11f), settings.appearance)
            setPadding(dp(11), dp(4), dp(11), dp(4))
            setOnClickListener {
                coordinator.expandTo(IslandActivityType.DASHBOARD)
                renderState(animate = true)
            }
        }

        val notifTab = TextView(this).apply {
            text = if (notifCount > 0) "Notifikasi ($notifCount)" else "Notifikasi"
            setTextColor(if (!isDashboardActive) Color.WHITE else Color.argb(175, 255, 255, 255))
            textSize = 10.5f
            typeface = if (!isDashboardActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            background = GlassDrawableFactory.tabPill(!isDashboardActive, settings.theme, dpF(11f), settings.appearance)
            setPadding(dp(11), dp(4), dp(11), dp(4))
            setOnClickListener {
                coordinator.expandTo(IslandActivityType.STACKED)
                renderState(animate = true)
            }
        }

        tabs.addView(dashTab)
        tabs.addView(notifTab)
        bar.addView(tabs, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(buildCloseCircle(isClassic), LinearLayout.LayoutParams(dp(26), dp(26)))
        return bar
    }

    private fun buildCloseCircle(isClassic: Boolean): ImageView =
        ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = if (isClassic) {
                GlassDrawableFactory.classicCircle(Color.argb(44, 255, 255, 255))
            } else {
                GlassDrawableFactory.circleButton(
                    Color.argb(42, 255, 255, 255),
                    Color.argb(55, 255, 255, 255),
                    dp(1)
                )
            }
            setOnClickListener { collapseToResting() }
        }

    private fun buildDashboardPanel(isClassic: Boolean): View {
        val status = DeviceStatusHelper.snapshot(this)
        val event = CalendarHelper.nextEvent(this)
        val dndActive = QuickTileHelper.isDndActive(this)

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }

        panel.addView(buildPanelHeader(isDashboardActive = true, isClassic = isClassic))

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }

        val mascot = ImageView(this).apply {
            setImageResource(R.drawable.ic_nexa_mascot)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        headerRow.addView(mascot, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) })

        val greetingCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        greetingCol.addView(TextView(this).apply {
            text = status.greeting
            setTextColor(Color.WHITE)
            textSize = 14.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        greetingCol.addView(TextView(this).apply {
            text = status.subtitle
            setTextColor(settings.theme.whiteMutedInt)
            textSize = 10f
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
            setTextColor(settings.theme.whiteMutedInt)
            textSize = 9.5f
        })
        statusCol.addView(TextView(this).apply {
            text = if (status.isCharging) "${status.batteryPercent}% ⚡" else "${status.batteryPercent}%"
            setTextColor(if (isClassic) Color.parseColor("#34D399") else settings.theme.glowInt)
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
                renderState(animate = false, forceRebuild = true)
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
                background = GlassDrawableFactory.glassCard(settings.theme, dpF(16f), dp(1), active, settings.appearance)
                setPadding(dp(4), dp(9), dp(4), dp(9))
                setOnClickListener { action() }
            }
            tile.addView(ImageView(this).apply {
                setImageResource(iconRes)
            }, LinearLayout.LayoutParams(dp(19), dp(19)).apply { bottomMargin = dp(4) })
            tile.addView(TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 9.2f
                gravity = Gravity.CENTER
                maxLines = 2
            })
            tilesRow.addView(tile, LinearLayout.LayoutParams(0, dp(64), 1f).apply {
                if (index < tiles.lastIndex) marginEnd = dp(7)
            })
        }
        panel.addView(tilesRow)

        val eventCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GlassDrawableFactory.glassCard(settings.theme, dpF(16f), dp(1), false, settings.appearance)
            setPadding(dp(11), dp(9), dp(10), dp(9))
            setOnClickListener {
                QuickTileHelper.openCalendarApp(this@DynamicIslandOverlayService)
                collapseToResting()
            }
        }
        val calIconWrap = FrameLayout(this).apply {
            background = GlassDrawableFactory.circleButton(
                if (isClassic) Color.argb(40, 255, 255, 255) else GlassDrawableFactory.withAlpha(settings.theme.accentStartInt, 90),
                if (isClassic) Color.TRANSPARENT else GlassDrawableFactory.withAlpha(settings.theme.glassBorderInt, 120),
                if (isClassic) 0 else dp(1)
            )
        }
        calIconWrap.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_calendar)
        }, FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER))
        eventCard.addView(calIconWrap, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(10) })

        val eventCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        eventCol.addView(TextView(this).apply {
            text = "Acara Mendatang"
            setTextColor(settings.theme.whiteDimInt)
            textSize = 9f
        })
        eventCol.addView(TextView(this).apply {
            text = event.title
            setTextColor(Color.WHITE)
            textSize = 11.2f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        eventCol.addView(TextView(this).apply {
            text = event.timeLabel
            setTextColor(settings.theme.whiteMutedInt)
            textSize = 9.2f
            maxLines = 1
        })
        eventCard.addView(eventCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        eventCard.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_chevron_right)
        }, LinearLayout.LayoutParams(dp(15), dp(15)))
        panel.addView(eventCard)

        return panel
    }

    private fun buildStackedNotificationsPanel(isClassic: Boolean, isRedacted: Boolean): View {
        val items = NotificationEventStore.activeSnapshot()
            .filter { it.kind == NotificationKind.STANDARD || it.kind == NotificationKind.PROGRESS }
            .asReversed()

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }

        panel.addView(buildPanelHeader(isDashboardActive = false, isClassic = isClassic))

        if (items.isEmpty()) {
            panel.addView(TextView(this).apply {
                text = "Tidak ada notifikasi aktif"
                setTextColor(settings.theme.whiteMutedInt)
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(0, dp(22), 0, dp(22))
            })
            return panel
        }

        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        items.take(6).forEachIndexed { idx, event ->
            val appLabel = AppIconCache.loadLabel(this, event.packageName)
            val redact = NotificationPrivacyHelper.shouldRedactContent(
                event.visibility,
                isDeviceLocked(),
                settings.hideSensitiveOnLockScreen
            ) && isRedacted

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GlassDrawableFactory.glassCard(settings.theme, dpF(16f), dp(1), false, settings.appearance)
                setPadding(dp(10), dp(8), dp(10), dp(8))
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
                applyCapsuleOutline(dpF(8f))
            }
            card.addView(iconView, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(10) })

            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(this).apply {
                text = NotificationPrivacyHelper.safeTitle(event, redact, appLabel)
                setTextColor(Color.WHITE)
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            col.addView(TextView(this).apply {
                text = if (redact) {
                    "Konten disembunyikan di layar kunci"
                } else when {
                    event.kind == NotificationKind.PROGRESS && event.progressPercent >= 0 ->
                        event.text?.takeIf { it.isNotBlank() } ?: "Sedang mengunduh..."
                    event.messageCount > 1 ->
                        event.text?.takeIf { it.isNotBlank() } ?: "${event.messageCount} notifikasi baru"
                    else -> event.text?.takeIf { it.isNotBlank() } ?: appLabel
                }
                setTextColor(settings.theme.whiteMutedInt)
                textSize = 10f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            card.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            })

            if (event.kind == NotificationKind.PROGRESS && event.progressPercent >= 0) {
                val ring = ProgressRingView(this).apply {
                    setProgress(event.progressPercent, if (isClassic) Color.WHITE else settings.theme.glowInt)
                }
                card.addView(ring, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(6) })
                card.addView(TextView(this).apply {
                    text = "${event.progressPercent}%"
                    setTextColor(Color.WHITE)
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                })
            } else {
                val rightCol = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                rightCol.addView(TextView(this).apply {
                    text = DeviceStatusHelper.formatRelativeTime(event.postedAt)
                    setTextColor(settings.theme.whiteDimInt)
                    textSize = 9.2f
                })
                if (event.isClearable) {
                    rightCol.addView(ImageView(this).apply {
                        setImageResource(R.drawable.ic_close)
                        setPadding(dp(4), dp(4), dp(2), dp(4))
                        setOnClickListener {
                            NotificationEventStore.requestDismiss(event.key)
                        }
                    }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(4) })
                }
                card.addView(rightCol)
            }

            listContainer.addView(card, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (idx > 0) topMargin = dp(6)
            })
        }

        val scroll = ScrollView(this).apply {
            addView(listContainer)
            isVerticalScrollBarEnabled = false
        }
        panel.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            if (items.size > 3) dp(186) else LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val clearBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GlassDrawableFactory.glassCard(settings.theme, dpF(16f), dp(1), false, settings.appearance)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            setOnClickListener {
                NotificationEventStore.requestDismissAll()
                collapseToResting()
            }
        }
        clearBtn.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_trash)
        }, LinearLayout.LayoutParams(dp(13), dp(13)).apply { marginEnd = dp(6) })
        clearBtn.addView(TextView(this).apply {
            text = "Hapus Semua"
            setTextColor(Color.WHITE)
            textSize = 10.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        panel.addView(clearBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8)
        })

        return panel
    }

    // endregion

    // region Actions & In-place Live Updates

    private fun triggerMediaPlayPause() {
        val handled = mediaSessionHelper.togglePlayPause()
        if (!handled) {
            runCatching { activeMediaEvent()?.primaryActionIntent?.send() }
        }
    }

    private fun triggerMediaSkipPrevious() {
        val handled = mediaSessionHelper.skipToPrevious()
        if (!handled) {
            runCatching { activeMediaEvent()?.previousActionIntent?.send() }
        }
    }

    private fun triggerMediaSkipNext() {
        val handled = mediaSessionHelper.skipToNext()
        if (!handled) {
            runCatching { activeMediaEvent()?.nextActionIntent?.send() }
        }
    }

    private fun triggerTimerPauseResume() {
        val event = activeTimerEvent()
        if (event?.primaryActionIntent != null) {
            runCatching { event.primaryActionIntent.send() }
            return
        }
        val local = localTimerSnapshot ?: return
        val updated = if (local.isPaused) {
            MonotonicTimerCalculator.resume(local)
        } else {
            MonotonicTimerCalculator.pause(local)
        }
        localTimerSnapshot = updated
        LocalTimerStore.save(this, updated)
        renderState(animate = false, forceRebuild = true)
    }

    private fun triggerTimerCancel() {
        val event = activeTimerEvent()
        if (event?.secondaryActionIntent != null) {
            runCatching { event.secondaryActionIntent.send() }
            collapseToResting()
            return
        }
        if (localTimerSnapshot != null) {
            localTimerSnapshot = null
            LocalTimerStore.clear(this)
            coordinator.collapse(buildActiveSnapshot())
            renderState(animate = true, isCollapsing = true)
            return
        }
        collapseToResting()
    }

    private fun updateTimerInPlace() {
        val text = formatActiveTimer() ?: run {
            if (localTimerSnapshot != null) {
                localTimerSnapshot = null
                LocalTimerStore.clear(this)
                coordinator.collapse(buildActiveSnapshot())
                renderState(animate = true, isCollapsing = true)
            }
            return
        }
        activeTimerTextView?.text = text
        val frac = computeActiveTimerProgress()
        if (frac >= 0f) {
            activeTimerRingView?.setProgressFraction(frac, Color.parseColor("#FF9F0A"), 3.2f)
        }
    }

    private fun formatActiveTimer(): String? {
        val event = activeTimerEvent()
        if (event != null) {
            if (event.timerElapsedAnchorMs > 0L) {
                val snap = TimerSnapshot(
                    id = event.key,
                    label = event.title ?: "Timer",
                    countDown = event.chronometerCountDown,
                    totalDurationMs = event.timerTotalDurationMs,
                    elapsedAnchorMs = event.timerElapsedAnchorMs,
                    isPaused = event.timerIsPaused
                )
                val millis = MonotonicTimerCalculator.computeCurrentMillis(snap)
                return MonotonicTimerCalculator.formatCountdownFloor(millis)
            }
            if (event.chronometerBase > 0L) {
                return DeviceStatusHelper.formatChronometer(event.chronometerBase, event.chronometerCountDown)
            }
            return event.title ?: "Timer"
        }

        val local = localTimerSnapshot ?: return null
        val millis = MonotonicTimerCalculator.computeCurrentMillis(local)
        if (!local.isPaused && millis <= 0L) return null
        return MonotonicTimerCalculator.formatCountdownFloor(millis)
    }

    private fun computeActiveTimerProgress(): Float {
        val local = localTimerSnapshot
        if (activeTimerEvent() == null && local != null) {
            return MonotonicTimerCalculator.computeProgressFraction(local)
        }
        return -1f
    }

    private fun updateMediaProgressInPlace() {
        val live = liveMediaState ?: return
        val duration = live.durationMs
        if (duration <= 0L) return
        val pos = live.currentPositionMs()
        activeMediaSeekBar?.progress = ((pos * 1000L) / duration).toInt().coerceIn(0, 1000)
        activeMediaElapsedView?.text = MonotonicTimerCalculator.formatDuration(pos)
        activeMediaRemainingView?.text = "-${MonotonicTimerCalculator.formatDuration((duration - pos).coerceAtLeast(0L))}"
    }

    private fun configureWaveform(eq: EqualizerView?, isPlaying: Boolean) {
        if (eq == null) return
        val isClassic = settings.appearance == IslandAppearance.CLASSIC_ISLAND
        val startC = if (isClassic) Color.parseColor("#E5E7EB") else settings.theme.accentStartInt
        val endC = if (isClassic) Color.WHITE else settings.theme.accentEndInt
        eq.configure(startC, endC, isPlaying, settings.animationsEnabled)
    }

    private fun isDeviceLocked(): Boolean =
        runCatching { keyguardManager?.isKeyguardLocked == true }.getOrDefault(false)

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun dpF(value: Float): Float =
        value * resources.displayMetrics.density

    // endregion

    override fun onDestroy() {
        pendingContentSwap?.let { handler.removeCallbacks(it) }
        handler.removeCallbacks(autoReturnRunnable)
        handler.removeCallbacks(timerTicker)
        handler.removeCallbacks(mediaProgressTicker)
        motionController.cancel()
        mediaSessionHelper.detach()
        NotificationEventStore.removeObserver(notificationObserver)
        NexaSettingsBus.removeListener(settingsListener)
        NexaAccessibilityService.removeConnectionListener(accessibilityListener)
        rootContainer?.let { view ->
            runCatching { activeWindowManager?.removeViewImmediate(view) }
                .onFailure { runCatching { activeWindowManager?.removeView(view) } }
        }
        rootContainer = null
        mainPillContainer = null
        secondaryBubbleContainer = null
        windowParams = null
        activeWindowManager = null
        clearInPlaceRefs()
        AppIconCache.clear()
        NexaPreferences.setOverlayRunning(this, false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_OPEN_DASHBOARD = "com.visionoffline.next.action.OPEN_DASHBOARD"
        const val ACTION_OPEN_STACKED = "com.visionoffline.next.action.OPEN_STACKED"
        const val ACTION_OPEN_MEDIA = "com.visionoffline.next.action.OPEN_MEDIA"
        const val ACTION_OPEN_TIMER = "com.visionoffline.next.action.OPEN_TIMER"
        const val ACTION_START_LOCAL_TIMER = "com.visionoffline.next.action.START_LOCAL_TIMER"
        const val ACTION_COLLAPSE = "com.visionoffline.next.action.COLLAPSE"
        const val EXTRA_TIMER_DURATION_MS = "extra_timer_duration_ms"
        const val EXTRA_TIMER_LABEL = "extra_timer_label"

        private const val CLASSIC_IDLE_WIDTH_DP = 122
        private const val CLASSIC_PILL_HEIGHT_DP = 34
        private const val NEXA_IDLE_WIDTH_DP = 148
        private const val NEXA_PILL_HEIGHT_DP = 38
        private const val SPLIT_BUBBLE_DP = 34
        private const val SPLIT_GAP_DP = 8
    }
}
