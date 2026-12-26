package com.visionoffline.next.dashboard

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class DeviceStatus(
    val greeting: String,
    val subtitle: String,
    val clockText: String,
    val dateText: String,
    val batteryPercent: Int,
    val isCharging: Boolean
)

/** Reads local device clock, Indonesian greeting, and battery state safely with zero permissions. */
object DeviceStatusHelper {
    private val indonesian = Locale("id", "ID")

    fun snapshot(context: Context): DeviceStatus {
        val now = Calendar.getInstance()
        val hour = now.get(Calendar.HOUR_OF_DAY)
        val (greeting, subtitle) = when (hour) {
            in 4..10 -> "Selamat Pagi!" to "Semoga harimu menyenangkan"
            in 11..14 -> "Selamat Siang!" to "Tetap fokus & produktif"
            in 15..17 -> "Selamat Sore!" to "Waktunya rehat sejenak"
            else -> "Selamat Malam!" to "Istirahat yang cukup ya"
        }

        val clockText = SimpleDateFormat("HH:mm", indonesian).format(Date(now.timeInMillis))
        val dateText = SimpleDateFormat("EEE, d MMM", indonesian)
            .format(Date(now.timeInMillis))
            .replace(".", "")

        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100) else 100
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        return DeviceStatus(
            greeting = greeting,
            subtitle = subtitle,
            clockText = clockText,
            dateText = dateText,
            batteryPercent = percent,
            isCharging = charging
        )
    }

    fun formatRelativeTime(postedAtMillis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        val diffSec = ((nowMillis - postedAtMillis) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "now"
            diffSec < 3600L -> "${diffSec / 60L}m"
            diffSec < 86_400L -> "${diffSec / 3600L}j"
            else -> "${diffSec / 86_400L}h"
        }
    }

    fun formatChronometer(
        baseTimeMillis: Long,
        countDown: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val deltaMillis = if (countDown) {
            (baseTimeMillis - nowMillis).coerceAtLeast(0L)
        } else {
            (nowMillis - baseTimeMillis).coerceAtLeast(0L)
        }
        val totalSeconds = deltaMillis / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) {
            String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }
}
