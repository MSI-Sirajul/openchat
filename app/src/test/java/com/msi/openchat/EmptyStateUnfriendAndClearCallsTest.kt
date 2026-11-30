package com.msi.openchat

import android.content.Context
import android.content.res.Configuration
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.databinding.FragmentCallsBinding
import com.example.databinding.FragmentVideoCallsBinding
import com.example.databinding.ItemUserSearchBinding
import com.google.android.material.button.MaterialButton
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.ui.adapter.RelationshipStatus
import com.msi.openchat.core.ui.adapter.UserSearchAdapter
import com.msi.openchat.data.local.OpenChatDatabase
import com.msi.openchat.data.local.UserEnvironmentSnapshot
import com.msi.openchat.data.local.entity.MessageEntity
import com.msi.openchat.data.model.CallSession
import com.msi.openchat.data.model.Friendship
import com.msi.openchat.data.model.Profile
import com.msi.openchat.feature.chat.ChatFragment
import com.msi.openchat.feature.chat.ChatViewModel
import com.msi.openchat.feature.friends.AddFriendViewModel
import com.msi.openchat.feature.home.CallsTabFragment
import com.msi.openchat.feature.home.HomeViewModel
import com.msi.openchat.feature.home.VideoCallsTabFragment
import com.msi.openchat.feature.profile.ProfileFragment
import com.msi.openchat.feature.profile.ProfileViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EmptyStateUnfriendAndClearCallsTest {

    private lateinit var context: Context
    private val createdUserIds = mutableListOf<String>()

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
        createdUserIds.forEach { uid ->
            try {
                OpenChatDatabase.deleteDatabaseForUser(context, uid)
            } catch (_: Exception) {}
        }
        createdUserIds.clear()
    }

    private fun themedContextForNightMode(nightMode: Int): Context {
        val config = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
        }
        val configContext = context.createConfigurationContext(config)
        return ContextThemeWrapper(configContext, R.style.Theme_MyApplication)
    }

    private suspend fun drainUntil(maxIterations: Int = 80, delayMs: Long = 150L, condition: () -> Boolean) {
        repeat(maxIterations) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            delay(delayMs)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `ChatFragment shows empty state with 4 clickable starter suggestions for new friend and hides after sending suggestion`() = runBlocking {
        val currentUid = "empty_chat_user_1"
        val peerId = "empty_chat_peer_1"
        val convId = "direct_${currentUid}_${peerId}"
        createdUserIds.add(currentUid)
        OpenChatDatabase.deleteDatabaseForUser(context, currentUid)

        ServiceLocator.sessionManager.saveSession("tok_e1", "ref_e1", currentUid, "e1@openchat.app")
        ServiceLocator.onUserLoggedIn(currentUid)
        ServiceLocator.userRepository.cacheProfile(
            Profile(
                id = peerId,
                displayName = "Amina Rahman",
                username = "amina",
                onlineStatus = "online"
            )
        )

        val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = controller.get()
        activity.setTheme(R.style.Theme_MyApplication)
        activity.setContentView(FrameLayout(activity).apply { id = android.R.id.content })

        val chatFragment = ChatFragment.newInstance(
            conversationId = convId,
            contactName = "Amina Rahman",
            contactId = peerId
        )
        activity.supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, chatFragment)
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()

        val root = chatFragment.requireView()
        val emptyState = root.findViewById<View>(R.id.layout_chat_empty_state)
        val emptyTitle = root.findViewById<TextView>(R.id.text_chat_empty_title)
        val suggestion1 = root.findViewById<MaterialButton>(R.id.btn_chat_suggestion_1)
        val suggestion2 = root.findViewById<MaterialButton>(R.id.btn_chat_suggestion_2)
        val suggestion3 = root.findViewById<MaterialButton>(R.id.btn_chat_suggestion_3)
        val suggestion4 = root.findViewById<MaterialButton>(R.id.btn_chat_suggestion_4)

        assertEquals(View.VISIBLE, emptyState.visibility)
        assertTrue(emptyTitle.text.toString().contains("Amina Rahman"))
        val minTouchPx = (48 * context.resources.displayMetrics.density).toInt()
        listOf(suggestion1, suggestion2, suggestion3, suggestion4).forEach { btn ->
            assertEquals(View.VISIBLE, btn.visibility)
            assertTrue(btn.isClickable)
            assertTrue(btn.text.toString().isNotBlank())
            assertTrue(btn.minHeight >= minTouchPx)
        }

        val chatVm = ViewModelProvider(chatFragment)[ChatViewModel::class.java]
        val expectedSuggestionText = suggestion1.text.toString()
        suggestion1.performClick()

        drainUntil { chatVm.uiState.value.messages.any { it.content == expectedSuggestionText } }
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(chatVm.uiState.value.messages.any { it.content == expectedSuggestionText })
        assertEquals(View.GONE, emptyState.visibility)

        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `ChatFragment shows empty state after clearing chat and stays hidden for deleted contacts`() = runBlocking {
        val currentUid = "empty_clear_user_1"
        val peerId = "empty_clear_peer_1"
        val convId = "direct_${currentUid}_${peerId}"
        createdUserIds.add(currentUid)
        OpenChatDatabase.deleteDatabaseForUser(context, currentUid)

        ServiceLocator.sessionManager.saveSession("tok_e2", "ref_e2", currentUid, "e2@openchat.app")
        ServiceLocator.onUserLoggedIn(currentUid)
        ServiceLocator.userRepository.cacheProfile(
            Profile(
                id = peerId,
                displayName = "Karim Hasan",
                username = "karim",
                onlineStatus = "online"
            )
        )
        ServiceLocator.database.messageDao().insertMessage(
            MessageEntity(
                id = "msg_before_clear_1",
                conversationId = convId,
                userId = currentUid,
                senderId = peerId,
                content = "Previous chat message",
                timestampMs = 1_000_000L,
                serverTimestampMs = 1_000_000L
            )
        )

        val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = controller.get()
        activity.setTheme(R.style.Theme_MyApplication)
        activity.setContentView(FrameLayout(activity).apply { id = android.R.id.content })

        val chatFragment = ChatFragment.newInstance(
            conversationId = convId,
            contactName = "Karim Hasan",
            contactId = peerId
        )
        activity.supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, chatFragment)
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()

        val emptyState = chatFragment.requireView().findViewById<View>(R.id.layout_chat_empty_state)
        assertEquals(View.GONE, emptyState.visibility)

        val chatVm = ViewModelProvider(chatFragment)[ChatViewModel::class.java]
        chatVm.clearConversation()

        drainUntil { !chatVm.uiState.value.isClearing && chatVm.uiState.value.messages.isEmpty() }
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(chatVm.uiState.value.messages.isEmpty())
        assertEquals(View.VISIBLE, emptyState.visibility)

        // Deleted contact with 0 messages must NOT show starter suggestion empty state
        val deletedPeerId = "deleted_empty_peer"
        ServiceLocator.userRepository.cacheProfile(
            Profile(
                id = deletedPeerId,
                displayName = "OpenChat User",
                isDeleted = true
            )
        )
        val deletedChatFragment = ChatFragment.newInstance(
            conversationId = "direct_${currentUid}_${deletedPeerId}",
            contactName = "OpenChat User",
            contactId = deletedPeerId
        )
        activity.supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, deletedChatFragment)
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()

        val deletedRoot = deletedChatFragment.requireView()
        assertEquals(View.GONE, deletedRoot.findViewById<View>(R.id.layout_chat_empty_state).visibility)
        assertEquals(View.VISIBLE, deletedRoot.findViewById<View>(R.id.layout_deleted_user_notice).visibility)

        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `unfriending from ProfileFragment removes friend from Friends tab and restores them to Add Friend list`() = runBlocking {
        val currentUid = "unfriend_me_1"
        val friendUid = "unfriend_target_1"
        val otherUserUid = "other_nonfriend_1"
        createdUserIds.add(currentUid)
        OpenChatDatabase.deleteDatabaseForUser(context, currentUid)

        val friendProfile = Profile(
            id = friendUid,
            displayName = "Nadia Islam",
            username = "nadia",
            email = "nadia@openchat.app",
            onlineStatus = "online"
        )
        val otherProfile = Profile(
            id = otherUserUid,
            displayName = "Zahin Chowdhury",
            username = "zahin",
            email = "zahin@openchat.app",
            onlineStatus = "offline"
        )

        ServiceLocator.sessionManager.saveSession("tok_uf", "ref_uf", currentUid, "me@openchat.app")
        ServiceLocator.onUserLoggedIn(currentUid)
        ServiceLocator.userEnvironmentSyncManager.markCompletedOfflineFallback(currentUid)
        ServiceLocator.userRepository.cacheProfile(friendProfile)
        ServiceLocator.userRepository.cacheProfile(otherProfile)

        val db = OpenChatDatabase.getInstance(context, currentUid)
        db.userEnvironmentStore().saveSnapshot(
            UserEnvironmentSnapshot(
                userId = currentUid,
                syncedAtMs = System.currentTimeMillis(),
                peerProfiles = mapOf(
                    friendUid to friendProfile,
                    otherUserUid to otherProfile
                ),
                friends = listOf(
                    Friendship(
                        id = "f_${currentUid}_${friendUid}",
                        user1Id = currentUid,
                        user2Id = friendUid,
                        friendProfile = friendProfile
                    )
                ),
                environmentReady = true
            )
        )

        val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = controller.get()
        activity.setTheme(R.style.Theme_MyApplication)
        activity.setContentView(FrameLayout(activity).apply { id = android.R.id.content })

        val homeVm = ViewModelProvider(activity)[HomeViewModel::class.java]
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, homeVm.uiState.value.friends.size)

        val profileFragment = ProfileFragment.newInstance(friendUid)
        activity.supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, profileFragment)
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()

        val root = profileFragment.requireView()
        val btnUnfriend = root.findViewById<MaterialButton>(R.id.btnProfileUnfriend)
        val btnAddFriend = root.findViewById<MaterialButton>(R.id.btnProfileAddFriend)

        assertEquals(View.VISIBLE, btnUnfriend.visibility)
        assertEquals(View.GONE, btnAddFriend.visibility)

        val profileVm = ViewModelProvider(profileFragment)[ProfileViewModel::class.java]
        profileVm.unfriendUser()

        drainUntil { !profileVm.uiState.value.isFriendActionInProgress && !profileVm.uiState.value.isFriend }
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(profileVm.uiState.value.isFriend)
        assertEquals(View.GONE, btnUnfriend.visibility)
        assertEquals(View.VISIBLE, btnAddFriend.visibility)
        assertEquals(context.getString(R.string.profile_action_add_friend), btnAddFriend.text.toString())

        // HomeViewModel Friends tab list should immediately exclude the unfriended user
        drainUntil { homeVm.uiState.value.friends.isEmpty() }
        assertTrue(homeVm.uiState.value.friends.none { it.user2Id == friendUid || it.friendProfile?.id == friendUid })

        // Add Friend directory ("searchNonFriendUsers") should now include the unfriended user as NONE (Add)
        val searchRes = ServiceLocator.friendsRepository.searchNonFriendUsers("")
        assertTrue(searchRes is Resource.Success)
        val items = (searchRes as Resource.Success).data
        val unfriendedItem = items.firstOrNull { it.profile.id == friendUid }
        assertNotNull("Expected unfriended user to appear in Add Friend directory", unfriendedItem)
        assertEquals(RelationshipStatus.NONE, unfriendedItem!!.status)

        // Verify AddFriendViewModel & UserSearchAdapter expose the "Add" button for the unfriended user
        val addFriendVm = AddFriendViewModel()
        drainUntil { !addFriendVm.uiState.value.isSearching && addFriendVm.uiState.value.searchResults.isNotEmpty() }
        val vmItem = addFriendVm.uiState.value.searchResults.firstOrNull { it.profile.id == friendUid }
        assertNotNull(vmItem)
        assertEquals(RelationshipStatus.NONE, vmItem!!.status)

        val searchAdapter = UserSearchAdapter {}
        val holder = searchAdapter.onCreateViewHolder(FrameLayout(themedContextForNightMode(Configuration.UI_MODE_NIGHT_NO)), 0)
        holder.bind(vmItem)
        val itemBinding = ItemUserSearchBinding.bind(holder.itemView)
        assertTrue(itemBinding.btnActionFriend.isEnabled)
        assertEquals(context.getString(R.string.friends_status_add), itemBinding.btnActionFriend.text.toString())

        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `clear call list FABs anchor bottom-left in light and dark modes and clear audio vs video independently with persistence`() = runBlocking {
        // 1. Layout verification in light & dark modes
        listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES).forEach { mode ->
            val ctx = themedContextForNightMode(mode)
            val inflater = LayoutInflater.from(ctx)

            val callsBinding = FragmentCallsBinding.inflate(inflater)
            val callsFabLp = callsBinding.fabClearCalls.layoutParams as CoordinatorLayout.LayoutParams
            assertEquals(Gravity.BOTTOM or Gravity.START, callsFabLp.gravity)
            assertEquals(View.GONE, callsBinding.fabClearCalls.visibility)
            assertEquals(ctx.getString(R.string.calls_clear_list_cd), callsBinding.fabClearCalls.contentDescription.toString())

            val videoBinding = FragmentVideoCallsBinding.inflate(inflater)
            val videoFabLp = videoBinding.fabClearVideoCalls.layoutParams as CoordinatorLayout.LayoutParams
            assertEquals(Gravity.BOTTOM or Gravity.START, videoFabLp.gravity)
            assertEquals(View.GONE, videoBinding.fabClearVideoCalls.visibility)
            assertEquals(ctx.getString(R.string.video_calls_clear_list_cd), videoBinding.fabClearVideoCalls.contentDescription.toString())
        }

        // 2. Fragment + ViewModel + persistence behavior
        val currentUid = "clear_calls_user_1"
        val peerUid = "clear_calls_peer_1"
        createdUserIds.add(currentUid)
        OpenChatDatabase.deleteDatabaseForUser(context, currentUid)

        val peerProfile = Profile(id = peerUid, displayName = "Tariq Aziz", onlineStatus = "online")
        ServiceLocator.sessionManager.saveSession("tok_cc", "ref_cc", currentUid, "cc@openchat.app")
        ServiceLocator.onUserLoggedIn(currentUid)
        ServiceLocator.userEnvironmentSyncManager.markCompletedOfflineFallback(currentUid)
        ServiceLocator.userRepository.cacheProfile(peerProfile)

        val t1Iso = Instant.ofEpochMilli(1_700_000_000_000L).toString()
        val t2Iso = Instant.ofEpochMilli(1_700_000_010_000L).toString()
        val audioCall = CallSession(
            id = "aud_call_1",
            callerId = currentUid,
            receiverId = peerUid,
            callType = "audio",
            status = "ended",
            startedAt = t1Iso,
            createdAt = t1Iso,
            durationSeconds = 30,
            receiverProfile = peerProfile
        )
        val videoCall = CallSession(
            id = "vid_call_1",
            callerId = peerUid,
            receiverId = currentUid,
            callType = "video",
            status = "ended",
            startedAt = t2Iso,
            createdAt = t2Iso,
            durationSeconds = 45,
            callerProfile = peerProfile
        )

        val db1 = OpenChatDatabase.getInstance(context, currentUid)
        db1.userEnvironmentStore().saveSnapshot(
            UserEnvironmentSnapshot(
                userId = currentUid,
                syncedAtMs = System.currentTimeMillis(),
                callHistory = listOf(audioCall, videoCall),
                environmentReady = true
            )
        )

        val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = controller.get()
        activity.setTheme(R.style.Theme_MyApplication)
        activity.setContentView(FrameLayout(activity).apply { id = android.R.id.content })

        val homeVm = ViewModelProvider(activity)[HomeViewModel::class.java]
        shadowOf(Looper.getMainLooper()).idle()

        val callsFragment = CallsTabFragment()
        activity.supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, callsFragment)
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(View.VISIBLE, callsFragment.requireView().findViewById<View>(R.id.fabClearCalls).visibility)
        assertEquals(View.GONE, callsFragment.requireView().findViewById<View>(R.id.layoutEmptyCallsContainer).visibility)

        val videoCallsFragment = VideoCallsTabFragment()
        activity.supportFragmentManager.beginTransaction()
            .add(android.R.id.content, videoCallsFragment)
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(View.VISIBLE, videoCallsFragment.requireView().findViewById<View>(R.id.fabClearVideoCalls).visibility)
        assertEquals(View.GONE, videoCallsFragment.requireView().findViewById<View>(R.id.layoutEmptyVideoCallsContainer).visibility)

        // Clear ONLY audio calls -> audio FAB hides & empty state shows, video call stays visible
        homeVm.clearAudioCallHistory()
        drainUntil { homeVm.uiState.value.callHistory.none { it.callType != "video" && !it.id.startsWith("vid_") } }
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(View.GONE, callsFragment.requireView().findViewById<View>(R.id.fabClearCalls).visibility)
        assertEquals(View.VISIBLE, callsFragment.requireView().findViewById<View>(R.id.layoutEmptyCallsContainer).visibility)
        assertEquals(View.VISIBLE, videoCallsFragment.requireView().findViewById<View>(R.id.fabClearVideoCalls).visibility)

        // Clear video calls -> video FAB hides & empty state shows
        homeVm.clearVideoCallHistory()
        drainUntil { homeVm.uiState.value.callHistory.isEmpty() }
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(View.GONE, videoCallsFragment.requireView().findViewById<View>(R.id.fabClearVideoCalls).visibility)
        assertEquals(View.VISIBLE, videoCallsFragment.requireView().findViewById<View>(R.id.layoutEmptyVideoCallsContainer).visibility)

        // Verify watermarks persist across DB reopen and filter stale calls while allowing newer future calls
        OpenChatDatabase.closeDatabaseForUser(currentUid)
        val db2 = OpenChatDatabase.getInstance(context, currentUid)
        val envStore2 = db2.userEnvironmentStore()
        assertTrue(envStore2.getAudioCallsClearedAtMs() > 0L)
        assertTrue(envStore2.getVideoCallsClearedAtMs() > 0L)

        val futureIso = Instant.ofEpochMilli(System.currentTimeMillis() + 60_000L).toString()
        val futureAudioCall = audioCall.copy(id = "aud_call_future", startedAt = futureIso, createdAt = futureIso)
        envStore2.saveSnapshot(
            UserEnvironmentSnapshot(
                userId = currentUid,
                callHistory = listOf(audioCall, videoCall, futureAudioCall),
                environmentReady = true
            )
        )
        val reloadedCalls = envStore2.getCachedSnapshot()?.callHistory.orEmpty()
        assertEquals(1, reloadedCalls.size)
        assertEquals("aud_call_future", reloadedCalls.first().id)

        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }
}
