package com.msi.openchat

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.google.android.material.slider.Slider
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.core.ui.adapter.ChatMessageAdapter
import com.msi.openchat.data.local.OpenChatDatabase
import com.msi.openchat.data.local.entity.MessageEntity
import com.msi.openchat.data.model.Message
import com.msi.openchat.feature.chat.ChatFragment
import com.msi.openchat.feature.chat.ChatViewModel
import com.msi.openchat.feature.settings.SettingsFragment
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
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
    }
}
