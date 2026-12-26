package com.visionoffline.next.ui.island

import com.visionoffline.next.notification.NotificationEvent
import java.util.Locale

/** Maps ongoing system notifications to compact, privacy-preserving live activity types. */
enum class LiveActivityType(val label: String, val glyph: String) {
    CALL("Panggilan", "☎"),
    NAVIGATION("Navigasi", "➤"),
    ALARM("Alarm", "◷"),
    TIMER("Timer", "◴"),
    SCREEN_RECORDING("Rekam layar", "●"),
    VOICE_RECORDING("Perekam suara", "◉"),
    DOWNLOAD("Unduhan", "↓"),
    MESSAGE("Pesan", "●"),
    GENERIC("Notifikasi", "●")
}

object LiveActivityClassifier {
    fun classify(event: NotificationEvent): LiveActivityType {
        val packageId = event.packageName.lowercase(Locale.ROOT)
        val content = listOfNotNull(event.title, event.text, event.senderName)
            .joinToString(" ").lowercase(Locale.ROOT)
        val category = event.category.orEmpty().lowercase(Locale.ROOT)

        return when {
            category == "call" || category == "missed_call" ||
                listOf("ongoing call", "panggilan berlangsung", "sedang menelepon").any(content::contains) ->
                LiveActivityType.CALL

            event.chronometerBaseMillis != null ||
                listOf("timer", "stopwatch", "hitung mundur", "pengatur waktu", "waktu tersisa").any(content::contains) ->
                LiveActivityType.TIMER

            listOf("screenrecorder", "screen_recorder", "screen recorder", "miui.screenrecorder")
                .any(packageId::contains) ||
                listOf("screen recording", "screen recorder", "rekam layar", "perekaman layar", "merekam layar")
                    .any(content::contains) ->
                LiveActivityType.SCREEN_RECORDING

            listOf("voice recorder", "voice recording", "audio recording", "perekam suara", "rekam suara")
                .any(content::contains) ->
                LiveActivityType.VOICE_RECORDING

            category == "alarm" ||
                (packageId.contains("clock") && listOf("alarm", "snooze", "dismiss", "bangun").any(content::contains)) ->
                LiveActivityType.ALARM

            listOf("com.google.android.apps.maps", "com.waze", "here.app", "tomtom", "maps.navigation")
                .any(packageId::contains) ||
                listOf("turn right", "turn left", "belok kanan", "belok kiri", "continue straight",
                    "lanjutkan perjalanan", "meter lagi", "km lagi", "navigating to", "sedang menavigasi")
                    .any(content::contains) ->
                LiveActivityType.NAVIGATION

            event.isDownload -> LiveActivityType.DOWNLOAD
            category in setOf("message", "social") -> LiveActivityType.MESSAGE
            else -> LiveActivityType.GENERIC
        }
    }

    fun shouldTakeMainSlot(type: LiveActivityType): Boolean = type in setOf(
        LiveActivityType.CALL,
        LiveActivityType.NAVIGATION,
        LiveActivityType.ALARM,
        LiveActivityType.TIMER,
        LiveActivityType.SCREEN_RECORDING,
        LiveActivityType.VOICE_RECORDING
    )
}
