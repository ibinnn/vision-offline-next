package com.visionoffline.next.notification

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Notification access entry point.
 *
 * The production implementation will be added after verifying the original app's
 * notification filtering, grouping, privacy, and inline-reply behavior.
 */
class VisionNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "Notification listener connected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        // TODO: implement verified notification forwarding and privacy rules.
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        // TODO: synchronize removal with the island presentation layer.
    }

    private companion object {
        const val TAG = "VisionNotification"
    }
}
