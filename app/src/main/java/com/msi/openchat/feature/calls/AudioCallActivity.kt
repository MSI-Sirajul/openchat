package com.msi.openchat.feature.calls

import android.Manifest
import android.animation.ObjectAnimator
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.ActivityAudioCallBinding
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.service.AppServiceManager
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.data.remote.firebase.FirebaseManager
import com.msi.openchat.feature.videocall.VideoCallManager
import com.msi.openchat.service.call.AudioCallSessionState
import com.msi.openchat.service.call.CallActionReceiver
import com.msi.openchat.service.call.CallMediaType
import com.msi.openchat.service.call.CallPhase
import com.msi.openchat.service.call.CallSessionCoordinator
import com.msi.openchat.service.call.CallSessionGuard
import com.msi.openchat.service.call.CallUiAnimator
import com.msi.openchat.service.call.CallUiState
import com.msi.openchat.service.call.OpenChatCallService
import com.msi.openchat.service.call.WebRtcCallState
import com.msi.openchat.service.call.phase
import com.msi.openchat.service.call.toCallUiState
import com.msi.openchat.service.notification.OpenChatNotificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Single unified Activity for ALL audio call states:
 * OutgoingRinging, IncomingRinging, Connected, and Ended.
 *
 * Uses one layout (`activity_audio_call.xml`) with zero Activity/Fragment transitions,
 * zero layout swaps, zero `setContentView` re-calls, and 200-300ms animations triggered
 * strictly on [CallPhase] changes via `distinctUntilChanged()`.
 */
class AudioCallActivity : AppCompatActivity() {

    private val tag = "OpenChat_AudioCallUI"

    private lateinit var binding: ActivityAudioCallBinding

    private var mode: String = MODE_OUTGOING
    private var callId: String = ""
    private var contactId: String = ""
    private var contactName: String = ""
    private var isIncomingOrigin: Boolean = false
    private var hasAcceptedIncoming: Boolean = false
    private var hasStartedOutgoing: Boolean = false
    private var hasObservedCoordinatorForCall: Boolean = false
    private var isTerminating: Boolean = false

    private var callService: OpenChatCallService? = null
    private var isBound: Boolean = false
    private var pulseAnimator: ObjectAnimator? = null
    private var dismissReceiver: BroadcastReceiver? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var sessionWatchJob: Job? = null
    private var timeoutJob: Job? = null
    private var lastRenderedPhase: CallPhase? = null

