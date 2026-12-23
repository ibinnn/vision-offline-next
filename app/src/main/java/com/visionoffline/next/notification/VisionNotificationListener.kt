package com.visionoffline.next.notification

import android.app.Notification
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/** Receives notification events and retains eligible inline-reply actions in memory. */
class VisionNotificationListener : NotificationListenerService() {
    private val seenSignatures = LinkedHashMap<String, String>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = this
        Log.i(TAG, "Notification listener connected")
        NotificationEventStore.clear()
        NotificationActionStore.clear()
        synchronized(seenSignatures) { seenSignatures.clear() }

        activeNotifications?.forEach { sbn ->
            if (!isEligible(sbn)) return@forEach
            NotificationActionStore.update(sbn.key, sbn.notification)
            synchronized(seenSignatures) {
                seenSignatures[sbn.key] = NotificationSignature.of(sbn.notification)
            }
            NotificationEventStore.publish(
                NotificationUpdate(NotificationChange.POSTED, toEvent(sbn))
            )
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (activeInstance === this) activeInstance = null
        Log.i(TAG, "Notification listener disconnected")
        requestRebind(android.content.ComponentName(this, javaClass))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return

        if (!isEligible(sbn)) {
            NotificationActionStore.remove(sbn.key)
            synchronized(seenSignatures) { seenSignatures.remove(sbn.key) }
            NotificationEventStore.publish(
                NotificationUpdate(NotificationChange.REMOVED, toEvent(sbn))
            )
            return
        }

        NotificationActionStore.update(sbn.key, sbn.notification)
        val signature = NotificationSignature.of(sbn.notification)
        val duplicate = synchronized(seenSignatures) {
            val previous = seenSignatures[sbn.key]
            if (previous == signature) {
                true
            } else {
                if (seenSignatures.size >= MAX_SEEN_SIGNATURES) seenSignatures.clear()
                seenSignatures[sbn.key] = signature
                false
            }
        }

        if (!duplicate) {
            NotificationEventStore.publish(
                NotificationUpdate(NotificationChange.POSTED, toEvent(sbn))
            )
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        if (sbn == null) return
        NotificationActionStore.remove(sbn.key)
        synchronized(seenSignatures) { seenSignatures.remove(sbn.key) }
        NotificationEventStore.publish(
            NotificationUpdate(NotificationChange.REMOVED, toEvent(sbn))
        )
    }

    private fun isEligible(sbn: StatusBarNotification): Boolean {
        val notification = sbn.notification
        if (!NotificationPreferences.isEnabled(this)) return false
        if (NotificationPreferences.isPackageBlocked(this, sbn.packageName)) return false
        if (sbn.packageName == packageName) return false

        // The island is for user-app notifications, not noisy background/system services
        // (for example Xiaomi AI/Network/Device Connect service notifications).
        if (isSystemApplication(sbn.packageName)) return false

        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        if (notification.category == Notification.CATEGORY_TRANSPORT) return false

        val ranking = Ranking()
        val available = runCatching {
            currentRanking?.getRanking(sbn.key, ranking) == true
        }.getOrDefault(false)
        if (available) {
            if (ranking.importance == IMPORTANCE_NONE) return false
            if (ranking.isAmbient) return false
        }
        return true
    }

    private fun isSystemApplication(packageName: String): Boolean {
        // Popular communication and media apps must remain eligible even when
        // a device vendor ships them as preinstalled/updated system applications.
        val userFacingApps = setOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
            "com.instagram.android",
            "com.facebook.katana",
            "com.facebook.orca",
            "com.facebook.lite",
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.spotify.music",
            "org.telegram.messenger"
        )
        if (packageName in userFacingApps) return false
        return runCatching {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getApplicationInfo(packageName, android.content.pm.PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getApplicationInfo(packageName, 0)
            }
            val systemFlags = android.content.pm.ApplicationInfo.FLAG_SYSTEM or
                android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            appInfo.flags and systemFlags != 0
        }.getOrDefault(false)
    }

    private fun toEvent(sbn: StatusBarNotification): NotificationEvent {
        val notification = sbn.notification
        val extras = notification.extras ?: Bundle.EMPTY
        val title = (
            extras.getCharSequence(Notification.EXTRA_TITLE_BIG)
                ?: extras.getCharSequence(Notification.EXTRA_TITLE)
        )?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: sbn.packageName

        return NotificationEvent(
            key = sbn.key,
            packageName = sbn.packageName,
            title = title,
            text = extractMessageText(extras),
            category = notification.category,
            postedAt = sbn.postTime,
            isOngoing = sbn.isOngoing,
            isGroupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            chronometerBaseMillis = if (
                extras.getBoolean("android.showChronometer", false) && notification.`when` > 0L
            ) notification.`when` else null,
            chronometerCountDown = extras.getBoolean("android.chronometerCountDown", false),
            downloadProgress = extras.getInt(Notification.EXTRA_PROGRESS, -1).takeIf { it >= 0 },
            downloadProgressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, -1).takeIf { it > 0 },
            downloadProgressIndeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        )
    }

    private fun extractMessageText(extras: Bundle): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val rawMessages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            if (rawMessages != null) {
                val latest = runCatching {
                    Notification.MessagingStyle.Message
                        .getMessagesFromBundleArray(rawMessages)
                        .lastOrNull { !it.text.isNullOrBlank() }
                        ?.text?.toString()
                }.getOrNull()
                if (!latest.isNullOrBlank()) return latest
            }
        }

        return sequenceOf(
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
            extras.getCharSequence(Notification.EXTRA_TEXT),
            extras.getCharSequence(Notification.EXTRA_SUB_TEXT)
        ).firstOrNull { !it.isNullOrBlank() }?.toString()
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        super.onDestroy()
    }

    companion object {
        @Volatile private var activeInstance: VisionNotificationListener? = null

        fun dismiss(key: String) {
            val listener = activeInstance ?: return
            runCatching { listener.cancelNotification(key) }
        }

        private const val TAG = "VisionNotification"
        const val IMPORTANCE_NONE = 0
        const val MAX_SEEN_SIGNATURES = 300
    }
}
