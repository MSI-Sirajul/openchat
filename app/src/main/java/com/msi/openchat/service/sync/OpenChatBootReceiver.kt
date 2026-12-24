package com.msi.openchat.service.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.notification.AppNotificationController

/**
 * BroadcastReceiver triggered after device reboot or package update.
 * Performs minimal, policy-compliant recovery: initializes Firebase/notifications,
 * debounces repeated broadcasts to prevent restart loops, and schedules deferrable
 * background sync via WorkManager (FCM handles real-time wake-up).
 *
 * Intentionally does NOT start any foreground service from BOOT_COMPLETED, fully
 * complying with Android 12–16 background execution limits and Force Stop policies.
 */
class OpenChatBootReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "OpenChatBootReceiver"
        private const val PREFS_NAME = "openchat_boot_recovery"
        private const val KEY_LAST_BOOT_HANDLED_MS = "last_boot_handled_ms"
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        private const val ACTION_HTC_QUICKBOOT_POWERON = "com.htc.intent.action.QUICKBOOT_POWERON"
        const val BOOT_COOLDOWN_MS = 60_000L

        internal fun isSupportedAction(action: String?): Boolean {
            return action == Intent.ACTION_BOOT_COMPLETED ||
                action == Intent.ACTION_MY_PACKAGE_REPLACED ||
                action == ACTION_QUICKBOOT_POWERON ||
                action == ACTION_HTC_QUICKBOOT_POWERON
        }

        internal fun shouldHandleBootBroadcast(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lastMs = prefs.getLong(KEY_LAST_BOOT_HANDLED_MS, 0L)
            if (lastMs > 0L && nowMs >= lastMs && (nowMs - lastMs) < BOOT_COOLDOWN_MS) {
                return false
            }
            prefs.edit().putLong(KEY_LAST_BOOT_HANDLED_MS, nowMs).apply()
            return true
        }

        internal fun resetCooldownForTests(context: Context) {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (!isSupportedAction(action)) {
            return
        }
        val appContext = context.applicationContext
        if (!shouldHandleBootBroadcast(appContext)) {
            Log.d(TAG, "Skipping duplicate boot broadcast within cooldown window: $action")
            return
        }

        Log.i(TAG, "Handling recovery broadcast: $action")
        try {
            ServiceLocator.initialize(appContext)
            AppNotificationController.initialize(appContext)

            if (ServiceLocator.sessionManager.isAuthenticated()) {
                BackendManager.recallAllServicesOnBoot(appContext)
                Log.i(TAG, "Authenticated boot recovery scheduled via BackendManager")
            } else {
                Log.d(TAG, "User not authenticated; skipping background sync scheduling")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error during boot recovery handling: ${e.message}")
        }
    }
}
