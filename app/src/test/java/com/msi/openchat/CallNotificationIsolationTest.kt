package com.msi.openchat

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.example.MainActivity
import com.example.R
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.common.Constants
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.feature.calls.AudioCallActivity
import com.msi.openchat.feature.videocall.VideoCallActivity
import com.msi.openchat.feature.videocall.VideoCallManager
import com.msi.openchat.feature.videocall.VideoCallService
import com.msi.openchat.feature.videocall.VideoCallStatus
import com.msi.openchat.feature.videocall.VideoCallUiState
import com.msi.openchat.service.call.AudioCallSessionState
import com.msi.openchat.service.call.CallSessionCoordinator
import com.msi.openchat.service.call.CallSessionGuard
import com.msi.openchat.service.call.OpenChatCallService
import com.msi.openchat.service.call.WebRtcCallState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CallNotificationIsolationTest {

    @After
    fun tearDown() {
        CallSessionCoordinator.unregisterActiveCall(null)
        CallSessionGuard.unregisterCall(null)
        try {
            ServiceLocator.sessionManager.clearSession()
        } catch (_: Exception) {}
    }

    @Test
    fun `audio and video PendingIntent request codes are strictly isolated`() {
        val sampleIds = listOf("aud_123", "vid_123", "same_hash_id", "call_abc_xyz")
        for (id in sampleIds) {
            val codes = listOf(
                Constants.audioAcceptRequestCode(id),
                Constants.audioDeclineRequestCode(id),
                Constants.audioFullScreenRequestCode(id),
                Constants.REQ_AUDIO_ONGOING_CONTENT,
                Constants.REQ_AUDIO_ONGOING_END,
                Constants.REQ_AUDIO_ONGOING_MUTE,
                Constants.REQ_AUDIO_ONGOING_SPEAKER,
                Constants.videoAcceptRequestCode(id),
                Constants.videoDeclineRequestCode(id),
                Constants.videoFullScreenRequestCode(id),
                Constants.REQ_VIDEO_ONGOING_CONTENT,
                Constants.REQ_VIDEO_ONGOING_END,
                Constants.REQ_VIDEO_ONGOING_MUTE,
                Constants.REQ_VIDEO_ONGOING_SWITCH_CAM,
                Constants.REQ_VIDEO_PIP_MUTE,
                Constants.REQ_VIDEO_PIP_SWITCH_CAM,
                Constants.REQ_VIDEO_PIP_END
            )
            assertEquals("Duplicate request codes detected for $id", codes.size, codes.toSet().size)
        }
    }

    @Test
    fun `CallSessionGuard accurately isolates audio_call and aud prefixes from video prefixes`() {
        assertTrue(CallSessionGuard.isAudioCallId("audio_call_123456"))
        assertTrue(CallSessionGuard.isAudioCallId("aud_abcdef"))
        assertFalse(CallSessionGuard.isAudioCallId("vid_123456"))
        assertFalse(CallSessionGuard.isAudioCallId("video_call_123456"))
        assertFalse(CallSessionGuard.isAudioCallId(""))
        assertFalse(CallSessionGuard.isAudioCallId(null))

        assertTrue(CallSessionGuard.isVideoCall("vid_123", null))
        assertTrue(CallSessionGuard.isVideoCall("video_call_123", null))
        assertFalse(CallSessionGuard.isVideoCall("audio_call_123", "audio"))
    }

    @Test
    fun `CallSessionCoordinator registerService preserves CONNECTED state on re-attach`() {
        val service = OpenChatCallService()
        val callId = "audio_call_reattach_1"
        CallSessionCoordinator.registerService(service, callId, "peer_1", "Alice")
        CallSessionCoordinator.updateUiState(
            AudioCallSessionState(
                callId = callId,
                contactId = "peer_1",
                contactName = "Alice",
                isCaller = true,
                connectionState = WebRtcCallState.CONNECTED,
                callStatus = "Connected",
                durationSeconds = 45,
                isCallActive = true
            )
        )
        assertTrue(CallSessionCoordinator.isActive())
        assertEquals(WebRtcCallState.CONNECTED, CallSessionCoordinator.callState.value)

        CallSessionCoordinator.registerService(service, callId, "peer_1", "Alice")
        assertEquals(WebRtcCallState.CONNECTED, CallSessionCoordinator.callState.value)
        assertTrue(CallSessionCoordinator.isActive())
    }

    @Test
    fun `audio accept intent targets OpenChatCallService directly without Activity`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = OpenChatCallService.createAcceptIntent(
            context = context,
            callId = "aud_call_42",
            contactId = "peer_7",
            contactName = "Alice"
        )
        assertEquals(OpenChatCallService::class.java.name, intent.component?.className)
        assertEquals(OpenChatCallService.ACTION_ACCEPT_CALL, intent.action)
        assertEquals("aud_call_42", intent.getStringExtra(OpenChatCallService.EXTRA_CALL_ID))
        assertEquals("peer_7", intent.getStringExtra(OpenChatCallService.EXTRA_CONTACT_ID))
    }

    @Test
    fun `video accept intent launches VideoCallActivity with autoAccept extras`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = VideoCallActivity.createAutoAcceptIntent(
            context = context,
            callId = "vid_call_99",
            peerUserId = "peer_12",
            peerName = "Bob"
        )
        assertEquals(VideoCallActivity::class.java.name, intent.component?.className)
        assertEquals("vid_call_99", intent.getStringExtra("callId"))
        assertEquals("peer_12", intent.getStringExtra("peerUserId"))
        assertTrue(intent.getBooleanExtra("autoAccept", false))
    }

    @Test
    fun `resume intents include reorder flag and target unified call activities`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audioResume = AudioCallActivity.createResumeIntent(
            context = context,
            callId = "audio_call_1",
            contactId = "peer_1",
            contactName = "Alice",
            isIncoming = true
        )
        assertEquals(AudioCallActivity::class.java.name, audioResume.component?.className)
        assertTrue((audioResume.flags and Intent.FLAG_ACTIVITY_REORDER_TO_FRONT) != 0)
        assertTrue(audioResume.getBooleanExtra(AudioCallActivity.EXTRA_IS_INCOMING, false))

        val incomingAudio = AudioCallActivity.createIncomingIntent(
            context = context,
            callId = "audio_call_2",
            callerId = "peer_3",
            callerName = "Charlie"
        )
        assertEquals(AudioCallActivity::class.java.name, incomingAudio.component?.className)
        assertEquals(AudioCallActivity.MODE_INCOMING, incomingAudio.getStringExtra(AudioCallActivity.EXTRA_MODE))

        val incomingVideo = VideoCallActivity.createIncomingIntent(
            context = context,
            callId = "vid_call_2",
            callerId = "peer_4",
            callerName = "Dana"
        )
        assertEquals(VideoCallActivity::class.java.name, incomingVideo.component?.className)
        assertTrue(incomingVideo.getBooleanExtra(VideoCallActivity.EXTRA_IS_INCOMING, false))

        val videoResume = VideoCallActivity.createResumeIntent(context)
        assertEquals(VideoCallActivity::class.java.name, videoResume.component?.className)
        assertTrue((videoResume.flags and Intent.FLAG_ACTIVITY_REORDER_TO_FRONT) != 0)
    }

    @Test
    fun `video service bind intent targets VideoCallService`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = VideoCallService.bindIntent(context)
        assertEquals(VideoCallService::class.java.name, intent.component?.className)
    }

    @Test
    fun `MainActivity active call banner displays live audio and video calls and redirects on click`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:123456789012:android:abcdef123456")
                    .setApiKey("AIzaSyTestKeyForRobolectricUnitTestsOnly")
                    .setProjectId("openchat-test-project")
                    .setDatabaseUrl("https://openchat-test-project-default-rtdb.firebaseio.com")
                    .build()
            )
        }
        ServiceLocator.initialize(context)
        ServiceLocator.sessionManager.saveSession(
            accessToken = "test_token",
            refreshToken = "test_refresh",
            userId = "user_me",
            email = "me@openchat.test"
        )
        ServiceLocator.sessionManager.setNotificationSetupPrompted(true)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()

            val banner = activity.findViewById<LinearLayout>(R.id.layout_active_call_banner)
            val titleView = activity.findViewById<TextView>(R.id.text_active_call_title)
            val durationView = activity.findViewById<TextView>(R.id.text_active_call_duration)

            // Initially hidden when no active call
            assertEquals(View.GONE, banner.visibility)

            // 1. Active audio call renders banner & redirects to unified AudioCallActivity on click
            val activeAudioState = AudioCallSessionState(
                callId = "audio_call_abc",
                contactId = "peer_alice",
                contactName = "Alice",
                isCaller = false,
                isIncomingWaiting = false,
                connectionState = WebRtcCallState.CONNECTED,
                callStatus = "Connected",
                durationSeconds = 65,
                isCallActive = true
            )
            CallSessionCoordinator.updateUiState(activeAudioState)
            activity.renderActiveCallBanner(activeAudioState, VideoCallUiState())

            assertEquals(View.VISIBLE, banner.visibility)
            assertEquals("Voice Call • Alice", titleView.text.toString())
            assertEquals("01:05", durationView.text.toString())

            banner.performClick()
            val startedAudio = shadowOf(activity).nextStartedActivity
            assertNotNull(startedAudio)
            assertEquals(AudioCallActivity::class.java.name, startedAudio.component?.className)
            assertEquals("audio_call_abc", startedAudio.getStringExtra(AudioCallActivity.EXTRA_CALL_ID))

            // 2. Active video call renders banner & redirects to unified VideoCallActivity on click
            CallSessionCoordinator.unregisterActiveCall(null)
            VideoCallManager.resumeActivityClassName = VideoCallActivity::class.java.name
            val activeVideoState = VideoCallUiState(
                status = VideoCallStatus.Connected("vid_xyz", "Bob", durationSeconds = 125),
                callId = "vid_xyz",
                peerId = "peer_bob",
                peerName = "Bob",
                durationSeconds = 125,
                formattedDuration = "02:05"
            )
            activity.renderActiveCallBanner(AudioCallSessionState(isCallActive = false), activeVideoState)

            assertEquals(View.VISIBLE, banner.visibility)
            assertEquals("Video Call • Bob", titleView.text.toString())
            assertEquals("02:05", durationView.text.toString())

            activity.openActiveCallScreen(AudioCallSessionState(isCallActive = false), activeVideoState)
            val startedVideo = shadowOf(activity).nextStartedActivity
            assertNotNull(startedVideo)
            assertEquals(VideoCallActivity::class.java.name, startedVideo.component?.className)

            // 3. Ended call hides banner again
            activity.renderActiveCallBanner(
                AudioCallSessionState(isCallActive = false, connectionState = WebRtcCallState.ENDED),
                VideoCallUiState(status = VideoCallStatus.Ended("Call ended"))
            )
            assertEquals(View.GONE, banner.visibility)
        } finally {
            CallSessionCoordinator.unregisterActiveCall(null)
            controller.pause().stop().destroy()
            android.os.Looper.getMainLooper().let { org.robolectric.Shadows.shadowOf(it).idle() }
            ServiceLocator.sessionManager.clearSession()
        }
    }

    @Test
    fun `CallRepository provides redundant Google STUN servers for audio and video WebRTC`() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ServiceLocator.initialize(context)
        val iceServers = ServiceLocator.callRepository.getIceServers()
        val urls = iceServers.flatMap { it.urls }
        assertTrue(urls.contains("stun:stun.l.google.com:19302"))
        assertTrue(urls.contains("stun:stun1.l.google.com:19302"))
        assertTrue(urls.contains("stun:stun2.l.google.com:19302"))
        assertTrue(urls.contains("stun:stun3.l.google.com:19302"))
        assertTrue(urls.contains("stun:stun4.l.google.com:19302"))
    }

    @Test
    fun `unregisterActiveCall clears callId so subsequent outgoing AudioCallActivity stays open in OutgoingRinging`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:123456789012:android:abcdef123456")
                    .setApiKey("AIzaSyTestKeyForRobolectricUnitTestsOnly")
                    .setProjectId("openchat-test-project")
                    .setDatabaseUrl("https://openchat-test-project-default-rtdb.firebaseio.com")
                    .build()
            )
        }
        ServiceLocator.initialize(context)
        val service = OpenChatCallService()
        CallSessionCoordinator.registerService(service, "audio_call_prev_1", "peer_1", "Alice")
        CallSessionCoordinator.updateUiState(
            AudioCallSessionState(
                callId = "audio_call_prev_1",
                contactId = "peer_1",
                contactName = "Alice",
                isCaller = true,
                connectionState = WebRtcCallState.CONNECTED,
                callStatus = "Connected",
                durationSeconds = 12,
                isCallActive = true
            )
        )

        CallSessionCoordinator.unregisterActiveCall("audio_call_prev_1")
        assertEquals("", CallSessionCoordinator.uiState.value.callId)
        assertFalse(CallSessionCoordinator.uiState.value.isCallActive)

        val outgoingIntent = Intent(context, AudioCallActivity::class.java).apply {
            putExtra(AudioCallActivity.EXTRA_MODE, AudioCallActivity.MODE_OUTGOING)
            putExtra(AudioCallActivity.EXTRA_CONTACT_ID, "peer_2")
            putExtra(AudioCallActivity.EXTRA_CONTACT_NAME, "Bob")
            putExtra(AudioCallActivity.EXTRA_IS_INCOMING, false)
        }
        val controller = Robolectric.buildActivity(AudioCallActivity::class.java, outgoingIntent).setup()
        try {
            val activity = controller.get()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

            assertFalse("Outgoing AudioCallActivity must not immediately finish after a prior ended call", activity.isFinishing)
            assertTrue(activity.uiState.value is com.msi.openchat.service.call.CallUiState.OutgoingRinging)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.layout_active_controls).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.layout_incoming_controls).visibility)
            assertTrue(activity.findViewById<View>(R.id.btn_end_call).isEnabled)
            assertFalse(activity.findViewById<View>(R.id.btn_mute).isEnabled)
            assertFalse(activity.findViewById<View>(R.id.btn_speaker).isEnabled)
        } finally {
            controller.pause().stop().destroy()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `MainActivity active call banner shows connecting incoming call and returns to AudioCallActivity`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:123456789012:android:abcdef123456")
                    .setApiKey("AIzaSyTestKeyForRobolectricUnitTestsOnly")
                    .setProjectId("openchat-test-project")
                    .setDatabaseUrl("https://openchat-test-project-default-rtdb.firebaseio.com")
                    .build()
            )
        }
        ServiceLocator.initialize(context)
        ServiceLocator.sessionManager.saveSession(
            accessToken = "test_token",
            refreshToken = "test_refresh",
            userId = "user_me",
            email = "me@openchat.test"
        )
        ServiceLocator.sessionManager.setNotificationSetupPrompted(true)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            val banner = activity.findViewById<LinearLayout>(R.id.layout_active_call_banner)
            val titleView = activity.findViewById<TextView>(R.id.text_active_call_title)
            val durationView = activity.findViewById<TextView>(R.id.text_active_call_duration)

            val connectingIncomingState = AudioCallSessionState(
                callId = "audio_call_incoming_7",
                contactId = "peer_zara",
                contactName = "Zara",
                isCaller = false,
                isIncomingWaiting = false,
                connectionState = WebRtcCallState.CONNECTING,
                callStatus = "Connecting...",
                durationSeconds = 0,
                isCallActive = true
            )
            CallSessionCoordinator.updateUiState(connectingIncomingState)
            activity.renderActiveCallBanner(connectingIncomingState, VideoCallUiState())

            assertEquals(View.VISIBLE, banner.visibility)
            assertEquals("Voice Call • Zara", titleView.text.toString())
            assertEquals("Connecting...", durationView.text.toString())

            banner.performClick()
            val resumeIntent = shadowOf(activity).nextStartedActivity
            assertNotNull(resumeIntent)
            assertEquals(AudioCallActivity::class.java.name, resumeIntent.component?.className)
            assertEquals("audio_call_incoming_7", resumeIntent.getStringExtra(AudioCallActivity.EXTRA_CALL_ID))
        } finally {
            CallSessionCoordinator.unregisterActiveCall(null)
            controller.pause().stop().destroy()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            ServiceLocator.sessionManager.clearSession()
        }
    }

    @Test
    fun `accepting incoming AudioCallActivity stays Connected and Back finishes UI while call stays active`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:123456789012:android:abcdef123456")
                    .setApiKey("AIzaSyTestKeyForRobolectricUnitTestsOnly")
                    .setProjectId("openchat-test-project")
                    .setDatabaseUrl("https://openchat-test-project-default-rtdb.firebaseio.com")
                    .build()
            )
        }
        ServiceLocator.initialize(context)
        shadowOf(context.applicationContext as android.app.Application).grantPermissions(
            android.Manifest.permission.RECORD_AUDIO,
            android.Manifest.permission.BLUETOOTH_CONNECT
        )
        val incomingIntent = AudioCallActivity.createIncomingIntent(
            context = context,
            callId = "audio_call_in_99",
            callerId = "peer_99",
            callerName = "Nina"
        )
        val controller = Robolectric.buildActivity(AudioCallActivity::class.java, incomingIntent).setup()
        try {
            val activity = controller.get()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

            assertFalse(activity.isFinishing)
            assertTrue(activity.uiState.value is com.msi.openchat.service.call.CallUiState.IncomingRinging)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.layout_incoming_controls).visibility)

            // Tap Receive/Accept before service emits active state — must NOT finish prematurely
            activity.findViewById<View>(R.id.btn_accept).performClick()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

            assertFalse("AudioCallActivity must remain open after accepting incoming call", activity.isFinishing)
            assertTrue(activity.uiState.value is com.msi.openchat.service.call.CallUiState.Connected)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.layout_active_controls).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.layout_incoming_controls).visibility)

            // Simulate coordinator reporting connected session, then press Back -> finishes UI cleanly
            val service = OpenChatCallService()
            val liveState = AudioCallSessionState(
                callId = "audio_call_in_99",
                contactId = "peer_99",
                contactName = "Nina",
                isCaller = false,
                isIncomingWaiting = false,
                connectionState = WebRtcCallState.CONNECTED,
                callStatus = "Connected",
                durationSeconds = 4,
                isCallActive = true
            )
            CallSessionCoordinator.registerService(service, "audio_call_in_99", "peer_99", "Nina")
            CallSessionCoordinator.updateUiState(liveState)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

            activity.onBackPressedDispatcher.onBackPressed()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

            assertTrue("Back press during ongoing call should return to MainActivity", activity.isFinishing)
            assertTrue("Back press must keep call active in CallSessionCoordinator", CallSessionCoordinator.isActive())
        } finally {
            CallSessionCoordinator.unregisterActiveCall(null)
            controller.pause().stop().destroy()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
    }
}
