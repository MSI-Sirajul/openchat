package com.msi.openchat

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.core.ui.AppBackgroundConfig
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.core.ui.adapter.ChatMessageAdapter
import com.msi.openchat.data.local.OpenChatDatabase
import com.msi.openchat.data.local.entity.MessageEntity
import com.msi.openchat.data.model.Message
import com.msi.openchat.feature.chat.ChatFragment
import com.msi.openchat.feature.chat.ChatViewModel
import com.msi.openchat.feature.home.HomeFragment
import com.msi.openchat.feature.settings.SettingsFragment
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.io.File
import java.io.FileOutputStream
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatRealtimeAndBubbleSettingsTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApiKey("AIzaSyDummyTestKeyForRobolectric000000")
                    .setApplicationId("1:1234567890:android:abcdef123456")
                    .setProjectId("openchat-test")
                    .setDatabaseUrl("https://openchat-test-default-rtdb.firebaseio.com")
                    .build()
            )
        }
        ServiceLocator.initialize(context)
        BackendManager.initialize(context)
        ServiceLocator.sessionManager.clearSession()
        ServiceLocator.sessionManager.setBubbleCornerRadiusDp(SessionManager.DEFAULT_BUBBLE_CORNER_RADIUS_DP)
        ServiceLocator.sessionManager.setBubbleSizeScale(SessionManager.DEFAULT_BUBBLE_SIZE_SCALE)
        ServiceLocator.sessionManager.setBubbleTransparencyPercent(SessionManager.DEFAULT_BUBBLE_TRANSPARENCY_PERCENT)
        ServiceLocator.sessionManager.resetAppBackground()
        ServiceLocator.sessionManager.setApplyBackgroundToHome(true)
        ServiceLocator.userRepository.clearCache()
    }

    @After
    fun tearDown() {
        try {
            ServiceLocator.onUserLoggedOut()
            ServiceLocator.sessionManager.clearSession()
            ServiceLocator.userRepository.clearCache()
        } catch (_: Exception) {}
    }

    private fun pumpMainLooper(rounds: Int = 6) {
        repeat(rounds) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(25)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `sent and incoming messages sync in real time even after logout and re-login without stale DAO split`() = runBlocking {
        // Simulate prior logout clearing listeners/queues while BackendManager stays initialized
        ServiceLocator.sessionManager.saveSession("tok_old", "ref_old", "user_old", "old@openchat.app")
        ServiceLocator.onUserLoggedIn("user_old")
        ServiceLocator.onUserLoggedOut()
        ServiceLocator.sessionManager.clearSession()

        // New login session; intentionally rely on ServiceLocator.database lazy sync + BackendManager auto-binding
        val uid = "user_realtime_sync_1"
        val peerId = "peer_realtime_sync_2"
        val convId = "direct_${peerId}_${uid}"
        ServiceLocator.sessionManager.saveSession("tok_new", "ref_new", uid, "new@openchat.app")

        val vm = ChatViewModel(
            conversationId = convId,
            contactName = "Peer Sync",
            contactId = peerId
        )
        pumpMainLooper()

        vm.onInputTextChanged("Hello in real time!")
        vm.sendTextMessage()
        pumpMainLooper(10)

        val afterSend = vm.uiState.value.messages
        assertEquals(1, afterSend.size)
        assertEquals("Hello in real time!", afterSend.first().content)
        assertEquals(uid, afterSend.first().senderId)

        // Incoming message via BackendManager.inbox must also appear immediately in ChatViewModel without duplicates
        val incoming = Message(
            id = "incoming_msg_rt_1",
            conversationId = convId,
            senderId = peerId,
            type = "text",
            content = "Got it immediately!",
            status = "sent",
            createdAt = Instant.now().toString(),
            serverTimestampMs = System.currentTimeMillis() + 5000L
        )
        val accepted = BackendManager.inbox.processIncomingMessage(convId, incoming)
        assertTrue(accepted)
        pumpMainLooper(10)

        val afterIncoming = vm.uiState.value.messages
        assertEquals(2, afterIncoming.size)
        assertTrue(afterIncoming.any { it.id == "incoming_msg_rt_1" && it.content == "Got it immediately!" })

        // Verify local store matches active user DB without stale split
        val stored = OpenChatDatabase.getInstance(context, uid).messageDao().getMessagesListForConversation(convId)
        assertEquals(2, stored.size)
    }

    @Test
    fun `enqueueMessage exceeds clearedAtMs watermark so newly sent message is never hidden`() = runBlocking {
        val uid = "user_clear_watermark_1"
        val peerId = "peer_clear_watermark_2"
        val convId = "direct_${peerId}_${uid}"
        ServiceLocator.sessionManager.saveSession("tok_cw", "ref_cw", uid, "cw@openchat.app")
        ServiceLocator.onUserLoggedIn(uid)

        val futureClearedTs = System.currentTimeMillis() + 60_000L
        OpenChatDatabase.getInstance(context, uid).userEnvironmentStore().setClearedAtMs(convId, futureClearedTs)

        val entity = BackendManager.sendMessage(
            conversationId = convId,
            type = "text",
            content = "Post-clear fresh message",
            recipientId = peerId
        )
        assertTrue(entity.effectiveTimestampMs() > futureClearedTs)
        val stored = OpenChatDatabase.getInstance(context, uid).messageDao().getMessagesListForConversation(convId)
        assertEquals(1, stored.size)
        assertEquals("Post-clear fresh message", stored.first().content)
    }

    @Test
    fun `ChatFragment typing keeps compact bubble spacing and immediately displays sent message`() = runBlocking {
        val uid = "chat_ui_user_1"
        val peerId = "chat_ui_peer_2"
        val convId = "direct_${peerId}_${uid}"
        ServiceLocator.sessionManager.saveSession("tok_ui", "ref_ui", uid, "ui@openchat.app")
        ServiceLocator.onUserLoggedIn(uid)

        val now = System.currentTimeMillis()
        OpenChatDatabase.getInstance(context, uid).messageDao().insertMessages(
            listOf(
                MessageEntity(
                    id = "m1",
                    userId = uid,
                    conversationId = convId,
                    senderId = peerId,
                    content = "First incoming bubble",
                    createdAt = Instant.ofEpochMilli(now - 2000).toString(),
                    timestampMs = now - 2000,
                    serverTimestampMs = now - 2000
                ),
                MessageEntity(
                    id = "m2",
                    userId = uid,
                    conversationId = convId,
                    senderId = uid,
                    content = "Second outgoing bubble",
                    createdAt = Instant.ofEpochMilli(now - 1000).toString(),
                    timestampMs = now - 1000,
                    serverTimestampMs = now - 1000
                )
            )
        )

        val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = controller.get()
        try {
            val container = FrameLayout(activity).apply { id = View.generateViewId() }
            activity.setContentView(container)

            val fragment = ChatFragment.newInstance(convId, "Peer UI", peerId)
            activity.supportFragmentManager.beginTransaction()
                .replace(container.id, fragment)
                .commitNow()
            pumpMainLooper(8)

            val root = fragment.requireView()
            val recycler = root.findViewById<RecyclerView>(R.id.recycler_messages)
            val input = root.findViewById<EditText>(R.id.et_message_input)
            val sendBtn = root.findViewById<ImageButton>(R.id.btn_chat_send_or_mic)

            recycler.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY)
            )
            recycler.layout(0, 0, 1080, 1600)
            assertEquals(2, recycler.adapter?.itemCount)

            // Simulate focusing composer, rapid typing, and IME shrink resize
            input.requestFocus()
            listOf("H", "He", "Hel", "Hell", "Hello!").forEach { draft ->
                input.setText(draft)
                pumpMainLooper(2)
            }
            recycler.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY)
            )
            recycler.layout(0, 0, 1080, 900)
            pumpMainLooper(4)

            for (i in 0 until recycler.childCount) {
                val child = recycler.getChildAt(i)
                assertTrue("Bubble row height unexpectedly inflated: ${child.height}", child.height in 1..320)
            }
            if (recycler.childCount >= 2) {
                val gap = recycler.getChildAt(1).top - recycler.getChildAt(0).bottom
                assertTrue("Gap between bubbles should remain tight during typing, was $gap", gap in 0..24)
            }

            // Send message and verify it renders immediately without leaving/re-entering
            sendBtn.performClick()
            repeat(40) {
                shadowOf(Looper.getMainLooper()).idle()
                if ((recycler.adapter?.itemCount ?: 0) >= 3) return@repeat
                Thread.sleep(50)
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(3, recycler.adapter?.itemCount)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `SettingsFragment sliders persist and apply custom bubble corner radius and size in light and dark mode`() {
        val session = ServiceLocator.sessionManager

        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        val container = FrameLayout(activity).apply { id = View.generateViewId() }
        activity.setContentView(container)

        val fragment = SettingsFragment.newInstance()
        activity.supportFragmentManager.beginTransaction()
            .replace(container.id, fragment)
            .commitNow()
        pumpMainLooper(6)

        val root = fragment.requireView()
        val radiusSlider = root.findViewById<Slider>(R.id.slider_bubble_corner_radius)
        val sizeSlider = root.findViewById<Slider>(R.id.slider_bubble_size)
        val radiusLabel = root.findViewById<TextView>(R.id.text_bubble_corner_radius_value)
        val sizeLabel = root.findViewById<TextView>(R.id.text_bubble_size_value)
        val resetBtn = root.findViewById<View>(R.id.btn_reset_bubble_style)

        assertNotNull(radiusSlider.contentDescription)
        assertNotNull(sizeSlider.contentDescription)

        // Update preferences via SessionManager & verify Settings UI reflects them
        session.setBubbleCornerRadiusDp(24f)
        session.setBubbleSizeScale(1.25f)
        pumpMainLooper(6)

        assertEquals(24f, radiusSlider.value, 0.01f)
        assertEquals(125f, sizeSlider.value, 0.01f)
        assertEquals("24dp", radiusLabel.text.toString())
        assertEquals("125%", sizeLabel.text.toString())

        // Verify ChatMessageAdapter applies custom radius, padding, and text size cleanly
        val darkConfig = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        }
        val darkContext = context.createConfigurationContext(darkConfig)
        val adapter = ChatMessageAdapter(
            currentUserId = "u1",
            isDark = true,
            initialBubbleCornerRadiusDp = session.getBubbleCornerRadiusDp(),
            initialBubbleSizeScale = session.getBubbleSizeScale(),
            onPlayVoice = {},
            onResolveUrl = { _, _ -> }
        )
        adapter.submitList(
            listOf(
                Message(
                    id = "b1",
                    conversationId = "c1",
                    senderId = "u1",
                    type = "text",
                    content = "Styled outgoing",
                    createdAt = Instant.now().toString()
                )
            )
        )
        pumpMainLooper(4)

        val parent = LinearLayout(darkContext)
        val holder = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(holder, 0)

        val bubbleContainer = holder.itemView.findViewById<LinearLayout>(R.id.layoutBubbleContainer)
        val bodyText = holder.itemView.findViewById<TextView>(R.id.textMessageBody)
        val bg = bubbleContainer.background as GradientDrawable
        val density = darkContext.resources.displayMetrics.density
        val expectedRadius = 24f * density
        val expectedTail = 6f * density
        assertArrayEquals(
            floatArrayOf(expectedRadius, expectedRadius, expectedRadius, expectedRadius, expectedTail, expectedTail, expectedRadius, expectedRadius),
            bg.cornerRadii,
            0.5f
        )
        val expectedScaledPx = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP,
            15.5f * 1.25f,
            darkContext.resources.displayMetrics
        )
        assertEquals(expectedScaledPx, bodyText.textSize, 0.5f)

        // Reset button restores defaults
        resetBtn.performClick()
        pumpMainLooper(6)
        assertEquals(SessionManager.DEFAULT_BUBBLE_CORNER_RADIUS_DP, session.getBubbleCornerRadiusDp(), 0.01f)
        assertEquals(SessionManager.DEFAULT_BUBBLE_SIZE_SCALE, session.getBubbleSizeScale(), 0.01f)
        assertEquals(SessionManager.DEFAULT_BUBBLE_TRANSPARENCY_PERCENT, session.getBubbleTransparencyPercent(), 0.01f)
    }

    @Test
    fun `bubble transparency slider persists and updates bubble background alpha while keeping message text opaque`() {
        val session = ServiceLocator.sessionManager

        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        val container = FrameLayout(activity).apply { id = View.generateViewId() }
        activity.setContentView(container)

        val fragment = SettingsFragment.newInstance()
        activity.supportFragmentManager.beginTransaction()
            .replace(container.id, fragment)
            .commitNow()
        pumpMainLooper(6)

        val root = fragment.requireView()
        val transparencySlider = root.findViewById<Slider>(R.id.slider_bubble_transparency)
        val transparencyLabel = root.findViewById<TextView>(R.id.text_bubble_transparency_value)
        val previewOutgoing = root.findViewById<TextView>(R.id.text_preview_bubble_outgoing)
        val resetBtn = root.findViewById<View>(R.id.btn_reset_bubble_style)

        assertNotNull(transparencySlider.contentDescription)
        assertEquals(0f, transparencySlider.value, 0.01f)
        assertEquals("0%", transparencyLabel.text.toString())

        // Move bubble transparency to 60%
        session.setBubbleTransparencyPercent(60f)
        pumpMainLooper(6)

        assertEquals(60f, transparencySlider.value, 0.01f)
        assertEquals("60%", transparencyLabel.text.toString())

        val expectedAlpha = AppBackgroundManager.computeBubbleBackgroundAlpha(60f)
        val previewBg = previewOutgoing.background as GradientDrawable
        assertEquals(expectedAlpha, previewBg.color?.defaultColor?.let { Color.alpha(it) })
        assertEquals(1.0f, previewOutgoing.alpha, 0.01f)

        // Verify ChatMessageAdapter applies transparency only to the bubble drawable background
        val adapter = ChatMessageAdapter(
            currentUserId = "u1",
            isDark = false,
            initialBubbleCornerRadiusDp = session.getBubbleCornerRadiusDp(),
            initialBubbleSizeScale = session.getBubbleSizeScale(),
            initialBubbleTransparencyPercent = session.getBubbleTransparencyPercent(),
            onPlayVoice = {},
            onResolveUrl = { _, _ -> }
        )
        adapter.submitList(
            listOf(
                Message(
                    id = "bt1",
                    conversationId = "c1",
                    senderId = "u1",
                    type = "text",
                    content = "Translucent bubble test",
                    createdAt = Instant.now().toString()
                )
            )
        )
        pumpMainLooper(4)

        val parent = LinearLayout(context)
        val holder = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(holder, 0)

        val bubbleContainer = holder.itemView.findViewById<LinearLayout>(R.id.layoutBubbleContainer)
        val bodyText = holder.itemView.findViewById<TextView>(R.id.textMessageBody)
        val bubbleBg = bubbleContainer.background as GradientDrawable
        assertEquals(expectedAlpha, bubbleBg.color?.defaultColor?.let { Color.alpha(it) })
        assertEquals(1.0f, bodyText.alpha, 0.01f)

        // Reset restores 0% transparency (fully opaque 255)
        resetBtn.performClick()
        pumpMainLooper(6)
        assertEquals(0f, session.getBubbleTransparencyPercent(), 0.01f)
        assertEquals(255, AppBackgroundManager.computeBubbleBackgroundAlpha(session.getBubbleTransparencyPercent()))
    }

    @Test
    fun `SettingsFragment custom background presets, solid colors, custom image, and Home toggle persist and render in Chat and Home`() = runBlocking {
        val session = ServiceLocator.sessionManager
        val uid = "bg_test_user_1"
        val peerId = "bg_test_peer_2"
        val convId = "direct_${peerId}_${uid}"
        session.saveSession("tok_bg", "ref_bg", uid, "bg@openchat.app")
        ServiceLocator.onUserLoggedIn(uid)

        val settingsController = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val settingsActivity = settingsController.get()
        try {
            val container = FrameLayout(settingsActivity).apply { id = View.generateViewId() }
            settingsActivity.setContentView(container)

            val settingsFragment = SettingsFragment.newInstance()
            settingsActivity.supportFragmentManager.beginTransaction()
                .replace(container.id, settingsFragment)
                .commitNow()
            pumpMainLooper(6)

            val root = settingsFragment.requireView()
            val previewBg = root.findViewById<ImageView>(R.id.img_preview_background)
            val currentBgLabel = root.findViewById<TextView>(R.id.text_app_background_current)
            val presetsRow = root.findViewById<LinearLayout>(R.id.layout_background_presets_row)
            val applyHomeSwitch = root.findViewById<MaterialSwitch>(R.id.switch_apply_bg_home)
            val bgOpacitySlider = root.findViewById<Slider>(R.id.slider_app_background_opacity)
            val bgOpacityLabel = root.findViewById<TextView>(R.id.text_app_background_opacity_value)
            val resetBgBtn = root.findViewById<View>(R.id.btn_reset_app_background)

            assertEquals(View.GONE, previewBg.visibility)
            assertEquals(AppBackgroundManager.builtInPresets.size, presetsRow.childCount)
            assertTrue(applyHomeSwitch.isChecked)
            assertEquals(100f, bgOpacitySlider.value, 0.01f)
            assertEquals("100%", bgOpacityLabel.text.toString())

            // Click preset swatch ("ocean")
            val oceanCard = root.findViewWithTag<View>("swatch_preset:ocean")
            assertNotNull(oceanCard)
            (oceanCard.parent as View).performClick()
            pumpMainLooper(6)

            assertEquals(AppBackgroundConfig.TYPE_PRESET, session.getAppBackgroundConfig().type)
            assertEquals("ocean", session.getAppBackgroundConfig().value)
            assertEquals(View.VISIBLE, previewBg.visibility)
            assertTrue(previewBg.drawable is GradientDrawable)
            assertTrue(currentBgLabel.text.toString().contains("Ocean"))

            // Select solid color option via SessionManager
            session.setAppBackground(AppBackgroundConfig.TYPE_SOLID, "#DCEBFB")
            pumpMainLooper(6)
            assertEquals(View.VISIBLE, previewBg.visibility)
            assertTrue(previewBg.drawable is ColorDrawable)
            assertTrue(currentBgLabel.text.toString().contains("Soft Sky"))

            // Save custom image from temp URI via AppBackgroundManager
            val sourceImg = File(context.cacheDir, "test_bg_pick.png")
            val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.parseColor("#336699"))
            FileOutputStream(sourceImg).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bmp.recycle()

            val savedPath = AppBackgroundManager.saveBackgroundImageFromUri(context, Uri.fromFile(sourceImg))
            assertNotNull(savedPath)
            assertTrue(File(savedPath!!).exists())

            session.setAppBackground(AppBackgroundConfig.TYPE_IMAGE, savedPath)
            session.setAppBackgroundOpacityPercent(45f)
            pumpMainLooper(6)
            assertEquals(View.VISIBLE, previewBg.visibility)
            assertEquals(45f, session.getAppBackgroundConfig().opacityPercent, 0.01f)
            assertEquals(45f, bgOpacitySlider.value, 0.01f)
            assertEquals("45%", bgOpacityLabel.text.toString())
            assertEquals(0.45f, previewBg.alpha, 0.01f)
            assertTrue(currentBgLabel.text.toString().contains("Custom Image"))

            // Verify ChatFragment renders custom background with opacity
            val chatController = Robolectric.buildActivity(FragmentActivity::class.java).setup()
            val chatActivity = chatController.get()
            try {
                val chatContainer = FrameLayout(chatActivity).apply { id = View.generateViewId() }
                chatActivity.setContentView(chatContainer)
                val chatFragment = ChatFragment.newInstance(convId, "Peer BG", peerId)
                chatActivity.supportFragmentManager.beginTransaction()
                    .replace(chatContainer.id, chatFragment)
                    .commitNow()
                pumpMainLooper(6)

                val chatBgView = chatFragment.requireView().findViewById<ImageView>(R.id.img_chat_background)
                assertEquals(View.VISIBLE, chatBgView.visibility)
                assertEquals(0.45f, chatBgView.alpha, 0.01f)
                assertNotNull(chatBgView.drawable)
            } finally {
                chatController.pause().stop().destroy()
            }

            // Verify HomeFragment renders full-screen custom background with opacity when applyToHome = true, and hides it when toggled off
            val homeController = Robolectric.buildActivity(FragmentActivity::class.java).setup()
            val homeActivity = homeController.get()
            try {
                val homeContainer = FrameLayout(homeActivity).apply { id = View.generateViewId() }
                homeActivity.setContentView(homeContainer)
                val homeFragment = HomeFragment.newInstance()
                homeActivity.supportFragmentManager.beginTransaction()
                    .replace(homeContainer.id, homeFragment)
                    .commitNow()
                pumpMainLooper(6)

                val homeBgView = homeFragment.requireView().findViewById<ImageView>(R.id.img_home_background)
                assertEquals(View.VISIBLE, homeBgView.visibility)
                assertEquals(0.45f, homeBgView.alpha, 0.01f)
                assertNotNull(homeBgView.drawable)

                applyHomeSwitch.performClick()
                pumpMainLooper(6)
                assertFalse(session.getAppBackgroundConfig().applyToHome)
                assertEquals(View.GONE, homeBgView.visibility)
            } finally {
                homeController.pause().stop().destroy()
            }

            // Reset restores default background, resets opacity to 100%, and cleans up saved file
            resetBgBtn.performClick()
            pumpMainLooper(6)
            assertEquals(AppBackgroundConfig.TYPE_DEFAULT, session.getAppBackgroundConfig().type)
            assertEquals(100f, session.getAppBackgroundConfig().opacityPercent, 0.01f)
            assertEquals(100f, bgOpacitySlider.value, 0.01f)
            assertEquals(View.GONE, previewBg.visibility)
            assertFalse(File(savedPath).exists())
        } finally {
            settingsController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `chat bubble shows only message inside bubble with ticks before external timestamp below`() {
        val adapter = ChatMessageAdapter(
            currentUserId = "me_1",
            isDark = false,
            onPlayVoice = {},
            onResolveUrl = { _, _ -> }
        )
        val ts = Instant.now().toString()
        val messages = listOf(
            Message(id = "m_sending", conversationId = "c1", senderId = "me_1", content = "Queued", status = "sending", outboxStatus = "pending", createdAt = ts),
            Message(id = "m_sent", conversationId = "c1", senderId = "me_1", content = "Sent to DB", status = "sent", outboxStatus = "sent", createdAt = ts),
            Message(id = "m_delivered", conversationId = "c1", senderId = "me_1", content = "Delivered to phone", status = "delivered", outboxStatus = "sent", createdAt = ts),
            Message(id = "m_read", conversationId = "c1", senderId = "me_1", content = "Read in chat", status = "read", outboxStatus = "sent", createdAt = ts),
            Message(id = "m_incoming", conversationId = "c1", senderId = "peer_2", content = "Incoming reply", status = "delivered", outboxStatus = "sent", createdAt = ts)
        )
        adapter.submitList(messages)
        pumpMainLooper(4)

        val parent = LinearLayout(context)
        val expectedDescriptions = listOf(
            context.getString(R.string.chat_status_sending),
            context.getString(R.string.chat_status_sent),
            context.getString(R.string.chat_status_delivered),
            context.getString(R.string.chat_status_read)
        )

        for (pos in messages.indices) {
            val holder = adapter.onCreateViewHolder(parent, 0)
            adapter.onBindViewHolder(holder, pos)

            val root = holder.itemView as LinearLayout
            val bubbleContainer = root.findViewById<LinearLayout>(R.id.layoutBubbleContainer)
            val metaContainer = root.findViewById<LinearLayout>(R.id.layoutMessageMeta)
            val tickView = root.findViewById<ImageView>(R.id.imageMessageStatus)
            val timeView = root.findViewById<TextView>(R.id.textMessageTime)

            // Timestamp & ticks must NOT be inside the bubble container
            assertEquals(null, bubbleContainer.findViewById<View>(R.id.textMessageTime))
            assertEquals(null, bubbleContainer.findViewById<View>(R.id.imageMessageStatus))

            // Timestamp row sits directly below bubble container inside root
            val bubbleIndex = root.indexOfChild(bubbleContainer)
            val metaIndex = root.indexOfChild(metaContainer)
            assertTrue("Expected meta row below bubble container", metaIndex > bubbleIndex)

            // Tick icon sits BEFORE timestamp inside layoutMessageMeta
            val tickIndex = metaContainer.indexOfChild(tickView)
            val timeIndex = metaContainer.indexOfChild(timeView)
            assertTrue("Expected tick icon before timestamp", tickIndex in 0 until timeIndex)
            assertEquals(View.VISIBLE, timeView.visibility)

            if (pos < 4) {
                assertEquals(View.VISIBLE, tickView.visibility)
                assertEquals(expectedDescriptions[pos], tickView.contentDescription.toString())
            } else {
                assertEquals(View.GONE, tickView.visibility)
            }
        }
    }

    @Test
    fun `status progression is strictly monotonic and never inflates unread count on status updates`() = runBlocking {
        val uid = "mono_sender_1"
        val peerId = "mono_receiver_2"
        val convId = "direct_${uid}_${peerId}"
        ServiceLocator.sessionManager.saveSession("tok_m", "ref_m", uid, "mono@openchat.app")
        ServiceLocator.onUserLoggedIn(uid)

        val db = OpenChatDatabase.getInstance(context, uid)
        val msgDao = db.messageDao()
        val convDao = db.conversationDao()

        convDao.insertConversation(
            com.msi.openchat.data.local.entity.ConversationEntity(
                id = convId,
                userId = uid,
                participant1Id = uid,
                participant2Id = peerId,
                lastMessageText = "",
                lastMessageSenderId = "",
                unreadCount = 0
            )
        )

        val now = System.currentTimeMillis()
        // 1. Outbox inserts sending message
        msgDao.insertMessage(
            MessageEntity(
                id = "msg_m1",
                userId = uid,
                conversationId = convId,
                senderId = uid,
                content = "Ping",
                status = "sending",
                outboxStatus = "pending",
                createdAt = Instant.ofEpochMilli(now).toString(),
                timestampMs = now
            )
        )

        // 2. Incoming/RTDB reports delivered then read, followed by late stale 'sent' ACK -> must remain 'read'
        assertEquals("sent", com.msi.openchat.core.common.MessageStatusUtils.mergeMonotonic("sending", "sent"))
        assertEquals("delivered", com.msi.openchat.core.common.MessageStatusUtils.mergeMonotonic("sent", "delivered"))
        assertEquals("read", com.msi.openchat.core.common.MessageStatusUtils.mergeMonotonic("delivered", "read"))
        assertEquals("read", com.msi.openchat.core.common.MessageStatusUtils.mergeMonotonic("read", "sent"))

        msgDao.updateMessageStatus("msg_m1", "read")
        msgDao.reconcileServerAck("msg_m1", serverTimestampMs = now + 100L, status = "sent")
        assertEquals("read", msgDao.getMessageById("msg_m1")?.status)
        assertEquals("sent", msgDao.getMessageById("msg_m1")?.outboxStatus)

        // 3. Incoming peer message processed as new (sent -> delivered -> read) increments unread only once
        val peerMsg = Message(
            id = "peer_m1",
            conversationId = convId,
            senderId = peerId,
            type = "text",
            content = "Hello!",
            status = "sent",
            createdAt = Instant.ofEpochMilli(now + 200L).toString(),
            serverTimestampMs = now + 200L
        )
        assertTrue(BackendManager.inbox.processIncomingMessage(convId, peerMsg))
        assertEquals(1, convDao.getConversationById(convId)?.unreadCount)

        // Status change only ('delivered') must NOT increment unreadCount again
        assertTrue(BackendManager.inbox.processIncomingMessage(convId, peerMsg.copy(status = "delivered")))
        assertEquals(1, convDao.getConversationById(convId)?.unreadCount)
        assertEquals("delivered", msgDao.getMessageById("peer_m1")?.status)

        // Stale 'sent' update must NOT downgrade local 'delivered'
        assertTrue(BackendManager.inbox.processIncomingMessage(convId, peerMsg.copy(status = "sent")))
        assertEquals("delivered", msgDao.getMessageById("peer_m1")?.status)

        // Foreground gating: when ChatViewModel is paused (backgrounded), incoming messages become 'delivered', NOT 'read'
        val vm = ChatViewModel(
            conversationId = convId,
            contactName = "Peer Mono",
            contactId = peerId
        )
        pumpMainLooper(6)
        vm.setChatForeground(false)
        assertFalse(com.msi.openchat.core.common.ActiveChatTracker.isActivelyViewing(convId))

        val incomingWhileBg = Message(
            id = "peer_bg_2",
            conversationId = convId,
            senderId = peerId,
            type = "text",
            content = "While backgrounded",
            status = "sent",
            createdAt = Instant.ofEpochMilli(now + 400L).toString(),
            serverTimestampMs = now + 400L
        )
        assertTrue(BackendManager.inbox.processIncomingMessage(convId, incomingWhileBg))
        pumpMainLooper(8)
        assertEquals("delivered", msgDao.getMessageById("peer_bg_2")?.status)

        // Returning to foreground marks incoming unread messages as 'read' and updates ActiveChatTracker
        vm.setChatForeground(true)
        assertTrue(com.msi.openchat.core.common.ActiveChatTracker.isActivelyViewing(convId))
        pumpMainLooper(8)
        assertEquals("read", msgDao.getMessageById("peer_bg_2")?.status)
    }
}
