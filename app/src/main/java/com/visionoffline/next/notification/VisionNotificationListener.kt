package com.visionoffline.next.notification

import android.app.Notification
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.visionoffline.next.ui.island.MonotonicTimerCalculator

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
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)
            ?.toString()
            ?.trim()
            ?.takeIf(String::isNotEmpty)

        val rawText = extractMessageText(extras)
            ?.toString()
            ?.trim()
            ?.takeIf(String::isNotEmpty)

        val progress = extras.getInt(Notification.EXTRA_PROGRESS, -1)
        val progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val progressIndeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        val hasProgress = progressMax > 0 && progress >= 0

        val isMedia = isMediaNotification(notification)
        val isTimer = isTimerNotification(notification)

        if (rawTitle == null && rawText == null && !isTimer && !isMedia) return null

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

        // Real MediaSession metadata (never fabricated)
        val mediaToken = if (isMedia) extractMediaToken(notification) else null
        val mediaController = mediaToken?.let { token ->
            runCatching { MediaController(this, token) }.getOrNull()
        }
        val mediaMetadata = runCatching { mediaController?.metadata }.getOrNull()
        val playbackState = runCatching { mediaController?.playbackState }.getOrNull()

        val isPlaying = if (isMedia) resolveMediaPlaying(notification, playbackState) else false

        val resolvedTitle = when {
            isMedia -> mediaMetadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() } ?: rawTitle
            isTimer -> rawTitle ?: "Timer"
            else -> rawTitle
        }

        val mediaArtist = if (isMedia) {
            mediaMetadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
                ?: mediaMetadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.takeIf { it.isNotBlank() }
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }

        val albumArt = if (isMedia) {
            val fromMeta = mediaMetadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: mediaMetadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            val rawArt = fromMeta ?: extractLargeIconBitmap(notification)
            rawArt?.let(::scaleBitmapSafely)
        } else {
            null
        }

        val primaryAction = when {
            isMedia -> findActionByKeywords(notification, listOf("pause", "play", "jeda", "putar"))
            isTimer -> findActionByKeywords(notification, listOf("pause", "resume", "jeda", "lanjut"))
            else -> null
        }

        val secondaryAction = if (isTimer) {
            findActionByKeywords(
                notification,
                listOf("cancel", "delete", "stop", "reset", "hapus", "batal", "berhenti"),
                exclude = primaryAction
            )
        } else {
            null
        }

        val prevAction = if (isMedia) {
            findActionByKeywords(notification, listOf("prev", "previous", "sebelum", "rewind"), allowFallback = false)
        } else {
            null
        }

        val nextAction = if (isMedia) {
            findActionByKeywords(notification, listOf("next", "skip", "berikut", "forward"), allowFallback = false)
        } else {
            null
        }

        val timerElapsedAnchor = if (isTimer && notification.`when` > 0L) {
            MonotonicTimerCalculator.wallClockToElapsedAnchor(notification.`when`)
        } else {
            0L
        }

        val timerPaused = if (isTimer) {
            val label = primaryAction?.title?.toString()?.lowercase().orEmpty()
            label.contains("resume") || label.contains("start") || label.contains("lanjut") || label.contains("mulai")
        } else {
            false
        }

        return NotificationEvent(
            key = sbn.key,
            packageName = sbn.packageName,
            title = resolvedTitle,
            text = rawText,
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
            timerElapsedAnchorMs = timerElapsedAnchor,
            timerTotalDurationMs = 0L,
            timerIsPaused = timerPaused,
            mediaArtist = mediaArtist,
            mediaAlbumArt = albumArt,
            mediaDurationMs = mediaMetadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L,
            mediaPositionMs = playbackState?.position?.coerceAtLeast(0L) ?: 0L,
            mediaPositionUpdateElapsedMs = playbackState?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime(),
            mediaPlaybackSpeed = if ((playbackState?.playbackSpeed ?: 0f) > 0f) playbackState!!.playbackSpeed else 1f,
            mediaToken = mediaToken,
            isPlaying = isPlaying,
            isClearable = sbn.isClearable,
            visibility = notification.visibility,
            contentIntent = notification.contentIntent,
            primaryActionIntent = primaryAction?.actionIntent,
            primaryActionLabel = primaryAction?.title?.toString(),
            secondaryActionIntent = secondaryAction?.actionIntent,
            secondaryActionLabel = secondaryAction?.title?.toString(),
            previousActionIntent = prevAction?.actionIntent,
            nextActionIntent = nextAction?.actionIntent
        )
    }

    private fun extractMediaToken(notification: Notification): MediaSession.Token? {
        val extras = notification.extras ?: Bundle.EMPTY
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
            } else {
                @Suppress("DEPRECATION")
                extras.getParcelable(Notification.EXTRA_MEDIA_SESSION) as? MediaSession.Token
            }
        }.getOrNull()
    }

    private fun extractLargeIconBitmap(notification: Notification): Bitmap? {
        val largeIcon = notification.getLargeIcon() ?: return null
        val drawable = runCatching { largeIcon.loadDrawable(this) }.getOrNull() ?: return null
        return if (drawable is BitmapDrawable) drawable.bitmap else null
    }

    private fun scaleBitmapSafely(bitmap: Bitmap): Bitmap {
        val maxPx = 192
        val w = bitmap.width
        val h = bitmap.height
        if (w <= maxPx && h <= maxPx) return bitmap
        val ratio = maxPx.toFloat() / maxOf(w, h).toFloat()
        return runCatching {
            Bitmap.createScaledBitmap(
                bitmap,
                (w * ratio).toInt().coerceAtLeast(1),
                (h * ratio).toInt().coerceAtLeast(1),
                true
            )
        }.getOrDefault(bitmap)
    }

    private fun resolveMediaPlaying(
        notification: Notification,
        playbackState: PlaybackState?
    ): Boolean {
        if (playbackState != null) {
            return playbackState.state == PlaybackState.STATE_PLAYING ||
                playbackState.state == PlaybackState.STATE_BUFFERING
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
        keywords: List<String>,
        exclude: Notification.Action? = null,
        allowFallback: Boolean = true
    ): Notification.Action? {
        val actions = notification.actions ?: return null
        return actions.firstOrNull { action ->
            action !== exclude &&
                action.actionIntent != null &&
                keywords.any { kw ->
                    action.title?.toString()?.lowercase().orEmpty().contains(kw)
                }
        } ?: if (allowFallback) {
            actions.firstOrNull { it !== exclude && it.actionIntent != null }
        } else {
            null
        }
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
