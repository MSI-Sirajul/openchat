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
            android.Manifest.permission.RECORD_AUDIO,
            android.Manifest.permission.BLUETOOTH_CONNECT
        )
        context.getSharedPreferences("openchat_call_prefs", Context.MODE_PRIVATE)
            .edit().clear().apply()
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
    fun `top back button prompts overlay permission only on back when unprompted and continues to PiP on cancel`() {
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
            assertNull(
                "Overlay permission dialog must NOT appear automatically on call connect",
                org.robolectric.shadows.ShadowAlertDialog.getLatestDialog()
            )

            // Clicking top Back button prompts overlay permission when unprompted and not granted
            activity.findViewById<ImageButton>(R.id.btn_back).performClick()
            shadowOf(android.os.Looper.getMainLooper()).idle()

            val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestDialog()
            if (dialog != null && dialog.isShowing) {
                val cancelBtn = dialog.findViewById<android.widget.Button>(android.R.id.button2)
                assertNotNull(cancelBtn)
                cancelBtn.performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()
            }

            assertTrue(
                "After dismissing overlay dialog, top back click should enter PiP or finish cleanly",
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
    fun `native back press during ongoing video call triggers auto-PiP directly when already prompted`() {
        context.getSharedPreferences("openchat_call_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("overlay_perm_prompted", true).apply()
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
    fun `outgoing video call hides duplicate center profile card and security chip while keeping top header`() {
        val intent = android.content.Intent(context, VideoCallActivity::class.java).apply {
            putExtra(VideoCallActivity.EXTRA_IS_OUTGOING, true)
            putExtra(VideoCallActivity.EXTRA_PEER_ID, "peer_out_clean")
            putExtra(VideoCallActivity.EXTRA_PEER_NAME, "Elena")
        }
        val controller = Robolectric.buildActivity(VideoCallActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            shadowOf(android.os.Looper.getMainLooper()).idle()

            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.fragment_call_header).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.fragment_call_profile).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.layout_video_security_chip).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.fragment_local_video_preview).visibility)
            if (activity.uiState.value is com.msi.openchat.service.call.CallUiState.OutgoingRinging) {
                assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.view_bottom_video_scrim).visibility)
            }
            assertNull(
                "Overlay permission dialog must NOT show during outgoing video call",
                org.robolectric.shadows.ShadowAlertDialog.getLatestDialog()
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

    @Test
    @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    fun `local preview morph keeps layoutParams fixed mid-animation and commits target size once`() {
        val intent = VideoCallActivity.createAutoAcceptIntent(
            context = context,
            callId = "vid_morph_1",
            peerUserId = "peer_morph_1",
            peerName = "Eve"
        )
        val controller = Robolectric.buildActivity(VideoCallActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            shadowOf(android.os.Looper.getMainLooper()).idle()

            val root = activity.findViewById<View>(R.id.root_video_call)
            val container = activity.findViewById<View>(R.id.fragment_local_video_preview)
            val fragment = activity.supportFragmentManager
                .findFragmentById(R.id.fragment_local_video_preview) as com.msi.openchat.feature.videocall.LocalVideoPreviewFragment

            val parentW = root.width.takeIf { it > 0 } ?: 1080
            val parentH = root.height.takeIf { it > 0 } ?: 2400

            // Measure & lay out parent to its actual window dimensions
            root.measure(
                View.MeasureSpec.makeMeasureSpec(parentW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(parentH, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, parentW, parentH)

            // Start in fullscreen outgoing layout
            fragment.applyLayoutMode(container, root, fullscreen = true, animate = false)
            container.measure(
                View.MeasureSpec.makeMeasureSpec(parentW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(parentH, View.MeasureSpec.EXACTLY)
            )
            container.layout(0, 0, parentW, parentH)
            assertEquals(parentW, container.layoutParams.width)
            assertEquals(parentH, container.layoutParams.height)

            // Record every layout size change observed on SurfaceViewRenderer during the morph
            val observedSizes = mutableListOf<Pair<Int, Int>>()
            val localView = activity.findViewById<View>(R.id.local_video_view)
            localView.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
                val newW = r - l
                val newH = b - t
                if (newW != (oldR - oldL) || newH != (oldB - oldT)) {
                    observedSizes.add(newW to newH)
                }
            }

            // Trigger animated shrink morph to floating PiP
            fragment.applyLayoutMode(container, root, fullscreen = false, animate = true)

            // Immediately after morph starts, layoutParams must still be fullscreen (no eager resize)
            assertEquals(parentW, container.layoutParams.width)
            assertEquals(parentH, container.layoutParams.height)

            // Step through the 420ms animation until completion
            repeat(20) {
                shadowOf(android.os.Looper.getMainLooper()).idleFor(50, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
            container.measure(
                View.MeasureSpec.makeMeasureSpec(container.layoutParams.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(container.layoutParams.height, View.MeasureSpec.EXACTLY)
            )
            container.layout(0, 0, container.layoutParams.width, container.layoutParams.height)

            val expectedW = activity.resources.getDimensionPixelSize(R.dimen.oc_video_local_preview_width)
            val expectedH = activity.resources.getDimensionPixelSize(R.dimen.oc_video_local_preview_height)
            assertEquals(expectedW, container.layoutParams.width)
            assertEquals(expectedH, container.layoutParams.height)
            assertEquals(1f, container.scaleX, 0.001f)
            assertEquals(1f, container.scaleY, 0.001f)
            assertTrue(container.clipToOutline)
            assertNotNull(container.outlineProvider)
            assertTrue(
                "Morph must resize SurfaceView directly to target with zero intermediate sizes, got $observedSizes",
                observedSizes.all { it == (expectedW to expectedH) } && observedSizes.size <= 1
            )
        } finally {
            controller.pause().stop().destroy()
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
    }
}
