package com.visionoffline.next.notification

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Receives system notification events and exposes normalized updates to Nexa.
 *
 * Message text and intents stay strictly in process memory. Dismissing
 * notifications happens only when the user explicitly taps Dismiss or
 * "Hapus Semua" inside the Dynamic Island panel.
 */
class VisionNotificationListener : NotificationListenerService() {
    private val seenSignatures = LinkedHashMap<String, String>()

    private val actionBridge = object : NotificationEventStore.ActionBridge {
        override fun dismiss(key: String) {
            runCatching { cancelNotification(key) }
        }

        override fun dismissAllClearable() {
            val clearableKeys = NotificationEventStore.activeSnapshot()
                .filter { it.isClearable && it.kind != NotificationKind.MEDIA }
                .map { it.key }
            clearableKeys.forEach { key ->
                runCatching { cancelNotification(key) }
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "Notification listener connected")
        NotificationEventStore.setActionBridge(actionBridge)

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
        NotificationEventStore.setActionBridge(null)
        requestRebind(ComponentName(this, javaClass))
    }

    override fun onDestroy() {
        NotificationEventStore.setActionBridge(null)
        super.onDestroy()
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

        val isMedia = isMediaNotification(notification)
        val isTimer = isTimerNotification(notification)

        val ranking = Ranking()
        val rankingAvailable = runCatching {
            currentRanking?.getRanking(sbn.key, ranking) == true
        }.getOrDefault(false)

        if (rankingAvailable && !isMedia && !isTimer) {
            if (ranking.importance == IMPORTANCE_NONE) return false
            if (ranking.isAmbient) return false
        }

        return true
    }

    private fun isMediaNotification(notification: Notification): Boolean {
        val extras = notification.extras ?: Bundle.EMPTY
        return notification.category == Notification.CATEGORY_TRANSPORT ||
            extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
    }

    private fun isTimerNotification(notification: Notification): Boolean {
        val extras = notification.extras ?: Bundle.EMPTY
        val hasChrono = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        val isAlarmOrStopwatch = notification.category == Notification.CATEGORY_ALARM ||
            notification.category == Notification.CATEGORY_STOPWATCH
        return hasChrono && (isAlarmOrStopwatch || notification.`when` > 0L)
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

        val progress = extras.getInt(Notification.EXTRA_PROGRESS, -1)
        val progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val progressIndeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        val hasProgress = progressMax > 0 && progress >= 0

        val isMedia = isMediaNotification(notification)
        val isTimer = isTimerNotification(notification)

        if (title == null && text == null && !isTimer && !isMedia) return null

        val kind = when {
            isMedia -> NotificationKind.MEDIA
            isTimer -> NotificationKind.TIMER
            hasProgress -> NotificationKind.PROGRESS
            else -> NotificationKind.STANDARD
        }

        val messageArray = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        val messageCount = when {
            messageArray != null && messageArray.isNotEmpty() -> messageArray.size
            notification.number > 1 -> notification.number
            else -> 1
        }

        val countDown = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)
        } else {
            false
        }

        val isPlaying = if (isMedia) resolveMediaPlaying(notification) else false
        val primaryAction = if (isMedia) {
            findActionByKeywords(notification, listOf("pause", "play", "jeda", "putar"))
        } else if (isTimer) {
            findActionByKeywords(notification, listOf("pause", "stop", "jeda", "berhenti", "reset", "resume"))
        } else {
            null
        }

        val mediaArtist = if (isMedia) {
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }

        val replyAction = findReplyAction(notification)

        return NotificationEvent(
            key = sbn.key,
            packageName = sbn.packageName,
            title = title ?: if (isTimer) "Timer" else null,
            text = text,
            category = notification.category,
            postedAt = sbn.postTime,
            isOngoing = sbn.isOngoing,
            isGroupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            kind = kind,
            progress = progress,
            progressMax = progressMax,
            progressIndeterminate = progressIndeterminate,
            messageCount = messageCount,
            usesChronometer = isTimer,
            chronometerCountDown = countDown,
            chronometerBase = notification.`when`,
            mediaArtist = mediaArtist,
            isPlaying = isPlaying,
            isClearable = sbn.isClearable,
            contentIntent = notification.contentIntent,
            primaryActionIntent = primaryAction?.actionIntent,
            primaryActionLabel = primaryAction?.title?.toString(),
            replyAction = replyAction
        )
    }

    private fun findReplyAction(notification: Notification): ReplyAction? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            val intent = action.actionIntent ?: continue
            val inputs = action.remoteInputs ?: continue
            val freeForm = inputs.firstOrNull { it.allowFreeFormInput } ?: continue
            return ReplyAction(
                pendingIntent = intent,
                remoteInput = freeForm,
                label = action.title?.toString()?.takeIf { it.isNotBlank() } ?: "Balas"
            )
        }
        return null
    }

    private fun resolveMediaPlaying(notification: Notification): Boolean {
        val extras = notification.extras ?: Bundle.EMPTY
        val token = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
            } else {
                @Suppress("DEPRECATION")
                extras.getParcelable(Notification.EXTRA_MEDIA_SESSION) as? MediaSession.Token
            }
        }.getOrNull()

        if (token != null) {
            val state = runCatching {
                MediaController(this, token).playbackState?.state
            }.getOrNull()
            if (state != null) {
                return state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
            }
        }

        // Heuristic fallback: if notification exposes a "Pause" action, track is likely playing.
        val hasPause = notification.actions?.any { action ->
            val label = action.title?.toString()?.lowercase().orEmpty()
            label.contains("pause") || label.contains("jeda")
        } == true
        return hasPause
    }

    private fun findActionByKeywords(
        notification: Notification,
        keywords: List<String>
    ): Notification.Action? {
        val actions = notification.actions ?: return null
        return actions.firstOrNull { action ->
            val label = action.title?.toString()?.lowercase().orEmpty()
            keywords.any { kw -> label.contains(kw) } && action.actionIntent != null
        } ?: actions.firstOrNull { it.actionIntent != null }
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
