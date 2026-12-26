package com.visionoffline.next

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.visionoffline.next.accessibility.NexaAccessibilityService
import com.visionoffline.next.dashboard.CalendarHelper
import com.visionoffline.next.dashboard.QuickTileHelper
import com.visionoffline.next.notification.NotificationPreferences
import com.visionoffline.next.notification.VisionNotificationListener
import com.visionoffline.next.theme.IslandAppearance
import com.visionoffline.next.theme.NexaPreferences
import com.visionoffline.next.theme.NexaThemes
import com.visionoffline.next.ui.app.LauncherAppItem
import com.visionoffline.next.ui.app.NexaMainScreen
import com.visionoffline.next.ui.island.DynamicIslandOverlayService

class MainActivity : ComponentActivity() {
    private var hasNotificationAccess by mutableStateOf(false)
    private var hasAccessibilityAccess by mutableStateOf(false)
    private var notificationsEnabled by mutableStateOf(true)
    private var canDrawOverlays by mutableStateOf(false)
    private var overlayRequested by mutableStateOf(false)
    private var hasDndAccess by mutableStateOf(false)
    private var hasCalendarPermission by mutableStateOf(false)
    private var themeId by mutableStateOf(NexaThemes.AuroraBlue.id)
    private var appearance by mutableStateOf(IslandAppearance.CLASSIC_ISLAND)
    private var animationsEnabled by mutableStateOf(true)
    private var showIdleIcon by mutableStateOf(true)
    private var tapToExpand by mutableStateOf(false)
    private var hideSensitiveOnLockScreen by mutableStateOf(true)
    private var offsetXDp by mutableStateOf(0)
    private var offsetYDp by mutableStateOf(0)
    private var launcherApps by mutableStateOf(emptyList<LauncherAppItem>())
    private var blockedPackages by mutableStateOf(emptySet<String>())

