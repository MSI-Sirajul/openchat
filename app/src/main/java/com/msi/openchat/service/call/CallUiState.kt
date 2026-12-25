package com.msi.openchat.service.call

import com.msi.openchat.core.audio.AudioDeviceModel
import com.msi.openchat.core.audio.AudioRouteType
import com.msi.openchat.feature.videocall.VideoCallStatus
import com.msi.openchat.feature.videocall.VideoCallUiState

enum class CallMediaType {
    AUDIO,
    VIDEO
}

/**
 * Coarse UI phase extracted from [CallUiState] and collected with `distinctUntilChanged()`
 * so fade/scale transitions run ONLY when the call moves between phases (never on timer ticks
 * or mute/speaker/camera state toggles).
 */
enum class CallPhase {
    OUTGOING_RINGING,
    INCOMING_RINGING,
    CONNECTED,
    ENDED
}

/**
 * Single sealed UI state contract shared by both AudioCallActivity and VideoCallActivity.
 */
sealed class CallUiState {
    abstract val callId: String
    abstract val peerId: String
    abstract val peerName: String
    abstract val callType: CallMediaType

    data class OutgoingRinging(
        override val callId: String = "",
        override val peerId: String,
        override val peerName: String,
        override val callType: CallMediaType,
        val statusText: String = "",
        val isLocalPreviewReady: Boolean = false,
        val isCameraEnabled: Boolean = true,
        val activeAudioRoute: AudioRoute = if (callType == CallMediaType.VIDEO) AudioRoute.SPEAKER else AudioRoute.EARPIECE,
        val activeAudioRouteType: AudioRouteType = AudioRouteType.fromLegacyAudioRoute(activeAudioRoute),
        val activeAudioDeviceName: String? = null,
        val isAudioSwitching: Boolean = false
    ) : CallUiState()

    data class IncomingRinging(
        override val callId: String,
        override val peerId: String,
        override val peerName: String,
        override val callType: CallMediaType,
        val statusText: String = ""
    ) : CallUiState()

    data class Connected(
        override val callId: String,
        override val peerId: String,
        override val peerName: String,
        override val callType: CallMediaType,
        val statusText: String = "",
        val durationSeconds: Int = 0,
        val isConnecting: Boolean = false,
        val isReconnecting: Boolean = false,
        val isMuted: Boolean = false,
        val isSpeakerOn: Boolean = false,
        val activeAudioRoute: AudioRoute = AudioRoute.EARPIECE,
        val availableAudioRoutes: List<AudioRoute> = listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER),
        val activeAudioDeviceName: String? = null,
        val activeAudioRouteType: AudioRouteType = AudioRouteType.fromLegacyAudioRoute(activeAudioRoute),
        val availableAudioDevices: List<AudioDeviceModel> = emptyList(),
        val isAudioSwitching: Boolean = false,
        val networkQuality: NetworkQuality = NetworkQuality.UNKNOWN,
        val rttMs: Int = 0,
        val qualityLabel: String = "HD Audio",
        val isCameraEnabled: Boolean = true,
        val isFrontCamera: Boolean = true,
        val hasRemoteVideo: Boolean = false,
        val isLocalPreviewReady: Boolean = false
    ) : CallUiState()

    data class Ended(
        override val callId: String = "",
        override val peerId: String = "",
        override val peerName: String = "",
        override val callType: CallMediaType,
        val reason: String = ""
    ) : CallUiState()
}

fun CallUiState.phase(): CallPhase = when (this) {
    is CallUiState.OutgoingRinging -> CallPhase.OUTGOING_RINGING
    is CallUiState.IncomingRinging -> CallPhase.INCOMING_RINGING
    is CallUiState.Connected -> CallPhase.CONNECTED
    is CallUiState.Ended -> CallPhase.ENDED
}

/**
 * Maps the background [OpenChatCallService] / [CallSessionCoordinator] audio session snapshot
 * into the unified sealed [CallUiState].
 */
