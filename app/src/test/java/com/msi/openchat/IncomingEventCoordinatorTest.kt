package com.msi.openchat

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.backend.IncomingEvent
import com.msi.openchat.core.backend.IncomingEventCoordinator
import com.msi.openchat.core.di.ServiceLocator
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
class IncomingEventCoordinatorTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ServiceLocator.initialize(context)
        IncomingEventCoordinator.resetForTests()
    }

    @After
    fun tearDown() {
        IncomingEventCoordinator.resetForTests()
        try {
            ServiceLocator.sessionManager.clearSession()
        } catch (_: Exception) {}
    }

    @Test
    fun `resolvePushPriority assigns high to urgent calls and normal to ordinary events`() {
        assertEquals(IncomingEventCoordinator.PRIORITY_HIGH, IncomingEventCoordinator.resolvePushPriority("incoming_audio_call"))
        assertEquals(IncomingEventCoordinator.PRIORITY_HIGH, IncomingEventCoordinator.resolvePushPriority("incoming_video_call"))
        assertEquals(IncomingEventCoordinator.PRIORITY_HIGH, IncomingEventCoordinator.resolvePushPriority("incoming_call"))
        assertEquals(IncomingEventCoordinator.PRIORITY_HIGH, IncomingEventCoordinator.resolvePushPriority("call_cancelled"))
        assertEquals(IncomingEventCoordinator.PRIORITY_HIGH, IncomingEventCoordinator.resolvePushPriority("call_cancel"))

        assertEquals(IncomingEventCoordinator.PRIORITY_NORMAL, IncomingEventCoordinator.resolvePushPriority("new_message"))
        assertEquals(IncomingEventCoordinator.PRIORITY_NORMAL, IncomingEventCoordinator.resolvePushPriority("message"))
        assertEquals(IncomingEventCoordinator.PRIORITY_NORMAL, IncomingEventCoordinator.resolvePushPriority("group_message"))
        assertEquals(IncomingEventCoordinator.PRIORITY_NORMAL, IncomingEventCoordinator.resolvePushPriority("friend_request"))
        assertEquals(IncomingEventCoordinator.PRIORITY_NORMAL, IncomingEventCoordinator.resolvePushPriority("background_sync"))
        assertEquals(IncomingEventCoordinator.PRIORITY_NORMAL, IncomingEventCoordinator.resolvePushPriority("feature_announcement"))

        assertTrue(IncomingEventCoordinator.isCallEventType("incoming_audio_call"))
        assertTrue(IncomingEventCoordinator.isCallEventType("incoming_video_call"))
        assertFalse(IncomingEventCoordinator.isCallEventType("new_message"))
        assertFalse(IncomingEventCoordinator.isCallEventType("friend_request"))
    }

    @Test
    fun `dispatch routes every event type to its single isolated handler`() {
        val log = mutableListOf<String>()
        val handler = recordingHandler(log)

        val events = listOf(
            IncomingEvent(eventId = "MESSAGE:1", type = IncomingEvent.Type.MESSAGE, recipientId = "u1", conversationId = "c1", body = "Hi"),
            IncomingEvent(eventId = "AUDIO_CALL:a1", type = IncomingEvent.Type.AUDIO_CALL, recipientId = "u1", callId = "audio_a1", callType = "audio", isHighPriority = true),
            IncomingEvent(eventId = "VIDEO_CALL:v1", type = IncomingEvent.Type.VIDEO_CALL, recipientId = "u1", callId = "video_v1", callType = "video", isHighPriority = true),
            IncomingEvent(eventId = "FRIEND_REQUEST:fr1", type = IncomingEvent.Type.FRIEND_REQUEST, recipientId = "u1", requestId = "fr1", senderId = "u2"),
            IncomingEvent(eventId = "SYNC:s1", type = IncomingEvent.Type.SYNC, recipientId = "u1"),
            IncomingEvent(eventId = "CALL_CANCEL:a1", type = IncomingEvent.Type.CALL_CANCEL, recipientId = "u1", callId = "audio_a1", callType = "audio")
        )

        events.forEach { event ->
            val result = IncomingEventCoordinator.dispatch(
                context = context,
                event = event,
                authenticatedUidOverride = "u1",
                isCallBusyOverride = false,
                handler = handler
            )
            assertEquals(IncomingEvent.DispatchResult.HANDLED, result)
        }

        assertEquals(
            listOf(
                "onMessage:MESSAGE:1",
                "onAudioCall:audio_a1",
                "onVideoCall:video_v1",
                "onFriendRequest:fr1",
                "onSync:SYNC:s1",
                "onCallCancel:audio_a1"
            ),
            log
        )
    }

    @Test
    fun `duplicate eventId across FCM and RTDB is strictly suppressed`() {
        val log = mutableListOf<String>()
        val handler = recordingHandler(log)

        val fcmEvent = IncomingEvent(
            eventId = "AUDIO_CALL:shared_call_1",
            type = IncomingEvent.Type.AUDIO_CALL,
            recipientId = "u1",
            callId = "audio_shared_call_1",
            callType = "audio",
            isHighPriority = true,
            source = IncomingEvent.SOURCE_FCM
        )
        val rtdbEvent = fcmEvent.copy(source = IncomingEvent.SOURCE_RTDB)

        assertEquals(
            IncomingEvent.DispatchResult.HANDLED,
            IncomingEventCoordinator.dispatch(context, fcmEvent, "u1", false, handler)
        )
        assertEquals(
            IncomingEvent.DispatchResult.IGNORED_DUPLICATE,
            IncomingEventCoordinator.dispatch(context, rtdbEvent, "u1", false, handler)
        )
        assertEquals(listOf("onAudioCall:audio_shared_call_1"), log)
    }

    @Test
    fun `low priority FCM call event defers to WorkManager sync instead of ringing`() {
        val log = mutableListOf<String>()
        val handler = recordingHandler(log)

        val lowPrioVideo = IncomingEvent(
            eventId = "VIDEO_CALL:low_1",
            type = IncomingEvent.Type.VIDEO_CALL,
            recipientId = "u1",
            callId = "video_low_1",
            callType = "video",
            isHighPriority = false,
            source = IncomingEvent.SOURCE_FCM
        )

        assertEquals(
            IncomingEvent.DispatchResult.IGNORED_LOW_PRIORITY,
            IncomingEventCoordinator.dispatch(context, lowPrioVideo, "u1", false, handler)
        )
        assertEquals(listOf("onSync:VIDEO_CALL:low_1"), log)
    }

    @Test
    fun `ordinary message works cleanly at normal priority`() {
        val log = mutableListOf<String>()
        val handler = recordingHandler(log)

        val normalMsg = IncomingEvent(
            eventId = "MESSAGE:normal_1",
            type = IncomingEvent.Type.MESSAGE,
            recipientId = "u1",
            conversationId = "direct_u1_u2",
            body = "Hello",
            isHighPriority = false,
            source = IncomingEvent.SOURCE_FCM
        )

        assertEquals(
            IncomingEvent.DispatchResult.HANDLED,
            IncomingEventCoordinator.dispatch(context, normalMsg, "u1", false, handler)
        )
        assertEquals(listOf("onMessage:MESSAGE:normal_1"), log)
    }

    @Test
    fun `syncFcmToken returns false gracefully when unauthenticated`() {
        ServiceLocator.sessionManager.clearSession()
        assertFalse(IncomingEventCoordinator.syncFcmToken(context, "sample_token_123"))
        assertFalse(IncomingEventCoordinator.syncFcmToken(context, "   "))
    }

    private fun recordingHandler(log: MutableList<String>): BackendManager.IncomingEventHandler {
        return object : BackendManager.IncomingEventHandler {
            override fun onMessage(event: IncomingEvent) { log.add("onMessage:${event.eventId}") }
            override fun onAudioCall(event: IncomingEvent) { log.add("onAudioCall:${event.callId}") }
            override fun onVideoCall(event: IncomingEvent) { log.add("onVideoCall:${event.callId}") }
            override fun onCallCancel(event: IncomingEvent) { log.add("onCallCancel:${event.callId}") }
            override fun onMissedAudioCall(event: IncomingEvent) { log.add("onMissedAudio:${event.eventId}") }
            override fun onMissedVideoCall(event: IncomingEvent) { log.add("onMissedVideo:${event.eventId}") }
            override fun onFriendRequest(event: IncomingEvent) { log.add("onFriendRequest:${event.requestId}") }
            override fun onFriendAccepted(event: IncomingEvent) { log.add("onFriendAccepted:${event.eventId}") }
            override fun onNewFriend(event: IncomingEvent) { log.add("onNewFriend:${event.eventId}") }
            override fun onAnnouncement(event: IncomingEvent) { log.add("onAnnouncement:${event.eventId}") }
            override fun onAppUpdate(event: IncomingEvent) { log.add("onAppUpdate:${event.eventId}") }
            override fun onSecurityAlert(event: IncomingEvent) { log.add("onSecurityAlert:${event.eventId}") }
            override fun onAccountImportant(event: IncomingEvent) { log.add("onAccountImportant:${event.eventId}") }
            override fun onSync(event: IncomingEvent) { log.add("onSync:${event.eventId}") }
        }
    }
}
