package com.visionoffline.next.notification

import android.app.Notification
import android.os.Bundle

/**
 * Content fingerprint used to avoid replaying unchanged notification updates.
 * It deliberately excludes package-private or secret data and is never persisted.
 */
internal object NotificationSignature {
    fun of(notification: Notification): String {
        val extras = notification.extras ?: Bundle.EMPTY
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        val latest = messages
            ?.asSequence()
            ?.filterIsInstance<Bundle>()
            ?.lastOrNull()

        val messageText = latest?.getCharSequence("text")?.toString().orEmpty()
        val messageTime = latest?.getLong("time", 0L) ?: 0L
        val messageUri = latest?.get("uri")?.toString()
            ?: latest?.get("dataUri")?.toString()
            ?: latest?.getBundle("extras")?.let { nested ->
                nested.get("uri")?.toString() ?: nested.get("dataUri")?.toString()
            }.orEmpty()

        return listOf(
            extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty(),
            messages?.size?.toString().orEmpty(),
            messageTime.toString(),
            messageText,
            latest?.getBundle("person")?.getCharSequence("name")?.toString().orEmpty(),
            messageUri,
            extras.getInt(Notification.EXTRA_PROGRESS, -1).toString(),
            extras.getInt(Notification.EXTRA_PROGRESS_MAX, -1).toString(),
            extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false).toString()
        ).joinToString(separator = "|")
    }
}
