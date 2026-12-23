package com.visionoffline.next.notification

import android.app.Notification
import java.util.concurrent.ConcurrentHashMap

/** Notification actions are retained in memory and keyed by the system notification key. */
object NotificationActionStore {
    private val actions = ConcurrentHashMap<String, List<Notification.Action>>()

    fun update(key: String, notification: Notification) {
        val available = notification.actions?.filter { it.actionIntent != null }.orEmpty()
        if (available.isEmpty()) actions.remove(key) else actions[key] = available
    }

    /** The first free-form RemoteInput action is used for inline replies. */
    fun get(key: String): Notification.Action? = actions[key]
        ?.firstOrNull { action -> action.remoteInputs?.any { it.allowFreeFormInput } == true }

    /** Non-text actions can be exposed as universal notification controls. */
    fun getActions(key: String): List<Notification.Action> = actions[key]
        .orEmpty()
        .filter { action -> action.remoteInputs.isNullOrEmpty() && !action.title.isNullOrBlank() }
        .take(3)

    fun remove(key: String) { actions.remove(key) }
    fun clear() { actions.clear() }
}
