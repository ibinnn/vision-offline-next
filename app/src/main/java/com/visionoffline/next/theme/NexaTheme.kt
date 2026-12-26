package com.visionoffline.next.theme

import android.content.Context
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.Color

/**
 * Curated dark-glass gradient themes matching the Nexa mockup "Pilihan Tema".
 */
data class NexaThemeSpec(
    val id: String,
    val name: String,
    val backgroundTopHex: Long,
    val backgroundMidHex: Long,
    val backgroundBottomHex: Long,
    val glassSurfaceHex: Long,
    val glassBorderHex: Long,
    val accentStartHex: Long,
    val accentEndHex: Long,
    val accentSoftHex: Long,
    val glowHex: Long
) {
    val backgroundTop: Color get() = Color(backgroundTopHex)
    val backgroundMid: Color get() = Color(backgroundMidHex)
    val backgroundBottom: Color get() = Color(backgroundBottomHex)
    val glassSurface: Color get() = Color(glassSurfaceHex)
    val glassBorder: Color get() = Color(glassBorderHex)
    val accentStart: Color get() = Color(accentStartHex)
    val accentEnd: Color get() = Color(accentEndHex)
    val accentSoft: Color get() = Color(accentSoftHex)
    val glow: Color get() = Color(glowHex)

    val bgTopInt: Int get() = backgroundTopHex.toInt()
    val bgBottomInt: Int get() = backgroundBottomHex.toInt()
    val glassSurfaceInt: Int get() = glassSurfaceHex.toInt()
    val glassBorderInt: Int get() = glassBorderHex.toInt()
    val accentStartInt: Int get() = accentStartHex.toInt()
    val accentEndInt: Int get() = accentEndHex.toInt()
    val accentSoftInt: Int get() = accentSoftHex.toInt()
    val glowInt: Int get() = glowHex.toInt()
    val whiteMutedInt: Int get() = AndroidColor.argb(185, 226, 232, 255)
    val whiteDimInt: Int get() = AndroidColor.argb(135, 198, 208, 245)
}

object NexaThemes {
    val AuroraBlue = NexaThemeSpec(
        id = "aurora_blue",
        name = "Aurora Blue",
        backgroundTopHex = 0xFF0A1026,
        backgroundMidHex = 0xFF142156,
        backgroundBottomHex = 0xFF080B1A,
        glassSurfaceHex = 0xCC162148,
        glassBorderHex = 0x557AA8FF,
        accentStartHex = 0xFF4F8CFF,
        accentEndHex = 0xFF8B5CF6,
        accentSoftHex = 0x334F8CFF,
        glowHex = 0xFF60A5FA
    )

    val NebulaPurple = NexaThemeSpec(
        id = "nebula_purple",
        name = "Nebula Purple",
        backgroundTopHex = 0xFF120B29,
        backgroundMidHex = 0xFF2B175E,
        backgroundBottomHex = 0xFF0B0719,
        glassSurfaceHex = 0xCC22154A,
        glassBorderHex = 0x55B57BFF,
        accentStartHex = 0xFFA855F7,
        accentEndHex = 0xFF6366F1,
        accentSoftHex = 0x33A855F7,
        glowHex = 0xFFC084FC
    )

    val SunsetCoral = NexaThemeSpec(
        id = "sunset_coral",
        name = "Sunset Coral",
        backgroundTopHex = 0xFF1D0D1F,
        backgroundMidHex = 0xFF4A1B3D,
        backgroundBottomHex = 0xFF110712,
        glassSurfaceHex = 0xCC351730,
        glassBorderHex = 0x55FF8FB1,
        accentStartHex = 0xFFFF6B8A,
        accentEndHex = 0xFFFFA07A,
        accentSoftHex = 0x33FF6B8A,
        glowHex = 0xFFFB7185
    )

    val CyberTeal = NexaThemeSpec(
        id = "cyber_teal",
        name = "Cyber Teal",
        backgroundTopHex = 0xFF061B24,
        backgroundMidHex = 0xFF0B3B49,
        backgroundBottomHex = 0xFF041016,
        glassSurfaceHex = 0xCC0D2E3A,
        glassBorderHex = 0x554DE8E0,
        accentStartHex = 0xFF2DD4BF,
        accentEndHex = 0xFF38BDF8,
        accentSoftHex = 0x332DD4BF,
        glowHex = 0xFF5EEAD4
    )

    val all: List<NexaThemeSpec> = listOf(AuroraBlue, NebulaPurple, SunsetCoral, CyberTeal)

    fun byId(id: String?): NexaThemeSpec =
        all.firstOrNull { it.id == id } ?: AuroraBlue
}

/**
 * Visual appearance modes sharing the exact same activity state & interaction engine.
 */
enum class IslandAppearance(val id: String, val label: String) {
    CLASSIC_ISLAND("classic_island", "Classic Island"),
    NEXA_GLASS("nexa_glass", "Nexa Glass");

    companion object {
        fun byId(id: String?): IslandAppearance =
            entries.firstOrNull { it.id == id } ?: CLASSIC_ISLAND
    }
}

/**
 * Snapshot of visual & behavioral preferences pushed over [NexaSettingsBus]
 * so switching modes never restarts the overlay service.
 */
data class NexaSettingsSnapshot(
    val theme: NexaThemeSpec,
    val appearance: IslandAppearance,
    val animationsEnabled: Boolean,
    val showIdleIcon: Boolean,
    val tapToExpand: Boolean,
    val hideSensitiveOnLockScreen: Boolean,
    val offsetXDp: Int,
    val offsetYDp: Int
)

/**
 * Local-only visual preferences for Nexa Dynamic Island and dashboard.
 */
