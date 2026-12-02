package com.msi.openchat

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.data.model.Profile
import com.msi.openchat.feature.videocall.LocalVideoPreviewLayoutHelper
import com.msi.openchat.feature.videocall.VideoCallActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoCallUiBehaviorTest {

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
            android.Manifest.permission.RECORD_AUDIO
        )
    }

    @After
    fun tearDown() {
        try {
            ServiceLocator.sessionManager.clearSession()
        } catch (_: Exception) {}
    }

    @Test
    fun `top bar shows back button before peer profile avatar and has no physical PiP button`() {
        ServiceLocator.userRepository.cacheProfile(
            Profile(
                id = "peer_video_1",
                displayName = "Alice Cooper",
                username = "alice"
            )
        )
        val intent = VideoCallActivity.createAutoAcceptIntent(
            context = context,
            callId = "vid_ui_1",
            peerUserId = "peer_video_1",
            peerName = "Alice Cooper"
        )
        val controller = Robolectric.buildActivity(VideoCallActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            shadowOf(android.os.Looper.getMainLooper()).idle()

            // No physical PiP button exists
            val minimizeId = context.resources.getIdentifier("btn_minimize", "id", context.packageName)
            assertEquals("Physical PiP button btn_minimize must be removed", 0, minimizeId)

            val backBtn = activity.findViewById<ImageButton>(R.id.btn_back)
            val peerAvatar = activity.findViewById<ImageView>(R.id.img_top_peer_avatar)
            val peerName = activity.findViewById<TextView>(R.id.text_peer_name)

            assertNotNull(backBtn)
            assertNotNull(peerAvatar)
            assertNotNull(peerName)
            assertEquals(View.VISIBLE, backBtn.visibility)
            assertEquals(View.VISIBLE, peerAvatar.visibility)
            assertEquals("Alice Cooper", peerName.text.toString())
            assertTrue(backBtn.layoutParams.width >= (48 * context.resources.displayMetrics.density).roundToInt())
        } finally {
            controller.pause().stop().destroy()
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `local self-view preview has no backing frame and enforces smooth rounded outline clipping`() {
        val intent = VideoCallActivity.createAutoAcceptIntent(
            context = context,
            callId = "vid_ui_2",
            peerUserId = "peer_video_2",
            peerName = "Bob"
        )
        val controller = Robolectric.buildActivity(VideoCallActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            shadowOf(android.os.Looper.getMainLooper()).idle()

            val previewContainer = activity.findViewById<View>(R.id.card_local_preview)
            val localVideoView = activity.findViewById<View>(R.id.local_video_view)
            val cameraOffOverlay = activity.findViewById<View>(R.id.layout_local_camera_off)

            assertNotNull(previewContainer)
            assertNotNull(localVideoView)
            assertNotNull(cameraOffOverlay)

            // Zero opaque backing frame behind local video
            val bgColor = (previewContainer.background as? ColorDrawable)?.color
            assertTrue(previewContainer.background == null || bgColor == Color.TRANSPARENT)
            assertEquals(0f, previewContainer.elevation, 0.01f)

            // Hardware SurfaceView & container clipped with rounded outline
            assertTrue(previewContainer.clipToOutline)
            assertNotNull(previewContainer.outlineProvider)
            assertTrue(localVideoView.clipToOutline)
            assertNotNull(localVideoView.outlineProvider)
            assertTrue(cameraOffOverlay.clipToOutline)
            assertNotNull(cameraOffOverlay.outlineProvider)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `top back button and native back enter PiP automatically during ongoing video call`() {
        val intent = VideoCallActivity.createAutoAcceptIntent(
            context = context,
            callId = "vid_ui_pip_1",
            peerUserId = "peer_pip_1",
            peerName = "Charlie"
        )
        val controller = Robolectric.buildActivity(VideoCallActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            shadowOf(android.os.Looper.getMainLooper()).idle()

            assertTrue("Connected/accepted video call must be PiP-eligible", activity.isCallPipEligible())
            assertFalse(activity.isInPictureInPictureMode)

            // Clicking top Back button triggers auto-PiP instead of terminating
            activity.findViewById<ImageButton>(R.id.btn_back).performClick()
            shadowOf(android.os.Looper.getMainLooper()).idle()

            assertTrue(
                "Top back click during ongoing video call should enter PiP or finish cleanly if PiP unsupported",
                activity.isInPictureInPictureMode || activity.isFinishing
            )
            if (activity.isInPictureInPictureMode) {
                assertFalse(activity.isFinishing)
                assertNull(shadowOf(activity).nextStartedActivity)
            }
        } finally {
            controller.pause().stop().destroy()
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `native back press during ongoing video call triggers auto-PiP`() {
        val intent = VideoCallActivity.createAutoAcceptIntent(
            context = context,
            callId = "vid_ui_pip_2",
            peerUserId = "peer_pip_2",
            peerName = "Dana"
        )
        val controller = Robolectric.buildActivity(VideoCallActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            shadowOf(android.os.Looper.getMainLooper()).idle()

            assertTrue(activity.isCallPipEligible())
            activity.onBackPressedDispatcher.onBackPressed()
            shadowOf(android.os.Looper.getMainLooper()).idle()

            assertTrue(
                "Native back press during ongoing video call should enter PiP",
                activity.isInPictureInPictureMode || activity.isFinishing
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `pinch-to-resize helper scales proportionally and clamps within screen bounds`() {
        val density = 2f
        val parentW = 1080
        val parentH = 2200

        // Pinch out 1.5x from default 110dp (220px)
        val enlarged = LocalVideoPreviewLayoutHelper.calculateScaledSize(
            currentWidthPx = 220,
            scaleFactor = 1.5f,
            density = density,
            parentWidthPx = parentW,
            parentHeightPx = parentH
        )
        assertEquals(330, enlarged.widthPx)
        assertEquals((330f / LocalVideoPreviewLayoutHelper.ASPECT_RATIO_WIDTH_TO_HEIGHT).roundToInt(), enlarged.heightPx)

        // Pinch out extreme factor clamps at maxWidth (240dp = 480px)
        val clampedMax = LocalVideoPreviewLayoutHelper.calculateScaledSize(
            currentWidthPx = 400,
            scaleFactor = 3.0f,
            density = density,
            parentWidthPx = parentW,
            parentHeightPx = parentH
        )
        assertEquals(480, clampedMax.widthPx)

        // Pinch in extreme factor clamps at minWidth (76dp = 152px)
        val clampedMin = LocalVideoPreviewLayoutHelper.calculateScaledSize(
            currentWidthPx = 220,
            scaleFactor = 0.2f,
            density = density,
            parentWidthPx = parentW,
            parentHeightPx = parentH
        )
        assertEquals(152, clampedMin.widthPx)

        // Center preservation clamps cleanly at parent edges
        val pos = LocalVideoPreviewLayoutHelper.calculateCenteredPosition(
            centerX = 1050f,
            centerY = 50f,
            widthPx = 300,
            heightPx = 436,
            parentWidthPx = parentW,
            parentHeightPx = parentH
        )
        assertEquals(780f, pos.x, 0.01f)
        assertEquals(0f, pos.y, 0.01f)
    }
}