    private val _uiState = MutableStateFlow<CallUiState>(
        CallUiState.OutgoingRinging(
            peerId = "",
            peerName = "",
            callType = CallMediaType.AUDIO
        )
    )
    val uiState: StateFlow<CallUiState> = _uiState.asStateFlow()

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? OpenChatCallService.LocalBinder ?: return
            val svc = binder.getService()
            callService = svc
            isBound = true
            if (callId.isNotBlank() && (!isIncomingOrigin || hasAcceptedIncoming)) {
                svc.startOrAttachCallSession(
                    callId = callId,
                    contactId = contactId,
                    contactName = contactName,
                    isIncoming = isIncomingOrigin,
                    isAlreadyAnswered = isIncomingOrigin && hasAcceptedIncoming
                )
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            callService = null
            isBound = false
        }
    }

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            onMicPermissionGranted()
        } else {
            Toast.makeText(this, getString(R.string.call_mic_permission_required), Toast.LENGTH_SHORT).show()
            if (mode == MODE_INCOMING && !hasAcceptedIncoming && callId.isNotBlank()) {
                declineIncomingCall()
            } else {
                endOrCancelCall()
            }
        }
    }

    companion object {
        const val EXTRA_MODE = "audio_call_mode"
        const val EXTRA_CALL_ID = "audio_call_id"
        const val EXTRA_CONTACT_ID = "audio_contact_id"
        const val EXTRA_CONTACT_NAME = "audio_contact_name"
        const val EXTRA_IS_INCOMING = "audio_is_incoming"

        const val MODE_OUTGOING = "outgoing"
        const val MODE_INCOMING = "incoming"
        const val MODE_ACTIVE = "active"

        fun startOutgoing(context: Context, contactId: String, contactName: String) {
            if (CallSessionGuard.isVideoCallActive() || VideoCallManager.isCallActive()) {
                Toast.makeText(context, context.getString(R.string.call_voice_blocked_by_video), Toast.LENGTH_SHORT).show()
                return
            }
            if (CallSessionGuard.isAudioCallActive() || CallSessionCoordinator.isActive()) {
                Toast.makeText(context, context.getString(R.string.call_voice_already_active), Toast.LENGTH_SHORT).show()
                return
            }
            val intent = Intent(context, AudioCallActivity::class.java).apply {
                flags = if (context !is android.app.Activity) {
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                } else {
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                putExtra(EXTRA_MODE, MODE_OUTGOING)
                putExtra(EXTRA_CONTACT_ID, contactId)
                putExtra(EXTRA_CONTACT_NAME, contactName)
                putExtra(EXTRA_IS_INCOMING, false)
            }
            context.startActivity(intent)
        }

        fun createIncomingIntent(
            context: Context,
            callId: String,
            callerId: String,
            callerName: String
        ): Intent {
            return Intent(context, AudioCallActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                putExtra(EXTRA_MODE, MODE_INCOMING)
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_CONTACT_ID, callerId)
                putExtra(EXTRA_CONTACT_NAME, callerName)
                putExtra(EXTRA_IS_INCOMING, true)
            }
        }

        fun createActiveIntent(
            context: Context,
            callId: String,
            contactId: String,
            contactName: String,
            isIncoming: Boolean
        ): Intent {
            return Intent(context, AudioCallActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                putExtra(EXTRA_MODE, MODE_ACTIVE)
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_CONTACT_ID, contactId)
                putExtra(EXTRA_CONTACT_NAME, contactName)
                putExtra(EXTRA_IS_INCOMING, isIncoming)
            }
        }

        fun createResumeIntent(
            context: Context,
            callId: String = CallSessionCoordinator.currentCallId.value.orEmpty(),
            contactId: String = CallSessionCoordinator.contactId.value,
            contactName: String = CallSessionCoordinator.contactName.value.ifBlank {
                context.getString(R.string.call_voice_label)
            },
            isIncoming: Boolean = !CallSessionCoordinator.uiState.value.isCaller
        ): Intent {
            val activeState = CallSessionCoordinator.uiState.value
            val resolvedMode = when {
                activeState.isIncomingWaiting -> MODE_INCOMING
                activeState.connectionState == WebRtcCallState.CONNECTED || activeState.durationSeconds > 0 -> MODE_ACTIVE
                isIncoming -> MODE_ACTIVE
                else -> MODE_OUTGOING
            }
            return Intent(context, AudioCallActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                putExtra(EXTRA_MODE, resolvedMode)
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_CONTACT_ID, contactId)
                putExtra(EXTRA_CONTACT_NAME, contactName)
                putExtra(EXTRA_IS_INCOMING, isIncoming)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupWindowAndLockScreen()

        parseExtras(intent)
        if (!validateMutualExclusion()) {
            finish()
            return
        }

        binding = ActivityAudioCallBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupEdgeToEdge()
        setupClickListeners()
        setupBackNavigation()
        registerDismissReceiver()

        emitInitialState()
        observeReactiveUi()
        observeCoordinatorState()
        startCallFlow()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val prevCallId = callId
        parseExtras(intent)
        if (!validateMutualExclusion()) {
            finish()
            return
        }
        val isFreshOutgoing = mode == MODE_OUTGOING && !CallSessionCoordinator.isActive()
        if (isFreshOutgoing || (callId.isNotBlank() && callId != prevCallId)) {
            hasStartedOutgoing = false
            hasObservedCoordinatorForCall = false
            isTerminating = false
            lastRenderedPhase = null
            emitInitialState()
            startCallFlow()
        } else {
            if (callId.isNotBlank()) {
                CallSessionCoordinator.markUiPresented(callId)
            }
            syncStateFromCoordinator(CallSessionCoordinator.uiState.value)
        }
    }

    private fun parseExtras(sourceIntent: Intent?) {
        val coord = CallSessionCoordinator.uiState.value
        val activeCoordId = CallSessionCoordinator.currentCallId.value.orEmpty()
        mode = sourceIntent?.getStringExtra(EXTRA_MODE)?.ifBlank { null } ?: MODE_OUTGOING
        callId = sourceIntent?.getStringExtra(EXTRA_CALL_ID)?.ifBlank { null }
            ?: if (mode != MODE_OUTGOING) activeCoordId else ""
        contactId = sourceIntent?.getStringExtra(EXTRA_CONTACT_ID)?.ifBlank { null }
            ?: CallSessionCoordinator.contactId.value
        contactName = sourceIntent?.getStringExtra(EXTRA_CONTACT_NAME)?.takeIf { it.isNotBlank() }
            ?: CallSessionCoordinator.contactName.value.ifBlank { getString(R.string.call_voice_label) }
        isIncomingOrigin = sourceIntent?.getBooleanExtra(EXTRA_IS_INCOMING, mode == MODE_INCOMING)
            ?: (mode == MODE_INCOMING)

        hasAcceptedIncoming = when (mode) {
            MODE_ACTIVE -> true
            MODE_INCOMING -> coord.isCallActive &&
                coord.callId == callId &&
                !coord.isIncomingWaiting
            else -> false
        }
    }

    private fun validateMutualExclusion(): Boolean {
        if (CallSessionGuard.isVideoCall(callId, null) ||
            CallSessionGuard.isVideoCallActive() ||
            VideoCallManager.isCallActive()
        ) {
            Toast.makeText(this, getString(R.string.call_voice_blocked_by_video), Toast.LENGTH_SHORT).show()
            return false
        }

        val coordId = CallSessionCoordinator.currentCallId.value
        if (mode == MODE_OUTGOING &&
            (CallSessionGuard.isAudioCallActive() || CallSessionCoordinator.isActive()) &&
            (coordId.isNullOrBlank() || coordId != callId)
        ) {
            Toast.makeText(this, getString(R.string.call_voice_already_active), Toast.LENGTH_SHORT).show()
            return false
        }

        if (mode == MODE_INCOMING && callId.isBlank()) {
            return false
        }
        if (mode == MODE_OUTGOING && contactId.isBlank() && callId.isBlank()) {
            return false
        }
        return true
    }

    private fun setupWindowAndLockScreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            if (km?.isKeyguardLocked == true) {
                km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {})
            }
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun setupEdgeToEdge() {
        val baseTop = binding.layoutTopCapsule.paddingTop
        val baseBottom = binding.layoutBottomContainer.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootAudioCall) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.layoutTopCapsule.updatePadding(top = systemBars.top + baseTop)
            binding.layoutBottomContainer.updatePadding(bottom = systemBars.bottom + baseBottom)
            insets
        }
    }

    private fun setupClickListeners() {
        binding.btnAccept.setOnClickListener {
            acceptIncomingCall()
        }
        binding.btnDecline.setOnClickListener {
            declineIncomingCall()
        }
        binding.btnMute.setOnClickListener {
            callService?.toggleMute() ?: CallSessionCoordinator.toggleMute()
        }
        binding.btnSpeaker.setOnClickListener {
            callService?.toggleSpeaker() ?: CallSessionCoordinator.toggleSpeaker()
        }
        binding.btnEndCall.setOnClickListener {
            endOrCancelCall()
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when (_uiState.value) {
                    is CallUiState.OutgoingRinging -> endOrCancelCall()
                    is CallUiState.IncomingRinging -> moveTaskToBack(true)
                    is CallUiState.Connected -> {
                        // Keep ongoing call alive in OpenChatCallService while returning to app
                        finish()
                    }
                    is CallUiState.Ended -> finish()
                }
            }
        })
    }

    private fun emitInitialState() {
        val coord = CallSessionCoordinator.uiState.value
        if (coord.isCallActive && coord.callId.isNotBlank() &&
            (callId.isBlank() || coord.callId == callId)
        ) {
            callId = coord.callId
            syncStateFromCoordinator(coord)
            return
        }

        _uiState.value = when {
            mode == MODE_INCOMING && !hasAcceptedIncoming -> CallUiState.IncomingRinging(
                callId = callId,
                peerId = contactId,
                peerName = contactName,
                callType = CallMediaType.AUDIO,
                statusText = getString(R.string.call_incoming_voice_ellipsis)
            )
            mode == MODE_ACTIVE || (mode == MODE_INCOMING && hasAcceptedIncoming) -> CallUiState.Connected(
                callId = callId,
                peerId = contactId,
                peerName = contactName,
                callType = CallMediaType.AUDIO,
                statusText = getString(R.string.common_connecting),
                isConnecting = true
            )
            else -> CallUiState.OutgoingRinging(
                callId = callId,
                peerId = contactId,
                peerName = contactName,
                callType = CallMediaType.AUDIO,
                statusText = getString(R.string.call_calling_ellipsis)
            )
        }
    }

    private fun startCallFlow() {
        if (callId.isNotBlank()) {
            CallSessionCoordinator.markUiPresented(callId)
        }

        if (mode == MODE_INCOMING && !hasAcceptedIncoming) {
            acquireWakeLock()
            AppServiceManager.startCallRinging(
                this,
                callId.takeIf { it.isNotBlank() },
                com.msi.openchat.core.common.Constants.CHANNEL_INCOMING_CALLS
            )
            observeRemoteSessionBeforeService()
            return
        }

        bindAudioCallService()
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            onMicPermissionGranted()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun onMicPermissionGranted() {
        if (isTerminating) return
        if (mode == MODE_INCOMING && hasAcceptedIncoming) {
            val svc = callService
            if (svc != null) {
                svc.onPermissionGranted()
            } else if (callId.isNotBlank()) {
                OpenChatCallService.acceptCallService(
                    context = applicationContext,
                    callId = callId,
                    contactId = contactId,
                    contactName = contactName
                )
            }
            return
        }
        if (callId.isNotBlank()) {
            OpenChatCallService.startCallService(
                context = applicationContext,
                callId = callId,
                contactName = contactName,
                contactId = contactId,
                isIncoming = isIncomingOrigin,
                isAlreadyAnswered = isIncomingOrigin && hasAcceptedIncoming
            )
            return
        }
        initiateOutgoingCall()
    }

    private fun initiateOutgoingCall() {
        if (hasStartedOutgoing || isTerminating) return
        hasStartedOutgoing = true
        lifecycleScope.launch {
            val res = ServiceLocator.callRepository.initiateAudioCall(contactId)
            if (isTerminating) return@launch
            if (res is Resource.Success && res.data != null) {
                callId = res.data.id
                CallSessionGuard.registerAudioCall(callId)
                CallSessionCoordinator.markUiPresented(callId)
                OpenChatCallService.startOutgoingCallService(
                    context = applicationContext,
                    callId = callId,
                    contactId = contactId,
                    contactName = contactName
                )
                callService?.startOrAttachCallSession(
                    callId = callId,
                    contactId = contactId,
                    contactName = contactName,
                    isIncoming = false,
                    isAlreadyAnswered = false
                )
                bindAudioCallService()
                startOutgoingTimeoutFallback()
            } else {
                CallSessionGuard.unregisterCall(callId.ifBlank { null })
                _uiState.value = CallUiState.Ended(
                    callId = callId,
                    peerId = contactId,
                    peerName = contactName,
                    callType = CallMediaType.AUDIO,
                    reason = getString(R.string.call_voice_start_failed)
                )
            }
        }
    }

    private fun acceptIncomingCall() {
        if (hasAcceptedIncoming || isTerminating || callId.isBlank()) return
        hasAcceptedIncoming = true
        AppServiceManager.stopCallRinging(this)
        OpenChatNotificationManager.cancelIncomingCallNotification(this)
        CallSessionCoordinator.markUiPresented(callId)

        val currentUid = FirebaseManager.auth.currentUser?.uid ?: ServiceLocator.sessionManager.getUserId()
        if (!currentUid.isNullOrBlank()) {
            ServiceLocator.callRepository.clearIncomingAudioCall(currentUid)
        }

        // Immediately transition UI state IncomingRinging -> Connected (fade out Receive+Decline, fade in Mute/Speaker/End)
        _uiState.value = CallUiState.Connected(
            callId = callId,
            peerId = contactId,
            peerName = contactName,
            callType = CallMediaType.AUDIO,
            statusText = getString(R.string.common_connecting),
            isConnecting = true
        )
        sessionWatchJob?.cancel()

        OpenChatCallService.acceptCallService(
            context = applicationContext,
            callId = callId,
            contactId = contactId,
            contactName = contactName
        )
        callService?.startOrAttachCallSession(
            callId = callId,
            contactId = contactId,
            contactName = contactName,
            isIncoming = true,
            isAlreadyAnswered = true,
            markAcceptedInDb = true
        )
        bindAudioCallService()

        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun declineIncomingCall() {
        if (isTerminating) return
        isTerminating = true
        AppServiceManager.stopCallRinging(this)
        OpenChatNotificationManager.cancelIncomingCallNotification(this)
        val cid = callId
        val peer = contactId

        val currentUid = FirebaseManager.auth.currentUser?.uid ?: ServiceLocator.sessionManager.getUserId()
        if (!currentUid.isNullOrBlank()) {
            ServiceLocator.callRepository.clearIncomingAudioCall(currentUid)
        }

        if (cid.isNotBlank()) {
            val declinedReason = getString(R.string.call_declined_by_user)
            CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
                try {
                    ServiceLocator.callRepository.updateCallStatus(
                        callId = cid,
                        status = "declined",
                        endReason = declinedReason
                    )
                    if (peer.isNotBlank()) {
                        ServiceLocator.callRepository.sendSignaling(cid, peer, "bye", "{\"reason\":\"declined\"}")
                    }
                } catch (e: Exception) {
                    Log.e(tag, "Error declining audio call: ${e.message}")
                }
            }
        }

        _uiState.value = CallUiState.Ended(
            callId = cid,
            peerId = peer,
            peerName = contactName,
            callType = CallMediaType.AUDIO,
            reason = getString(R.string.call_declined_title)
        )
    }

    private fun endOrCancelCall() {
        if (isTerminating) return
        isTerminating = true
        timeoutJob?.cancel()
        sessionWatchJob?.cancel()

        val svc = callService
        val cid = callId
        val peer = contactId
        when {
            svc != null -> svc.endCall()
            CallSessionCoordinator.isActive() -> CallSessionCoordinator.endCall()
            cid.isNotBlank() -> {
                CallSessionGuard.unregisterCall(cid)
                val cancelReason = getString(R.string.call_cancelled_by_caller)
                CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
                    try {
                        ServiceLocator.callRepository.updateCallStatus(
                            callId = cid,
                            status = "ended",
                            endReason = cancelReason
                        )
                        if (peer.isNotBlank()) {
                            ServiceLocator.callRepository.sendSignaling(cid, peer, "bye", "{\"reason\":\"cancelled\"}")
                        }
                    } catch (_: Exception) {}
                }
                OpenChatCallService.stopCallService(applicationContext)
            }
        }

        _uiState.value = CallUiState.Ended(
            callId = cid,
            peerId = peer,
            peerName = contactName,
            callType = CallMediaType.AUDIO,
            reason = getString(R.string.call_ended_sentence)
        )
    }

    private fun observeCoordinatorState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                CallSessionCoordinator.uiState.collect { coordState ->
                    syncStateFromCoordinator(coordState)
                }
            }
        }
    }

    private fun syncStateFromCoordinator(coordState: AudioCallSessionState) {
        val targetId = callId
        if (coordState.callId.isBlank()) {
            if (coordState.isCallActive) return
            // Ignore blank/idle/reset coordinator snapshots unless this screen already observed
            // an active coordinator session for its callId.
            if (!hasObservedCoordinatorForCall) return
        } else {
            if (targetId.isBlank()) {
                // Outgoing call awaiting Firebase callId must ignore stale ended or unrelated snapshots.
                if (mode == MODE_OUTGOING || !coordState.isCallActive) return
                callId = coordState.callId
            } else if (coordState.callId != targetId) {
                return
            }
            if (coordState.isCallActive) {
                hasObservedCoordinatorForCall = true
                CallSessionCoordinator.markUiPresented(coordState.callId)
            }
        }

        if (coordState.isCallActive && !coordState.isIncomingWaiting && isIncomingOrigin) {
            hasAcceptedIncoming = true
            AppServiceManager.stopCallRinging(this)
            OpenChatNotificationManager.cancelIncomingCallNotification(this)
        }

        _uiState.value = coordState.toCallUiState(
            fallbackCallId = callId,
            fallbackPeerId = contactId,
            fallbackPeerName = contactName,
            isIncomingMode = isIncomingOrigin,
            hasAcceptedIncoming = hasAcceptedIncoming,
            defaultDialingLabel = getString(R.string.call_calling_ellipsis),
            defaultIncomingLabel = getString(R.string.call_incoming_voice_ellipsis),
            defaultConnectingLabel = getString(R.string.common_connecting),
            defaultEndedLabel = getString(R.string.call_ended_sentence),
            formatDuration = { sec -> getString(R.string.common_duration_mm_ss, sec / 60, sec % 60) }
        )
    }

    private fun observeRemoteSessionBeforeService() {
        val targetId = callId
        if (targetId.isBlank()) return
        sessionWatchJob?.cancel()
        sessionWatchJob = lifecycleScope.launch {
            ServiceLocator.callRepository.observeCallSession(targetId).collect { session ->
                if (hasAcceptedIncoming || isTerminating) return@collect
                if (session.status in listOf("ended", "declined", "missed", "failed", "busy")) {
                    _uiState.value = CallUiState.Ended(
                        callId = targetId,
                        peerId = contactId,
                        peerName = contactName,
                        callType = CallMediaType.AUDIO,
                        reason = session.endReason ?: getString(R.string.call_ended_sentence)
                    )
                }
            }
        }
    }

    private fun startOutgoingTimeoutFallback() {
        timeoutJob?.cancel()
        timeoutJob = lifecycleScope.launch {
            delay(36_000L)
            if (_uiState.value is CallUiState.OutgoingRinging && !isTerminating && callId.isNotBlank()) {
                isTerminating = true
                CallSessionGuard.unregisterCall(callId)
                OpenChatCallService.stopCallService(applicationContext)
                _uiState.value = CallUiState.Ended(
                    callId = callId,
                    peerId = contactId,
                    peerName = contactName,
                    callType = CallMediaType.AUDIO,
                    reason = getString(R.string.call_no_answer_sentence)
                )
            }
        }
    }

    private fun observeReactiveUi() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        val wpCfg = resolved.global.wallpaper.toAppBackgroundConfig()
                        if (wpCfg.isCustom) {
                            binding.rootAudioCall.setBackgroundColor(resolved.global.background)
                            AppBackgroundManager.applyBackground(
                                imageView = binding.imgAudioCallBackground,
                                scrimView = null,
                                config = wpCfg,
                                isDark = true,
                                forHome = false
                            )
                            binding.viewAudioCallScrim.visibility =
                                if (binding.imgAudioCallBackground.visibility == View.VISIBLE) View.VISIBLE else View.GONE
                        } else {
                            binding.imgAudioCallBackground.setImageDrawable(null)
                            binding.imgAudioCallBackground.visibility = View.GONE
                            binding.viewAudioCallScrim.visibility = View.GONE
                            binding.rootAudioCall.setBackgroundColor(0xFF101820.toInt())
                        }
                    }
                }

                // 1. Animate ONLY on CallPhase change (distinctUntilChanged)
                launch {
                    uiState
                        .map { it.phase() }
                        .distinctUntilChanged()
                        .collect { newPhase ->
                            renderPhaseTransition(newPhase)
                        }
                }

                // 2. Peer identity updates
                launch {
                    uiState
                        .map { it.peerName }
                        .distinctUntilChanged()
                        .collect { name ->
                            val displayName = name.ifBlank { getString(R.string.call_voice_label) }
                            binding.textContactName.text = displayName
                            binding.textContactInitial.text = displayName.take(1).uppercase()
                        }
                }

                // 3. Status / timer text + online indicator dot
                launch {
                    uiState
                        .map { state ->
                            val text = when (state) {
                                is CallUiState.OutgoingRinging -> state.statusText.ifBlank { getString(R.string.call_calling_ellipsis) }
                                is CallUiState.IncomingRinging -> state.statusText.ifBlank { getString(R.string.call_incoming_voice_ellipsis) }
                                is CallUiState.Connected -> state.statusText.ifBlank { getString(R.string.common_connecting) }
                                is CallUiState.Ended -> state.reason.ifBlank { getString(R.string.call_ended_sentence) }
                            }
                            val showDot = state is CallUiState.Connected && !state.isConnecting
                            text to showDot
                        }
                        .distinctUntilChanged()
                        .collect { (text, showDot) ->
                            binding.textCallStatus.text = text
                            binding.viewStatusDot.visibility = if (showDot) View.VISIBLE else View.GONE
                        }
                }

                // 4. Control toggles (Mute / Speaker)
                launch {
                    uiState
                        .map { state ->
                            if (state is CallUiState.Connected) {
                                state.isMuted to state.isSpeakerOn
                            } else {
                                false to false
                            }
                        }
                        .distinctUntilChanged()
                        .collect { (muted, speakerOn) ->
                            if (muted) {
                                binding.btnMute.setImageResource(R.drawable.ic_mic_off_24)
                                binding.btnMute.setColorFilter(0xFFFF8A80.toInt())
                                binding.textMuteLabel.text = getString(R.string.call_unmute)
                            } else {
                                binding.btnMute.setImageResource(R.drawable.ic_mic_24)
                                binding.btnMute.setColorFilter(0xFFFFFFFF.toInt())
                                binding.textMuteLabel.text = getString(R.string.call_mute)
                            }

                            if (speakerOn) {
                                binding.btnSpeaker.setImageResource(R.drawable.ic_volume_up_24)
                                binding.btnSpeaker.setColorFilter(0xFF5DD69A.toInt())
                            } else {
                                binding.btnSpeaker.setImageResource(R.drawable.ic_volume_off_24)
                                binding.btnSpeaker.setColorFilter(0xFFFFFFFF.toInt())
                            }
                        }
                }
            }
        }
    }

    private fun renderPhaseTransition(newPhase: CallPhase) {
        val prevPhase = lastRenderedPhase
        val animate = prevPhase != null && prevPhase != newPhase
        lastRenderedPhase = newPhase

        when (newPhase) {
            CallPhase.OUTGOING_RINGING -> {
                binding.layoutIncomingControls.visibility = View.GONE
                binding.layoutActiveControls.visibility = View.VISIBLE
                binding.textSecurityBanner.text = getString(R.string.call_voice_outgoing_e2e_banner)
                binding.textEndLabel.text = getString(R.string.common_cancel)

                CallUiAnimator.setControlEnabledInPlace(
                    clickableView = binding.btnEndCall,
                    visualView = binding.groupEndCall,
                    enabled = true,
                    animate = false
                )
                CallUiAnimator.setControlEnabledInPlace(
                    clickableView = binding.btnMute,
                    visualView = binding.groupMute,
                    enabled = false,
                    animate = false
                )
                CallUiAnimator.setControlEnabledInPlace(
                    clickableView = binding.btnSpeaker,
                    visualView = binding.groupSpeaker,
                    enabled = false,
                    animate = false
                )

                if (pulseAnimator?.isRunning != true) {
                    pulseAnimator = CallUiAnimator.startPulseRing(binding.ringPulse)
                }
            }

            CallPhase.INCOMING_RINGING -> {
                binding.layoutActiveControls.visibility = View.GONE
                binding.layoutIncomingControls.visibility = View.VISIBLE
                binding.textSecurityBanner.text = getString(R.string.call_voice_e2e_banner)

                if (pulseAnimator?.isRunning != true) {
                    pulseAnimator = CallUiAnimator.startPulseRing(binding.ringPulse)
                }
            }

            CallPhase.CONNECTED -> {
                timeoutJob?.cancel()
                AppServiceManager.stopCallRinging(this)
                binding.textSecurityBanner.text = getString(R.string.call_encrypted_banner)
                binding.textEndLabel.text = getString(R.string.call_end_short)

                CallUiAnimator.stopPulseRing(pulseAnimator, binding.ringPulse)
                pulseAnimator = null

                if (animate && prevPhase == CallPhase.INCOMING_RINGING) {
                    binding.groupMute.alpha = 1f
                    binding.groupSpeaker.alpha = 1f
                    binding.groupEndCall.alpha = 1f
                    CallUiAnimator.crossFadeIncomingToActive(
                        incomingRow = binding.layoutIncomingControls,
                        activeRow = binding.layoutActiveControls,
                        activeButtonsToEnable = listOf(binding.btnMute, binding.btnSpeaker, binding.btnEndCall)
                    )
                } else {
                    binding.layoutIncomingControls.visibility = View.GONE
                    binding.layoutActiveControls.visibility = View.VISIBLE
                    CallUiAnimator.setControlEnabledInPlace(
                        clickableView = binding.btnEndCall,
                        visualView = binding.groupEndCall,
                        enabled = true,
                        animate = false
                    )
                    CallUiAnimator.setControlEnabledInPlace(
                        clickableView = binding.btnMute,
                        visualView = binding.groupMute,
                        enabled = true,
                        animate = animate
                    )
                    CallUiAnimator.setControlEnabledInPlace(
                        clickableView = binding.btnSpeaker,
                        visualView = binding.groupSpeaker,
                        enabled = true,
                        animate = animate
                    )
                }
            }

            CallPhase.ENDED -> {
                timeoutJob?.cancel()
                AppServiceManager.stopCallRinging(this)
                CallUiAnimator.stopPulseRing(pulseAnimator, binding.ringPulse)
                pulseAnimator = null
                val endReason = (_uiState.value as? CallUiState.Ended)?.reason.orEmpty()
                if (endReason.isNotBlank() && !isTerminating) {
                    Toast.makeText(this, endReason, Toast.LENGTH_SHORT).show()
                }
                if (!isFinishing) {
                    finish()
                }
            }
        }
    }

    private fun bindAudioCallService() {
        if (isBound) return
        try {
            bindService(Intent(this, OpenChatCallService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) {
            Log.w(tag, "Unable to bind OpenChatCallService: ${e.message}")
        }
    }

    private fun acquireWakeLock() {
        try {
            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = powerManager?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "OpenChat:IncomingAudioWakeLock"
            )?.apply {
                setReferenceCounted(false)
                acquire(40_000L)
            }
        } catch (e: Exception) {
            Log.w(tag, "WakeLock acquire warning: ${e.message}")
        }
    }

    private fun registerDismissReceiver() {
        dismissReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != CallActionReceiver.ACTION_DISMISS_INCOMING_UI) return
                val targetId = intent.getStringExtra(CallActionReceiver.EXTRA_CALL_ID).orEmpty()
                if (targetId.isNotBlank() && callId.isNotBlank() && targetId != callId) return
                val dismissReason = intent.getStringExtra(CallActionReceiver.EXTRA_DISMISS_REASON).orEmpty()
                if (dismissReason == "accepted") {
                    hasAcceptedIncoming = true
                    AppServiceManager.stopCallRinging(this@AudioCallActivity)
                    bindAudioCallService()
                    syncStateFromCoordinator(CallSessionCoordinator.uiState.value)
                } else {
                    AppServiceManager.stopCallRinging(this@AudioCallActivity)
                    if (!isFinishing) finish()
                }
            }
        }
        val filter = IntentFilter(CallActionReceiver.ACTION_DISMISS_INCOMING_UI)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(dismissReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(dismissReceiver, filter)
        }
    }

    override fun onDestroy() {
        AppServiceManager.stopCallRinging(this)
        pulseAnimator?.cancel()
        pulseAnimator = null
        timeoutJob?.cancel()
        sessionWatchJob?.cancel()
        dismissReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
            dismissReceiver = null
        }
        wakeLock?.let {
            try { if (it.isHeld) it.release() } catch (_: Exception) {}
            wakeLock = null
        }
        if (isBound) {
            try { unbindService(serviceConnection) } catch (_: Exception) {}
            isBound = false
        }
        callService = null
        super.onDestroy()
    }
}
