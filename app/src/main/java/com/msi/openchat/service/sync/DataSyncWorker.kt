package com.msi.openchat.service.sync

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.di.ServiceLocator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * DataSyncWorker
 * Standard Android WorkManager worker for deferrable, battery-efficient,
 * and reliable background synchronization of outbox messages, conversations,
 * friend requests, profile state, and FCM token refresh.
 * Fully compliant with Android 12–16 background execution limits.
 */
class DataSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        private const val TAG = "DataSyncWorker"
        const val PERIODIC_WORK_NAME = "openchat_periodic_sync"
        const val IMMEDIATE_WORK_NAME = "openchat_immediate_sync"
        const val MAX_RETRY_ATTEMPTS = 3

        /**
         * Schedules periodic background sync respecting network & battery constraints.
         */
        fun schedulePeriodicSync(context: Context) {
            try {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build()

                val syncRequest = PeriodicWorkRequestBuilder<DataSyncWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build()

                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    PERIODIC_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    syncRequest
                )
                Log.d(TAG, "Periodic background data sync scheduled (every 15 minutes)")
            } catch (e: Exception) {
                Log.w(TAG, "Unable to schedule periodic sync: ${e.message}")
            }
        }

        /**
         * Enqueues an immediate one-time sync task when event-driven recovery or drain is required.
         * Uses KEEP policy so rapid triggers coalesce into a single execution without loops.
         */
        fun triggerImmediateSync(context: Context) {
            try {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()

                val syncRequest = OneTimeWorkRequestBuilder<DataSyncWorker>()
                    .setConstraints(constraints)
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                    .build()

                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    IMMEDIATE_WORK_NAME,
                    ExistingWorkPolicy.KEEP,
                    syncRequest
                )
                Log.d(TAG, "Immediate one-time background sync enqueued")
            } catch (e: Exception) {
                Log.w(TAG, "Unable to enqueue immediate sync: ${e.message}")
            }
        }

        /**
         * Cancels all scheduled OpenChat sync jobs (called on user logout).
         */
        fun cancelAllWork(context: Context) {
            try {
                val wm = WorkManager.getInstance(context.applicationContext)
                wm.cancelUniqueWork(PERIODIC_WORK_NAME)
                wm.cancelUniqueWork(IMMEDIATE_WORK_NAME)
                Log.d(TAG, "Cancelled all scheduled background sync work")
            } catch (e: Exception) {
                Log.w(TAG, "Unable to cancel sync work: ${e.message}")
            }
        }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val appContext = applicationContext
        ServiceLocator.initialize(appContext)

        val uid = ServiceLocator.sessionManager.getUserId()
        if (uid.isNullOrBlank() || !ServiceLocator.sessionManager.isAuthenticated()) {
            Log.d(TAG, "No authenticated session. Skipping background sync.")
            return@withContext Result.success()
        }

        Log.i(
            TAG,
            "Service initialized [DataSyncWorker] uid=$uid attempt=$runAttemptCount ts=${System.currentTimeMillis()} elapsed=${android.os.SystemClock.elapsedRealtime()}"
        )
        try {
            BackendManager.initialize(appContext)
            val authed = BackendManager.ensureAuthenticatedForBackgroundSync()
            if (!authed) {
                Log.d(TAG, "Firebase auth not ready for background sync; deferring")
                return@withContext if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.success()
            }

            // 1. Drain any pending outgoing messages before pulling updates
            try {
                BackendManager.outbox.drainAll()
            } catch (e: Exception) {
                Log.w(TAG, "Outbox drain warning during sync: ${e.message}")
            }

            // 2. Refresh conversations and cache locally
            ServiceLocator.chatRepository.getConversations()

            // 3. Refresh pending friend requests
            ServiceLocator.friendsRepository.getReceivedRequests()

            // 4. Refresh user profile, reconcile presence & ensure FCM token stays current
            ServiceLocator.userRepository.getCurrentUserProfile()
            BackendManager.reconcilePresence()
            BackendManager.refreshFcmToken()

            BackendManager.recordSyncCompleted()
            Log.i(TAG, "Background sync completed successfully")
            Result.success()
        } catch (e: Exception) {
            BackendManager.recordSyncError(e.message)
            Log.w(TAG, "Background sync encountered error: ${e.message}")
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }
}
