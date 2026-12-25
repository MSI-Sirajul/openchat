package com.msi.openchat

import com.msi.openchat.feature.videocall.VideoCallStatus
import com.msi.openchat.feature.videocall.VideoCallUiState
import com.msi.openchat.service.call.AudioCallSessionState
import com.msi.openchat.service.call.CallMediaType
import com.msi.openchat.service.call.CallPhase
import com.msi.openchat.service.call.CallUiState
import com.msi.openchat.service.call.WebRtcCallState
import com.msi.openchat.service.call.phase
import com.msi.openchat.service.call.toCallUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallUiStateTest {

    private fun formatMmSs(seconds: Int): String {
        val m = seconds / 60
        val s = seconds % 60
        return "%02d:%02d".format(m, s)
    }

    @Test
    fun `audio outgoing stays OutgoingRinging during dialing and connecting then transitions to Connected`() {
        val dialing = AudioCallSessionState(
            callId = "aud_1",
            contactId = "peer_1",
            contactName = "Alice",
            isCaller = true,
            connectionState = WebRtcCallState.CONNECTING,
            callStatus = "Calling...",
            durationSeconds = 0,
            isCallActive = true
        ).toCallUiState(
            fallbackCallId = "aud_1",
            fallbackPeerId = "peer_1",
            fallbackPeerName = "Alice",
            isIncomingMode = false,
            hasAcceptedIncoming = false,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming voice call...",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended",
            formatDuration = ::formatMmSs
        )

        assertTrue(dialing is CallUiState.OutgoingRinging)
        assertEquals(CallPhase.OUTGOING_RINGING, dialing.phase())
        assertEquals(CallMediaType.AUDIO, dialing.callType)

        val connected = AudioCallSessionState(
            callId = "aud_1",
            contactId = "peer_1",
            contactName = "Alice",
            isCaller = true,
            connectionState = WebRtcCallState.CONNECTED,
            callStatus = "Connected",
            durationSeconds = 5,
            isMuted = true,
            isSpeakerOn = true,
            isCallActive = true
        ).toCallUiState(
            fallbackCallId = "aud_1",
            fallbackPeerId = "peer_1",
            fallbackPeerName = "Alice",
            isIncomingMode = false,
            hasAcceptedIncoming = false,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming voice call...",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended",
            formatDuration = ::formatMmSs
        )

        assertTrue(connected is CallUiState.Connected)
        connected as CallUiState.Connected
        assertEquals(CallPhase.CONNECTED, connected.phase())
        assertFalse(connected.isConnecting)
        assertEquals("00:05", connected.statusText)
        assertTrue(connected.isMuted)
        assertTrue(connected.isSpeakerOn)
    }

    @Test
    fun `audio incoming moves from IncomingRinging to Connected immediately when accepted`() {
        val waiting = AudioCallSessionState(
            callId = "aud_2",
            contactId = "peer_2",
            contactName = "Bob",
            isCaller = false,
            isIncomingWaiting = true,
            connectionState = WebRtcCallState.IDLE,
            isCallActive = true
        ).toCallUiState(
            fallbackCallId = "aud_2",
            fallbackPeerId = "peer_2",
            fallbackPeerName = "Bob",
            isIncomingMode = true,
            hasAcceptedIncoming = false,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming voice call...",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended",
            formatDuration = ::formatMmSs
        )

        assertTrue(waiting is CallUiState.IncomingRinging)
        assertEquals(CallPhase.INCOMING_RINGING, waiting.phase())

        val accepted = AudioCallSessionState(
            callId = "aud_2",
            contactId = "peer_2",
            contactName = "Bob",
            isCaller = false,
            isIncomingWaiting = true,
            connectionState = WebRtcCallState.CONNECTING,
            isCallActive = true
        ).toCallUiState(
            fallbackCallId = "aud_2",
            fallbackPeerId = "peer_2",
            fallbackPeerName = "Bob",
            isIncomingMode = true,
            hasAcceptedIncoming = true,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming voice call...",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended",
            formatDuration = ::formatMmSs
        )

        assertTrue(accepted is CallUiState.Connected)
        accepted as CallUiState.Connected
        assertEquals(CallPhase.CONNECTED, accepted.phase())
        assertTrue(accepted.isConnecting)
    }

    @Test
    fun `video outgoing stays OutgoingRinging until Connected and timer ticks preserve Connected phase`() {
        val outgoingConnecting = VideoCallUiState(
            status = VideoCallStatus.Connecting("vid_1", "Charlie"),
            callId = "vid_1",
            peerId = "peer_3",
            peerName = "Charlie",
            isLocalPreviewReady = true
        ).toCallUiState(
            fallbackCallId = "vid_1",
            fallbackPeerId = "peer_3",
            fallbackPeerName = "Charlie",
            isIncomingMode = false,
            hasAcceptedIncoming = false,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming video call...",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended"
        )

        assertTrue(outgoingConnecting is CallUiState.OutgoingRinging)
        assertEquals(CallPhase.OUTGOING_RINGING, outgoingConnecting.phase())

        val tick1 = VideoCallUiState(
            status = VideoCallStatus.Connected("vid_1", "Charlie", durationSeconds = 1),
            callId = "vid_1",
            peerId = "peer_3",
            peerName = "Charlie",
            durationSeconds = 1,
            formattedDuration = "00:01"
        ).toCallUiState(
            fallbackCallId = "vid_1",
            fallbackPeerId = "peer_3",
            fallbackPeerName = "Charlie",
            isIncomingMode = false,
            hasAcceptedIncoming = false,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming video call...",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended"
        )

        val tick2 = VideoCallUiState(
            status = VideoCallStatus.Connected("vid_1", "Charlie", durationSeconds = 2),
            callId = "vid_1",
            peerId = "peer_3",
            peerName = "Charlie",
            durationSeconds = 2,
            formattedDuration = "00:02",
            isMicMuted = true
        ).toCallUiState(
            fallbackCallId = "vid_1",
            fallbackPeerId = "peer_3",
            fallbackPeerName = "Charlie",
            isIncomingMode = false,
            hasAcceptedIncoming = false,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming video call...",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended"
        )

        assertEquals(CallPhase.CONNECTED, tick1.phase())
        assertEquals(CallPhase.CONNECTED, tick2.phase())
        assertEquals("00:02", (tick2 as CallUiState.Connected).statusText)
        assertTrue(tick2.isMuted)
    }

    @Test
    fun `video incoming moves from IncomingRinging to Connected on accept and Ended preserves phase`() {
        val ringing = VideoCallUiState(
            status = VideoCallStatus.IncomingRinging("vid_2", "peer_4", "Dana"),
            callId = "vid_2",
            peerId = "peer_4",
            peerName = "Dana"
        ).toCallUiState(
            fallbackCallId = "vid_2",
            fallbackPeerId = "peer_4",
            fallbackPeerName = "Dana",
            isIncomingMode = true,
            hasAcceptedIncoming = false,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming video call...",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended"
        )
        assertEquals(CallPhase.INCOMING_RINGING, ringing.phase())

        val accepted = VideoCallUiState(
            status = VideoCallStatus.IncomingRinging("vid_2", "peer_4", "Dana"),
            callId = "vid_2",
            peerId = "peer_4",
            peerName = "Dana"
        ).toCallUiState(
            fallbackCallId = "vid_2",
            fallbackPeerId = "peer_4",
            fallbackPeerName = "Dana",
            isIncomingMode = true,
            hasAcceptedIncoming = true,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming video call...",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended"
        )
        assertEquals(CallPhase.CONNECTED, accepted.phase())

        val ended = VideoCallUiState(
            status = VideoCallStatus.Ended("Remote hung up"),
            callId = "vid_2",
            peerId = "peer_4",
            peerName = "Dana"
        ).toCallUiState(
            fallbackCallId = "vid_2",
            fallbackPeerId = "peer_4",
            fallbackPeerName = "Dana",
            isIncomingMode = true,
            hasAcceptedIncoming = true,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming video call...",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended"
        )
        assertTrue(ended is CallUiState.Ended)
        assertEquals(CallPhase.ENDED, ended.phase())
        assertEquals("Remote hung up", (ended as CallUiState.Ended).reason)
    }

    @Test
    fun `outgoing audio and video states preserve active audio route fields`() {
        val audioOutgoing = AudioCallSessionState(
            callId = "aud_bt_1",
            contactId = "peer_bt",
            contactName = "BT Peer",
            isCaller = true,
            connectionState = WebRtcCallState.CONNECTING,
            isCallActive = true,
            activeAudioRoute = com.msi.openchat.service.call.AudioRoute.BLUETOOTH,
            activeAudioRouteType = com.msi.openchat.core.audio.AudioRouteType.BLUETOOTH,
            activeAudioDeviceName = "Buds Pro"
        ).toCallUiState(
            fallbackCallId = "aud_bt_1",
            fallbackPeerId = "peer_bt",
            fallbackPeerName = "BT Peer",
            isIncomingMode = false,
            hasAcceptedIncoming = false,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming...",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Ended",
            formatDuration = ::formatMmSs
        )

        assertTrue(audioOutgoing is CallUiState.OutgoingRinging)
        audioOutgoing as CallUiState.OutgoingRinging
        assertEquals(com.msi.openchat.core.audio.AudioRouteType.BLUETOOTH, audioOutgoing.activeAudioRouteType)
        assertEquals(com.msi.openchat.service.call.AudioRoute.BLUETOOTH, audioOutgoing.activeAudioRoute)
        assertEquals("Buds Pro", audioOutgoing.activeAudioDeviceName)

        val videoOutgoing = VideoCallUiState(
            status = VideoCallStatus.OutgoingCalling("vid_bt_1", "peer_bt_v", "BT Video Peer"),
            callId = "vid_bt_1",
            peerId = "peer_bt_v",
            peerName = "BT Video Peer",
            activeAudioRoute = com.msi.openchat.service.call.AudioRoute.BLUETOOTH,
            activeAudioRouteType = com.msi.openchat.core.audio.AudioRouteType.BLUETOOTH,
            activeAudioDeviceName = "AirPods"
        ).toCallUiState(
            fallbackCallId = "vid_bt_1",
            fallbackPeerId = "peer_bt_v",
            fallbackPeerName = "BT Video Peer",
            isIncomingMode = false,
            hasAcceptedIncoming = false,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming...",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Ended"
        )

        assertTrue(videoOutgoing is CallUiState.OutgoingRinging)
        videoOutgoing as CallUiState.OutgoingRinging
        assertEquals(com.msi.openchat.core.audio.AudioRouteType.BLUETOOTH, videoOutgoing.activeAudioRouteType)
        assertEquals(com.msi.openchat.service.call.AudioRoute.BLUETOOTH, videoOutgoing.activeAudioRoute)
        assertEquals("AirPods", videoOutgoing.activeAudioDeviceName)
    }
}
