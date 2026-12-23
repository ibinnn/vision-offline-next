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
        if (isMiConnectService(sbn)) return false
        if (!NotificationPreferences.isEnabled(this)) return false
        if (NotificationPreferences.isPackageBlocked(this, sbn.packageName)) return false
        if (sbn.packageName == packageName) return false

        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        if (notification.category == Notification.CATEGORY_TRANSPORT) return false

        val ranking = Ranking()
        val available = runCatching {
            currentRanking?.getRanking(sbn.key, ranking) == true
        }.getOrDefault(false)
        if (available) {
            if (ranking.importance == IMPORTANCE_NONE) return false
        }
        return true
    }

    private fun isMiConnectService(sbn: StatusBarNotification): Boolean {
        val packageName = sbn.packageName.lowercase(java.util.Locale.ROOT)
        if (packageName.contains("miconnectservice") || packageName.contains("mi_connect_service")) {
            return true
        }
        val appLabel = runCatching {
            val appInfo = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(appInfo).toString().trim()
        }.getOrNull()
        return appLabel.equals("Mi Connect Service", ignoreCase = true)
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
            senderName = extractMessageSender(extras),
            isDownload = isDownloadNotification(sbn.packageName, title, extractMessageText(extras)),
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

    private fun isDownloadNotification(packageName: String, title: String?, text: String?): Boolean {
        val pkg = packageName.lowercase(java.util.Locale.ROOT)
        val knownDownloadPackages = listOf(
            "com.android.providers.downloads",
            "com.android.providers.downloads.ui",
            "com.google.android.apps.chrome",
            "com.android.chrome",
            "com.mi.globalbrowser",
            "com.android.browser",
            "org.mozilla.firefox",
            "com.microsoft.emmx",
            "com.android.vending"
        )
        val content = "${title.orEmpty()} ${text.orEmpty()}".lowercase(java.util.Locale.ROOT)
        val downloadTerms = listOf(
            "download", "downloading", "unduhan", "mengunduh",
            "sedang diunduh", "mengunduh file", "download file"
        )
        return knownDownloadPackages.any { pkg == it || pkg.startsWith("$it.") } ||
            downloadTerms.any { content.contains(it) }
    }

    private fun extractMessageSender(extras: Bundle): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        val rawMessages = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return null
        return runCatching {
            Notification.MessagingStyle.Message
                .getMessagesFromBundleArray(rawMessages)
                .lastOrNull { !it.text.isNullOrBlank() }
                ?.let { message ->
                    (message.senderPerson?.name ?: message.sender)?.toString()?.trim()
                }?.takeIf { it.isNotEmpty() }
        }.getOrNull()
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

        fun isConnected(): Boolean = activeInstance != null

        fun requestReconnect(context: android.content.Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activeInstance == null) {
                runCatching {
                    NotificationListenerService.requestRebind(
                        android.content.ComponentName(context, VisionNotificationListener::class.java)
                    )
                }.onFailure { Log.w(TAG, "Unable to request notification listener rebind", it) }
            }
        }

        fun dismiss(key: String) {
            val listener = activeInstance ?: return
            runCatching { listener.cancelNotification(key) }
        }

        private const val TAG = "VisionNotification"
        const val IMPORTANCE_NONE = 0
        const val MAX_SEEN_SIGNATURES = 300
    }
}
