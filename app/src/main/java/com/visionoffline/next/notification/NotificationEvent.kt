package com.visionoffline.next.notification

/**
 * A privacy-conscious, in-memory representation of a notification.
 *
 * Message text is kept only in process memory. Do not log this object or persist it
 * without an explicit user-facing history setting.
 */
data class NotificationEvent(
    val key: String,
    val packageName: String,
    val title: String?,
    val text: String?,
    val senderName: String? = null,
    val isDownload: Boolean = false,
    val category: String?,
    val postedAt: Long,
    val isOngoing: Boolean,
    val isGroupSummary: Boolean,
    val chronometerBaseMillis: Long? = null,
    val chronometerCountDown: Boolean = false,
    val downloadProgress: Int? = null,
    val downloadProgressMax: Int? = null,
    val downloadProgressIndeterminate: Boolean = false
)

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

    private val observers = java.util.concurrent.CopyOnWriteArraySet<Observer>()
    private val active = LinkedHashMap<String, NotificationEvent>()

    @Synchronized
    fun activeSnapshot(): List<NotificationEvent> = active.values.toList()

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
                    // Move updated notifications to the end so the newest event is first
                    // in the island's "latest notification" selection.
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
