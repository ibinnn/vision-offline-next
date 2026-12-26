package com.visionoffline.next.notification

import android.app.Notification
import android.app.PendingIntent
import android.graphics.Bitmap
import android.media.session.MediaSession

/**
 * Classifies active notifications so Nexa Dynamic Island can render specialized
 * compact pills (WhatsApp-style, Music Player, Timer/Stopwatch, Download Progress).
 */
enum class NotificationKind {
    STANDARD,
    MEDIA,
    TIMER,
    PROGRESS
}

/**
 * A privacy-conscious, in-memory representation of a notification.
 *
 * Message text, bitmaps, and PendingIntents are kept only in process memory.
 * Do not log this object or persist it without an explicit user-facing setting.
 */
data class NotificationEvent(
    val key: String,
    val packageName: String,
    val title: String?,
    val text: String?,
    val category: String?,
    val postedAt: Long,
    val isOngoing: Boolean,
    val isGroupSummary: Boolean,
    val kind: NotificationKind = NotificationKind.STANDARD,
    val progress: Int = -1,
    val progressMax: Int = 0,
    val progressIndeterminate: Boolean = false,
    val messageCount: Int = 1,
    val usesChronometer: Boolean = false,
    val chronometerCountDown: Boolean = false,
    val chronometerBase: Long = 0L,
    val timerElapsedAnchorMs: Long = 0L,
    val timerTotalDurationMs: Long = 0L,
    val timerIsPaused: Boolean = false,
    val mediaArtist: String? = null,
    val mediaAlbumArt: Bitmap? = null,
    val mediaDurationMs: Long = 0L,
    val mediaPositionMs: Long = 0L,
    val mediaPositionUpdateElapsedMs: Long = 0L,
    val mediaPlaybackSpeed: Float = 1f,
    val mediaToken: MediaSession.Token? = null,
    val isPlaying: Boolean = false,
    val isClearable: Boolean = true,
    val visibility: Int = Notification.VISIBILITY_PUBLIC,
    val contentIntent: PendingIntent? = null,
    val primaryActionIntent: PendingIntent? = null,
    val primaryActionLabel: String? = null,
    val secondaryActionIntent: PendingIntent? = null,
    val secondaryActionLabel: String? = null,
    val previousActionIntent: PendingIntent? = null,
    val nextActionIntent: PendingIntent? = null
) {
    val progressPercent: Int
        get() = when {
            progressMax <= 0 || progress < 0 -> -1
            else -> ((progress * 100L) / progressMax).toInt().coerceIn(0, 100)
        }
}

/**
 * Enforces lock-screen content redaction rules when device is locked.
 */
object NotificationPrivacyHelper {
    fun shouldRedactContent(
        visibility: Int,
        isDeviceLocked: Boolean,
        hideSensitiveOnLockScreen: Boolean
    ): Boolean {
        if (!isDeviceLocked || !hideSensitiveOnLockScreen) return false
        return visibility == Notification.VISIBILITY_PRIVATE ||
            visibility == Notification.VISIBILITY_SECRET
    }

    fun safeTitle(event: NotificationEvent, redacted: Boolean, appLabelFallback: String): String {
        if (redacted && event.visibility == Notification.VISIBILITY_SECRET) {
            return "Notifikasi tersembunyi"
        }
        return if (redacted) {
            appLabelFallback
        } else {
            event.title?.takeIf { it.isNotBlank() } ?: appLabelFallback
        }
    }

    fun safeBody(event: NotificationEvent, redacted: Boolean): String {
        if (redacted) return "Konten disembunyikan di layar kunci"
        return event.text?.takeIf { it.isNotBlank() } ?: event.packageName
    }
}

enum class NotificationChange {
    POSTED,
    REMOVED
}

data class NotificationUpdate(
    val change: NotificationChange,
    val event: NotificationEvent
)

/** In-process notification state shared by the listener and presentation layer. */
object NotificationEventStore {
    fun interface Observer {
        fun onNotificationUpdate(update: NotificationUpdate)
    }

    interface ActionBridge {
        fun dismiss(key: String)
        fun dismissAllClearable()
    }

    private val observers = java.util.concurrent.CopyOnWriteArraySet<Observer>()
    private val active = LinkedHashMap<String, NotificationEvent>()
    @Volatile
    private var actionBridge: ActionBridge? = null

    fun setActionBridge(bridge: ActionBridge?) {
        actionBridge = bridge
    }

    fun requestDismiss(key: String) {
        val bridge = actionBridge
        if (bridge != null) {
            bridge.dismiss(key)
        } else {
            // Fallback local removal if listener isn't bound yet.
            val removed = synchronized(this) { active.remove(key) }
            if (removed != null) {
                observers.forEach { observer ->
                    runCatching {
                        observer.onNotificationUpdate(NotificationUpdate(NotificationChange.REMOVED, removed))
                    }
                }
            }
        }
    }

    fun requestDismissAll() {
        val bridge = actionBridge
        if (bridge != null) {
            bridge.dismissAllClearable()
        } else {
            val removed = synchronized(this) {
                val clearable = active.values.filter { it.isClearable }
                clearable.forEach { active.remove(it.key) }
                clearable
            }
            removed.forEach { event ->
                observers.forEach { observer ->
                    runCatching {
                        observer.onNotificationUpdate(NotificationUpdate(NotificationChange.REMOVED, event))
                    }
                }
            }
        }
    }

    @Synchronized
    fun activeSnapshot(): List<NotificationEvent> = active.values.toList()

    @Synchronized
    fun latestStandard(): NotificationEvent? =
        active.values.lastOrNull { it.kind == NotificationKind.STANDARD || it.kind == NotificationKind.PROGRESS }

    @Synchronized
    fun latestOfKind(kind: NotificationKind): NotificationEvent? =
        active.values.lastOrNull { it.kind == kind }

    @Synchronized
    fun countForPackage(packageName: String): Int =
        active.values.count { it.packageName == packageName && it.kind != NotificationKind.MEDIA }

    fun addObserver(observer: Observer) {
        observers.add(observer)
    }

    fun removeObserver(observer: Observer) {
        observers.remove(observer)
    }

    fun publish(update: NotificationUpdate) {
        synchronized(this) {
            when (update.change) {
                NotificationChange.POSTED -> {
                    active.remove(update.event.key)
                    active[update.event.key] = update.event
                }
                NotificationChange.REMOVED -> active.remove(update.event.key)
            }
        }
        observers.forEach { observer ->
            runCatching { observer.onNotificationUpdate(update) }
        }
    }

    @Synchronized
    fun clear() {
        active.clear()
    }
}
