package com.visionoffline.next.dashboard

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class UpcomingEvent(
    val title: String,
    val timeLabel: String,
    val hasCalendarPermission: Boolean,
    val isRealEvent: Boolean
)

/**
 * Reads the next upcoming local calendar event when READ_CALENDAR is explicitly
 * granted by the user. Never crashes or requests permissions silently.
 */
object CalendarHelper {
    private val indonesian = Locale("id", "ID")

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

    fun nextEvent(context: Context): UpcomingEvent {
        if (!hasPermission(context)) {
            return UpcomingEvent(
                title = "Aktifkan akses kalender",
                timeLabel = "Untuk melihat jadwal mendatang di sini",
                hasCalendarPermission = false,
                isRealEvent = false
            )
        }

        val now = System.currentTimeMillis()
        val endRange = now + 7L * 24L * 60L * 60L * 1000L

        val queried = runCatching {
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                .appendPath(now.toString())
                .appendPath(endRange.toString())
                .build()

            val projection = arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.ALL_DAY
            )

            context.contentResolver.query(
                uri,
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val title = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: "Acara"
                    val begin = cursor.getLong(1)
                    val allDay = cursor.getInt(2) != 0
                    title to formatWhen(begin, allDay)
                } else {
                    null
                }
            }
        }.getOrNull()

        return if (queried != null) {
            UpcomingEvent(
                title = queried.first,
                timeLabel = queried.second,
                hasCalendarPermission = true,
                isRealEvent = true
            )
        } else {
            UpcomingEvent(
                title = "Tidak ada acara terdekat",
                timeLabel = "7 hari ke depan kosong",
                hasCalendarPermission = true,
                isRealEvent = false
            )
        }
    }

    private fun formatWhen(beginMillis: Long, allDay: Boolean): String {
        val today = Calendar.getInstance()
        val eventCal = Calendar.getInstance().apply { timeInMillis = beginMillis }
        val dayPrefix = when {
            today.get(Calendar.YEAR) == eventCal.get(Calendar.YEAR) &&
                today.get(Calendar.DAY_OF_YEAR) == eventCal.get(Calendar.DAY_OF_YEAR) -> "Hari ini"
            today.get(Calendar.YEAR) == eventCal.get(Calendar.YEAR) &&
                today.get(Calendar.DAY_OF_YEAR) + 1 == eventCal.get(Calendar.DAY_OF_YEAR) -> "Besok"
            else -> SimpleDateFormat("EEE, d MMM", indonesian).format(Date(beginMillis)).replace(".", "")
        }
        return if (allDay) {
            "$dayPrefix · Sepanjang hari"
        } else {
            val time = SimpleDateFormat("HH.mm", indonesian).format(Date(beginMillis))
            "$dayPrefix · $time"
        }
    }
}
