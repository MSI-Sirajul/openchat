package com.msi.openchat.service.call

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.msi.openchat.core.common.Constants
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.service.AppServiceManager
import com.msi.openchat.data.remote.firebase.FirebaseManager
import com.msi.openchat.feature.calls.AudioCallActivity
import com.msi.openchat.feature.videocall.VideoCallManager
import com.msi.openchat.service.notification.OpenChatNotificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.IceCandidate
import org.webrtc.SessionDescription
import java.util.concurrent.ConcurrentHashMap

/**
 * Foreground Service that owns the entire Audio Call WebRTC lifecycle:
 * - WebRtcManager (PeerConnection, AudioSource/AudioTrack, AudioManager MODE_IN_COMMUNICATION & focus)
 * - Firebase RTDB signaling (offer/answer/ICE) & call session observers
 * - Proximity sensor + PROXIMITY_SCREEN_OFF_WAKE_LOCK & PARTIAL_WAKE_LOCK
 * - Ongoing foreground notification (Connected + MM:SS timer, Mute, Speaker, End Call)
 * - LocalBinder so Activities/Fragments act strictly as thin views
 */
class OpenChatCallService : Service(), SensorEventListener {
    private val tag = "OpenChatCallService"
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val remoteSyncScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    inner class LocalBinder : Binder() {
        fun getService(): OpenChatCallService = this@OpenChatCallService
    }

    private val binder = LocalBinder()

    private var observerJob: Job? = null
    private var signalingJob: Job? = null
    private var callSessionJob: Job? = null
    private var durationTimerJob: Job? = null
    private var callTimeoutJob: Job? = null
    private var audioRouteJob: Job? = null

    private var webRtcManager: WebRtcManager? = null
    private val processedSignalingIds = ConcurrentHashMap.newKeySet<String>()

    @Volatile private var hasProcessedOffer = false
    @Volatile private var hasProcessedAnswer = false
    @Volatile private var hasEnded = false

    private var currentCallId: String = ""
    private var currentContactId: String = ""
    private var currentContactName: String = ""
    private var currentIsIncoming: Boolean = false
    private var currentIsWaitingAnswer: Boolean = false

    // Proximity & CPU wake locks owned by service
    private var sensorManager: SensorManager? = null
    private var proximitySensor: Sensor? = null
    private var proximityWakeLock: PowerManager.WakeLock? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var isProximityRegistered = false

    private val _callUiState = MutableStateFlow(AudioCallSessionState(isCallActive = false))
    val callUiState: StateFlow<AudioCallSessionState> = _callUiState.asStateFlow()

    companion object {
        const val ACTION_START_CALL = "com.msi.openchat.action.START_CALL"
        const val ACTION_ACCEPT_CALL = "com.msi.openchat.action.SERVICE_ACCEPT_CALL"
        const val ACTION_START_OUTGOING = "com.msi.openchat.action.START_OUTGOING_CALL"
        const val ACTION_STOP_CALL = "com.msi.openchat.action.STOP_CALL"
        const val ACTION_END_CALL = "com.msi.openchat.action.SERVICE_END_CALL"
        const val ACTION_TOGGLE_MUTE = "com.msi.openchat.action.SERVICE_TOGGLE_MUTE"
        const val ACTION_TOGGLE_SPEAKER = "com.msi.openchat.action.SERVICE_TOGGLE_SPEAKER"

        const val EXTRA_CALL_ID = "extra_call_id"
        const val EXTRA_CONTACT_ID = "extra_contact_id"
        const val EXTRA_CONTACT_NAME = "extra_contact_name"
        const val EXTRA_IS_INCOMING = "extra_is_incoming"
        const val EXTRA_IS_ALREADY_ANSWERED = "extra_is_already_answered"

        fun createAcceptIntent(
            context: Context,
            callId: String,
            contactId: String,
            contactName: String
        ): Intent {
            return Intent(context, OpenChatCallService::class.java).apply {
                action = ACTION_ACCEPT_CALL
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_CONTACT_ID, contactId)
                putExtra(EXTRA_CONTACT_NAME, contactName)
                putExtra("callId", callId)
                putExtra("peerUserId", contactId)
            }
        }

        fun acceptCallService(
            context: Context,
            callId: String,
            contactId: String,
            contactName: String
        ) {
            val intent = createAcceptIntent(context, callId, contactId, contactName)
            dispatchForegroundService(context, intent)
        }

