package com.visionoffline.next.notification

import android.app.Notification
import android.os.Bundle
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Receives system notification events and exposes normalized updates to the app.
 *
 * The listener never dismisses notifications, reads notification actions, or logs
 * message content. Inline reply handling will be added as a separate verified feature.
 */
class VisionNotificationListener : NotificationListenerService() {
    private val seenSignatures = LinkedHashMap<String, String>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "Notification listener connected")

        // Rebuild the in-memory snapshot from the system's authoritative active list.
        NotificationEventStore.clear()
        synchronized(seenSignatures) { seenSignatures.clear() }

        activeNotifications
            ?.asSequence()
            ?.filter(::isEligible)
            ?.forEach { sbn ->
                val event = toEvent(sbn) ?: return@forEach
                val signature = NotificationSignature.of(sbn.notification)
                synchronized(seenSignatures) {
                    seenSignatures[sbn.key] = signature
                }
                NotificationEventStore.publish(
                    NotificationUpdate(NotificationChange.POSTED, event)
                )
            }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.i(TAG, "Notification listener disconnected")
        requestRebind(android.content.ComponentName(this, javaClass))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return

        val event = toEvent(sbn) ?: return
        if (!isEligible(sbn)) {
            synchronized(seenSignatures) { seenSignatures.remove(sbn.key) }
            NotificationEventStore.publish(
                NotificationUpdate(NotificationChange.REMOVED, event)
            )
            return
        }

        val signature = NotificationSignature.of(sbn.notification)
        val isDuplicate = synchronized(seenSignatures) {
            val previous = seenSignatures[sbn.key]
            if (previous == signature) {
                true
            } else {
                if (seenSignatures.size >= MAX_SEEN_SIGNATURES) {
                    seenSignatures.clear()
                }
                seenSignatures[sbn.key] = signature
                false
            }
        }
        if (!isDuplicate) {
            NotificationEventStore.publish(
                NotificationUpdate(NotificationChange.POSTED, event)
            )
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        val event = sbn?.let(::toEvent) ?: return
        synchronized(seenSignatures) { seenSignatures.remove(sbn.key) }
        NotificationEventStore.publish(
            NotificationUpdate(NotificationChange.REMOVED, event)
        )
    }

    private fun isEligible(sbn: StatusBarNotification): Boolean {
        val notification = sbn.notification
        val flags = notification.flags

        if (!NotificationPreferences.isEnabled(this)) return false
        if (NotificationPreferences.isPackageBlocked(this, sbn.packageName)) return false
        if (sbn.packageName == packageName) return false
        if (flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        if (notification.category == Notification.CATEGORY_TRANSPORT) return false

        val ranking = Ranking()
        val rankingAvailable = runCatching {
            currentRanking?.getRanking(sbn.key, ranking) == true
        }.getOrDefault(false)

        if (rankingAvailable) {
            // Suppress only notifications explicitly marked NONE/ambient.
            // DEFAULT-importance and interruption-filter checks can hide valid
            // app notifications on customized Android ROMs.
            if (ranking.importance == IMPORTANCE_NONE) return false
            if (ranking.isAmbient) return false
        }

        return true
    }

    private fun toEvent(sbn: StatusBarNotification): NotificationEvent? {
        val notification = sbn.notification
        val extras = notification.extras ?: Bundle.EMPTY
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)
            ?.toString()
            ?.trim()
            ?.takeIf(String::isNotEmpty)

        val text = extractMessageText(extras)
            ?.toString()
            ?.trim()
            ?.takeIf(String::isNotEmpty)

        if (title == null && text == null) return null

        return NotificationEvent(
            key = sbn.key,
            packageName = sbn.packageName,
            title = title,
            text = text,
            category = notification.category,
            postedAt = sbn.postTime,
            isOngoing = sbn.isOngoing,
            isGroupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0
        )
    }

    private fun extractMessageText(extras: Bundle): CharSequence? {
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        val latestMessage = messages
            ?.asSequence()
            ?.filterIsInstance<Bundle>()
            ?.lastOrNull()
            ?.getCharSequence("text")

        return latestMessage
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)
    }

    private companion object {
        const val TAG = "VisionNotification"
        const val IMPORTANCE_NONE = 0
        const val MAX_SEEN_SIGNATURES = 300
    }
}
