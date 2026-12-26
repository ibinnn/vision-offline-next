package com.visionoffline.next.notification

import android.app.Notification
import android.os.Bundle

/**
 * Content fingerprint used to avoid replaying unchanged notification updates.
 * Includes progress and chronometer metadata so live download/timer/media
 * updates are forwarded properly while identical refreshes stay deduplicated.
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

        val progress = extras.getInt(Notification.EXTRA_PROGRESS, -1)
        val progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        val showChrono = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        val actionTitles = notification.actions
            ?.joinToString(",") { it.title?.toString().orEmpty() }
            .orEmpty()

        return listOf(
            notification.category.orEmpty(),
            extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty(),
            messages?.size?.toString().orEmpty(),
            messageTime.toString(),
            messageText,
            messageUri,
            progress.toString(),
            progressMax.toString(),
            indeterminate.toString(),
            showChrono.toString(),
            notification.`when`.toString(),
            actionTitles
        ).joinToString(separator = "|")
    }
}
