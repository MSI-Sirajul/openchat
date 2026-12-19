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
import com.msi.openchat.feature.settings.CustomizeThemeActivity
import com.msi.openchat.feature.settings.PreviewMode
import com.msi.openchat.feature.settings.SettingsFragment
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        ServiceLocator.themeRuntime.resetAll()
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
    fun `CustomizeThemeActivity and SessionManager persist and apply custom bubble corner radius and size in light and dark mode`() {
        val session = ServiceLocator.sessionManager

        val controller = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
        val activity = controller.get()
        try {
            pumpMainLooper(6)

            val chipGroup = activity.findViewById<com.google.android.material.chip.ChipGroup>(R.id.chip_group_theme_categories)
            chipGroup.getChildAt(com.msi.openchat.core.theme.ThemeCategory.BUBBLES.ordinal).performClick()
            pumpMainLooper(6)

            val sectionContainer = activity.findViewById<LinearLayout>(R.id.layout_theme_section_content)
            val sliders = mutableListOf<Slider>()
            fun collectSliders(group: android.view.ViewGroup) {
                for (i in 0 until group.childCount) {
                    val child = group.getChildAt(i)
                    if (child is Slider) sliders.add(child)
                    else if (child is android.view.ViewGroup) collectSliders(child)
                }
            }
            collectSliders(sectionContainer)
            assertTrue("Expected bubble sliders in CustomizeThemeActivity BUBBLES section", sliders.size >= 3)

            val applyBtn = activity.findViewById<View>(R.id.btn_apply_theme)
            val resetSectionBtn = activity.findViewById<View>(R.id.btn_reset_section_theme)

            // Update preferences via SessionManager & verify ThemeRuntime synchronizes cleanly
            session.setBubbleCornerRadiusDp(24f)
            session.setBubbleSizeScale(1.25f)
            pumpMainLooper(6)

            assertEquals(24f, ServiceLocator.themeRuntime.config.value.bubbles.cornerRadiusDp, 0.01f)
            assertEquals(1.25f, ServiceLocator.themeRuntime.config.value.bubbles.sizeScale, 0.01f)

            // Verify ChatMessageAdapter applies custom radius and text size cleanly in dark mode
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

            // Section reset + Apply restores bubble defaults
            resetSectionBtn.performClick()
            pumpMainLooper(4)
            val resetDialog = org.robolectric.shadows.ShadowAlertDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            resetDialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            pumpMainLooper(4)
            applyBtn.performClick()
            pumpMainLooper(6)

            assertEquals(SessionManager.DEFAULT_BUBBLE_CORNER_RADIUS_DP, session.getBubbleCornerRadiusDp(), 0.01f)
            assertEquals(SessionManager.DEFAULT_BUBBLE_SIZE_SCALE, session.getBubbleSizeScale(), 0.01f)
            assertEquals(SessionManager.DEFAULT_BUBBLE_TRANSPARENCY_PERCENT, session.getBubbleTransparencyPercent(), 0.01f)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `bubble transparency persists and updates preview plus bubble background alpha while keeping message text opaque`() {
        val session = ServiceLocator.sessionManager

        val controller = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
        val activity = controller.get()
        try {
            pumpMainLooper(6)

            val chipGroup = activity.findViewById<com.google.android.material.chip.ChipGroup>(R.id.chip_group_theme_categories)
            chipGroup.getChildAt(com.msi.openchat.core.theme.ThemeCategory.BUBBLES.ordinal).performClick()
            pumpMainLooper(6)

            val sectionContainer = activity.findViewById<LinearLayout>(R.id.layout_theme_section_content)
            val applyBtn = activity.findViewById<View>(R.id.btn_apply_theme)

            // Collect transparency slider (3rd slider in BUBBLES: cornerRadius, sizeScale, transparency)
            val sliders = mutableListOf<Slider>()
            fun collectSliders(group: android.view.ViewGroup) {
                for (i in 0 until group.childCount) {
                    val child = group.getChildAt(i)
                    if (child is Slider) sliders.add(child)
                    else if (child is android.view.ViewGroup) collectSliders(child)
                }
            }
            collectSliders(sectionContainer)
            val transparencySlider = sliders[2]
            assertEquals(0f, transparencySlider.value, 0.01f)

            // Move bubble transparency to 60% via CustomizeThemeViewModel draft and verify in-dialog preview updates live
            val vm = androidx.lifecycle.ViewModelProvider(activity)[com.msi.openchat.feature.settings.CustomizeThemeViewModel::class.java]
            vm.setBubbleTransparency(60f)
            pumpMainLooper(6)

            val expectedAlpha = AppBackgroundManager.computeBubbleBackgroundAlpha(60f)
            val outgoingSwatch = sectionContainer.findViewWithTag<View>("swatch_token:bubbles.outgoingBgColor")
            assertNotNull(outgoingSwatch)
            (outgoingSwatch.parent as View).performClick()
            pumpMainLooper(4)
            val colorDialog = org.robolectric.shadows.ShadowAlertDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            val previewOutgoing = colorDialog.findViewById<TextView>(R.id.preview_bubble_outgoing)!!
            val previewBg = previewOutgoing.background as GradientDrawable
            assertEquals(expectedAlpha, previewBg.color?.defaultColor?.let { Color.alpha(it) })
            assertEquals(1.0f, previewOutgoing.alpha, 0.01f)
            colorDialog.dismiss()
            pumpMainLooper(2)

            // Apply and verify SessionManager + ChatMessageAdapter match
            applyBtn.performClick()
            pumpMainLooper(6)
            assertEquals(60f, session.getBubbleTransparencyPercent(), 0.01f)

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
            vm.resetAll()
            pumpMainLooper(6)
            assertEquals(0f, session.getBubbleTransparencyPercent(), 0.01f)
            assertEquals(255, AppBackgroundManager.computeBubbleBackgroundAlpha(session.getBubbleTransparencyPercent()))
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `CustomizeThemeActivity wallpaper presets, solid colors, custom image, and Home toggle persist and render in Chat and Home`() = runBlocking {
        val session = ServiceLocator.sessionManager
        val uid = "bg_test_user_1"
        val peerId = "bg_test_peer_2"
        val convId = "direct_${peerId}_${uid}"
        session.saveSession("tok_bg", "ref_bg", uid, "bg@openchat.app")
        ServiceLocator.onUserLoggedIn(uid)

        val studioController = Robolectric.buildActivity(CustomizeThemeActivity::class.java).setup()
        val studioActivity = studioController.get()
        try {
            pumpMainLooper(6)

            val sectionContainer = studioActivity.findViewById<LinearLayout>(R.id.layout_theme_section_content)
            val applyBtn = studioActivity.findViewById<View>(R.id.btn_apply_theme)
            val vm = androidx.lifecycle.ViewModelProvider(studioActivity)[com.msi.openchat.feature.settings.CustomizeThemeViewModel::class.java]

            assertEquals(AppBackgroundConfig.TYPE_DEFAULT, vm.draftConfig.value.global.wallpaper.type)
            assertTrue(vm.draftConfig.value.global.wallpaper.applyToHome)

            // Verify gradient presets are removed and ONLY Solid Color, Color Importer, and Image Importer are shown
            assertNull(sectionContainer.findViewWithTag<View>("swatch_preset:ocean"))
            val colorImporterBtn = sectionContainer.findViewWithTag<View>("btn_wallpaper_color_importer")
            val imageImporterBtn = sectionContainer.findViewWithTag<View>("btn_wallpaper_image_importer")
            assertNotNull(colorImporterBtn)
            assertNotNull(imageImporterBtn)

            // Verify Color Importer opens dialog cleanly
            colorImporterBtn.performClick()
            pumpMainLooper(3)
            val importerDialog = org.robolectric.shadows.ShadowAlertDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            assertNotNull(importerDialog.findViewById<View>(R.id.et_color_hex))
            importerDialog.dismiss()
            pumpMainLooper(2)

            // Click solid color swatch ("#DCEBFB") inside Home section and Apply
            val solidCard = sectionContainer.findViewWithTag<View>("swatch_solid:#DCEBFB")
            assertNotNull(solidCard)
            (solidCard.parent as View).performClick()
            pumpMainLooper(4)
            assertEquals(AppBackgroundConfig.TYPE_SOLID, vm.draftConfig.value.global.wallpaper.type)
            assertEquals("#DCEBFB", vm.draftConfig.value.global.wallpaper.value)

            applyBtn.performClick()
            pumpMainLooper(6)
            assertEquals(AppBackgroundConfig.TYPE_SOLID, session.getAppBackgroundConfig().type)
            assertEquals("#DCEBFB", session.getAppBackgroundConfig().value)

            // Save custom image from temp URI via AppBackgroundManager and verify in-dialog preview + Apply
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

            vm.setGlobalWallpaperOption(AppBackgroundConfig.TYPE_IMAGE, savedPath)
            vm.setGlobalWallpaperOpacity(45f)
            vm.applyTheme()
            pumpMainLooper(6)
            assertEquals(45f, session.getAppBackgroundConfig().opacityPercent, 0.01f)

            val homeBgSwatch = sectionContainer.findViewWithTag<View>("swatch_token:global.backgroundColor")
            assertNotNull(homeBgSwatch)
            (homeBgSwatch.parent as View).performClick()
            pumpMainLooper(4)
            val homeColorDialog = org.robolectric.shadows.ShadowAlertDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            val dialogPreviewBg = homeColorDialog.findViewById<ImageView>(R.id.img_preview_home_bg)!!
            assertEquals(View.VISIBLE, dialogPreviewBg.visibility)
            assertEquals(0.45f, dialogPreviewBg.alpha, 0.01f)
            homeColorDialog.dismiss()
            pumpMainLooper(2)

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

                vm.setApplyWallpaperToHome(false)
                vm.applyTheme()
                pumpMainLooper(6)
                assertFalse(session.getAppBackgroundConfig().applyToHome)
                com.msi.openchat.core.ui.AppBackgroundManager.applyBackground(
                    imageView = homeBgView,
                    scrimView = homeFragment.requireView().findViewById(R.id.view_home_background_scrim),
                    config = session.getAppBackgroundConfig(),
                    isDark = false,
                    forHome = true
                )
                assertEquals(View.GONE, homeBgView.visibility)
            } finally {
                homeController.pause().stop().destroy()
            }

            // Reset restores default background, resets opacity to 100%, and cleans up saved file
            vm.resetAll()
            pumpMainLooper(6)
            assertEquals(AppBackgroundConfig.TYPE_DEFAULT, session.getAppBackgroundConfig().type)
            assertEquals(100f, session.getAppBackgroundConfig().opacityPercent, 0.01f)
            assertEquals(AppBackgroundConfig.TYPE_DEFAULT, vm.draftConfig.value.global.wallpaper.type)
            assertFalse(File(savedPath).exists())
        } finally {
            studioController.pause().stop().destroy()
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

            // Timestamp row sits below bubble row inside their shared message column
            val bubbleRow = bubbleContainer.parent as android.widget.FrameLayout
            val messageColumn = bubbleRow.parent as LinearLayout
            val bubbleIndex = messageColumn.indexOfChild(bubbleRow)
            val metaIndex = messageColumn.indexOfChild(metaContainer)
            assertTrue("Expected meta row below bubble container", bubbleIndex >= 0 && metaIndex > bubbleIndex)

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

    @Test
    fun `friend chat renders formatted Markdown previews and fenced code blocks for both incoming and outgoing messages`() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val adapter = ChatMessageAdapter(
            currentUserId = "me_1",
            isDark = false,
            onPlayVoice = {},
            onResolveUrl = { _, _ -> }
        )
        adapter.submitList(
            listOf(
                Message(
                    id = "fc_md_1",
                    conversationId = "c_md",
                    senderId = "me_1",
                    type = "text",
                    content = "Check **this fix** right now",
                    createdAt = Instant.now().toString()
                ),
                Message(
                    id = "fc_md_2",
                    conversationId = "c_md",
                    senderId = "friend_2",
                    type = "text",
                    content = "Try this:\n\n```kotlin\nfun ok() = true\n```",
                    createdAt = Instant.now().toString()
                )
            )
        )
        pumpMainLooper(4)

        val parent = LinearLayout(context)
        val outHolder = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(outHolder, 0)
        val outBody = outHolder.itemView.findViewById<TextView>(R.id.textMessageBody)
        assertEquals(View.VISIBLE, outBody.visibility)
        assertFalse("Raw markdown ** should be formatted away", outBody.text.toString().contains("**"))
        assertTrue(outBody.text.toString().contains("this fix"))

        val inHolder = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(inHolder, 1)
        val segHost = inHolder.itemView.findViewById<android.view.ViewGroup>(R.id.layoutMarkdownSegments)
        assertEquals(View.VISIBLE, segHost.visibility)
        val codeCard = segHost.findViewById<View>(R.id.layout_ai_code_block)
        assertNotNull("Friend chat should render fenced code block card", codeCard)
        val codeBody = codeCard.findViewById<TextView>(R.id.text_ai_code_body)
        assertEquals("fun ok() = true", codeBody.text.toString())
    }
}