fun AudioCallSessionState.toCallUiState(
    fallbackCallId: String,
    fallbackPeerId: String,
    fallbackPeerName: String,
    isIncomingMode: Boolean,
    hasAcceptedIncoming: Boolean,
    defaultDialingLabel: String,
    defaultIncomingLabel: String,
    defaultConnectingLabel: String,
    defaultEndedLabel: String,
    formatDuration: (Int) -> String
): CallUiState {
    val resolvedCallId = callId.ifBlank { fallbackCallId }
    val resolvedPeerId = contactId.ifBlank { fallbackPeerId }
    val resolvedPeerName = contactName.ifBlank { fallbackPeerName }

    if (!isCallActive || connectionState == WebRtcCallState.ENDED || connectionState == WebRtcCallState.FAILED) {
        return CallUiState.Ended(
            callId = resolvedCallId,
            peerId = resolvedPeerId,
            peerName = resolvedPeerName,
            callType = CallMediaType.AUDIO,
            reason = errorMessage ?: callStatus.ifBlank { defaultEndedLabel }
        )
    }

    val isIncomingWaitingNow = isIncomingMode && !hasAcceptedIncoming && isIncomingWaiting
    if (isIncomingWaitingNow) {
        return CallUiState.IncomingRinging(
            callId = resolvedCallId,
            peerId = resolvedPeerId,
            peerName = resolvedPeerName,
            callType = CallMediaType.AUDIO,
            statusText = callStatus.ifBlank { defaultIncomingLabel }
        )
    }

    val hasEverConnected = connectionState == WebRtcCallState.CONNECTED ||
        connectionState == WebRtcCallState.RECONNECTING ||
        connectionState == WebRtcCallState.DISCONNECTED ||
        durationSeconds > 0

    // Outgoing stays in OutgoingRinging (Mute/Speaker disabled) until peer WebRTC connects.
    if (!isIncomingMode && !hasEverConnected) {
        return CallUiState.OutgoingRinging(
            callId = resolvedCallId,
            peerId = resolvedPeerId,
            peerName = resolvedPeerName,
            callType = CallMediaType.AUDIO,
            statusText = callStatus.ifBlank { defaultDialingLabel },
            activeAudioRoute = activeAudioRoute,
            activeAudioRouteType = activeAudioRouteType,
            activeAudioDeviceName = activeAudioDeviceName,
            isAudioSwitching = isAudioSwitching
        )
    }

    val isReconnecting = connectionState == WebRtcCallState.RECONNECTING ||
        connectionState == WebRtcCallState.DISCONNECTED
    val isConnecting = !hasEverConnected
    val displayText = when {
        durationSeconds > 0 || connectionState == WebRtcCallState.CONNECTED -> formatDuration(durationSeconds)
        isReconnecting -> callStatus.ifBlank { defaultConnectingLabel }
        else -> callStatus.ifBlank { defaultConnectingLabel }
    }

    val audioProfile = MediaQualityPolicy.audioProfileFor(networkStats.quality, isVideoCall = false)
    return CallUiState.Connected(
        callId = resolvedCallId,
        peerId = resolvedPeerId,
        peerName = resolvedPeerName,
        callType = CallMediaType.AUDIO,
        statusText = displayText,
        durationSeconds = durationSeconds,
        isConnecting = isConnecting,
        isReconnecting = isReconnecting,
        isMuted = isMuted,
        isSpeakerOn = isSpeakerOn,
        activeAudioRoute = activeAudioRoute,
        availableAudioRoutes = availableAudioRoutes,
        activeAudioDeviceName = activeAudioDeviceName,
        activeAudioRouteType = activeAudioRouteType,
        availableAudioDevices = availableAudioDevices,
        isAudioSwitching = isAudioSwitching,
        networkQuality = networkStats.quality,
        rttMs = networkStats.rttMs,
        qualityLabel = audioProfile.label
    )
}

/**
 * Maps [VideoCallManager] state into the unified sealed [CallUiState].
 */
