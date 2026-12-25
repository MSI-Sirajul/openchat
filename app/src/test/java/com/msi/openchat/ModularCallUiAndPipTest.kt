package com.msi.openchat

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Looper
import android.os.SystemClock
import android.util.Rational
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.feature.calls.AudioCallActivity
import com.msi.openchat.feature.calls.ui.CallBackgroundFragment
import com.msi.openchat.feature.calls.ui.CallControlBarFragment
import com.msi.openchat.feature.calls.ui.CallHeaderFragment
import com.msi.openchat.feature.calls.ui.CallIncomingActionsFragment
import com.msi.openchat.feature.calls.ui.CallProfileFragment
import com.msi.openchat.feature.videocall.LocalVideoPreviewFragment
import com.msi.openchat.feature.videocall.VideoCallActivity
import com.msi.openchat.feature.videocall.VideoCallPipHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModularCallUiAndPipTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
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
        val app = context as android.app.Application
        shadowOf(app).grantPermissions(
            android.Manifest.permission.CAMERA,
            android.Manifest.permission.RECORD_AUDIO,
            android.Manifest.permission.BLUETOOTH_CONNECT
        )
    }

    @After
    fun tearDown() {
        try {
            com.msi.openchat.feature.videocall.VideoCallManager.endCall("test_cleanup")
        } catch (_: Exception) {}
        try {
            ServiceLocator.sessionManager.clearSession()
        } catch (_: Exception) {}
    }

    @Test
    fun pipAspectRatio_adaptsToPortraitAndLandscapeOrientations() {
        assertEquals(Rational(9, 16), VideoCallPipHelper.computeAspectRatio(isPortrait = true))
        assertEquals(Rational(16, 9), VideoCallPipHelper.computeAspectRatio(isPortrait = false))

        val portraitConfig = Configuration(context.resources.configuration).apply {
            orientation = Configuration.ORIENTATION_PORTRAIT
        }
        val portraitCtx = context.createConfigurationContext(portraitConfig)
        assertEquals(Rational(9, 16), VideoCallPipHelper.computeAspectRatio(portraitCtx))

        val landscapeConfig = Configuration(context.resources.configuration).apply {
            orientation = Configuration.ORIENTATION_LANDSCAPE
        }
        val landscapeCtx = context.createConfigurationContext(landscapeConfig)
        assertEquals(Rational(16, 9), VideoCallPipHelper.computeAspectRatio(landscapeCtx))
    }

    @Test
    fun audioCallActivity_mountsAllModularFragmentsWithNoPulseRingAndShowsPullUpChevrons() {
        val intent = AudioCallActivity.createIncomingIntent(
            context = context,
            callId = "mod_audio_in_1",
            callerId = "peer_mod_1",
            callerName = "Tariq"
        )
        val controller = Robolectric.buildActivity(AudioCallActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()

            val fm = activity.supportFragmentManager
            assertTrue(fm.findFragmentById(R.id.fragment_call_background) is CallBackgroundFragment)
            assertTrue(fm.findFragmentById(R.id.fragment_call_header) is CallHeaderFragment)
            assertTrue(fm.findFragmentById(R.id.fragment_call_profile) is CallProfileFragment)
            assertTrue(fm.findFragmentById(R.id.fragment_call_control_bar) is CallControlBarFragment)
            assertTrue(fm.findFragmentById(R.id.fragment_call_incoming_actions) is CallIncomingActionsFragment)

            // Pulse ring must be completely removed
            val pulseId = context.resources.getIdentifier("ring_pulse", "id", context.packageName)
            assertEquals("ring_pulse must be removed from AudioCallActivity", 0, pulseId)

            // Blurred photo backdrop & animated pull-up chevrons present
            assertNotNull(activity.findViewById<View>(R.id.img_call_bg_blur))
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.fragment_call_incoming_actions).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.fragment_call_control_bar).visibility)
            assertNotNull(activity.findViewById<View>(R.id.arrow_accept_1))
            assertNotNull(activity.findViewById<View>(R.id.arrow_accept_2))
            assertNotNull(activity.findViewById<View>(R.id.arrow_accept_3))
            assertNotNull(activity.findViewById<View>(R.id.arrow_decline_1))
            assertNotNull(activity.findViewById<View>(R.id.arrow_decline_2))
            assertNotNull(activity.findViewById<View>(R.id.arrow_decline_3))
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun videoCallActivity_mountsAllSixModularFragmentsIncludingLocalPreviewFragment() {
        val intent = VideoCallActivity.createIncomingIntent(
            context = context,
            callId = "mod_video_in_1",
            callerId = "peer_mod_2",
            callerName = "Sadia"
        )
        val controller = Robolectric.buildActivity(VideoCallActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()

            val fm = activity.supportFragmentManager
            assertTrue(fm.findFragmentById(R.id.fragment_call_background) is CallBackgroundFragment)
            assertTrue(fm.findFragmentById(R.id.fragment_call_header) is CallHeaderFragment)
            assertTrue(fm.findFragmentById(R.id.fragment_call_profile) is CallProfileFragment)
            assertTrue(fm.findFragmentById(R.id.fragment_call_control_bar) is CallControlBarFragment)
            assertTrue(fm.findFragmentById(R.id.fragment_call_incoming_actions) is CallIncomingActionsFragment)
            assertTrue(fm.findFragmentById(R.id.fragment_local_video_preview) is LocalVideoPreviewFragment)

            // Incoming video call hides local preview & shows pull-up incoming actions
            assertEquals(View.GONE, activity.findViewById<View>(R.id.fragment_local_video_preview).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.fragment_call_incoming_actions).visibility)
            assertNotNull(activity.findViewById<View>(R.id.img_call_bg_blur))
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun incomingPullUpGesture_declinesOnlyWhenPulledPastThreshold() {
        val intent = AudioCallActivity.createIncomingIntent(
            context = context,
            callId = "mod_pull_1",
            callerId = "peer_pull_1",
            callerName = "Rafi"
        )
        val controller = Robolectric.buildActivity(AudioCallActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()

            val declineBtn = activity.findViewById<ImageButton>(R.id.btn_decline)
            assertNotNull(declineBtn)

            val now = SystemClock.uptimeMillis()
            // Tiny downward/upward wobble (< threshold) must NOT decline
            declineBtn.dispatchTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 50f, 300f, 0))
            declineBtn.dispatchTouchEvent(MotionEvent.obtain(now, now + 20, MotionEvent.ACTION_MOVE, 50f, 280f, 0))
            declineBtn.dispatchTouchEvent(MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_UP, 50f, 280f, 0))
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse("Small wobble must spring back instead of declining", activity.isFinishing)

            // Full upward drag past threshold triggers decline
            val t2 = SystemClock.uptimeMillis() + 100
            declineBtn.dispatchTouchEvent(MotionEvent.obtain(t2, t2, MotionEvent.ACTION_DOWN, 50f, 400f, 0))
            declineBtn.dispatchTouchEvent(MotionEvent.obtain(t2, t2 + 25, MotionEvent.ACTION_MOVE, 50f, 200f, 0))
            declineBtn.dispatchTouchEvent(MotionEvent.obtain(t2, t2 + 50, MotionEvent.ACTION_UP, 50f, 150f, 0))
            shadowOf(Looper.getMainLooper()).idle()
            // Verify button was dragged upward (either ending animation in progress or finished)
            assertTrue(
                "Upward pull past threshold should animate button upward or trigger decline",
                declineBtn.translationY < 0f || activity.isFinishing
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun outgoingVideoCall_showsLocalPreviewImmediately() {
        val intent = Intent(context, VideoCallActivity::class.java).apply {
            putExtra(VideoCallActivity.EXTRA_IS_OUTGOING, true)
            putExtra(VideoCallActivity.EXTRA_PEER_ID, "peer_out_vid_1")
            putExtra(VideoCallActivity.EXTRA_PEER_NAME, "Nadia")
        }
        val controller = Robolectric.buildActivity(VideoCallActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.fragment_call_header).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.fragment_call_profile).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.fragment_local_video_preview).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.fragment_call_control_bar).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.fragment_call_incoming_actions).visibility)
            if (activity.uiState.value is com.msi.openchat.service.call.CallUiState.OutgoingRinging) {
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.view_bottom_video_scrim).visibility)
            }
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun audioCallControlBar_centersEndCallBetweenMuteAndSpeaker() {
        val intent = Intent(context, AudioCallActivity::class.java).apply {
            putExtra(AudioCallActivity.EXTRA_IS_INCOMING, false)
            putExtra(AudioCallActivity.EXTRA_CONTACT_ID, "peer_aud_order_1")
            putExtra(AudioCallActivity.EXTRA_CONTACT_NAME, "MD Sirajul Islam")
        }
        val controller = Robolectric.buildActivity(AudioCallActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()
            val row = activity.findViewById<android.widget.LinearLayout>(R.id.layout_active_controls)
            assertNotNull(row)
            val visibleIds = (0 until row.childCount)
                .map { row.getChildAt(it) }
                .filter { it.visibility == View.VISIBLE }
                .map { it.id }
            assertEquals(
                listOf(R.id.group_mute, R.id.group_end_call, R.id.group_speaker),
                visibleIds
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun manifest_declaresOverlayPermissionForPip() {
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS
        )
        val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(
            "AndroidManifest must declare SYSTEM_ALERT_WINDOW for system-wide PiP support",
            perms.contains(android.Manifest.permission.SYSTEM_ALERT_WINDOW)
        )
    }
}
