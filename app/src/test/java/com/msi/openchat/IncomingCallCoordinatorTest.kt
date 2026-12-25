package com.msi.openchat

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.backend.IncomingEvent
import com.msi.openchat.core.backend.ServiceRecallCoordinator
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.feature.videocall.VideoCallService
import com.msi.openchat.service.call.CallInvitationValidator
import com.msi.openchat.service.call.IncomingCallCoordinator
import com.msi.openchat.service.call.IncomingCallCoordinator.CallAlertDelegate
import com.msi.openchat.service.call.IncomingCallCoordinator.HandleResult
import com.msi.openchat.service.call.IncomingCallCoordinator.IncomingCallRequest
import com.msi.openchat.service.call.IncomingCallCoordinator.MediaType
import com.msi.openchat.service.call.IncomingCallCoordinator.RemoteCallVerifier
import com.msi.openchat.service.call.IncomingCallCoordinator.VerificationOutcome
import com.msi.openchat.service.call.OpenChatCallService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IncomingCallCoordinatorTest {

    private lateinit var context: Context
    private val testDispatcher = StandardTestDispatcher()
    private var nowMs = 1_800_000_000_000L

    private val alerts = mutableListOf<String>()
    private val verifierEvents = mutableListOf<String>()
    private val missedSeen = mutableSetOf<String>()
    private var otherCallActive = false
    private var verificationDeferred: CompletableDeferred<VerificationOutcome>? = null
    private var nextOutcome = VerificationOutcome(CallInvitationValidator.InvitationVerdict.VALID_RING, "calling")

    private val fakeAlerts = object : CallAlertDelegate {
        override fun showIncomingAudio(context: Context, callId: String, callerId: String, callerName: String) {
            alerts.add("show_audio:$callId:$callerName")
        }

        override fun showIncomingVideo(context: Context, callId: String, callerId: String, callerName: String) {
            alerts.add("show_video:$callId:$callerName")
        }

        override fun cancelIncomingAudio(context: Context) {
            alerts.add("cancel_audio")
        }

        override fun cancelIncomingVideo(context: Context) {
            alerts.add("cancel_video")
        }

        override fun showMissedAudio(context: Context, callerName: String) {
            alerts.add("missed_audio:$callerName")
        }

        override fun showMissedVideo(context: Context, callerName: String) {
            alerts.add("missed_video:$callerName")
        }
    }

    private val fakeVerifier = object : RemoteCallVerifier {
        override suspend fun verifyInvitation(
            context: Context,
            callId: String,
            mediaType: MediaType,
            createdAtRaw: String?
        ): VerificationOutcome {
            verifierEvents.add("verify:$mediaType:$callId")
            return verificationDeferred?.await() ?: nextOutcome
        }

        override suspend fun ackRinging(context: Context, callId: String, callerId: String, mediaType: MediaType) {
            verifierEvents.add("ack_ringing:$mediaType:$callId")
        }

        override suspend fun respondBusy(context: Context, callId: String, callerId: String, mediaType: MediaType) {
            verifierEvents.add("busy:$mediaType:$callId")
        }

        override suspend fun clearIncomingNode(context: Context, mediaType: MediaType) {
            verifierEvents.add("clear:$mediaType")
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ServiceLocator.initialize(context)
        BackendManager.resetEventDeduplicationForTests()
        alerts.clear()
        verifierEvents.clear()
        missedSeen.clear()
        otherCallActive = false
        verificationDeferred = null
        nextOutcome = VerificationOutcome(CallInvitationValidator.InvitationVerdict.VALID_RING, "calling")
        nowMs = 1_800_000_000_000L

        IncomingCallCoordinator.configureForTests(
            alertDelegate = fakeAlerts,
            remoteVerifier = fakeVerifier,
            clockMs = { nowMs },
            isOtherCallActiveProvider = { otherCallActive },
            missedCallDedupe = { key -> missedSeen.add(key) },
            ioDispatcher = testDispatcher
        )
    }

    @After
    fun tearDown() {
        IncomingCallCoordinator.resetDefaultsAfterTests()
        BackendManager.resetEventDeduplicationForTests()
    }

    @Test
    fun `incoming FCM call alerts immediately without waiting for async RTDB verification`() = runTest(testDispatcher) {
        val gate = CompletableDeferred<VerificationOutcome>()
        verificationDeferred = gate

        val result = IncomingCallCoordinator.handleIncomingCall(
            context = context,
            request = IncomingCallRequest(
                callId = "audio_call_fast_1",
                callerId = "peer_1",
                callerName = "Alice",
                mediaType = MediaType.AUDIO,
                source = IncomingEvent.SOURCE_FCM,
                createdAtRaw = (nowMs - 1_000L).toString()
            )
        )

        assertEquals(HandleResult.ALERTED_IMMEDIATELY, result)
        assertEquals(listOf("show_audio:audio_call_fast_1:Alice"), alerts)
        assertTrue(verifierEvents.isEmpty())
        assertTrue(IncomingCallCoordinator.isCallCurrentlyRinging("audio_call_fast_1"))

        // Only after RTDB completes does ringing ACK run
        gate.complete(VerificationOutcome(CallInvitationValidator.InvitationVerdict.VALID_RING, "calling"))
        advanceUntilIdle()
        assertEquals(
            listOf("verify:AUDIO:audio_call_fast_1", "ack_ringing:AUDIO:audio_call_fast_1"),
            verifierEvents
        )
    }

    @Test
    fun `duplicate callId from FCM and RTDB triggers exactly one alert and one ringing ack`() = runTest(testDispatcher) {
        val first = IncomingCallCoordinator.handleIncomingCall(
            context = context,
            request = IncomingCallRequest(
                callId = "video_call_dedupe_9",
                callerId = "peer_2",
                callerName = "Bob",
                mediaType = MediaType.VIDEO,
                source = IncomingEvent.SOURCE_FCM,
                createdAtRaw = nowMs.toString()
            )
        )
        val second = IncomingCallCoordinator.handleIncomingCall(
            context = context,
            request = IncomingCallRequest(
                callId = "video_call_dedupe_9",
                callerId = "peer_2",
                callerName = "Bob",
                mediaType = MediaType.VIDEO,
                source = IncomingEvent.SOURCE_RTDB,
                createdAtRaw = nowMs.toString()
            )
        )
        advanceUntilIdle()

        assertEquals(HandleResult.ALERTED_IMMEDIATELY, first)
        assertEquals(HandleResult.DUPLICATE_IGNORED, second)
        assertEquals(listOf("show_video:video_call_dedupe_9:Bob"), alerts)
        assertEquals(
            listOf("verify:VIDEO:video_call_dedupe_9", "ack_ringing:VIDEO:video_call_dedupe_9"),
            verifierEvents
        )
    }

    @Test
    fun `different incoming call while busy responds busy and preserves active ringing call`() = runTest(testDispatcher) {
        IncomingCallCoordinator.handleIncomingCall(
            context = context,
            request = IncomingCallRequest(
                callId = "audio_call_1",
                callerId = "peer_a",
                callerName = "Alice",
                mediaType = MediaType.AUDIO,
                source = IncomingEvent.SOURCE_FCM
            )
        )

        val second = IncomingCallCoordinator.handleIncomingCall(
            context = context,
            request = IncomingCallRequest(
                callId = "video_call_2",
                callerId = "peer_b",
                callerName = "Bob",
                mediaType = MediaType.VIDEO,
                source = IncomingEvent.SOURCE_RTDB
            )
        )
        advanceUntilIdle()

        assertEquals(HandleResult.BUSY_DECLINED, second)
        assertEquals("audio_call_1", IncomingCallCoordinator.getCurrentlyRingingCallId())
        assertEquals(listOf("show_audio:audio_call_1:Alice"), alerts)
        assertTrue(verifierEvents.contains("busy:VIDEO:video_call_2"))
    }

    @Test
    fun `empty RTDB snapshot during hydration grace window does not kill fresh FCM call`() = runTest(testDispatcher) {
        IncomingCallCoordinator.handleIncomingCall(
            context = context,
            request = IncomingCallRequest(
                callId = "audio_call_fcm_fresh",
                callerId = "peer_1",
                callerName = "Alice",
                mediaType = MediaType.AUDIO,
                source = IncomingEvent.SOURCE_FCM
            ),
            skipAsyncVerification = true
        )

        // Immediately after FCM arrival, RTDB node hydrates empty -> MUST preserve ringing call
        nowMs += 2_000L
        assertFalse(IncomingCallCoordinator.onIncomingNodeCleared(context, MediaType.AUDIO))
        assertEquals("audio_call_fcm_fresh", IncomingCallCoordinator.getCurrentlyRingingCallId())

        // After hydration grace window expires -> empty RTDB node cancels safely
        nowMs += IncomingCallCoordinator.FCM_HYDRATION_GRACE_MS + 1_000L
        assertTrue(IncomingCallCoordinator.onIncomingNodeCleared(context, MediaType.AUDIO))
        assertNull(IncomingCallCoordinator.getCurrentlyRingingCallId())
        assertTrue(alerts.contains("cancel_audio"))
    }

    @Test
    fun `cancel for old callId does not dismiss newer ringing call and blocks late re-delivery`() = runTest(testDispatcher) {
        IncomingCallCoordinator.handleIncomingCall(
            context = context,
            request = IncomingCallRequest(
                callId = "audio_call_new",
                callerId = "peer_1",
                callerName = "Alice",
                mediaType = MediaType.AUDIO,
                source = IncomingEvent.SOURCE_FCM
            ),
            skipAsyncVerification = true
        )

        // Stale cancel for a previous call ID must NOT cancel audio_call_new
        assertFalse(IncomingCallCoordinator.cancelIncomingCall(context, "audio_call_old", MediaType.AUDIO))
        assertEquals("audio_call_new", IncomingCallCoordinator.getCurrentlyRingingCallId())

        // Late arrival for already-cancelled audio_call_old must NOT ring
        val late = IncomingCallCoordinator.handleIncomingCall(
            context = context,
            request = IncomingCallRequest(
                callId = "audio_call_old",
                callerId = "peer_0",
                callerName = "Old",
                mediaType = MediaType.AUDIO,
                source = IncomingEvent.SOURCE_RTDB
            ),
            skipAsyncVerification = true
        )
        assertEquals(HandleResult.DUPLICATE_IGNORED, late)

        // Cancel matching call ID dismisses cleanly
        assertTrue(IncomingCallCoordinator.cancelIncomingCall(context, "audio_call_new", MediaType.AUDIO))
        assertNull(IncomingCallCoordinator.getCurrentlyRingingCallId())
        assertTrue(alerts.contains("cancel_audio"))
    }

    @Test
    fun `async verification cancels ghost call and posts missed call notification once`() = runTest(testDispatcher) {
        nextOutcome = VerificationOutcome(
            verdict = CallInvitationValidator.InvitationVerdict.TERMINAL_CANCELLED,
            status = "cancelled",
            connectedAt = null
        )

        val result = IncomingCallCoordinator.handleIncomingCall(
            context = context,
            request = IncomingCallRequest(
                callId = "video_call_ghost",
                callerId = "peer_9",
                callerName = "Zara",
                mediaType = MediaType.VIDEO,
                source = IncomingEvent.SOURCE_FCM,
                createdAtRaw = (nowMs - 2_000L).toString()
            )
        )
        assertEquals(HandleResult.ALERTED_IMMEDIATELY, result)

        advanceUntilIdle()
        assertNull(IncomingCallCoordinator.getCurrentlyRingingCallId())
        assertEquals(
            listOf(
                "show_video:video_call_ghost:Zara",
                "cancel_video",
                "missed_video:Zara"
            ),
            alerts
        )
        assertTrue(verifierEvents.contains("clear:VIDEO"))
    }

    @Test
    fun `locally expired call payload never alerts or rings`() = runTest(testDispatcher) {
        val result = IncomingCallCoordinator.handleIncomingCall(
            context = context,
            request = IncomingCallRequest(
                callId = "audio_call_stale",
                callerId = "peer_1",
                callerName = "Alice",
                mediaType = MediaType.AUDIO,
                source = IncomingEvent.SOURCE_FCM,
                createdAtRaw = (nowMs - CallInvitationValidator.INVITATION_TTL_MS - 10_000L).toString()
            )
        )
        advanceUntilIdle()

        assertEquals(HandleResult.EXPIRED_IGNORED, result)
        assertTrue(alerts.isEmpty())
        assertTrue(verifierEvents.isEmpty())
    }

    @Test
    fun `accepted declined and ended calls suppress duplicate redelivery`() = runTest(testDispatcher) {
        IncomingCallCoordinator.handleIncomingCall(
            context = context,
            request = IncomingCallRequest(
                callId = "audio_call_life",
                callerId = "peer_1",
                callerName = "Alice",
                mediaType = MediaType.AUDIO,
                source = IncomingEvent.SOURCE_FCM
            ),
            skipAsyncVerification = true
        )
        IncomingCallCoordinator.markCallAccepted(context, "audio_call_life", MediaType.AUDIO)
        assertNull(IncomingCallCoordinator.getCurrentlyRingingCallId())

        val redeliver = IncomingCallCoordinator.handleIncomingCall(
            context = context,
            request = IncomingCallRequest(
                callId = "audio_call_life",
                callerId = "peer_1",
                callerName = "Alice",
                mediaType = MediaType.AUDIO,
                source = IncomingEvent.SOURCE_RTDB
            ),
            skipAsyncVerification = true
        )
        assertEquals(HandleResult.DUPLICATE_IGNORED, redeliver)

        IncomingCallCoordinator.markCallDeclined(context, "audio_call_declined", MediaType.AUDIO)
        assertEquals(
            HandleResult.DUPLICATE_IGNORED,
            IncomingCallCoordinator.handleIncomingCall(
                context = context,
                request = IncomingCallRequest(
                    callId = "audio_call_declined",
                    callerId = "peer_1",
                    callerName = "Alice",
                    mediaType = MediaType.AUDIO,
                    source = IncomingEvent.SOURCE_FCM
                ),
                skipAsyncVerification = true
            )
        )
    }

    @Test
    fun `ServiceRecallCoordinator tracks audio and video call services independently`() {
        val audioController = Robolectric.buildService(OpenChatCallService::class.java).create()
        val videoController = Robolectric.buildService(VideoCallService::class.java).create()
        try {
            assertTrue(ServiceRecallCoordinator.isAudioCallServiceRegistered())
            assertTrue(ServiceRecallCoordinator.isVideoCallServiceRegistered())
            assertTrue(ServiceRecallCoordinator.isCallServiceActive())

            audioController.destroy()
            assertFalse(ServiceRecallCoordinator.isAudioCallServiceRegistered())
            assertTrue(ServiceRecallCoordinator.isVideoCallServiceRegistered())

            videoController.destroy()
            assertFalse(ServiceRecallCoordinator.isVideoCallServiceRegistered())
        } finally {
            ServiceRecallCoordinator.onUserLoggedOut(context)
        }
    }

    @Test
    fun `IncomingEvent preserves created_at timestamp for instant local expiry checks`() {
        val raw = mapOf(
            "type" to "incoming_call",
            "call_id" to "audio_call_ts_1",
            "created_at" to (nowMs - 3_000L).toString(),
            "sender_id" to "caller_7"
        )
        val event = IncomingEvent.fromRawMap(raw, isHighPriority = true, source = IncomingEvent.SOURCE_FCM)
        assertEquals((nowMs - 3_000L).toString(), event.createdAtRaw)
        assertEquals(nowMs - 3_000L, event.timestampMs)
    }
}