fun VideoCallUiState.toCallUiState(
    fallbackCallId: String,
    fallbackPeerId: String,
    fallbackPeerName: String,
    isIncomingMode: Boolean,
    hasAcceptedIncoming: Boolean,
    defaultDialingLabel: String,
    defaultIncomingLabel: String,
    defaultConnectingLabel: String,
    defaultEndedLabel: String
): CallUiState {
    val resolvedCallId = callId.ifBlank { fallbackCallId }
    val resolvedPeerId = peerId.ifBlank { fallbackPeerId }
    val resolvedPeerName = peerName.ifBlank { fallbackPeerName }

    return when (val s = status) {
        is VideoCallStatus.Ended -> CallUiState.Ended(
            callId = resolvedCallId,
            peerId = resolvedPeerId,
            peerName = resolvedPeerName,
            callType = CallMediaType.VIDEO,
            reason = s.reason.ifBlank { defaultEndedLabel }
        )

        is VideoCallStatus.IncomingRinging -> {
            if (hasAcceptedIncoming) {
                CallUiState.Connected(
                    callId = resolvedCallId.ifBlank { s.callId },
                    peerId = resolvedPeerId.ifBlank { s.callerId },
                    peerName = resolvedPeerName.ifBlank { s.callerName },
                    callType = CallMediaType.VIDEO,
                    statusText = defaultConnectingLabel,
                    durationSeconds = durationSeconds,
                    isConnecting = true,
                    isMuted = isMicMuted,
                    isSpeakerOn = isSpeakerOn,
                    activeAudioRoute = activeAudioRoute,
                    availableAudioRoutes = availableAudioRoutes,
                    activeAudioDeviceName = activeAudioDeviceName,
                    activeAudioRouteType = activeAudioRouteType,
                    availableAudioDevices = availableAudioDevices,
                    isAudioSwitching = isAudioSwitching,
                    networkQuality = networkQuality,
                    rttMs = rttMs,
                    qualityLabel = qualityLabel,
                    isCameraEnabled = isCameraEnabled,
                    isFrontCamera = isFrontCamera,
                    hasRemoteVideo = hasRemoteVideo,
                    isLocalPreviewReady = isLocalPreviewReady
                )
            } else {
                CallUiState.IncomingRinging(
                    callId = resolvedCallId.ifBlank { s.callId },
                    peerId = resolvedPeerId.ifBlank { s.callerId },
                    peerName = resolvedPeerName.ifBlank { s.callerName },
                    callType = CallMediaType.VIDEO,
                    statusText = defaultIncomingLabel
                )
            }
        }

        is VideoCallStatus.OutgoingCalling -> CallUiState.OutgoingRinging(
            callId = resolvedCallId.ifBlank { s.callId },
            peerId = resolvedPeerId.ifBlank { s.receiverId },
            peerName = resolvedPeerName.ifBlank { s.receiverName },
            callType = CallMediaType.VIDEO,
            statusText = defaultDialingLabel,
            isLocalPreviewReady = isLocalPreviewReady,
            isCameraEnabled = isCameraEnabled,
            activeAudioRoute = activeAudioRoute,
            activeAudioRouteType = activeAudioRouteType,
            activeAudioDeviceName = activeAudioDeviceName,
            isAudioSwitching = isAudioSwitching
        )

        is VideoCallStatus.Connecting -> {
            if (!isIncomingMode && !hasAcceptedIncoming) {
                // Outgoing stays in OutgoingRinging (Mute/Speaker/Video disabled) until Connected
                CallUiState.OutgoingRinging(
                    callId = resolvedCallId.ifBlank { s.callId },
                    peerId = resolvedPeerId,
                    peerName = resolvedPeerName.ifBlank { s.peerName },
                    callType = CallMediaType.VIDEO,
                    statusText = defaultConnectingLabel,
                    isLocalPreviewReady = isLocalPreviewReady,
                    isCameraEnabled = isCameraEnabled,
                    activeAudioRoute = activeAudioRoute,
                    activeAudioRouteType = activeAudioRouteType,
                    activeAudioDeviceName = activeAudioDeviceName,
                    isAudioSwitching = isAudioSwitching
                )
            } else {
                CallUiState.Connected(
                    callId = resolvedCallId.ifBlank { s.callId },
                    peerId = resolvedPeerId,
                    peerName = resolvedPeerName.ifBlank { s.peerName },
                    callType = CallMediaType.VIDEO,
                    statusText = defaultConnectingLabel,
                    durationSeconds = durationSeconds,
                    isConnecting = true,
                    isMuted = isMicMuted,
                    isSpeakerOn = isSpeakerOn,
                    activeAudioRoute = activeAudioRoute,
                    availableAudioRoutes = availableAudioRoutes,
                    activeAudioDeviceName = activeAudioDeviceName,
                    activeAudioRouteType = activeAudioRouteType,
                    availableAudioDevices = availableAudioDevices,
                    isAudioSwitching = isAudioSwitching,
                    networkQuality = networkQuality,
                    rttMs = rttMs,
                    qualityLabel = qualityLabel,
                    isCameraEnabled = isCameraEnabled,
                    isFrontCamera = isFrontCamera,
                    hasRemoteVideo = hasRemoteVideo,
                    isLocalPreviewReady = isLocalPreviewReady
                )
            }
        }

        is VideoCallStatus.Connected -> CallUiState.Connected(
            callId = resolvedCallId.ifBlank { s.callId },
            peerId = resolvedPeerId,
            peerName = resolvedPeerName.ifBlank { s.peerName },
            callType = CallMediaType.VIDEO,
            statusText = formattedDuration,
            durationSeconds = durationSeconds,
            isConnecting = false,
            isReconnecting = isReconnecting,
            isMuted = isMicMuted,
            isSpeakerOn = isSpeakerOn,
            activeAudioRoute = activeAudioRoute,
            availableAudioRoutes = availableAudioRoutes,
            activeAudioDeviceName = activeAudioDeviceName,
            activeAudioRouteType = activeAudioRouteType,
            availableAudioDevices = availableAudioDevices,
            isAudioSwitching = isAudioSwitching,
            networkQuality = networkQuality,
            rttMs = rttMs,
            qualityLabel = qualityLabel,
            isCameraEnabled = isCameraEnabled,
            isFrontCamera = isFrontCamera,
            hasRemoteVideo = hasRemoteVideo,
            isLocalPreviewReady = isLocalPreviewReady
        )

        is VideoCallStatus.Reconnecting -> CallUiState.Connected(
            callId = resolvedCallId.ifBlank { s.callId },
            peerId = resolvedPeerId,
            peerName = resolvedPeerName.ifBlank { s.peerName },
            callType = CallMediaType.VIDEO,
            statusText = formattedDuration,
            durationSeconds = durationSeconds,
            isConnecting = false,
            isReconnecting = true,
            isMuted = isMicMuted,
            isSpeakerOn = isSpeakerOn,
            activeAudioRoute = activeAudioRoute,
            availableAudioRoutes = availableAudioRoutes,
            activeAudioDeviceName = activeAudioDeviceName,
            activeAudioRouteType = activeAudioRouteType,
            availableAudioDevices = availableAudioDevices,
            isAudioSwitching = isAudioSwitching,
            networkQuality = networkQuality,
            rttMs = rttMs,
            qualityLabel = qualityLabel,
            isCameraEnabled = isCameraEnabled,
            isFrontCamera = isFrontCamera,
            hasRemoteVideo = hasRemoteVideo,
            isLocalPreviewReady = isLocalPreviewReady
        )

        is VideoCallStatus.Idle -> {
            when {
                isIncomingMode && !hasAcceptedIncoming -> CallUiState.IncomingRinging(
                    callId = resolvedCallId,
                    peerId = resolvedPeerId,
                    peerName = resolvedPeerName,
                    callType = CallMediaType.VIDEO,
                    statusText = defaultIncomingLabel
                )
                isIncomingMode && hasAcceptedIncoming -> CallUiState.Connected(
                    callId = resolvedCallId,
                    peerId = resolvedPeerId,
                    peerName = resolvedPeerName,
                    callType = CallMediaType.VIDEO,
                    statusText = defaultConnectingLabel,
                    isConnecting = true,
                    isMuted = isMicMuted,
                    isSpeakerOn = isSpeakerOn,
                    activeAudioRoute = activeAudioRoute,
                    availableAudioRoutes = availableAudioRoutes,
                    activeAudioDeviceName = activeAudioDeviceName,
                    activeAudioRouteType = activeAudioRouteType,
                    availableAudioDevices = availableAudioDevices,
                    isAudioSwitching = isAudioSwitching,
                    networkQuality = networkQuality,
                    rttMs = rttMs,
                    qualityLabel = qualityLabel,
                    isCameraEnabled = isCameraEnabled,
                    isFrontCamera = isFrontCamera,
                    hasRemoteVideo = hasRemoteVideo,
                    isLocalPreviewReady = isLocalPreviewReady
                )
                else -> CallUiState.OutgoingRinging(
                    callId = resolvedCallId,
                    peerId = resolvedPeerId,
                    peerName = resolvedPeerName,
                    callType = CallMediaType.VIDEO,
                    statusText = defaultDialingLabel,
                    isLocalPreviewReady = isLocalPreviewReady,
                    isCameraEnabled = isCameraEnabled,
                    activeAudioRoute = activeAudioRoute,
                    activeAudioRouteType = activeAudioRouteType,
                    activeAudioDeviceName = activeAudioDeviceName,
                    isAudioSwitching = isAudioSwitching
                )
            }
        }
    }
}
