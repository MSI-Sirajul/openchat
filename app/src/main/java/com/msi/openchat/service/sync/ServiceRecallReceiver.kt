package com.msi.openchat.service.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.notification.AppNotificationController

/**
 * Non-exported internal BroadcastReceiver invoked by AlarmManager (`setAndAllowWhileIdle`)
 * to gently recall OpenChat's backend connection manager and deferrable sync worker after
 * task removal, FGS timeouts, or device reboot without triggering illegal FGS launches.
 */
class ServiceRecallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != ACTION_RECALL_BACKEND_SERVICES) return

        val appContext = context.applicationContext ?: context
        val reason = intent.getStringExtra(EXTRA_REASON) ?: "alarm_recall"
        Log.i(TAG, "Received internal backend recall broadcast (reason=$reason)")

        try {
            ServiceLocator.initialize(appContext)
            AppNotificationController.initialize(appContext)
            if (!ServiceLocator.sessionManager.isAuthenticated()) {
                Log.d(TAG, "Ignoring backend recall: user not authenticated")
                return
            }

            BackendManager.initialize(appContext)
            BackendManager.connectionManager.refreshNetworkSnapshot(appContext)
            BackendManager.connectionManager.reconcilePresence()
            if (BackendManager.connectionManager.isNetworkAvailable &&
                !BackendManager.connectionManager.isFirebaseConnected &&
                BackendManager.connectionManager.isWithinPresenceGraceWindow()
            ) {
                BackendManager.connectionManager.scheduleReconnectAttempt(immediate = true)
            }

            // Ensure periodic & immediate deferrable sync stay healthy without starting heavy FGS
            DataSyncWorker.schedulePeriodicSync(appContext)
            DataSyncWorker.triggerImmediateSync(appContext)
        } catch (e: Exception) {
            Log.w(TAG, "Error handling internal backend recall: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "ServiceRecallReceiver"
        const val ACTION_RECALL_BACKEND_SERVICES = "com.msi.openchat.action.RECALL_BACKEND_SERVICES"
        const val EXTRA_REASON = "extra_recall_reason"
    }
}
