package com.msi.openchat

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.feature.videocall.VideoCallStatus
import com.msi.openchat.feature.videocall.VideoCallUiState
import com.msi.openchat.service.call.AudioCallSessionState
import com.msi.openchat.service.call.AudioRoute
import com.msi.openchat.service.call.AudioSwitchManager
import com.msi.openchat.service.call.CallInvitationValidator
import com.msi.openchat.service.call.CallNetworkStats
import com.msi.openchat.service.call.CallUiState
import com.msi.openchat.service.call.MediaQualityPolicy
import com.msi.openchat.service.call.NetworkQuality
import com.msi.openchat.service.call.WebRtcCallState
import com.msi.openchat.service.call.toCallUiState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CallAudioQualityAndGhostCallTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ServiceLocator.initialize(context)
        BackendManager.resetEventDeduplicationForTests()
    }

    @After
    fun tearDown() {
        BackendManager.resetEventDeduplicationForTests()
    }

    // ------------------------------------------------------------------
    // 1. AudioSwitchManager routing & cycling
    // ------------------------------------------------------------------

    @Test
    fun `resolveInitialRoute prioritizes Bluetooth over wired over default`() {
        val all = listOf(AudioRoute.BLUETOOTH, AudioRoute.WIRED_HEADSET, AudioRoute.EARPIECE, AudioRoute.SPEAKER)
        assertEquals(AudioRoute.BLUETOOTH, AudioSwitchManager.resolveInitialRoute(all, defaultToSpeaker = false))
        assertEquals(AudioRoute.BLUETOOTH, AudioSwitchManager.resolveInitialRoute(all, defaultToSpeaker = true))

        val wiredAndBuiltIn = listOf(AudioRoute.WIRED_HEADSET, AudioRoute.EARPIECE, AudioRoute.SPEAKER)
        assertEquals(AudioRoute.WIRED_HEADSET, AudioSwitchManager.resolveInitialRoute(wiredAndBuiltIn, defaultToSpeaker = false))
        assertEquals(AudioRoute.WIRED_HEADSET, AudioSwitchManager.resolveInitialRoute(wiredAndBuiltIn, defaultToSpeaker = true))

        val builtInOnly = listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER)
        assertEquals(AudioRoute.EARPIECE, AudioSwitchManager.resolveInitialRoute(builtInOnly, defaultToSpeaker = false))
        assertEquals(AudioRoute.SPEAKER, AudioSwitchManager.resolveInitialRoute(builtInOnly, defaultToSpeaker = true))
    }

    @Test
    fun `resolveRouteAfterChange auto-transfers on mid-call plug and falls back on unplug`() {
        // User was on speaker, then Bluetooth earbuds connected mid-call -> auto-transfer to BT
        val afterBtPlug = AudioSwitchManager.resolveRouteAfterChange(
            previousExternalRoutes = emptySet(),
            availableRoutes = listOf(AudioRoute.BLUETOOTH, AudioRoute.EARPIECE, AudioRoute.SPEAKER),
            currentRoute = AudioRoute.SPEAKER,
            userPreferredRoute = AudioRoute.SPEAKER,
            defaultToSpeaker = false
        )
        assertEquals(AudioRoute.BLUETOOTH, afterBtPlug)

        // User was on earpiece, then wired headset plugged in mid-call -> auto-transfer to WIRED_HEADSET
        val afterWiredPlug = AudioSwitchManager.resolveRouteAfterChange(
            previousExternalRoutes = emptySet(),
            availableRoutes = listOf(AudioRoute.WIRED_HEADSET, AudioRoute.EARPIECE, AudioRoute.SPEAKER),
            currentRoute = AudioRoute.EARPIECE,
            userPreferredRoute = null,
            defaultToSpeaker = false
        )
        assertEquals(AudioRoute.WIRED_HEADSET, afterWiredPlug)

        // User manually switched to SPEAKER while BT stayed connected -> respect user preference
        val keptSpeaker = AudioSwitchManager.resolveRouteAfterChange(
            previousExternalRoutes = setOf(AudioRoute.BLUETOOTH),
            availableRoutes = listOf(AudioRoute.BLUETOOTH, AudioRoute.EARPIECE, AudioRoute.SPEAKER),
            currentRoute = AudioRoute.SPEAKER,
            userPreferredRoute = AudioRoute.SPEAKER,
            defaultToSpeaker = false
        )
        assertEquals(AudioRoute.SPEAKER, keptSpeaker)

        // BT unplugged while active -> fall back to remaining wired headset first
        val afterBtUnplugWithWired = AudioSwitchManager.resolveRouteAfterChange(
            previousExternalRoutes = setOf(AudioRoute.BLUETOOTH, AudioRoute.WIRED_HEADSET),
            availableRoutes = listOf(AudioRoute.WIRED_HEADSET, AudioRoute.EARPIECE, AudioRoute.SPEAKER),
            currentRoute = AudioRoute.BLUETOOTH,
            userPreferredRoute = AudioRoute.BLUETOOTH,
            defaultToSpeaker = true
        )
        assertEquals(AudioRoute.WIRED_HEADSET, afterBtUnplugWithWired)

        // BT unplugged with no other headset -> fall back to default (earpiece for audio, speaker for video)
        val afterBtUnplugAudio = AudioSwitchManager.resolveRouteAfterChange(
            previousExternalRoutes = setOf(AudioRoute.BLUETOOTH),
            availableRoutes = listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER),
            currentRoute = AudioRoute.BLUETOOTH,
            userPreferredRoute = AudioRoute.BLUETOOTH,
            defaultToSpeaker = false
        )
        assertEquals(AudioRoute.EARPIECE, afterBtUnplugAudio)
    }

    @Test
    fun `computeNextRoute cycles deterministically through available routes`() {
        val all = listOf(AudioRoute.BLUETOOTH, AudioRoute.WIRED_HEADSET, AudioRoute.EARPIECE, AudioRoute.SPEAKER)
        assertEquals(AudioRoute.WIRED_HEADSET, AudioSwitchManager.computeNextRoute(all, AudioRoute.BLUETOOTH))
        assertEquals(AudioRoute.SPEAKER, AudioSwitchManager.computeNextRoute(all, AudioRoute.WIRED_HEADSET))
        assertEquals(AudioRoute.EARPIECE, AudioSwitchManager.computeNextRoute(all, AudioRoute.SPEAKER))
        assertEquals(AudioRoute.BLUETOOTH, AudioSwitchManager.computeNextRoute(all, AudioRoute.EARPIECE))

        val btOnly = listOf(AudioRoute.BLUETOOTH, AudioRoute.SPEAKER, AudioRoute.EARPIECE)
        assertEquals(AudioRoute.SPEAKER, AudioSwitchManager.computeNextRoute(btOnly, AudioRoute.BLUETOOTH))
        assertEquals(AudioRoute.EARPIECE, AudioSwitchManager.computeNextRoute(btOnly, AudioRoute.SPEAKER))
        assertEquals(AudioRoute.BLUETOOTH, AudioSwitchManager.computeNextRoute(btOnly, AudioRoute.EARPIECE))

        val builtIn = listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER)
        assertEquals(AudioRoute.EARPIECE, AudioSwitchManager.computeNextRoute(builtIn, AudioRoute.SPEAKER))
        assertEquals(AudioRoute.SPEAKER, AudioSwitchManager.computeNextRoute(builtIn, AudioRoute.EARPIECE))
    }

    // ------------------------------------------------------------------
    // 2. MediaQualityPolicy: RTT/loss classification, HD Opus SDP, video scaling, reconnect backoff
    // ------------------------------------------------------------------

    @Test
    fun `evaluateNetworkQuality classifies real telemetry thresholds accurately`() {
        assertEquals(NetworkQuality.UNKNOWN, MediaQualityPolicy.evaluateNetworkQuality(0, 0.0, 0))
        assertEquals(NetworkQuality.EXCELLENT, MediaQualityPolicy.evaluateNetworkQuality(45, 0.2, 10))
        assertEquals(NetworkQuality.GOOD, MediaQualityPolicy.evaluateNetworkQuality(140, 1.5, 28))
        assertEquals(NetworkQuality.FAIR, MediaQualityPolicy.evaluateNetworkQuality(260, 4.5, 55))
        assertEquals(NetworkQuality.POOR, MediaQualityPolicy.evaluateNetworkQuality(520, 12.0, 95))
    }

    @Test
    fun `audioProfileFor always keeps in-band FEC and DTX enabled and prioritizes HQ voice on video calls`() {
        NetworkQuality.values().forEach { quality ->
            val audioOnly = MediaQualityPolicy.audioProfileFor(quality, isVideoCall = false)
            val videoAudio = MediaQualityPolicy.audioProfileFor(quality, isVideoCall = true)
            assertTrue("FEC must stay enabled for $quality", audioOnly.useInBandFec)
            assertTrue("DTX must stay enabled for $quality", audioOnly.useDtx)
            assertTrue("Video call FEC must stay enabled for $quality", videoAudio.useInBandFec)
            assertTrue("Video call audio bitrate must never drop below audio-only for $quality", videoAudio.maxBitrateBps >= audioOnly.maxBitrateBps)
        }
    }

    @Test
    fun `videoProfileFor scales down bitrate fps and resolution gracefully on weaker networks`() {
        val excellent = MediaQualityPolicy.videoProfileFor(NetworkQuality.EXCELLENT)
        val good = MediaQualityPolicy.videoProfileFor(NetworkQuality.GOOD)
        val fair = MediaQualityPolicy.videoProfileFor(NetworkQuality.FAIR)
        val poor = MediaQualityPolicy.videoProfileFor(NetworkQuality.POOR)

        assertTrue(excellent.maxBitrateBps > good.maxBitrateBps)
        assertTrue(good.maxBitrateBps > fair.maxBitrateBps)
        assertTrue(fair.maxBitrateBps > poor.maxBitrateBps)

        assertTrue(excellent.maxFramerate >= good.maxFramerate)
        assertTrue(good.maxFramerate >= fair.maxFramerate)
        assertTrue(fair.maxFramerate >= poor.maxFramerate)

        assertTrue(excellent.scaleResolutionDownBy < good.scaleResolutionDownBy)
        assertTrue(good.scaleResolutionDownBy < fair.scaleResolutionDownBy)
        assertTrue(fair.scaleResolutionDownBy < poor.scaleResolutionDownBy)
    }

    @Test
    fun `enhanceOpusSdp updates existing fmtp preserving custom params and inserts when missing`() {
        val profile = MediaQualityPolicy.audioProfileFor(NetworkQuality.EXCELLENT, isVideoCall = true)

        val sdpWithFmtp = """
            v=0
            m=audio 9 UDP/TLS/RTP/SAVPF 111
            a=rtpmap:111 opus/48000/2
            a=fmtp:111 minptime=20;customflag=7
        """.trimIndent().replace("\n", "\r\n")

        val enhancedExisting = MediaQualityPolicy.enhanceOpusSdp(sdpWithFmtp, profile)
        assertTrue(enhancedExisting.contains("customflag=7"))
        assertTrue(enhancedExisting.contains("useinbandfec=1"))
        assertTrue(enhancedExisting.contains("usedtx=1"))
        assertTrue(enhancedExisting.contains("maxplaybackrate=48000"))
        assertTrue(enhancedExisting.contains("maxaveragebitrate=${profile.maxBitrateBps}"))

        val sdpWithoutFmtp = """
            v=0
            m=audio 9 UDP/TLS/RTP/SAVPF 111
            a=rtpmap:111 opus/48000/2
        """.trimIndent()

        val enhancedInserted = MediaQualityPolicy.enhanceOpusSdp(sdpWithoutFmtp, profile)
        assertTrue(enhancedInserted.contains("a=fmtp:111 "))
        assertTrue(enhancedInserted.contains("useinbandfec=1"))
        assertTrue(enhancedInserted.contains("maxaveragebitrate=${profile.maxBitrateBps}"))
    }

    @Test
    fun `computeReconnectDelayMs uses bounded exponential backoff within 90s recovery window`() {
        assertEquals(2_000L, MediaQualityPolicy.computeReconnectDelayMs(1))
        assertEquals(4_000L, MediaQualityPolicy.computeReconnectDelayMs(2))
        assertEquals(8_000L, MediaQualityPolicy.computeReconnectDelayMs(3))
        assertEquals(12_000L, MediaQualityPolicy.computeReconnectDelayMs(4))
        assertEquals(12_000L, MediaQualityPolicy.computeReconnectDelayMs(5))
        assertEquals(12_000L, MediaQualityPolicy.computeReconnectDelayMs(6))
        assertEquals(12_000L, MediaQualityPolicy.computeReconnectDelayMs(99))
        assertTrue(MediaQualityPolicy.MAX_RECONNECT_WINDOW_MS == 90_000L)
    }

    // ------------------------------------------------------------------
    // 3. CallInvitationValidator: ghost-call elimination & missed call recovery
    // ------------------------------------------------------------------

    @Test
    fun `evaluate permits fresh active invitations and blocks stale or terminal calls`() {
        val now = 1_750_000_000_000L

        assertEquals(
            CallInvitationValidator.InvitationVerdict.VALID_RING,
            CallInvitationValidator.evaluate(
                callId = "c1",
                status = "calling",
                createdAtRaw = (now - 5_000L).toString(),
                nowMs = now
            )
        )

        // Epoch seconds timestamp parsed cleanly
        assertEquals(
            CallInvitationValidator.InvitationVerdict.VALID_RING,
            CallInvitationValidator.evaluate(
                callId = "c2",
                status = "ringing",
                createdAtRaw = ((now - 10_000L) / 1000L).toString(),
                nowMs = now
            )
        )

        // Stale > 45s TTL
        assertEquals(
            CallInvitationValidator.InvitationVerdict.STALE_EXPIRED,
            CallInvitationValidator.evaluate(
                callId = "c3",
                status = "calling",
                createdAtRaw = (now - 60_000L).toString(),
                nowMs = now
            )
        )

        // Terminal statuses including both cancelled/canceled
        listOf("cancelled", "canceled", "ended", "missed", "declined", "busy", "failed", "connected").forEach { st ->
            assertEquals(
                "Expected TERMINAL_CANCELLED for $st",
                CallInvitationValidator.InvitationVerdict.TERMINAL_CANCELLED,
                CallInvitationValidator.evaluate(
                    callId = "c4",
                    status = st,
                    createdAtRaw = (now - 2_000L).toString(),
                    nowMs = now
                )
            )
        }

        // Blank callId or status
        assertEquals(
            CallInvitationValidator.InvitationVerdict.INVALID,
            CallInvitationValidator.evaluate(callId = "", status = "calling", createdAtRaw = now.toString(), nowMs = now)
        )
        assertEquals(
            CallInvitationValidator.InvitationVerdict.INVALID,
            CallInvitationValidator.evaluate(callId = "c5", status = "", createdAtRaw = now.toString(), nowMs = now)
        )
    }

    @Test
    fun `shouldNotifyMissedCall triggers only for unanswered missed cancelled or stale calls`() {
        assertTrue(CallInvitationValidator.shouldNotifyMissedCall(status = "missed", connectedAtRaw = null))
        assertTrue(CallInvitationValidator.shouldNotifyMissedCall(status = "cancelled", connectedAtRaw = "0"))
        assertTrue(CallInvitationValidator.shouldNotifyMissedCall(status = "canceled", connectedAtRaw = ""))
        assertTrue(CallInvitationValidator.shouldNotifyMissedCall(status = "ended", connectedAtRaw = null))
        assertTrue(
            CallInvitationValidator.shouldNotifyMissedCall(
                status = "calling",
                connectedAtRaw = null,
                wasStaleExpired = true
            )
        )

        // Never trigger missed-call notification if call actually connected or callee declined/was busy
        assertFalse(CallInvitationValidator.shouldNotifyMissedCall(status = "ended", connectedAtRaw = "1750000001000"))
        assertFalse(CallInvitationValidator.shouldNotifyMissedCall(status = "missed", connectedAtRaw = "1750000001000"))
        assertFalse(CallInvitationValidator.shouldNotifyMissedCall(status = "declined", connectedAtRaw = null))
        assertFalse(CallInvitationValidator.shouldNotifyMissedCall(status = "busy", connectedAtRaw = null))
        assertFalse(
            CallInvitationValidator.shouldNotifyMissedCall(
                status = "calling",
                connectedAtRaw = null,
                wasStaleExpired = false
            )
        )
    }

    // ------------------------------------------------------------------
    // 4. CallUiState mapping keeps unstable calls alive in Reconnecting & preserves audio route/quality
    // ------------------------------------------------------------------

    @Test
    fun `AudioCallSessionState maps RECONNECTING and DISCONNECTED to Connected with isReconnecting true`() {
        val state = AudioCallSessionState(
            callId = "audio_1",
            contactName = "Amina",
            contactId = "u2",
            isCaller = true,
            connectionState = WebRtcCallState.RECONNECTING,
            callStatus = "Reconnecting...",
            durationSeconds = 42,
            isMuted = false,
            isSpeakerOn = false,
            activeAudioRoute = AudioRoute.BLUETOOTH,
            availableAudioRoutes = listOf(AudioRoute.BLUETOOTH, AudioRoute.EARPIECE, AudioRoute.SPEAKER),
            activeAudioDeviceName = "AirPods Pro",
            isCallActive = true,
            networkStats = CallNetworkStats(rttMs = 310, packetsLost = 5, jitterMs = 60, quality = NetworkQuality.FAIR)
        )

        val ui = state.toCallUiState(
            fallbackCallId = "audio_1",
            fallbackPeerId = "u2",
            fallbackPeerName = "Amina",
            isIncomingMode = false,
            hasAcceptedIncoming = false,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming call",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended",
            formatDuration = { "00:$it" }
        )

        assertTrue("Expected Connected(isReconnecting=true), got $ui", ui is CallUiState.Connected)
        val connected = ui as CallUiState.Connected
        assertTrue(connected.isReconnecting)
        assertEquals(AudioRoute.BLUETOOTH, connected.activeAudioRoute)
        assertEquals("AirPods Pro", connected.activeAudioDeviceName)
        assertEquals(NetworkQuality.FAIR, connected.networkQuality)
        assertEquals(310, connected.rttMs)
        assertEquals("HQ Voice", connected.qualityLabel)

        val disconnectedState = state.copy(connectionState = WebRtcCallState.DISCONNECTED)
        val disconnectedUi = disconnectedState.toCallUiState(
            fallbackCallId = "audio_1",
            fallbackPeerId = "u2",
            fallbackPeerName = "Amina",
            isIncomingMode = false,
            hasAcceptedIncoming = false,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming call",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended",
            formatDuration = { "00:$it" }
        )
        assertTrue(disconnectedUi is CallUiState.Connected && disconnectedUi.isReconnecting)
    }

    @Test
    fun `VideoCallUiState preserves audio route and network quality across Reconnecting and accepted transitions`() {
        val reconnectingState = VideoCallUiState(
            status = VideoCallStatus.Reconnecting(callId = "vid_1", peerName = "Rafiq"),
            callId = "vid_1",
            peerId = "u3",
            peerName = "Rafiq",
            activeAudioRoute = AudioRoute.WIRED_HEADSET,
            availableAudioRoutes = listOf(AudioRoute.WIRED_HEADSET, AudioRoute.SPEAKER, AudioRoute.EARPIECE),
            activeAudioDeviceName = "USB-C Headset",
            networkQuality = NetworkQuality.EXCELLENT,
            rttMs = 38,
            qualityLabel = "HD Audio • HD 720p",
            durationSeconds = 90,
            formattedDuration = "01:30",
            isReconnecting = true
        )

        val ui = reconnectingState.toCallUiState(
            fallbackCallId = "vid_1",
            fallbackPeerId = "u3",
            fallbackPeerName = "Rafiq",
            isIncomingMode = false,
            hasAcceptedIncoming = false,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming video call",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended"
        )
        assertTrue(ui is CallUiState.Connected)
        val connected = ui as CallUiState.Connected
        assertTrue(connected.isReconnecting)
        assertEquals(AudioRoute.WIRED_HEADSET, connected.activeAudioRoute)
        assertEquals("USB-C Headset", connected.activeAudioDeviceName)
        assertEquals(NetworkQuality.EXCELLENT, connected.networkQuality)
        assertEquals(38, connected.rttMs)
        assertEquals("HD Audio • HD 720p", connected.qualityLabel)

        // IncomingRinging + hasAcceptedIncoming should also preserve route and quality fields
        val acceptedIncoming = reconnectingState.copy(
            status = VideoCallStatus.IncomingRinging(callId = "vid_1", callerId = "u3", callerName = "Rafiq")
        ).toCallUiState(
            fallbackCallId = "vid_1",
            fallbackPeerId = "u3",
            fallbackPeerName = "Rafiq",
            isIncomingMode = true,
            hasAcceptedIncoming = true,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming video call",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended"
        )
        assertTrue(acceptedIncoming is CallUiState.Connected)
        assertEquals(AudioRoute.WIRED_HEADSET, (acceptedIncoming as CallUiState.Connected).activeAudioRoute)
        assertEquals(38, acceptedIncoming.rttMs)

        // Idle + isIncomingMode + hasAcceptedIncoming should preserve route and quality fields
        val idleAccepted = reconnectingState.copy(
            status = VideoCallStatus.Idle
        ).toCallUiState(
            fallbackCallId = "vid_1",
            fallbackPeerId = "u3",
            fallbackPeerName = "Rafiq",
            isIncomingMode = true,
            hasAcceptedIncoming = true,
            defaultDialingLabel = "Calling...",
            defaultIncomingLabel = "Incoming video call",
            defaultConnectingLabel = "Connecting...",
            defaultEndedLabel = "Call ended"
        )
        assertTrue(idleAccepted is CallUiState.Connected)
        assertEquals(AudioRoute.WIRED_HEADSET, (idleAccepted as CallUiState.Connected).activeAudioRoute)
        assertEquals(NetworkQuality.EXCELLENT, idleAccepted.networkQuality)
    }

    // ------------------------------------------------------------------
    // 5. Missed-call deduplication in BackendManager
    // ------------------------------------------------------------------

    @Test
    fun `shouldProcessMissedCallOnce deduplicates identical call keys`() {
        assertTrue(BackendManager.shouldProcessMissedCallOnce("audio_call_999"))
        assertFalse(BackendManager.shouldProcessMissedCallOnce("audio_call_999"))
        assertTrue(BackendManager.shouldProcessMissedCallOnce("video_call_999"))
        assertFalse(BackendManager.shouldProcessMissedCallOnce("video_call_999"))
    }
}
