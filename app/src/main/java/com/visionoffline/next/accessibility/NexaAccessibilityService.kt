package com.visionoffline.next.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.text.TextUtils
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Privacy-minimal AccessibilityService used strictly to obtain a
 * [WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY] window so that Nexa's
 * Dynamic Island can render inside the status bar area centered on the front
 * camera cutout on Xiaomi/POCO HyperOS and modern Android versions.
 *
 * Security invariants:
 * - `canRetrieveWindowContent="false"`
 * - `accessibilityEventTypes=""`
 * - `canPerformGestures="false"`
 * - Reads zero screen content and performs zero automated actions.
 */
class NexaAccessibilityService : AccessibilityService() {

    fun interface ConnectionListener {
        fun onConnectionChanged(service: NexaAccessibilityService?)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        notifyListeners(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally empty: Nexa does not inspect or log accessibility events.
    }

    override fun onInterrupt() {
        // No feedback/speech/gesture actions to interrupt.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) {
            instance = null
            notifyListeners(null)
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            notifyListeners(null)
        }
        super.onDestroy()
    }

    fun overlayWindowManager(): WindowManager? =
        getSystemService(WindowManager::class.java)

    companion object {
        @Volatile
        var instance: NexaAccessibilityService? = null
            private set

        private val listeners = CopyOnWriteArraySet<ConnectionListener>()

        fun addConnectionListener(listener: ConnectionListener) {
            listeners.add(listener)
        }

        fun removeConnectionListener(listener: ConnectionListener) {
            listeners.remove(listener)
        }

        private fun notifyListeners(service: NexaAccessibilityService?) {
            listeners.forEach { listener ->
                runCatching { listener.onConnectionChanged(service) }
            }
        }

        fun isConnected(): Boolean = instance != null

        fun isAccessibilityEnabled(context: Context): Boolean {
            if (instance != null) return true
            val enabled = runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
            }.getOrNull() ?: return false

            val expected = ComponentName(
                context,
                NexaAccessibilityService::class.java
            ).flattenToString()
            val expectedShort = ComponentName(
                context,
                NexaAccessibilityService::class.java
            ).flattenToShortString()

            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabled)
            while (splitter.hasNext()) {
                val entry = splitter.next()
                if (entry.equals(expected, ignoreCase = true) ||
                    entry.equals(expectedShort, ignoreCase = true)
                ) {
                    return true
                }
            }
            return false
        }
    }
}
