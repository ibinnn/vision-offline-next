package com.visionoffline.next.notification

import android.app.Notification
import java.util.concurrent.ConcurrentHashMap

/** In-memory reply actions, keyed by the system notification key. */
object NotificationActionStore {
    private val actions = ConcurrentHashMap<String, Notification.Action>()

    fun update(key: String, notification: Notification) {
        val action = notification.actions?.firstOrNull { candidate ->
            candidate.remoteInputs?.any { it.allowFreeFormInput } == true
        }
        if (action == null) actions.remove(key) else actions[key] = action
    }

    fun get(key: String): Notification.Action? = actions[key]
    fun remove(key: String) { actions.remove(key) }
    fun clear() { actions.clear() }
}
