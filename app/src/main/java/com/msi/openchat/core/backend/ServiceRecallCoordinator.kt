package com.msi.openchat.core.backend

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.feature.videocall.VideoCallManager
import com.msi.openchat.feature.videocall.VideoCallService
import com.msi.openchat.service.call.CallSessionCoordinator
import com.msi.openchat.service.call.CallSessionGuard
import com.msi.openchat.service.call.OpenChatCallService
import com.msi.openchat.service.call.OpenChatKeepAliveService
import com.msi.openchat.service.sync.DataSyncWorker
import com.msi.openchat.service.sync.ServiceRecallReceiver

/**
 * ServiceRecallCoordinator
 *
 * Centralized service-binding and on-demand recall engine owned by [BackendManager].
 * Enforces strict mutual exclusion so heavy services (Audio Call, Video Call, Sync Bridge)
 * never compete unnecessarily for CPU, memory, or battery, and never launches illegal
 * foreground services from restricted background contexts.
 */
object ServiceRecallCoordinator {
    private const val TAG = "ServiceRecallCoord"
    private const val REQUEST_CODE_RECALL_ALARM = 4088
    private const val REQUEST_CODE_IDLE_CUTOFF_ALARM = 4089
    private const val DEFAULT_TASK_REMOVED_RECALL_DELAY_MS = 15_000L
    private const val DEFAULT_TIMEOUT_RECALL_DELAY_MS = 60_000L

    enum class ServiceTarget {
        KEEP_ALIVE_BRIDGE,
        AUDIO_CALL,
        VIDEO_CALL,
        SYNC_WORKER,
        ALL_BACKGROUND
    }

    @Volatile
    private var keepAliveBinder: OpenChatKeepAliveService.LocalBinder? = null

    @Volatile
    private var isKeepAliveBound: Boolean = false

    @Volatile
    private var audioCallServiceRef: java.lang.ref.WeakReference<OpenChatCallService>? = null

    @Volatile
    private var videoCallServiceRef: java.lang.ref.WeakReference<VideoCallService>? = null

    @Volatile
    private var isCallServiceActiveFlag: Boolean = false

    @Volatile
    private var lastRecallAtMs: Long = 0L