    private val calendarPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            hasCalendarPermission = granted
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        refreshSettingsState()
        setContent {
            val activeTheme = NexaThemes.byId(themeId)
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = activeTheme.accentStart,
                    secondary = activeTheme.accentEnd,
                    background = activeTheme.backgroundBottom,
                    surface = activeTheme.glassSurface
                )
            ) {
                NexaMainScreen(
                    theme = activeTheme,
                    appearance = appearance,
                    hasNotificationAccess = hasNotificationAccess,
                    hasAccessibilityAccess = hasAccessibilityAccess,
                    notificationsEnabled = notificationsEnabled,
                    canDrawOverlays = canDrawOverlays,
                    overlayRequested = overlayRequested,
                    hasDndAccess = hasDndAccess,
                    hasCalendarPermission = hasCalendarPermission,
                    animationsEnabled = animationsEnabled,
                    showIdleIcon = showIdleIcon,
                    tapToExpand = tapToExpand,
                    hideSensitiveOnLockScreen = hideSensitiveOnLockScreen,
                    offsetXDp = offsetXDp,
                    offsetYDp = offsetYDp,
                    launcherApps = launcherApps,
                    blockedPackages = blockedPackages,
                    onSelectTheme = { id ->
                        NexaPreferences.setThemeId(this, id)
                        themeId = id
                    },
                    onSelectAppearance = { selected ->
                        NexaPreferences.setAppearance(this, selected)
                        appearance = selected
                    },
                    onAnimationsChange = { enabled ->
                        NexaPreferences.setAnimationsEnabled(this, enabled)
                        animationsEnabled = enabled
                    },
                    onShowIdleIconChange = { show ->
                        NexaPreferences.setShowIdleIcon(this, show)
                        showIdleIcon = show
                    },
                    onTapToExpandChange = { enabled ->
                        NexaPreferences.setTapToExpand(this, enabled)
                        tapToExpand = enabled
                    },
                    onHideSensitiveOnLockScreenChange = { enabled ->
                        NexaPreferences.setHideSensitiveOnLockScreen(this, enabled)
                        hideSensitiveOnLockScreen = enabled
                    },
                    onOffsetXChange = { dp ->
                        NexaPreferences.setOffsetXDp(this, dp)
                        offsetXDp = NexaPreferences.getOffsetXDp(this)
                    },
                    onOffsetYChange = { dp ->
                        NexaPreferences.setOffsetYDp(this, dp)
                        offsetYDp = NexaPreferences.getOffsetYDp(this)
                    },
                    onPackageBlockedChange = { app, blocked ->
                        NotificationPreferences.setPackageBlocked(this, app.packageName, blocked)
                        blockedPackages = if (blocked) blockedPackages + app.packageName
                        else blockedPackages - app.packageName
                    },
                    onOpenNotificationSettings = {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }
                    },
                    onOpenAccessibilitySettings = {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                    },
                    onNotificationsEnabledChange = { enabled ->
                        NotificationPreferences.setEnabled(this, enabled)
                        notificationsEnabled = enabled
                    },
                    onOpenOverlaySettings = {
                        runCatching {
                            startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:$packageName")
                                )
                            )
                        }
                    },
                    onOpenDndSettings = {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                        }
                    },
                    onRequestCalendarPermission = {
                        if (!hasCalendarPermission) {
                            calendarPermissionLauncher.launch(Manifest.permission.READ_CALENDAR)
                        }
                    },
                    onStartOverlay = {
                        sendOverlayAction(null)
                    },
                    onStopOverlay = {
                        stopService(Intent(this, DynamicIslandOverlayService::class.java))
                        NexaPreferences.setOverlayRunning(this, false)
                        overlayRequested = false
                    },
                    onOpenOverlayDashboard = {
                        sendOverlayAction(DynamicIslandOverlayService.ACTION_OPEN_DASHBOARD)
                    },
                    onOpenOverlayStacked = {
                        sendOverlayAction(DynamicIslandOverlayService.ACTION_OPEN_STACKED)
                    },
                    onStartQuickTimer = {
                        if (Settings.canDrawOverlays(this) || NexaAccessibilityService.isConnected()) {
                            val intent = Intent(this, DynamicIslandOverlayService::class.java).apply {
                                action = DynamicIslandOverlayService.ACTION_START_LOCAL_TIMER
                                putExtra(DynamicIslandOverlayService.EXTRA_TIMER_DURATION_MS, 5 * 60_000L)
                                putExtra(DynamicIslandOverlayService.EXTRA_TIMER_LABEL, "Focus Timer")
                            }
                            runCatching {
                                startService(intent)
                                overlayRequested = true
                            }
                        }
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSettingsState()
    }

    private fun sendOverlayAction(action: String?) {
        if (!Settings.canDrawOverlays(this) && !NexaAccessibilityService.isConnected()) return
        val intent = Intent(this, DynamicIslandOverlayService::class.java).apply {
            if (action != null) this.action = action
        }
        runCatching {
            startService(intent)
            overlayRequested = true
        }
    }

    private fun loadLauncherApps(): List<LauncherAppItem> {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(launcherIntent, 0)
            .mapNotNull { resolveInfo: ResolveInfo ->
                val packageName = resolveInfo.activityInfo?.packageName ?: return@mapNotNull null
                if (packageName == this.packageName) return@mapNotNull null
                LauncherAppItem(
                    packageName = packageName,
                    label = resolveInfo.loadLabel(packageManager)?.toString()?.takeIf { it.isNotBlank() }
                        ?: packageName
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    private fun refreshSettingsState() {
        val enabledListeners = Settings.Secure.getString(
            contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()

        val expected = ComponentName(
            this,
            VisionNotificationListener::class.java
        ).flattenToString()

        hasNotificationAccess = enabledListeners.split(':').any { it == expected }
        hasAccessibilityAccess = NexaAccessibilityService.isAccessibilityEnabled(this)
        notificationsEnabled = NotificationPreferences.isEnabled(this)
        canDrawOverlays = Settings.canDrawOverlays(this)
        overlayRequested = NexaPreferences.isOverlayRunning(this)
        hasDndAccess = QuickTileHelper.hasDndAccess(this)
        hasCalendarPermission = CalendarHelper.hasPermission(this)
        themeId = NexaPreferences.getThemeId(this)
        appearance = NexaPreferences.getAppearance(this)
        animationsEnabled = NexaPreferences.isAnimationsEnabled(this)
        showIdleIcon = NexaPreferences.isShowIdleIcon(this)
        tapToExpand = NexaPreferences.isTapToExpand(this)
        hideSensitiveOnLockScreen = NexaPreferences.isHideSensitiveOnLockScreen(this)
        offsetXDp = NexaPreferences.getOffsetXDp(this)
        offsetYDp = NexaPreferences.getOffsetYDp(this)
        blockedPackages = NotificationPreferences.blockedPackages(this)
        launcherApps = loadLauncherApps()
    }
}
