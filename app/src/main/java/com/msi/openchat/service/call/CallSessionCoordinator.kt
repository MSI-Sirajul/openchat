package com.msi.openchat.service.call

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

import com.msi.openchat.core.audio.AudioDeviceModel
import com.msi.openchat.core.audio.AudioRouteType

data class AudioCallSessionState(
    val callId: String = "",
    val contactName: String = "",
    val contactId: String = "",
    val isCaller: Boolean = true,
    val isIncomingWaiting: Boolean = false,
    val connectionState: WebRtcCallState = WebRtcCallState.IDLE,
    val callStatus: String = "",
    val durationSeconds: Int = 0,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = false,
    val activeAudioRoute: AudioRoute = AudioRoute.EARPIECE,
    val availableAudioRoutes: List<AudioRoute> = listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER),
    val activeAudioDeviceName: String? = null,
    val activeAudioRouteType: AudioRouteType = AudioRouteType.EARPIECE,
    val availableAudioDevices: List<AudioDeviceModel> = emptyList(),
    val isAudioSwitching: Boolean = false,
    val isCallActive: Boolean = true,
    val networkStats: CallNetworkStats = CallNetworkStats(),
    val errorMessage: String? = null
)

/**
 * Single source of truth for active audio call state and controls.
 * Synchronizes OpenChatCallService (WebRTC + foreground notification),
 * thin call UI Activities/Fragments, and CallActionReceiver.
 */
object CallSessionCoordinator {
    private const val TAG = "CallCoordinator"

    private var activeServiceRef: WeakReference<OpenChatCallService>? = null

    private val _currentCallId = MutableStateFlow<String?>(null)
    val currentCallId: StateFlow<String?> = _currentCallId.asStateFlow()

    private val _contactName = MutableStateFlow("")
    val contactName: StateFlow<String> = _contactName.asStateFlow()

    private val _contactId = MutableStateFlow("")
    val contactId: StateFlow<String> = _contactId.asStateFlow()

    private val _durationSeconds = MutableStateFlow(0)
    val durationSeconds: StateFlow<Int> = _durationSeconds.asStateFlow()

    private val _isSpeakerOn = MutableStateFlow(false)
    val isSpeakerOn: StateFlow<Boolean> = _isSpeakerOn.asStateFlow()

    private val _activeAudioRoute = MutableStateFlow(AudioRoute.EARPIECE)
    val activeAudioRoute: StateFlow<AudioRoute> = _activeAudioRoute.asStateFlow()