    private val keepAliveConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            keepAliveBinder = service as? OpenChatKeepAliveService.LocalBinder
            isKeepAliveBound = keepAliveBinder != null
            Log.d(TAG, "Bound to OpenChatKeepAliveService (bound=$isKeepAliveBound)")
            if (isCallServiceActive()) {
                keepAliveBinder?.getService()?.setLowResourceStandby(true)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            keepAliveBinder = null
            isKeepAliveBound = false
            Log.d(TAG, "Disconnected from OpenChatKeepAliveService")
        }
    }

    fun isKeepAliveServiceBound(): Boolean = isKeepAliveBound

    fun registerAudioCallService(service: OpenChatCallService) {
        audioCallServiceRef = java.lang.ref.WeakReference(service)
        setCallServiceActive(true)
    }

    fun unregisterAudioCallService(service: OpenChatCallService) {
        if (audioCallServiceRef?.get() === service) {
            audioCallServiceRef = null
        }
    }

    fun isAudioCallServiceRegistered(): Boolean = audioCallServiceRef?.get() != null

    fun registerVideoCallService(service: VideoCallService) {
        videoCallServiceRef = java.lang.ref.WeakReference(service)
        setCallServiceActive(true)
    }

    fun unregisterVideoCallService(service: VideoCallService) {
        if (videoCallServiceRef?.get() === service) {
            videoCallServiceRef = null
        }
    }

    fun isVideoCallServiceRegistered(): Boolean = videoCallServiceRef?.get() != null

    fun isCallServiceActive(): Boolean {
        return isCallServiceActiveFlag ||
            audioCallServiceRef?.get() != null ||
            videoCallServiceRef?.get() != null ||
            CallSessionGuard.isAnyCallActive() ||
            CallSessionCoordinator.isActive() ||
            VideoCallManager.isCallActive()
    }

    /**
     * Marks an active audio/video call service state so the background bridge drops its
     * redundant foreground notification and presence remains online for the whole call.
     */
    fun setCallServiceActive(active: Boolean) {
        isCallServiceActiveFlag = active
        try {
            keepAliveBinder?.getService()?.setLowResourceStandby(active)
        } catch (_: Exception) {}
        try {
            BackendManager.connectionManager.onCallStateChanged(active)
        } catch (_: Exception) {}
    }

    /**
     * Attaches a [ServiceConnection] to an already-running [OpenChatKeepAliveService] using
     * flag `0` so binding NEVER illegally cold-starts a foreground service from background.
     */
    fun bindKeepAliveService(context: Context): Boolean {
        val appCtx = context.applicationContext ?: context
        if (isKeepAliveBound) return true
        if (!OpenChatKeepAliveService.isRunning()) {
            Log.d(TAG, "bindKeepAliveService skipped: service is not currently running")
            return false
        }
        return try {
            val intent = Intent(appCtx, OpenChatKeepAliveService::class.java)
            val bound = appCtx.bindService(intent, keepAliveConnection, 0)
            Log.d(TAG, "bindKeepAliveService attached (result=$bound)")
            bound
        } catch (e: Exception) {
            Log.w(TAG, "Unable to bind OpenChatKeepAliveService: ${e.message}")
            false
        }
    }

    fun unbindKeepAliveService(context: Context) {
        val appCtx = context.applicationContext ?: context
        if (!isKeepAliveBound) return
        try {
            appCtx.unbindService(keepAliveConnection)
        } catch (_: Exception) {
        } finally {
            keepAliveBinder = null
            isKeepAliveBound = false
        }
    }

    /**
     * Recalls ONLY the required service for [target] while respecting authentication,
     * Android 12–16 FGS restrictions, and strict mutual exclusion between services.
     */
    fun recallService(
        context: Context,
        target: ServiceTarget,
        reason: String,
        callId: String = "",
        peerId: String = "",
        peerName: String = ""
    ): Boolean {
        val appCtx = context.applicationContext ?: context
        ServiceLocator.initialize(appCtx)

        if (!ServiceLocator.sessionManager.isAuthenticated()) {
            Log.d(TAG, "Skipping recallService($target, reason=$reason): unauthenticated")
            return false
        }

        Log.i(TAG, "Recalling service target=$target reason=$reason")
        return when (target) {
            ServiceTarget.AUDIO_CALL -> {
                if (VideoCallManager.isCallActive()) {
                    Log.w(TAG, "Blocked AUDIO_CALL recall: video call is already active")
                    false
                } else {
                    setCallServiceActive(true)
                    try {
                        val intent = Intent(appCtx, OpenChatCallService::class.java).apply {
                            action = OpenChatCallService.ACTION_START_CALL
                            if (callId.isNotBlank()) putExtra(OpenChatCallService.EXTRA_CALL_ID, callId)
                            if (peerId.isNotBlank()) putExtra(OpenChatCallService.EXTRA_CONTACT_ID, peerId)
                            if (peerName.isNotBlank()) putExtra(OpenChatCallService.EXTRA_CONTACT_NAME, peerName)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            appCtx.startForegroundService(intent)
                        } else {
                            appCtx.startService(intent)
                        }
                        true
                    } catch (e: Exception) {
                        setCallServiceActive(false)
                        Log.w(TAG, "AUDIO_CALL recall fallback failed: ${e.message}")
                        false
                    }
                }
            }

            ServiceTarget.VIDEO_CALL -> {
                if (CallSessionCoordinator.isActive()) {
                    Log.w(TAG, "Blocked VIDEO_CALL recall: audio call is already active")
                    false
                } else {
                    setCallServiceActive(true)
                    try {
                        VideoCallService.startService(appCtx, peerName)
                        true
                    } catch (e: Exception) {
                        setCallServiceActive(false)
                        Log.w(TAG, "VIDEO_CALL recall fallback failed: ${e.message}")
                        false
                    }
                }
            }

            ServiceTarget.KEEP_ALIVE_BRIDGE -> {
                if (isCallServiceActive()) {
                    Log.d(TAG, "Deferring KEEP_ALIVE_BRIDGE start while call service is active")
                    keepAliveBinder?.getService()?.setLowResourceStandby(true)
                    false
                } else if (!OpenChatKeepAliveService.shouldRunService(appCtx)) {
                    Log.d(TAG, "KEEP_ALIVE_BRIDGE disabled by user preference")
                    false
                } else if (OpenChatKeepAliveService.isRunning()) {
                    bindKeepAliveService(appCtx)
                    true
                } else {
                    val started = OpenChatKeepAliveService.startSafe(appCtx)
                    if (started) {
                        bindKeepAliveService(appCtx)
                    } else {
                        scheduleSyncFallback(appCtx)
                    }
                    started
                }
            }

            ServiceTarget.SYNC_WORKER -> {
                scheduleSyncFallback(appCtx)
                true
            }

            ServiceTarget.ALL_BACKGROUND -> {
                BackendManager.refreshFcmToken()
                scheduleSyncFallback(appCtx)
                if (!isCallServiceActive() && OpenChatKeepAliveService.shouldRunService(appCtx)) {
                    if (OpenChatKeepAliveService.isRunning()) {
                        bindKeepAliveService(appCtx)
                    } else if (OpenChatKeepAliveService.startSafe(appCtx)) {
                        bindKeepAliveService(appCtx)
                    }
                }
                true
            }
        }
    }

    /**
     * Safe boot-time recovery: NEVER launches a foreground service directly from
     * BOOT_COMPLETED (avoids Android 12–16 ForegroundServiceStartNotAllowedException).
     * Instead initializes BackendManager/ConnectionManager, schedules WorkManager,
     * refreshes FCM token, and arms a non-FGS AlarmManager recall pulse.
     */
    fun recallAllServicesOnBoot(context: Context) {
        val appCtx = context.applicationContext ?: context
        ServiceLocator.initialize(appCtx)
        if (!ServiceLocator.sessionManager.isAuthenticated()) {
            Log.d(TAG, "Skipping boot recall: unauthenticated")
            return
        }
        BackendManager.initialize(appCtx)
        BackendManager.refreshFcmToken()
        scheduleSyncFallback(appCtx)
        scheduleDelayedRecall(
            context = appCtx,
            delayMs = DEFAULT_TASK_REMOVED_RECALL_DELAY_MS,
            reason = "boot_recovery"
        )
        Log.i(TAG, "Authenticated boot recovery completed safely via WorkManager + AlarmManager")
    }

    /**
     * Triggered when the app is cleared from Recents (`onTaskRemoved`) or unexpectedly destroyed.
     * Schedules WorkManager + a debounced AlarmManager recall without crashing under FGS limits.
     */
    fun recallAfterTaskRemoved(context: Context) {
        val appCtx = context.applicationContext ?: context
        if (!ServiceLocator.sessionManager.isAuthenticated()) return
        scheduleSyncFallback(appCtx)
        scheduleDelayedRecall(
            context = appCtx,
            delayMs = DEFAULT_TASK_REMOVED_RECALL_DELAY_MS,
            reason = "task_removed"
        )
    }

    fun recallAfterForegroundTimeout(context: Context) {
        val appCtx = context.applicationContext ?: context
        if (!ServiceLocator.sessionManager.isAuthenticated()) return
        scheduleSyncFallback(appCtx)
        scheduleDelayedRecall(
            context = appCtx,
            delayMs = DEFAULT_TIMEOUT_RECALL_DELAY_MS,
            reason = "fgs_timeout"
        )
    }

    /**
     * Schedules a single battery-friendly Doze-safe alarm (`setAndAllowWhileIdle`, no
     * exact-alarm permission required) targeting the non-exported [ServiceRecallReceiver].
     */
    fun scheduleDelayedRecall(context: Context, delayMs: Long, reason: String) {
        val appCtx = context.applicationContext ?: context
        val now = System.currentTimeMillis()
        if (lastRecallAtMs > 0L && (now - lastRecallAtMs) < 5_000L && reason == "task_removed") {
            return
        }
        lastRecallAtMs = now
        scheduleAlarm(
            appCtx = appCtx,
            requestCode = REQUEST_CODE_RECALL_ALARM,
            delayMs = delayMs.coerceAtLeast(5_000L),
            reason = reason
        )
    }

    /**
     * Distinct Doze-safe alarm for the 12-minute presence idle cutoff so it cannot overwrite
     * the task-removal recall alarm and still transitions offline even if the CPU sleeps.
     */
    fun scheduleIdlePresenceCutoff(context: Context, delayMs: Long) {
        val appCtx = context.applicationContext ?: context
        scheduleAlarm(
            appCtx = appCtx,
            requestCode = REQUEST_CODE_IDLE_CUTOFF_ALARM,
            delayMs = delayMs.coerceAtLeast(5_000L),
            reason = ServiceRecallReceiver.REASON_PRESENCE_IDLE_CUTOFF
        )
    }

    fun cancelIdlePresenceCutoff(context: Context) {
        cancelAlarm(context.applicationContext ?: context, REQUEST_CODE_IDLE_CUTOFF_ALARM)
    }

    fun cancelScheduledRecall(context: Context) {
        cancelAlarm(context.applicationContext ?: context, REQUEST_CODE_RECALL_ALARM)
    }

    private fun scheduleAlarm(appCtx: Context, requestCode: Int, delayMs: Long, reason: String) {
        try {
            val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(appCtx, ServiceRecallReceiver::class.java).apply {
                action = ServiceRecallReceiver.ACTION_RECALL_BACKEND_SERVICES
                putExtra(ServiceRecallReceiver.EXTRA_REASON, reason)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                appCtx,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val triggerAt = System.currentTimeMillis() + delayMs
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            } else {
                am.set(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
            Log.d(TAG, "Scheduled alarm rc=$requestCode in ${delayMs}ms (reason=$reason)")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to schedule alarm rc=$requestCode: ${e.message}")
        }
    }

    private fun cancelAlarm(appCtx: Context, requestCode: Int) {
        try {
            val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(appCtx, ServiceRecallReceiver::class.java).apply {
                action = ServiceRecallReceiver.ACTION_RECALL_BACKEND_SERVICES
            }
            val pendingIntent = PendingIntent.getBroadcast(
                appCtx,
                requestCode,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pendingIntent != null) {
                am.cancel(pendingIntent)
                pendingIntent.cancel()
            }
        } catch (_: Exception) {}
    }

    fun onUserLoggedOut(context: Context) {
        val appCtx = context.applicationContext ?: context
        isCallServiceActiveFlag = false
        audioCallServiceRef = null
        videoCallServiceRef = null
        cancelScheduledRecall(appCtx)
        cancelIdlePresenceCutoff(appCtx)
        unbindKeepAliveService(appCtx)
        OpenChatKeepAliveService.stop(appCtx)
    }

    private fun scheduleSyncFallback(context: Context) {
        try {
            DataSyncWorker.schedulePeriodicSync(context)
            DataSyncWorker.triggerImmediateSync(context)
        } catch (e: Exception) {
            Log.w(TAG, "Failed scheduling DataSyncWorker fallback: ${e.message}")
        }
    }
}
