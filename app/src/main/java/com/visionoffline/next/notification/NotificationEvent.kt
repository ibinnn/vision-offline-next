package com.visionoffline.next.notification

import android.app.PendingIntent
import android.app.RemoteInput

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
 * Holds an in-memory free-form RemoteInput reply target from a notification action.
 * Never persisted or logged.
 */
data class ReplyAction(
    val pendingIntent: PendingIntent,
    val remoteInput: RemoteInput,
    val label: String
)

/**
 * A privacy-conscious, in-memory representation of a notification.
 *
 * Message text and PendingIntents are kept only in process memory. Do not log
 * this object or persist it without an explicit user-facing history setting.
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
    val mediaArtist: String? = null,
    val isPlaying: Boolean = false,
    val isClearable: Boolean = true,
    val contentIntent: PendingIntent? = null,
    val primaryActionIntent: PendingIntent? = null,
    val primaryActionLabel: String? = null,
    val replyAction: ReplyAction? = null
) {
    val progressPercent: Int
        get() = when {
            progressMax <= 0 || progress < 0 -> -1
            else -> ((progress * 100L) / progressMax).toInt().coerceIn(0, 100)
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
