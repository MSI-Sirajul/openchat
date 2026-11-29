package com.msi.openchat

import android.content.Context
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.presence.PresenceHelper
import com.msi.openchat.core.ui.AvatarHelper
import com.msi.openchat.data.local.OpenChatDatabase
import com.msi.openchat.data.local.entity.MessageEntity
import com.msi.openchat.data.model.Profile
import com.msi.openchat.feature.chat.ChatFragment
import kotlinx.coroutines.runBlocking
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeletedUserAndChatDeletionTest {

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
        ServiceLocator.sessionManager.clearSession()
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

    @Test
    fun `deleted Profile resolves to OpenChat User with null avatar and unavailable presence`() {
        val deleted = Profile(
            id = "deleted_u1",
            displayName = "Alice Real",
            username = "alice",
            avatarUrl = "https://cdn.example.com/alice.jpg",
            phoneNumber = "+15550199",
            onlineStatus = "online",
            isDeleted = true
        )

        assertEquals(context.getString(R.string.home_openchat_user), deleted.getResolvedName())
        assertNull(deleted.getResolvedAvatar())
        assertNull(deleted.getResolvedPhone())
        assertNull(AvatarHelper.resolveAvatarUrl(deleted))
        assertFalse(PresenceHelper.isUserOnline(deleted))
        assertEquals(context.getString(R.string.common_unavailable), PresenceHelper.formatPresenceStatus(deleted))
    }

    @Test
    fun `ChatFragment hides composer and call buttons and shows unavailable notice for deleted peer`() {
        val currentUid = "chat_viewer_1"
        val deletedPeerId = "deleted_peer_99"
        val convId = "direct_${currentUid}_${deletedPeerId}"

        ServiceLocator.sessionManager.saveSession("tok", "ref", currentUid, "viewer@openchat.app")
        ServiceLocator.onUserLoggedIn(currentUid)
        ServiceLocator.userRepository.cacheProfile(
            Profile(
                id = deletedPeerId,
                displayName = "OpenChat User",
                onlineStatus = "offline",
                isDeleted = true
            )
        )

        val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = controller.get()
        activity.setTheme(R.style.Theme_MyApplication)
        val container = FrameLayout(activity).apply { id = android.R.id.content }
        activity.setContentView(container)

        val chatFragment = ChatFragment.newInstance(
            conversationId = convId,
            contactName = "Old Name",
            contactId = deletedPeerId
        )
        activity.supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, chatFragment)
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()

        val root = chatFragment.requireView()
        assertEquals(
            context.getString(R.string.home_openchat_user),
            root.findViewById<TextView>(R.id.text_chat_contact_name).text.toString()
        )
        assertEquals(
            context.getString(R.string.common_unavailable),
            root.findViewById<TextView>(R.id.text_chat_contact_status).text.toString()
        )
        assertEquals(View.GONE, root.findViewById<View>(R.id.dot_chat_online).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.btn_chat_video_call).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.btn_chat_call).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.layout_input_bar).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.layout_recording_bar).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.layout_ai_smart_replies).visibility)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.layout_deleted_user_notice).visibility)
    }

    @Test
    fun `clear and delete watermarks persist in UserEnvironmentJsonStore and drop stale messages across restarts`() = runBlocking {
        val uid = "watermark_test_uid"
        val convId = "direct_${uid}_peer2"
        OpenChatDatabase.deleteDatabaseForUser(context, uid)

        val db1 = OpenChatDatabase.getInstance(context, uid)
        val envStore1 = db1.userEnvironmentStore()
        val msgDao1 = db1.messageDao()

        msgDao1.insertMessages(
            listOf(
                MessageEntity(
                    id = "m_old_1",
                    conversationId = convId,
                    userId = uid,
                    senderId = uid,
                    content = "Old message 1",
                    timestampMs = 1_000_000L,
                    serverTimestampMs = 1_000_000L
                ),
                MessageEntity(
                    id = "m_old_2",
                    conversationId = convId,
                    userId = uid,
                    senderId = "peer2",
                    content = "Old message 2",
                    timestampMs = 2_000_000L,
                    serverTimestampMs = 2_000_000L
                ),
                MessageEntity(
                    id = "m_new_3",
                    conversationId = convId,
                    userId = uid,
                    senderId = "peer2",
                    content = "New message after clear",
                    timestampMs = 3_000_000L,
                    serverTimestampMs = 3_000_000L
                )
            )
        )

        val clearWatermark = 2_000_000L
        envStore1.setClearedAtMs(convId, clearWatermark)
        msgDao1.deleteMessagesAtOrBefore(convId, clearWatermark)

        val remainingBeforeRestart = msgDao1.getMessagesListForConversation(convId)
        assertEquals(1, remainingBeforeRestart.size)
        assertEquals("m_new_3", remainingBeforeRestart.first().id)

        // Simulate closing DB & recreating instance (restart / re-sync)
        OpenChatDatabase.closeDatabaseForUser(uid)
        val db2 = OpenChatDatabase.getInstance(context, uid)
        val loadedWatermark = db2.userEnvironmentStore().getClearedAtMs(convId)
        assertEquals(clearWatermark, loadedWatermark)

        val remainingAfterRestart = db2.messageDao().getMessagesListForConversation(convId)
        assertEquals(1, remainingAfterRestart.size)
        assertTrue(remainingAfterRestart.none { it.id == "m_old_1" || it.id == "m_old_2" })

        OpenChatDatabase.deleteDatabaseForUser(context, uid)
    }

    @Test
    fun `deleting deleted-user conversation inside ChatFragment returns directly to HomeFragment chat list`() = runBlocking {
        val currentUid = "chat_del_nav_user"
        val deletedPeerId = "deleted_peer_nav_1"
        val convId = "direct_${currentUid}_${deletedPeerId}"

        ServiceLocator.sessionManager.saveSession("tok_nav", "ref_nav", currentUid, "nav@openchat.app")
        ServiceLocator.sessionManager.setPermissionOnboardingCompleted(true)
        ServiceLocator.onUserLoggedIn(currentUid)
        ServiceLocator.userEnvironmentSyncManager.markCompletedOfflineFallback(currentUid)
        ServiceLocator.userRepository.cacheProfile(
            Profile(
                id = deletedPeerId,
                displayName = "OpenChat User",
                onlineStatus = "offline",
                isDeleted = true
            )
        )
        ServiceLocator.database.conversationDao().insertConversation(
            com.msi.openchat.data.local.entity.ConversationEntity(
                id = convId,
                type = "direct",
                participant1Id = currentUid,
                participant2Id = deletedPeerId,
                lastMessageText = "Bye",
                lastMessageAt = "2026-11-28T10:00:00Z"
            )
        )

        val controller = Robolectric.buildActivity(com.example.MainActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()

        // Navigate Home -> Profile -> Chat (nested backstack)
        activity.navigateToProfile(deletedPeerId)
        shadowOf(Looper.getMainLooper()).idle()
        activity.navigateToChat(
            conversationId = convId,
            contactName = context.getString(R.string.home_openchat_user),
            contactId = deletedPeerId
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is ChatFragment
        )
        assertTrue(activity.supportFragmentManager.backStackEntryCount >= 2)

        val chatFrag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as ChatFragment
        val vmProvider = androidx.lifecycle.ViewModelProvider(chatFrag)
        val chatVm = vmProvider[com.msi.openchat.feature.chat.ChatViewModel::class.java]
        chatVm.deleteConversation()

        // Poll IO deletion completion and drain main looper
        repeat(35) {
            shadowOf(Looper.getMainLooper()).idle()
            if (activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is com.msi.openchat.feature.home.HomeFragment) {
                return@repeat
            }
            kotlinx.coroutines.delay(200)
        }
        shadowOf(Looper.getMainLooper()).idle()

        val activeFragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
        val diag = "active=$activeFragment, backStack=${activity.supportFragmentManager.backStackEntryCount}, " +
            "isClearing=${chatVm.uiState.value.isClearing}, isDeleted=${chatVm.uiState.value.isConversationDeleted}, " +
            "err=${chatVm.uiState.value.errorMessage}, fragState=${chatFrag.lifecycle.currentState}, " +
            "viewState=${if (chatFrag.view != null) chatFrag.viewLifecycleOwner.lifecycle.currentState else "NO_VIEW"}"
        try {
            assertTrue("Expected HomeFragment after deleting conversation ($diag)", activeFragment is com.msi.openchat.feature.home.HomeFragment)
            assertEquals(0, activity.supportFragmentManager.backStackEntryCount)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            OpenChatDatabase.deleteDatabaseForUser(context, currentUid)
        }
    }
}