    private val _availableAudioRoutes = MutableStateFlow(listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER))
    val availableAudioRoutes: StateFlow<List<AudioRoute>> = _availableAudioRoutes.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _callState = MutableStateFlow(WebRtcCallState.IDLE)
    val callState: StateFlow<WebRtcCallState> = _callState.asStateFlow()

    private val _uiState = MutableStateFlow(AudioCallSessionState(isCallActive = false))
    val uiState: StateFlow<AudioCallSessionState> = _uiState.asStateFlow()

    @Volatile
    private var presentedUiCallId: String? = null

    fun registerService(
        service: OpenChatCallService,
        callId: String,
        contactId: String,
        contactName: String
    ) {
        Log.i(TAG, "Registering OpenChatCallService for callId=$callId, peer=$contactName")
        val isReattachingSameActiveCall =
            _currentCallId.value == callId &&
                _uiState.value.isCallActive &&
                _callState.value != WebRtcCallState.ENDED &&
                _callState.value != WebRtcCallState.IDLE
        CallSessionGuard.registerAudioCall(callId)
        activeServiceRef = WeakReference(service)
        _currentCallId.value = callId
        _contactId.value = contactId
        _contactName.value = contactName
        if (!isReattachingSameActiveCall) {
            _callState.value = WebRtcCallState.CONNECTING
        }
    }

    fun updateUiState(state: AudioCallSessionState) {
        _uiState.value = state
        if (state.callId.isNotBlank() && state.isCallActive) {
            _currentCallId.value = state.callId
        }
        if (state.contactId.isNotBlank()) {
            _contactId.value = state.contactId
        }
        if (state.contactName.isNotBlank()) {
            _contactName.value = state.contactName
        }
        _durationSeconds.value = state.durationSeconds
        _isSpeakerOn.value = state.isSpeakerOn
        _activeAudioRoute.value = state.activeAudioRoute
        _availableAudioRoutes.value = state.availableAudioRoutes
        _isMuted.value = state.isMuted
        _callState.value = state.connectionState
    }

    fun markUiPresented(callId: String) {
        if (callId.isNotBlank()) {
            presentedUiCallId = callId
        }
    }

    fun hasPresentedUiFor(callId: String?): Boolean {
        return !callId.isNullOrBlank() && presentedUiCallId == callId
    }

    fun updateDuration(seconds: Int) {
        _durationSeconds.value = seconds
        if (_uiState.value.durationSeconds != seconds) {
            _uiState.value = _uiState.value.copy(durationSeconds = seconds)
        }
    }

    fun updateSpeakerState(speakerOn: Boolean) {
        _isSpeakerOn.value = speakerOn
        val route = if (speakerOn) AudioRoute.SPEAKER else AudioRoute.EARPIECE
        _activeAudioRoute.value = route
        if (_uiState.value.isSpeakerOn != speakerOn || _uiState.value.activeAudioRoute != route) {
            _uiState.value = _uiState.value.copy(isSpeakerOn = speakerOn, activeAudioRoute = route)
        }
    }

    fun updateAudioRoute(snapshot: AudioDeviceSnapshot) {
        val speakerOn = snapshot.activeRoute == AudioRoute.SPEAKER
        _activeAudioRoute.value = snapshot.activeRoute
        _availableAudioRoutes.value = snapshot.availableRoutes
        _isSpeakerOn.value = speakerOn
        _uiState.value = _uiState.value.copy(
            isSpeakerOn = speakerOn,
            activeAudioRoute = snapshot.activeRoute,
            availableAudioRoutes = snapshot.availableRoutes,
            activeAudioDeviceName = snapshot.activeDeviceName,
            activeAudioRouteType = snapshot.activeRouteType,
            availableAudioDevices = snapshot.availableDevices,
            isAudioSwitching = snapshot.isSwitching
        )
    }

    fun updateMuteState(muted: Boolean) {
        _isMuted.value = muted
        if (_uiState.value.isMuted != muted) {
            _uiState.value = _uiState.value.copy(isMuted = muted)
        }
    }

    fun updateCallState(state: WebRtcCallState) {
        _callState.value = state
    }

    fun toggleSpeaker() {
        val svc = activeServiceRef?.get()
        if (svc != null) {
            svc.cycleAudioRoute()
        } else {
            val next = AudioSwitchManager.computeNextRoute(_availableAudioRoutes.value, _activeAudioRoute.value)
            _activeAudioRoute.value = next
            _isSpeakerOn.value = (next == AudioRoute.SPEAKER)
        }
    }

    fun cycleAudioRoute(): AudioRoute {
        val svc = activeServiceRef?.get()
        return if (svc != null) {
            svc.cycleAudioRoute()
        } else {
            val next = AudioSwitchManager.computeNextRoute(_availableAudioRoutes.value, _activeAudioRoute.value)
            _activeAudioRoute.value = next
            _isSpeakerOn.value = (next == AudioRoute.SPEAKER)
            next
        }
    }

    fun selectAudioDevice(device: AudioDeviceModel): Boolean {
        val svc = activeServiceRef?.get()
        return svc?.selectAudioDevice(device) ?: false
    }

    fun toggleMute() {
        val svc = activeServiceRef?.get()
        if (svc != null) {
            svc.toggleMute()
        } else {
            _isMuted.value = !_isMuted.value
        }
    }

    fun endCall() {
        Log.i(TAG, "endCall requested via CallSessionCoordinator")
        val svc = activeServiceRef?.get()
        if (svc != null) {
            svc.endCall()
        } else {
            unregisterActiveCall()
        }
    }

    fun isActive(): Boolean =
        _currentCallId.value != null &&
            _callState.value != WebRtcCallState.ENDED &&
            _uiState.value.isCallActive

    fun unregisterActiveCall(callId: String? = null) {
        val normalizedId = callId?.takeIf { it.isNotBlank() }
        val trackedId = _currentCallId.value
        if (normalizedId == null || trackedId == normalizedId) {
            Log.i(TAG, "Unregistering active audio call session: $trackedId")
            CallSessionGuard.unregisterCall(normalizedId ?: trackedId)
            activeServiceRef = null
            _currentCallId.value = null
            _callState.value = WebRtcCallState.ENDED
            _durationSeconds.value = 0
            _activeAudioRoute.value = AudioRoute.EARPIECE
            _availableAudioRoutes.value = listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER)
            presentedUiCallId = null
            _uiState.value = AudioCallSessionState(
                callId = "",
                connectionState = WebRtcCallState.ENDED,
                isCallActive = false
            )
        } else if (CallSessionGuard.activeCallId.value == normalizedId) {
            CallSessionGuard.unregisterCall(normalizedId)
        }
    }
}

