package com.msi.openchat.core.service

import android.app.Activity
import android.content.Context
import android.util.Log
import com.msi.openchat.core.backend.battery.BatteryOptimizationHelper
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
        return BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
    }

    /**
     * Requests battery optimization exemption when explicitly triggered by the user
     * for reliable background calls and message delivery.
     */
    fun requestIgnoreBatteryOptimizations(activity: Activity) {
        BatteryOptimizationHelper.requestIgnoreBatteryOptimization(activity)
    }

    /**
     * Ensures backend connection manager and coordinated background services are ready.
     */
    fun ensureBackendServicesReady(context: Context, reason: String = "service_manager_check") {
        com.msi.openchat.core.backend.BackendManager.recallAllServices(context.applicationContext, reason)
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
