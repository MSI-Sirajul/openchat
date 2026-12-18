package com.msi.openchat.service.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.service.call.OpenChatKeepAliveService

/**
 * BroadcastReceiver triggered after device reboot, package update, or system boot.
 * Reschedules WorkManager background sync reliably and starts keep-alive when permitted by OS policy.
 */
class OpenChatBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        Log.i("OpenChatBootReceiver", "Received broadcast action: $action")

        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            try {
                val appContext = context.applicationContext
                ServiceLocator.initialize(appContext)
                com.msi.openchat.core.notification.AppNotificationController.initialize(appContext)
                DataSyncWorker.schedulePeriodicSync(appContext)

                if (ServiceLocator.sessionManager.isAuthenticated()) {
                    com.msi.openchat.core.backend.BackendManager.initialize(appContext)
                    DataSyncWorker.triggerImmediateSync(appContext)

                    // Android 15+ prohibits starting dataSync FGS directly from BOOT_COMPLETED;
                    // allow it on MY_PACKAGE_REPLACED or pre-API 35, relying on WorkManager/FCM on API 35+.
                    val canStartKeepAlive = action == Intent.ACTION_MY_PACKAGE_REPLACED ||
                        Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM
                    if (canStartKeepAlive) {
                        OpenChatKeepAliveService.start(appContext)
                    }
                    Log.i("OpenChatBootReceiver", "Boot sync scheduled successfully (keepAlive=$canStartKeepAlive)")
                }
            } catch (e: Exception) {
                Log.w("OpenChatBootReceiver", "Error during boot handling: ${e.message}")
            }
        }
    }
}