        fun startOutgoingCallService(
            context: Context,
            callId: String,
            contactId: String,
            contactName: String
        ) {
            val intent = Intent(context, OpenChatCallService::class.java).apply {
                action = ACTION_START_OUTGOING
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_CONTACT_ID, contactId)
                putExtra(EXTRA_CONTACT_NAME, contactName)
            }
            dispatchForegroundService(context, intent)
        }

        fun startCallService(
            context: Context,
            callId: String,
            contactName: String,
            contactId: String = "",
            isIncoming: Boolean = false,
            isAlreadyAnswered: Boolean = true
        ) {
            val intent = Intent(context, OpenChatCallService::class.java).apply {
                action = ACTION_START_CALL
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_CONTACT_ID, contactId)
                putExtra(EXTRA_CONTACT_NAME, contactName)
                putExtra(EXTRA_IS_INCOMING, isIncoming)
                putExtra(EXTRA_IS_ALREADY_ANSWERED, isAlreadyAnswered)
            }
            dispatchForegroundService(context, intent)
        }

        fun stopCallService(context: Context) {
            val intent = Intent(context, OpenChatCallService::class.java).apply {
                action = ACTION_STOP_CALL
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {}
        }

        private fun dispatchForegroundService(context: Context, intent: Intent) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.w("OpenChatCallService", "Unable to start call service: ${e.message}")
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        ServiceLocator.initialize(applicationContext)
        com.msi.openchat.core.backend.BackendManager.setCallServiceActive(true)
        com.msi.openchat.core.backend.ServiceRecallCoordinator.registerAudioCallService(this)
        currentContactName = getString(R.string.call_service_notification_title)
        createNotificationChannel()
        setupSensorsAndWakeLocks()
        Log.i(tag, "Service initialized [OpenChatCallService] ts=${System.currentTimeMillis()} elapsed=${android.os.SystemClock.elapsedRealtime()}")
    }

    private fun setupSensorsAndWakeLocks() {
        try {
            sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            proximitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_PROXIMITY)

            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (powerManager.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                proximityWakeLock = powerManager.newWakeLock(
                    PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                    "OpenChat:ServiceAudioProximityLock"
                ).apply { setReferenceCounted(false) }
            }
            cpuWakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "OpenChat:ServiceAudioCpuLock"
            ).apply { setReferenceCounted(false) }
        } catch (e: Exception) {
            Log.w(tag, "Sensor/WakeLock init warning: ${e.message}")
        }
    }

    private fun promoteCallForeground(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    Constants.NOTIFICATION_ID_ACTIVE_CALL,
                    notification,
                    getCallForegroundServiceType()
                )
            } else {
                startForeground(
                    Constants.NOTIFICATION_ID_ACTIVE_CALL,
                    notification
                )
            }
            true
        } catch (se: SecurityException) {
            Log.w(tag, "startForeground permission fallback: ${se.message}")
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    startForeground(
                        Constants.NOTIFICATION_ID_ACTIVE_CALL,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
                    )
                } else {
                    startForeground(Constants.NOTIFICATION_ID_ACTIVE_CALL, notification)
                }
                true
            } catch (fallback: Exception) {
                Log.e(tag, "startForeground fallback failed: ${fallback.message}", fallback)
                false
            }
        } catch (e: Exception) {
            Log.e(tag, "Failed to promote call service to foreground: ${e.message}", e)
            false
        }
    }

    private fun getCallForegroundServiceType(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return 0
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        return if (hasMic) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == null && intent == null) {
            val activeId = CallSessionCoordinator.currentCallId.value.orEmpty()
            val activeName = CallSessionCoordinator.contactName.value
            if (activeId.isNotBlank() && CallSessionCoordinator.isActive()) {
                currentCallId = activeId
                currentContactName = activeName.ifBlank { getString(R.string.call_service_notification_title) }
                val recoveryNotification = buildOngoingCallNotification(
                    contactName = currentContactName,
                    statusLabel = getString(R.string.common_connecting),
                    durationSeconds = CallSessionCoordinator.durationSeconds.value,
                    isConnected = CallSessionCoordinator.callState.value == WebRtcCallState.CONNECTED,
                    isMuted = CallSessionCoordinator.isMuted.value,
                    isSpeakerOn = CallSessionCoordinator.isSpeakerOn.value
                )
                if (!promoteCallForeground(recoveryNotification)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startNotificationObserver()
                return START_STICKY
            } else {
                stopSelf()
                return START_NOT_STICKY
            }
        }

        when (action) {
            ACTION_ACCEPT_CALL -> {
                val callId = intent.getStringExtra(EXTRA_CALL_ID)
                    ?.ifBlank { null }
                    ?: intent.getStringExtra("callId").orEmpty()
                val contactId = intent.getStringExtra(EXTRA_CONTACT_ID)
                    ?.ifBlank { null }
                    ?: intent.getStringExtra("peerUserId").orEmpty()
                val contactName = intent.getStringExtra(EXTRA_CONTACT_NAME)
                    ?.ifBlank { null }
                    ?: getString(R.string.home_openchat_caller)

                if (callId.isBlank() ||
                    CallSessionGuard.isVideoCall(callId, null) ||
                    CallSessionGuard.isVideoCallActive() ||
                    VideoCallManager.isCallActive()
                ) {
                    Log.w(tag, "Blocked ACTION_ACCEPT_CALL for invalid/video callId=$callId")
                    stopSelf()
                    return START_NOT_STICKY
                }

                // Stop incoming ringing & dismiss incoming UI cleanly without launching any Activity
                IncomingCallCoordinator.markCallAccepted(this, callId, IncomingCallCoordinator.MediaType.AUDIO)
                AppServiceManager.stopCallRinging(this)
                OpenChatNotificationManager.cancelIncomingCallNotification(this)
                sendBroadcast(Intent(CallActionReceiver.ACTION_DISMISS_INCOMING_UI).apply {
                    setPackage(packageName)
                    putExtra(CallActionReceiver.EXTRA_CALL_ID, callId)
                    putExtra(CallActionReceiver.EXTRA_DISMISS_REASON, "accepted")
                })

                val initialNotification = buildOngoingCallNotification(
                    contactName = contactName,
                    statusLabel = getString(R.string.common_connecting),
                    durationSeconds = 0,
                    isConnected = false,
                    isMuted = false,
                    isSpeakerOn = false
                )
                if (!promoteCallForeground(initialNotification)) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                startOrAttachCallSession(
                    callId = callId,
                    contactId = contactId,
                    contactName = contactName,
                    isIncoming = true,
                    isAlreadyAnswered = true,
                    markAcceptedInDb = true
                )
                startNotificationObserver()
            }

            ACTION_START_OUTGOING -> {
                val callId = intent.getStringExtra(EXTRA_CALL_ID).orEmpty()
                val contactId = intent.getStringExtra(EXTRA_CONTACT_ID).orEmpty()
                val contactName = intent.getStringExtra(EXTRA_CONTACT_NAME) ?: getString(R.string.call_service_notification_title)

                if (callId.isBlank() ||
                    CallSessionGuard.isVideoCall(callId, null) ||
                    CallSessionGuard.isVideoCallActive() ||
                    VideoCallManager.isCallActive()
                ) {
                    Log.w(tag, "Blocked ACTION_START_OUTGOING for invalid/video-active callId=$callId")
                    stopSelf()
                    return START_NOT_STICKY
                }

                val initialNotification = buildOngoingCallNotification(
                    contactName = contactName,
                    statusLabel = getString(R.string.call_calling_ellipsis),
                    durationSeconds = 0,
                    isConnected = false,
                    isMuted = false,
                    isSpeakerOn = false
                )
                if (!promoteCallForeground(initialNotification)) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                startOrAttachCallSession(
                    callId = callId,
                    contactId = contactId,
                    contactName = contactName,
                    isIncoming = false,
                    isAlreadyAnswered = false,
                    markAcceptedInDb = false
                )
                startNotificationObserver()
            }

            ACTION_START_CALL -> {
                val callId = intent.getStringExtra(EXTRA_CALL_ID).orEmpty()
                val contactId = intent.getStringExtra(EXTRA_CONTACT_ID).orEmpty()
                val contactName = intent.getStringExtra(EXTRA_CONTACT_NAME) ?: getString(R.string.call_service_notification_title)
                val isIncoming = intent.getBooleanExtra(EXTRA_IS_INCOMING, false)
                val isAlreadyAnswered = intent.getBooleanExtra(EXTRA_IS_ALREADY_ANSWERED, true)

                if (callId.isBlank() ||
                    CallSessionGuard.isVideoCall(callId, null) ||
                    CallSessionGuard.isVideoCallActive() ||
                    VideoCallManager.isCallActive()
                ) {
                    Log.w(tag, "Blocked ACTION_START_CALL for invalid/video-active callId=$callId")
                    stopSelf()
                    return START_NOT_STICKY
                }

                val initialNotification = buildOngoingCallNotification(
                    contactName = contactName,
                    statusLabel = getString(
                        if (_callUiState.value.connectionState == WebRtcCallState.CONNECTED) {
                            R.string.call_active_title
                        } else {
                            R.string.common_connecting
                        }
                    ),
                    durationSeconds = _callUiState.value.durationSeconds,
                    isConnected = _callUiState.value.connectionState == WebRtcCallState.CONNECTED,
                    isMuted = _callUiState.value.isMuted,
                    isSpeakerOn = _callUiState.value.isSpeakerOn
                )
                if (!promoteCallForeground(initialNotification)) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                startOrAttachCallSession(
                    callId = callId,
                    contactId = contactId,
                    contactName = contactName,
                    isIncoming = isIncoming,
                    isAlreadyAnswered = isAlreadyAnswered,
                    markAcceptedInDb = false
                )
                startNotificationObserver()
            }

            ACTION_TOGGLE_MUTE -> {
                if (currentCallId.isBlank() || hasEnded) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                toggleMute()
            }

            ACTION_TOGGLE_SPEAKER -> {
                if (currentCallId.isBlank() || hasEnded) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                toggleSpeaker()
            }

            ACTION_END_CALL -> {
                endCall()
                return START_NOT_STICKY
            }

            ACTION_STOP_CALL -> {
                endCallInternal(getString(R.string.call_ended_sentence), updateRemote = false)
                return START_NOT_STICKY
            }
            else -> {
                if (currentCallId.isBlank() || hasEnded) {
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        }
        return if (currentCallId.isNotBlank() && !hasEnded) START_STICKY else START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) {
        endCallInternal(getString(R.string.call_ended_sentence), updateRemote = false)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        endCallInternal(getString(R.string.call_ended_sentence), updateRemote = false)
    }

    /**
     * Idempotently attaches to an already-active callId (ZERO reconnect),
     * or initializes a brand-new WebRTC + signaling session inside OpenChatCallService.
     */
    fun startOrAttachCallSession(
        callId: String,
        contactId: String,
        contactName: String,
        isIncoming: Boolean,
        isAlreadyAnswered: Boolean,
        markAcceptedInDb: Boolean = false
    ) {
        if (callId.isBlank() || CallSessionGuard.isVideoCall(callId, null)) return

        // Idempotent guard: if this exact callId is already live in this service, DO NOT reconnect!
        if (currentCallId == callId && !hasEnded && _callUiState.value.isCallActive && webRtcManager != null) {
            Log.i(tag, "Re-attaching UI to already-active audio callId=$callId (no reconnect)")
            if (currentIsWaitingAnswer && isAlreadyAnswered) {
                acceptWaitingIncomingCall()
            }
            if (contactName.isNotBlank() && currentContactName != contactName) {
                currentContactName = contactName
                publishState(_callUiState.value.copy(contactName = contactName))
            }
            CallSessionCoordinator.registerService(this, callId, currentContactId, currentContactName)
            return
        }

        // Clean up any stale prior manager if switching calls
        if (webRtcManager != null && currentCallId != callId) {
            cleanupResourcesOnly()
        }

        hasEnded = false
        hasProcessedOffer = false
        hasProcessedAnswer = false
        processedSignalingIds.clear()

        currentCallId = callId
        currentContactId = contactId
        currentContactName = contactName.ifBlank { getString(R.string.call_service_notification_title) }
        currentIsIncoming = isIncoming
        currentIsWaitingAnswer = isIncoming && !isAlreadyAnswered

        val initialStatus = when {
            isIncoming && !isAlreadyAnswered -> getString(R.string.call_incoming_generic)
            isIncoming -> getString(R.string.common_connecting)
            else -> getString(R.string.call_calling_ellipsis)
        }

        publishState(
            AudioCallSessionState(
                callId = currentCallId,
                contactId = currentContactId,
                contactName = currentContactName,
                isCaller = !isIncoming,
                isIncomingWaiting = currentIsWaitingAnswer,
                connectionState = WebRtcCallState.CONNECTING,
                callStatus = initialStatus,
                durationSeconds = 0,
                isMuted = false,
                isSpeakerOn = false,
                isCallActive = true
            )
        )

        CallSessionCoordinator.registerService(this, currentCallId, currentContactId, currentContactName)
        acquireServiceWakeLockAndProximity()
        initWebRtc()

        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        startObservingSignaling(currentCallId)

        if (isIncoming) {
            if (isAlreadyAnswered) {
                clearIncomingNode()
                serviceScope.launch {
                    try {
                        ServiceLocator.callRepository.updateAudioCallStatus(
                            callId = currentCallId,
                            status = if (markAcceptedInDb) "accepted" else "connecting"
                        )
                    } catch (e: Exception) {
                        Log.w(tag, "Failed updating call status on accept: ${e.message}")
                    }
                }
                if (hasMic) {
                    startWebRtcCall(isCaller = false)
                }
            } else {
                serviceScope.launch {
                    try {
                        ServiceLocator.callRepository.updateAudioCallStatus(currentCallId, "ringing")
                        ServiceLocator.callRepository.sendSignaling(currentCallId, currentContactId, "ringing", "{}")
                    } catch (_: Exception) {}
                }
            }
        } else {
            if (hasMic) {
                startWebRtcCall(isCaller = true)
            }
            startOutgoingCallTimeout()
        }
    }

    fun onPermissionGranted() {
        if (currentCallId.isBlank() || hasEnded) return
        if (currentIsIncoming && !currentIsWaitingAnswer) {
            startWebRtcCall(isCaller = false)
        } else if (!currentIsIncoming) {
            startWebRtcCall(isCaller = true)
        }
        // Re-promote foreground type to include MICROPHONE now that permission is granted
        val s = _callUiState.value
        val notif = buildOngoingCallNotification(
            contactName = currentContactName,
            statusLabel = s.callStatus,
            durationSeconds = s.durationSeconds,
            isConnected = s.connectionState == WebRtcCallState.CONNECTED,
            isMuted = s.isMuted,
            isSpeakerOn = s.isSpeakerOn
        )
        promoteCallForeground(notif)
    }

    fun acceptWaitingIncomingCall() {
        if (currentCallId.isBlank() || !currentIsWaitingAnswer) return
        currentIsWaitingAnswer = false
        IncomingCallCoordinator.markCallAccepted(this, currentCallId, IncomingCallCoordinator.MediaType.AUDIO)
        publishState(_callUiState.value.copy(isIncomingWaiting = false, callStatus = getString(R.string.common_connecting)))
        clearIncomingNode()
        serviceScope.launch {
            try {
                ServiceLocator.callRepository.updateAudioCallStatus(currentCallId, "accepted")
            } catch (_: Exception) {}
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startWebRtcCall(isCaller = false)
        }
    }

    fun declineCall() {
        if (hasEnded) return
        val cid = currentCallId
        val peer = currentContactId
        IncomingCallCoordinator.markCallDeclined(this, cid, IncomingCallCoordinator.MediaType.AUDIO)
        clearIncomingNode()
        endCallInternal(getString(R.string.call_declined_title), updateRemote = false)
        if (cid.isNotBlank()) {
            remoteSyncScope.launch {
                try {
                    if (peer.isNotBlank()) {
                        ServiceLocator.callRepository.sendSignaling(cid, peer, "bye", "{\"reason\":\"declined\"}")
                    }
                    ServiceLocator.callRepository.updateCallStatus(
                        cid,
                        "declined",
                        endReason = getString(R.string.call_declined_by_user)
                    )
                } catch (_: Exception) {}
            }
        }
    }

    fun toggleMute(): Boolean {
        val newMuted = webRtcManager?.toggleMute() ?: !_callUiState.value.isMuted
        publishState(_callUiState.value.copy(isMuted = newMuted))
        refreshOngoingNotification()
        return newMuted
    }

    fun cycleAudioRoute(): AudioRoute {
        val next = webRtcManager?.cycleAudioRoute() ?: AudioSwitchManager.computeNextRoute(
            _callUiState.value.availableAudioRoutes,
            _callUiState.value.activeAudioRoute
        )
        if (next != AudioRoute.EARPIECE) {
            releaseProximityWakeLock()
        }
        refreshOngoingNotification()
        return next
    }

    fun selectAudioRoute(route: AudioRoute): AudioRoute {
        val effective = webRtcManager?.selectAudioRoute(route) ?: route
        if (effective != AudioRoute.EARPIECE) {
            releaseProximityWakeLock()
        }
        refreshOngoingNotification()
        return effective
    }

    fun selectAudioDevice(device: com.msi.openchat.core.audio.AudioDeviceModel): Boolean {
        val accepted = webRtcManager?.selectAudioDevice(device) ?: false
        if (accepted && device.routeType != com.msi.openchat.core.audio.AudioRouteType.EARPIECE) {
            releaseProximityWakeLock()
        }
        refreshOngoingNotification()
        return accepted
    }

    fun toggleSpeaker(): Boolean {
        val next = cycleAudioRoute()
        return next == AudioRoute.SPEAKER
    }

    fun endCall() {
        if (hasEnded) return
        val cid = currentCallId
        val peer = currentContactId
        val duration = _callUiState.value.durationSeconds
        val isUnansweredOutgoing = !currentIsIncoming &&
            duration == 0 &&
            _callUiState.value.connectionState != WebRtcCallState.CONNECTED &&
            _callUiState.value.connectionState != WebRtcCallState.RECONNECTING
        endCallInternal(getString(R.string.call_ended_sentence), updateRemote = false)
        if (cid.isNotBlank()) {
            remoteSyncScope.launch {
                try {
                    if (peer.isNotBlank()) {
                        val byeReason = if (isUnansweredOutgoing) "cancelled" else "ended"
                        ServiceLocator.callRepository.sendSignaling(cid, peer, "bye", "{\"reason\":\"$byeReason\"}")
                    }
                    ServiceLocator.callRepository.updateCallStatus(
                        callId = cid,
                        status = if (isUnansweredOutgoing) "missed" else "ended",
                        durationSeconds = duration,
                        endReason = getString(
                            if (isUnansweredOutgoing) R.string.call_cancelled_by_caller else R.string.call_normal_hangup
                        )
                    )
                    if (isUnansweredOutgoing && peer.isNotBlank()) {
                        val myUid = FirebaseManager.auth.currentUser?.uid ?: ServiceLocator.sessionManager.getUserId().orEmpty()
                        val myName = try {
                            val p = ServiceLocator.userRepository.getCurrentUserProfile()
                            if (p is com.msi.openchat.core.common.Resource.Success) {
                                p.data?.displayName?.ifBlank { p.data.username }
                            } else null
                        } catch (_: Exception) { null } ?: getString(R.string.common_friend)
                        ServiceLocator.callRepository.writeMissedCallNotification(peer, cid, myUid, myName)
                        ServiceLocator.callRepository.clearIncomingAudioCall(peer)
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private fun clearIncomingNode() {
        val uid = FirebaseManager.auth.currentUser?.uid ?: ServiceLocator.sessionManager.getUserId()
        if (!uid.isNullOrBlank()) {
            ServiceLocator.callRepository.clearIncomingAudioCall(uid)
        }
    }

    private fun initWebRtc() {
        val manager = WebRtcManager(
            context = applicationContext,
            onIceCandidate = { candidate ->
                sendIceCandidate(candidate)
            },
            onCallStateChanged = { state ->
                handleWebRtcStateChange(state)
            }
        )
        webRtcManager = manager

        audioRouteJob?.cancel()
        audioRouteJob = serviceScope.launch {
            manager.audioRouteSnapshot.collect { snapshot ->
                if (hasEnded) return@collect
                val speakerOn = snapshot.activeRoute == AudioRoute.SPEAKER
                if (snapshot.activeRoute != AudioRoute.EARPIECE) {
                    releaseProximityWakeLock()
                }
                val updated = _callUiState.value.copy(
                    isSpeakerOn = speakerOn,
                    activeAudioRoute = snapshot.activeRoute,
                    availableAudioRoutes = snapshot.availableRoutes,
                    activeAudioDeviceName = snapshot.activeDeviceName,
                    activeAudioRouteType = snapshot.activeRouteType,
                    availableAudioDevices = snapshot.availableDevices,
                    isAudioSwitching = snapshot.isSwitching
                )
                _callUiState.value = updated
                CallSessionCoordinator.updateUiState(updated)
                refreshOngoingNotification()
            }
        }

        serviceScope.launch {
            manager.networkStats.collect { stats ->
                if (!hasEnded) {
                    publishState(_callUiState.value.copy(networkStats = stats))
                }
            }
        }
    }

    private fun startWebRtcCall(isCaller: Boolean) {
        val currentRtcState = webRtcManager?.callState?.value
        if (currentRtcState == WebRtcCallState.CONNECTING ||
            currentRtcState == WebRtcCallState.CONNECTED
        ) {
            return
        }
        webRtcManager?.prepareCallAudio(preferSpeakerDefault = false)
        serviceScope.launch {
            val iceServers = ServiceLocator.callRepository.getIceServers()
            webRtcManager?.startCall(
                iceServers = iceServers,
                isCaller = isCaller,
                onOfferCreated = { offerDesc ->
                    sendOffer(offerDesc)
                }
            )
        }
    }

    private fun startOutgoingCallTimeout() {
        callTimeoutJob?.cancel()
        callTimeoutJob = serviceScope.launch {
            delay(35_000L)
            if (isActive && _callUiState.value.isCallActive && _callUiState.value.connectionState != WebRtcCallState.CONNECTED) {
                Log.i(tag, "Outgoing audio call timed out with no answer")
                val cid = currentCallId
                if (cid.isNotBlank()) {
                    try {
                        ServiceLocator.callRepository.updateCallStatus(
                            cid,
                            "missed",
                            endReason = getString(R.string.call_no_answer_sentence)
                        )
                        if (currentContactId.isNotBlank()) {
                            ServiceLocator.callRepository.sendSignaling(cid, currentContactId, "bye", "{\"reason\":\"timeout\"}")
                            val myUid = FirebaseManager.auth.currentUser?.uid ?: ServiceLocator.sessionManager.getUserId().orEmpty()
                            val myName = try {
                                val p = ServiceLocator.userRepository.getCurrentUserProfile()
                                if (p is com.msi.openchat.core.common.Resource.Success) {
                                    p.data?.displayName?.ifBlank { p.data.username }
                                } else null
                            } catch (_: Exception) { null } ?: getString(R.string.common_friend)
                            ServiceLocator.callRepository.writeMissedCallNotification(currentContactId, cid, myUid, myName)
                            ServiceLocator.callRepository.clearIncomingAudioCall(currentContactId)
                        }
                    } catch (_: Exception) {}
                }
                endCallInternal(getString(R.string.call_no_answer_title), updateRemote = false)
            }
        }
    }

    private fun sendOffer(desc: SessionDescription) {
        val cid = currentCallId
        if (cid.isBlank()) return
        serviceScope.launch {
            val payload = JSONObject().apply {
                put("sdp", desc.description)
                put("type", desc.type.canonicalForm())
            }
            ServiceLocator.callRepository.sendSignaling(cid, currentContactId, "offer", payload.toString())
        }
    }

    private fun sendAnswer(desc: SessionDescription) {
        val cid = currentCallId
        if (cid.isBlank()) return
        serviceScope.launch {
            val payload = JSONObject().apply {
                put("sdp", desc.description)
                put("type", desc.type.canonicalForm())
            }
            ServiceLocator.callRepository.sendSignaling(cid, currentContactId, "answer", payload.toString())
        }
    }

    private fun sendIceCandidate(candidate: IceCandidate?) {
        val cid = currentCallId
        if (candidate == null || cid.isBlank() || candidate.sdp.isNullOrBlank()) return
        serviceScope.launch {
            try {
                val payload = JSONObject().apply {
                    put("sdp", candidate.sdp)
                    if (candidate.sdpMid != null) put("sdpMid", candidate.sdpMid)
                    put("sdpMLineIndex", candidate.sdpMLineIndex)
                }
                ServiceLocator.callRepository.sendSignaling(cid, currentContactId, "ice_candidate", payload.toString())
            } catch (t: Throwable) {
                Log.e(tag, "Failed to send ICE candidate: ${t.message}", t)
            }
        }
    }

    private fun startObservingSignaling(targetCallId: String) {
        if (targetCallId.isBlank()) return

        signalingJob?.cancel()
        signalingJob = serviceScope.launch {
            val myUid = FirebaseManager.auth.currentUser?.uid ?: ServiceLocator.sessionManager.getUserId()
            ServiceLocator.callRepository.observeSignalingMessages(targetCallId).collect { msg ->
                if (hasEnded || !_callUiState.value.isCallActive) return@collect
                val isFromRemotePeer = (currentContactId.isNotBlank() && msg.senderId == currentContactId) ||
                    (myUid != null && msg.senderId.isNotBlank() && msg.senderId != myUid)
                if (isFromRemotePeer) {
                    val id = msg.id
                    if (id == null || processedSignalingIds.add(id)) {
                        handleIncomingSignalingMessage(msg.type, msg.payload)
                    }
                }
            }
        }

        callSessionJob?.cancel()
        callSessionJob = serviceScope.launch {
            ServiceLocator.callRepository.observeCallSession(targetCallId).collect { session ->
                if (hasEnded || !_callUiState.value.isCallActive) return@collect
                val callingLabel = getString(R.string.call_calling_ellipsis)
                val ringingLabel = getString(R.string.call_ringing_ellipsis)
                val connectingLabel = getString(R.string.common_connecting)
                val connectedLabel = getString(R.string.call_active_title)
                when (session.status) {
                    "ringing" -> {
                        if (_callUiState.value.isCaller && _callUiState.value.callStatus == callingLabel) {
                            publishState(_callUiState.value.copy(callStatus = ringingLabel))
                        }
                    }
                    "accepted", "connecting" -> {
                        callTimeoutJob?.cancel()
                        if (_callUiState.value.callStatus in listOf(callingLabel, ringingLabel)) {
                            publishState(_callUiState.value.copy(callStatus = connectingLabel))
                        }
                    }
                    "connected" -> {
                        callTimeoutJob?.cancel()
                        if (webRtcManager?.callState?.value == WebRtcCallState.CONNECTED &&
                            _callUiState.value.callStatus != connectedLabel
                        ) {
                            publishState(_callUiState.value.copy(callStatus = connectedLabel))
                            startDurationTimer()
                        }
                    }
                    "declined" -> endCallInternal(getString(R.string.call_declined_title), updateRemote = false)
                    "busy" -> endCallInternal(getString(R.string.call_user_busy), updateRemote = false)
                    "missed" -> endCallInternal(getString(R.string.call_no_answer_title), updateRemote = false)
                    "cancelled", "canceled" -> endCallInternal(getString(R.string.call_cancelled_by_caller), updateRemote = false)
                    "ended" -> endCallInternal(getString(R.string.call_ended_title), updateRemote = false)
                    "failed" -> endCallInternal(getString(R.string.call_failed_title), updateRemote = false)
                }
            }
        }
    }

    private fun handleIncomingSignalingMessage(type: String, payloadStr: String) {
        try {
            val payload = JSONObject(payloadStr)
            when (type) {
                "ringing" -> {
                    if (_callUiState.value.isCaller &&
                        _callUiState.value.callStatus == getString(R.string.call_calling_ellipsis)
                    ) {
                        publishState(_callUiState.value.copy(callStatus = getString(R.string.call_ringing_ellipsis)))
                    }
                }
                "offer" -> {
                    hasProcessedOffer = true
                    callTimeoutJob?.cancel()
                    val sdp = payload.optString("sdp")
                    if (sdp.isNotBlank()) {
                        val desc = SessionDescription(SessionDescription.Type.OFFER, sdp)
                        webRtcManager?.handleRemoteOffer(desc) { answerDesc ->
                            sendAnswer(answerDesc)
                        }
                    }
                }
                "answer" -> {
                    hasProcessedAnswer = true
                    callTimeoutJob?.cancel()
                    val sdp = payload.optString("sdp")
                    if (sdp.isNotBlank()) {
                        val desc = SessionDescription(SessionDescription.Type.ANSWER, sdp)
                        webRtcManager?.handleRemoteAnswer(desc)
                    }
                }
                "ice_candidate" -> {
                    val sdp = payload.optString("sdp")
                    val sdpMid = payload.optString("sdpMid").ifBlank { "0" }
                    val sdpMLineIndex = payload.optInt("sdpMLineIndex", -1)
                    if (sdp.isNotBlank()) {
                        val candidate = IceCandidate(sdpMid, if (sdpMLineIndex >= 0) sdpMLineIndex else 0, sdp)
                        webRtcManager?.addRemoteIceCandidate(candidate)
                    }
                }
                "bye" -> {
                    val reason = payload.optString("reason", getString(R.string.call_ended_sentence))
                    val displayStatus = when (reason) {
                        "declined" -> getString(R.string.call_declined_title)
                        "busy" -> getString(R.string.call_user_busy)
                        "timeout" -> getString(R.string.call_no_answer_title)
                        else -> getString(R.string.call_ended_title)
                    }
                    endCallInternal(displayStatus, updateRemote = false)
                }
            }
        } catch (t: Throwable) {
            Log.e(tag, "Error parsing signaling message ($type): ${t.message}", t)
        }
    }

    private fun handleWebRtcStateChange(state: WebRtcCallState) {
        if (hasEnded) return
        val nextStatus = when (state) {
            WebRtcCallState.CONNECTING -> {
                if (_callUiState.value.callStatus in listOf(
                        getString(R.string.call_calling_ellipsis),
                        getString(R.string.call_ringing_ellipsis)
                    )
                ) {
                    _callUiState.value.callStatus
                } else {
                    getString(R.string.common_connecting)
                }
            }
            WebRtcCallState.CONNECTED -> getString(R.string.call_active_title)
            WebRtcCallState.RECONNECTING,
            WebRtcCallState.DISCONNECTED -> getString(R.string.common_reconnecting_ellipsis)
            WebRtcCallState.FAILED -> getString(R.string.call_connection_failed_title)
            WebRtcCallState.ENDED -> getString(R.string.call_ended_title)
            WebRtcCallState.IDLE -> _callUiState.value.callStatus
        }

        publishState(
            _callUiState.value.copy(
                connectionState = state,
                callStatus = nextStatus
            )
        )

        when (state) {
            WebRtcCallState.CONNECTED -> {
                startDurationTimer()
                refreshOngoingNotification()
                val cid = currentCallId
                if (cid.isNotBlank()) {
                    serviceScope.launch {
                        try {
                            ServiceLocator.callRepository.updateCallStatus(cid, "connected")
                        } catch (_: Exception) {}
                    }
                }
            }
            WebRtcCallState.FAILED -> endCallInternal(getString(R.string.call_failed_title), updateRemote = false)
            WebRtcCallState.ENDED -> endCallInternal(getString(R.string.call_ended_title), updateRemote = false)
            else -> Unit
        }
    }

    private fun startDurationTimer() {
        callTimeoutJob?.cancel()
        if (durationTimerJob?.isActive == true) return
        durationTimerJob = serviceScope.launch {
            while (isActive && _callUiState.value.isCallActive && !hasEnded) {
                delay(1000)
                val nextDuration = _callUiState.value.durationSeconds + 1
                publishState(_callUiState.value.copy(durationSeconds = nextDuration))
            }
        }
    }

    private fun publishState(state: AudioCallSessionState) {
        val liveSnapshot = webRtcManager?.audioRouteSnapshot?.value
        val merged = if (liveSnapshot != null && !hasEnded) {
            state.copy(
                isSpeakerOn = liveSnapshot.activeRoute == AudioRoute.SPEAKER,
                activeAudioRoute = liveSnapshot.activeRoute,
                availableAudioRoutes = liveSnapshot.availableRoutes,
                activeAudioDeviceName = liveSnapshot.activeDeviceName,
                activeAudioRouteType = liveSnapshot.activeRouteType,
                availableAudioDevices = liveSnapshot.availableDevices,
                isAudioSwitching = liveSnapshot.isSwitching
            )
        } else {
            state
        }
        _callUiState.value = merged
        CallSessionCoordinator.updateUiState(merged)
    }

    private fun startNotificationObserver() {
        observerJob?.cancel()
        observerJob = serviceScope.launch {
            combine(
                _callUiState,
                CallSessionCoordinator.durationSeconds,
                CallSessionCoordinator.activeAudioRoute,
                CallSessionCoordinator.isMuted
            ) { state, duration, activeRoute, isMuted ->
                NotificationRenderKey(
                    contactName = currentContactName,
                    statusLabel = state.callStatus,
                    duration = duration,
                    isConnected = state.connectionState == WebRtcCallState.CONNECTED,
                    isMuted = isMuted,
                    activeRoute = activeRoute,
                    isActive = state.isCallActive
                )
            }.collect { key ->
                if (!key.isActive || hasEnded) return@collect
                val notification = buildOngoingCallNotification(
                    contactName = key.contactName,
                    statusLabel = key.statusLabel,
                    durationSeconds = key.duration,
                    isConnected = key.isConnected,
                    isMuted = key.isMuted,
                    isSpeakerOn = key.activeRoute == AudioRoute.SPEAKER
                )
                val manager = getSystemService(NotificationManager::class.java)
                manager?.notify(Constants.NOTIFICATION_ID_ACTIVE_CALL, notification)
            }
        }
    }

    private data class NotificationRenderKey(
        val contactName: String,
        val statusLabel: String,
        val duration: Int,
        val isConnected: Boolean,
        val isMuted: Boolean,
        val activeRoute: AudioRoute,
        val isActive: Boolean
    )

    private fun refreshOngoingNotification() {
        if (hasEnded || !_callUiState.value.isCallActive) return
        val s = _callUiState.value
        val notification = buildOngoingCallNotification(
            contactName = currentContactName,
            statusLabel = s.callStatus,
            durationSeconds = s.durationSeconds,
            isConnected = s.connectionState == WebRtcCallState.CONNECTED,
            isMuted = s.isMuted,
            isSpeakerOn = s.isSpeakerOn
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(Constants.NOTIFICATION_ID_ACTIVE_CALL, notification)
    }

    private fun buildOngoingCallNotification(
        contactName: String,
        statusLabel: String,
        durationSeconds: Int,
        isConnected: Boolean,
        isMuted: Boolean,
        isSpeakerOn: Boolean
    ): Notification {
        val minutes = durationSeconds / 60
        val seconds = durationSeconds % 60
        val durationFormatted = getString(R.string.common_duration_mm_ss, minutes, seconds)

        val contentText = if (isConnected || durationSeconds > 0) {
            getString(R.string.call_connected_duration, durationFormatted)
        } else {
            statusLabel.ifBlank { getString(R.string.common_connecting) }
        }

        // Open/resume AudioCallActivity bound to this live service (no reconnect)
        val resumeIntent = AudioCallActivity.createResumeIntent(
            context = this,
            callId = currentCallId,
            contactId = currentContactId,
            contactName = contactName,
            isIncoming = currentIsIncoming
        )
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            Constants.REQ_AUDIO_ONGOING_CONTENT,
            resumeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Mute/Unmute action
        val muteIntent = Intent(this, OpenChatCallService::class.java).apply {
            action = ACTION_TOGGLE_MUTE
        }
        val mutePendingIntent = PendingIntent.getService(
            this,
            Constants.REQ_AUDIO_ONGOING_MUTE,
            muteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Speaker/Earpiece action
        val speakerIntent = Intent(this, OpenChatCallService::class.java).apply {
            action = ACTION_TOGGLE_SPEAKER
        }
        val speakerPendingIntent = PendingIntent.getService(
            this,
            Constants.REQ_AUDIO_ONGOING_SPEAKER,
            speakerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // End Call action
        val endCallIntent = Intent(this, OpenChatCallService::class.java).apply {
            action = ACTION_END_CALL
        }
        val endPendingIntent = PendingIntent.getService(
            this,
            Constants.REQ_AUDIO_ONGOING_END,
            endCallIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val muteTitle = getString(if (isMuted) R.string.call_unmute else R.string.call_mute)
        val muteIcon = if (isMuted) R.drawable.ic_mic_off_24 else R.drawable.ic_mic_24
        val activeRoute = _callUiState.value.activeAudioRoute
        val speakerTitle = when (activeRoute) {
            AudioRoute.BLUETOOTH -> getString(R.string.call_bluetooth)
            AudioRoute.WIRED_HEADSET -> getString(R.string.call_headset)
            AudioRoute.SPEAKER -> getString(R.string.call_speaker)
            AudioRoute.EARPIECE -> getString(R.string.call_earpiece)
        }
        val speakerIcon = when (activeRoute) {
            AudioRoute.BLUETOOTH -> R.drawable.ic_bluetooth_audio_24
            AudioRoute.WIRED_HEADSET -> R.drawable.ic_headset_24
            AudioRoute.SPEAKER -> R.drawable.ic_volume_up_24
            AudioRoute.EARPIECE -> R.drawable.ic_earpiece_24
        }

        return NotificationCompat.Builder(this, Constants.CHANNEL_ACTIVE_CALLS)
            .setContentTitle(getString(R.string.call_notif_voice_title, contactName))
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPendingIntent)
            .addAction(muteIcon, muteTitle, mutePendingIntent)
            .addAction(speakerIcon, speakerTitle, speakerPendingIntent)
            .addAction(R.drawable.ic_call_end_24, getString(R.string.call_end_short), endPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSilent(true)
            .build()
    }

    // ---- Proximity & CPU WakeLocks ----

    private fun acquireServiceWakeLockAndProximity() {
        try {
            if (cpuWakeLock?.isHeld == false) {
                cpuWakeLock?.acquire(60 * 60 * 1000L)
            }
            if (!isProximityRegistered) {
                proximitySensor?.let {
                    sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
                    isProximityRegistered = true
                }
            }
        } catch (e: Exception) {
            Log.w(tag, "Failed acquiring service wake locks: ${e.message}")
        }
    }

    private fun releaseServiceWakeLocksAndProximity() {
        try {
            if (isProximityRegistered) {
                sensorManager?.unregisterListener(this)
                isProximityRegistered = false
            }
        } catch (_: Exception) {}
        releaseProximityWakeLock()
        try {
            if (cpuWakeLock?.isHeld == true) cpuWakeLock?.release()
        } catch (_: Exception) {}
    }

    private fun releaseProximityWakeLock() {
        try {
            if (proximityWakeLock?.isHeld == true) proximityWakeLock?.release()
        } catch (_: Exception) {}
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_PROXIMITY) return
        if (hasEnded || _callUiState.value.activeAudioRoute != AudioRoute.EARPIECE) {
            releaseProximityWakeLock()
            return
        }
        val distance = event.values[0]
        val maxRange = proximitySensor?.maximumRange ?: 5f
        if (distance < maxRange) {
            try {
                if (proximityWakeLock?.isHeld == false) {
                    proximityWakeLock?.acquire(30 * 60 * 1000L)
                }
            } catch (_: Exception) {}
        } else {
            releaseProximityWakeLock()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ---- Teardown ----

    private fun cleanupResourcesOnly() {
        callTimeoutJob?.cancel()
        durationTimerJob?.cancel()
        signalingJob?.cancel()
        callSessionJob?.cancel()
        audioRouteJob?.cancel()
        audioRouteJob = null
        hasProcessedOffer = false
        hasProcessedAnswer = false
        processedSignalingIds.clear()
        webRtcManager?.endCall()
        webRtcManager = null
    }

    private fun endCallInternal(reason: String, updateRemote: Boolean) {
        if (hasEnded) return
        hasEnded = true

        val cid = currentCallId
        val peer = currentContactId
        val duration = _callUiState.value.durationSeconds
        if (currentIsIncoming) {
            clearIncomingNode()
        }
        observerJob?.cancel()
        cleanupResourcesOnly()
        releaseServiceWakeLocksAndProximity()

        if (updateRemote && cid.isNotBlank()) {
            remoteSyncScope.launch {
                try {
                    if (peer.isNotBlank()) {
                        ServiceLocator.callRepository.sendSignaling(cid, peer, "bye", "{\"reason\":\"ended\"}")
                    }
                    ServiceLocator.callRepository.updateCallStatus(
                        callId = cid,
                        status = "ended",
                        durationSeconds = duration,
                        endReason = reason
                    )
                } catch (_: Exception) {}
            }
        }

        publishState(
            _callUiState.value.copy(
                connectionState = WebRtcCallState.ENDED,
                callStatus = reason,
                isCallActive = false
            )
        )
        IncomingCallCoordinator.markCallEnded(cid)
        CallSessionCoordinator.unregisterActiveCall(cid)

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        val manager = getSystemService(NotificationManager::class.java)
        manager?.cancel(Constants.NOTIFICATION_ID_ACTIVE_CALL)
        currentCallId = ""
        stopSelf()
    }

    private fun createNotificationChannel() {
        com.msi.openchat.core.notification.NotificationChannelHelper.ensureAllChannels(applicationContext)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!hasEnded && currentCallId.isNotBlank()) {
            endCallInternal(getString(R.string.call_ended_sentence), updateRemote = false)
        } else {
            observerJob?.cancel()
            cleanupResourcesOnly()
            releaseServiceWakeLocksAndProximity()
            val manager = getSystemService(NotificationManager::class.java)
            manager?.cancel(Constants.NOTIFICATION_ID_ACTIVE_CALL)
        }
        serviceScope.cancel()
        com.msi.openchat.core.backend.ServiceRecallCoordinator.unregisterAudioCallService(this)
        com.msi.openchat.core.backend.BackendManager.setCallServiceActive(false)
        Log.i(tag, "OpenChatCallService destroyed.")
    }
}

