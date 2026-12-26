package com.visionoffline.next.dashboard

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast

/**
 * Safe Android-compliant handlers for the 4 quick tiles in Nexa Dashboard:
 * DND, Rekam Layar, Screenshot, and Hotspot.
 */
object QuickTileHelper {

    fun isDndActive(context: Context): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
    }

    fun hasDndAccess(context: Context): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return nm.isNotificationPolicyAccessGranted
    }

    fun toggleDnd(context: Context): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!nm.isNotificationPolicyAccessGranted) {
            openIntent(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            toast(context, "Aktifkan akses Jangan Ganggu (DND)")
            return false
        }
        val turningOn = nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL
        val target = if (turningOn) {
            NotificationManager.INTERRUPTION_FILTER_PRIORITY
        } else {
            NotificationManager.INTERRUPTION_FILTER_ALL
        }
        runCatching { nm.setInterruptionFilter(target) }
        toast(context, if (turningOn) "DND aktif" else "DND nonaktif")
        return turningOn
    }

    fun openHotspotSettings(context: Context) {
        val candidates = listOf(
            Intent().apply {
                component = ComponentName(
                    "com.android.settings",
                    "com.android.settings.TetherSettings"
                )
            },
            Intent("android.settings.TETHER_SETTINGS"),
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            if (tryStart(context, intent)) return
        }
    }

    fun openScreenRecordShortcut(context: Context) {
        // Android/HyperOS restricts starting system screen recorder directly without MediaProjection consent.
        // Try known system recorder activities or fall back to informing the user cleanly.
        val candidates = listOf(
            Intent().setComponent(ComponentName("com.miui.screenrecorder", "com.miui.screenrecorder.activity.ScreenRecorderHomeActivity")),
            Intent("com.android.systemui.screenrecord.START"),
            Intent(Settings.ACTION_DISPLAY_SETTINGS)
        )
        for (intent in candidates) {
            if (tryStart(context, intent)) return
        }
        toast(context, "Buka Rekam Layar dari Pusat Kontrol")
    }

    fun openScreenshotShortcut(context: Context) {
        // Screenshot without AccessibilityService is restricted on Android; show clear quick tip
        // or open accessibility settings where user can enable gesture/shortcut if desired.
        toast(context, "Gunakan tombol Power + Vol Bawah / Pusat Kontrol")
    }

    fun openCalendarApp(context: Context) {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR)
        if (!tryStart(context, intent)) {
            toast(context, "Aplikasi kalender tidak ditemukan")
        }
    }

    fun openIntent(context: Context, intent: Intent) {
        tryStart(context, intent)
    }

    private fun tryStart(context: Context, intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun toast(context: Context, msg: String) {
        runCatching { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    }
}
