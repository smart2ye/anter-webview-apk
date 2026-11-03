package com.smart2ye.anter

import android.content.Context
import android.content.Intent
import android.os.Build
import android.webkit.JavascriptInterface
import androidx.core.content.ContextCompat

/**
 * جسر التحكم في إشعارات الخلفية.
 * window.AnterNotifications.isEnabled() / enable() / disable()
 */
class NotificationBridge(private val context: Context) {

    companion object {
        private const val PREFS = "anter_prefs"
        private const val KEY_ENABLED = "notifications_background_enabled"

        fun isEnabled(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return prefs.getBoolean(KEY_ENABLED, false)
        }

        fun setEnabled(context: Context, enabled: Boolean) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        }

        fun startService(context: Context) {
            try {
                val intent = Intent(context, NotificationService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {}
        }

        fun stopService(context: Context) {
            try {
                context.stopService(Intent(context, NotificationService::class.java))
            } catch (_: Exception) {}
        }
    }

    @JavascriptInterface
    fun isEnabled(): Boolean = isEnabled(context)

    @JavascriptInterface
    fun enable(): Boolean {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (!granted) return false
            }
            setEnabled(context, true)
            startService(context)
            return true
        } catch (_: Exception) {
            return false
        }
    }

    @JavascriptInterface
    fun disable(): Boolean {
        try {
            setEnabled(context, false)
            stopService(context)
            return true
        } catch (_: Exception) {
            return false
        }
    }
}
