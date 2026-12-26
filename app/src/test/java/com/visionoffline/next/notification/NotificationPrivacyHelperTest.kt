package com.visionoffline.next.notification

import android.app.Notification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPrivacyHelperTest {

    @Test
    fun redactsPrivateAndSecretNotificationsWhenDeviceLocked() {
        assertTrue(NotificationPrivacyHelper.shouldRedactContent(Notification.VISIBILITY_PRIVATE, true, true))
        assertTrue(NotificationPrivacyHelper.shouldRedactContent(Notification.VISIBILITY_SECRET, true, true))
        assertFalse(NotificationPrivacyHelper.shouldRedactContent(Notification.VISIBILITY_PUBLIC, true, true))
        assertFalse(NotificationPrivacyHelper.shouldRedactContent(Notification.VISIBILITY_PRIVATE, false, true))
        assertFalse(NotificationPrivacyHelper.shouldRedactContent(Notification.VISIBILITY_SECRET, true, false))
    }

    @Test
    fun masksSensitiveTitleAndBodyTextProperly() {
        val secretEvent = NotificationEvent(
            key = "k1",
            packageName = "com.example.chat",
            title = "Alice",
            text = "OTP: 123456",
            category = null,
            postedAt = 0L,
            isOngoing = false,
            isGroupSummary = false,
            visibility = Notification.VISIBILITY_SECRET
        )
        assertEquals("Notifikasi tersembunyi", NotificationPrivacyHelper.safeTitle(secretEvent, true, "Chat"))
        assertEquals("Konten disembunyikan di layar kunci", NotificationPrivacyHelper.safeBody(secretEvent, true))
        assertEquals("Alice", NotificationPrivacyHelper.safeTitle(secretEvent, false, "Chat"))
        assertEquals("OTP: 123456", NotificationPrivacyHelper.safeBody(secretEvent, false))

        val privateEvent = secretEvent.copy(visibility = Notification.VISIBILITY_PRIVATE)
        assertEquals("Chat", NotificationPrivacyHelper.safeTitle(privateEvent, true, "Chat"))
    }
}