object NexaPreferences {
    private const val FILE_NAME = "nexa_visual_preferences"
    private const val KEY_THEME_ID = "theme_id"
    private const val KEY_APPEARANCE_ID = "appearance_id"
    private const val KEY_ANIMATIONS_ENABLED = "animations_enabled"
    private const val KEY_SHOW_IDLE_ICON = "show_idle_icon"
    private const val KEY_TAP_TO_EXPAND = "tap_to_expand"
    private const val KEY_HIDE_ON_LOCKSCREEN = "hide_sensitive_on_lockscreen"
    private const val KEY_OFFSET_X_DP = "cutout_offset_x_dp"
    private const val KEY_OFFSET_Y_DP = "cutout_offset_y_dp"
    private const val KEY_AUTO_HIDE_MS = "auto_hide_ms"
    private const val KEY_OVERLAY_RUNNING = "overlay_running"

    private const val DEFAULT_AUTO_HIDE_MS = 5_500L

    const val MIN_OFFSET_X_DP = -120
    const val MAX_OFFSET_X_DP = 120
    const val MIN_OFFSET_Y_DP = -40
    const val MAX_OFFSET_Y_DP = 40

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun snapshot(context: Context): NexaSettingsSnapshot = NexaSettingsSnapshot(
        theme = getTheme(context),
        appearance = getAppearance(context),
        animationsEnabled = isAnimationsEnabled(context),
        showIdleIcon = isShowIdleIcon(context),
        tapToExpand = isTapToExpand(context),
        hideSensitiveOnLockScreen = isHideSensitiveOnLockScreen(context),
        offsetXDp = getOffsetXDp(context),
        offsetYDp = getOffsetYDp(context)
    )

    fun getThemeId(context: Context): String =
        prefs(context).getString(KEY_THEME_ID, NexaThemes.AuroraBlue.id) ?: NexaThemes.AuroraBlue.id

    fun getTheme(context: Context): NexaThemeSpec =
        NexaThemes.byId(getThemeId(context))

    fun setThemeId(context: Context, id: String) {
        prefs(context).edit().putString(KEY_THEME_ID, id).apply()
        NexaSettingsBus.notifyChanged(context)
    }

    fun getAppearance(context: Context): IslandAppearance =
        IslandAppearance.byId(prefs(context).getString(KEY_APPEARANCE_ID, IslandAppearance.CLASSIC_ISLAND.id))

    fun setAppearance(context: Context, appearance: IslandAppearance) {
        prefs(context).edit().putString(KEY_APPEARANCE_ID, appearance.id).apply()
        NexaSettingsBus.notifyChanged(context)
    }

    fun isAnimationsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ANIMATIONS_ENABLED, true)

    fun setAnimationsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ANIMATIONS_ENABLED, enabled).apply()
        NexaSettingsBus.notifyChanged(context)
    }

    fun isShowIdleIcon(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_IDLE_ICON, true)

    fun setShowIdleIcon(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_IDLE_ICON, show).apply()
        NexaSettingsBus.notifyChanged(context)
    }

    fun isTapToExpand(context: Context): Boolean =
        prefs(context).getBoolean(KEY_TAP_TO_EXPAND, false)

    fun setTapToExpand(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_TAP_TO_EXPAND, enabled).apply()
        NexaSettingsBus.notifyChanged(context)
    }

    fun isHideSensitiveOnLockScreen(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HIDE_ON_LOCKSCREEN, true)

    fun setHideSensitiveOnLockScreen(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HIDE_ON_LOCKSCREEN, enabled).apply()
        NexaSettingsBus.notifyChanged(context)
    }

    fun getOffsetXDp(context: Context): Int =
        prefs(context).getInt(KEY_OFFSET_X_DP, 0).coerceIn(MIN_OFFSET_X_DP, MAX_OFFSET_X_DP)

    fun setOffsetXDp(context: Context, dp: Int) {
        prefs(context).edit().putInt(KEY_OFFSET_X_DP, dp.coerceIn(MIN_OFFSET_X_DP, MAX_OFFSET_X_DP)).apply()
        NexaSettingsBus.notifyChanged(context)
    }

    fun getOffsetYDp(context: Context): Int =
        prefs(context).getInt(KEY_OFFSET_Y_DP, 0).coerceIn(MIN_OFFSET_Y_DP, MAX_OFFSET_Y_DP)

    fun setOffsetYDp(context: Context, dp: Int) {
        prefs(context).edit().putInt(KEY_OFFSET_Y_DP, dp.coerceIn(MIN_OFFSET_Y_DP, MAX_OFFSET_Y_DP)).apply()
        NexaSettingsBus.notifyChanged(context)
    }

    fun getAutoHideMs(context: Context): Long =
        prefs(context).getLong(KEY_AUTO_HIDE_MS, DEFAULT_AUTO_HIDE_MS)

    fun isOverlayRunning(context: Context): Boolean =
        prefs(context).getBoolean(KEY_OVERLAY_RUNNING, false)

    fun setOverlayRunning(context: Context, running: Boolean) {
        prefs(context).edit().putBoolean(KEY_OVERLAY_RUNNING, running).apply()
    }
}

/**
 * Lightweight in-process bus so the overlay service reacts instantly when theme,
 * appearance mode, gesture mode, cutout offset, or animation preferences change.
 */
object NexaSettingsBus {
    fun interface Listener {
        fun onSettingsChanged(settings: NexaSettingsSnapshot)
    }

    private val listeners = java.util.concurrent.CopyOnWriteArraySet<Listener>()

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun notifyChanged(context: Context) {
        val snapshot = NexaPreferences.snapshot(context)
        listeners.forEach { runCatching { it.onSettingsChanged(snapshot) } }
    }
}
