package com.msi.openchat.core.service

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.msi.openchat.core.notification.AppNotificationController

/**
 * AppServiceManager coordinates background execution, battery optimization status,
 * persistent service lifecycle, and synchronized call ringtone/vibration management.
 */
object AppServiceManager {
    private const val TAG = "OpenChat_ServiceManager"

    /**
     * Checks if the app is currently exempt from Android battery optimizations.
     */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            return powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: true
        }
        return true
    }

    /**
     * Safe no-op: respects Android's default system battery optimization policies without prompts.
     */
    fun requestIgnoreBatteryOptimizations(activity: Activity) {
        // Respect system background execution limits; no exemption prompt
    }

    /**
     * Starts call ringtone and looping vibration using the Sound & Notification Management System.
     */
    @JvmOverloads
    @Synchronized
    fun startCallRinging(context: Context, callId: String? = null, channelId: String? = null) {
        try {
            AppNotificationController.startIncomingCallFeedback(context, callId, channelId, false)
            Log.d(TAG, "Delegated call ringing start to AppNotificationController")
        } catch (e: Exception) {
            Log.e(TAG, "Error playing call ringtone/vibration: ${e.message}")
        }
    }

    /**
     * Safely stops incoming call ringtone and cancels vibration immediately.
     */
    @Synchronized
    fun stopCallRinging(context: Context) {
        try {
            AppNotificationController.stopIncomingCallFeedback(context)
            Log.d(TAG, "Delegated call ringing stop to AppNotificationController")
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping ringtone/vibration: ${e.message}")
        }
    }
}
