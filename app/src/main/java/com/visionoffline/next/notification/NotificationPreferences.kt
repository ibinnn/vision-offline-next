package com.visionoffline.next.notification

import android.content.Context

/**
 * User-controlled notification visibility preferences.
 *
 * Values are stored locally only. Package names are not uploaded or synchronized.
 */
object NotificationPreferences {
    private const val FILE_NAME = "vision_notification_preferences"
    private const val KEY_ENABLED = "notif"
    private const val KEY_BLOCKED_PACKAGES = "notif_blocked"

    fun isEnabled(context: Context): Boolean =
        preferences(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun blockedPackages(context: Context): Set<String> =
        preferences(context).getStringSet(KEY_BLOCKED_PACKAGES, emptySet()).orEmpty().toSet()

    fun isPackageBlocked(context: Context, packageName: String): Boolean =
        preferences(context).getStringSet(KEY_BLOCKED_PACKAGES, emptySet())
            ?.contains(packageName) == true

    fun setPackageBlocked(context: Context, packageName: String, blocked: Boolean) {
        val prefs = preferences(context)
        val updated = prefs.getStringSet(KEY_BLOCKED_PACKAGES, emptySet())
            .orEmpty()
            .toMutableSet()

        if (blocked) updated.add(packageName) else updated.remove(packageName)

        prefs.edit().putStringSet(KEY_BLOCKED_PACKAGES, updated).apply()
    }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
}
