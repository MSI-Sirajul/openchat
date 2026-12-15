package com.msi.openchat

import android.content.Context
import android.content.res.Configuration
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.activityViewModels
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.databinding.FragmentCallsBinding
import com.example.databinding.FragmentChatsBinding
import com.example.databinding.FragmentFriendsBinding
import com.example.databinding.FragmentHomeBinding
import com.example.databinding.FragmentSettingsBinding
import com.example.databinding.FragmentVideoCallsBinding
import com.example.databinding.ItemChatConversationBinding
import com.example.databinding.ItemContactActivityBinding
import com.example.databinding.ItemFriendBinding
import com.google.android.material.navigation.NavigationBarView
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.ui.adapter.CallHistoryAdapter
import com.msi.openchat.core.ui.adapter.ConversationAdapter
import com.msi.openchat.core.ui.adapter.FriendAdapter
import com.msi.openchat.data.model.CallSession
import com.msi.openchat.data.model.Conversation
import com.msi.openchat.data.model.Friendship
import com.msi.openchat.data.model.Profile
import com.msi.openchat.feature.home.HomeFragment
import com.msi.openchat.feature.home.HomeViewModel
import com.msi.openchat.feature.settings.CustomizeThemeViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
class HomeUiIntegrationTest {

    private fun themedContextForNightMode(nightMode: Int): Context {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val config = Configuration(base.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
        }
        val configContext = base.createConfigurationContext(config)
        return ContextThemeWrapper(configContext, R.style.Theme_MyApplication)
    }

    @Test
    fun testHomeAndTabLayoutsInflateInLightAndDarkModesWithSyncedToolbarAndAvatars() {
        val lightCtx = themedContextForNightMode(Configuration.UI_MODE_NIGHT_NO)
        val darkCtx = themedContextForNightMode(Configuration.UI_MODE_NIGHT_YES)

        // Verify distinct light vs dark palette resolution
        assertNotEquals(
            ContextCompat.getColor(lightCtx, R.color.oc_surface),
            ContextCompat.getColor(darkCtx, R.color.oc_surface)
        )
        assertNotEquals(
            ContextCompat.getColor(lightCtx, R.color.oc_text_primary),
            ContextCompat.getColor(darkCtx, R.color.oc_text_primary)
        )
        assertNotEquals(
            ContextCompat.getColor(lightCtx, R.color.oc_toolbar_start),
            ContextCompat.getColor(darkCtx, R.color.oc_toolbar_start)
        )

        // Title bar start/end colors AND Bottom Navigation Bar background must match identically in Light & Dark
        assertEquals(
            ContextCompat.getColor(lightCtx, R.color.oc_toolbar_start),
            ContextCompat.getColor(lightCtx, R.color.oc_toolbar_end)
        )
        assertEquals(
            ContextCompat.getColor(lightCtx, R.color.oc_toolbar_start),
            ContextCompat.getColor(lightCtx, R.color.oc_bottom_nav_bg)
        )
        assertEquals(
            ContextCompat.getColor(darkCtx, R.color.oc_toolbar_start),
            ContextCompat.getColor(darkCtx, R.color.oc_toolbar_end)
        )
        assertEquals(
            ContextCompat.getColor(darkCtx, R.color.oc_toolbar_start),
            ContextCompat.getColor(darkCtx, R.color.oc_bottom_nav_bg)
        )

        listOf(lightCtx, darkCtx).forEach { ctx ->
            val inflater = LayoutInflater.from(ctx)

            assertNotNull(ContextCompat.getDrawable(ctx, R.drawable.ic_default_avatar))
            assertNotNull(ContextCompat.getDrawable(ctx, R.drawable.ic_toolbar_avatar_placeholder))

            val home = FragmentHomeBinding.inflate(inflater)
            assertNotNull(home.homeRoot)
            assertNotNull(home.homeToolbar)
            assertNotNull(home.layoutHomeToolbarNormal)
            assertNotNull(home.layoutHomeToolbarSelection)
            assertNotNull(home.layoutSearchBox)
            assertEquals(android.graphics.Color.TRANSPARENT, (home.layoutSearchBox.background as? android.graphics.drawable.ColorDrawable)?.color)
            assertEquals(0f, home.layoutSearchBox.elevation, 0.01f)
            assertEquals(View.VISIBLE, home.layoutSearchBox.visibility)
            assertNotNull(home.etSearchFilter)
            val bgLp = home.imgHomeBackground.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
            assertEquals(androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID, bgLp.topToTop)
            assertEquals(androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID, bgLp.bottomToBottom)
            assertEquals(androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID, bgLp.startToStart)
            assertEquals(androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID, bgLp.endToEnd)
            assertNotNull(home.btnHomeOverflow)
            assertNotNull(home.imgHomeOverflowIcon)
            assertNotNull(home.homePager)
            assertNotNull(home.homeBottomNavigation)
            assertEquals(NavigationBarView.LABEL_VISIBILITY_LABELED, home.homeBottomNavigation.labelVisibilityMode)

            val settings = FragmentSettingsBinding.inflate(inflater)
            assertNotNull(settings.cardCustomizeTheme)
            assertNotNull(settings.textCustomizeThemeSummary)
            assertNotNull(settings.imgCustomizeThemeIcon)
            assertNotNull(settings.imgCustomizeThemeArrow)
            assertEquals(0, ctx.resources.getIdentifier("switch_show_nav_labels", "id", ctx.packageName))
            assertEquals(0, ctx.resources.getIdentifier("card_show_nav_labels", "id", ctx.packageName))

            val chats = FragmentChatsBinding.inflate(inflater)
            assertNotNull(chats.swipeRefreshChats)
            assertNotNull(chats.chatRecyclerView)
            assertNotNull(chats.layoutEmptyChatsContainer)
            assertNotNull(chats.btnFloatingAi)
            assertNotNull(chats.lottieFloatingAi)
            assertNotNull(chats.fabNewMessage)

            val calls = FragmentCallsBinding.inflate(inflater)
            assertNotNull(calls.swipeRefreshCalls)
            assertNotNull(calls.callRecyclerView)
            assertNotNull(calls.layoutEmptyCallsContainer)
            assertNotNull(calls.fabAddCall)

            val friends = FragmentFriendsBinding.inflate(inflater)
            assertNotNull(friends.swipeRefreshFriends)
            assertNotNull(friends.friendRecyclerView)
            assertNotNull(friends.layoutEmptyFriendsContainer)
            assertNotNull(friends.fabAddFriend)

            val videoCalls = FragmentVideoCallsBinding.inflate(inflater)
            assertNotNull(videoCalls.swipeRefreshVideoCalls)
            assertNotNull(videoCalls.videoCallRecyclerView)
            assertNotNull(videoCalls.layoutEmptyVideoCallsContainer)
            assertNotNull(videoCalls.fabStartVideoCall)

            val convItem = ItemChatConversationBinding.inflate(inflater)
            assertNotNull(convItem.chatTitle)
            assertNotNull(convItem.chatLastMessage)
            assertNotNull(convItem.chatUnreadBadge)

            val activityItem = ItemContactActivityBinding.inflate(inflater)
            assertNotNull(activityItem.activityTitle)
            assertNotNull(activityItem.activitySubtitle)
            assertNotNull(activityItem.activityAction)

            val friendItem = ItemFriendBinding.inflate(inflater)
            assertNotNull(friendItem.friendName)
            assertNotNull(friendItem.friendPresence)
            assertNotNull(friendItem.friendChatButton)
        }
    }

    @Test
    fun testTabMappingHelpersCoverAllFourTabs() {
        assertEquals(0, HomeFragment.tabIndexForMenu(R.id.nav_chats))
        assertEquals(1, HomeFragment.tabIndexForMenu(R.id.nav_calls))
        assertEquals(2, HomeFragment.tabIndexForMenu(R.id.nav_video_calls))
        assertEquals(3, HomeFragment.tabIndexForMenu(R.id.nav_friends))

        assertEquals(R.id.nav_chats, HomeFragment.menuIdForTab(0))
        assertEquals(R.id.nav_calls, HomeFragment.menuIdForTab(1))
        assertEquals(R.id.nav_video_calls, HomeFragment.menuIdForTab(2))
        assertEquals(R.id.nav_friends, HomeFragment.menuIdForTab(3))
    }

    @Test
    fun testAdaptersBindRedesignedRowsAndClickCallbacks() {
        val ctx = themedContextForNightMode(Configuration.UI_MODE_NIGHT_NO)
        val parent = FrameLayout(ctx)

        // 1. ConversationAdapter
        var clickedConvId: String? = null
        val convAdapter = ConversationAdapter(onConversationClick = { clickedConvId = it.id })
        val convHolder = convAdapter.onCreateViewHolder(parent, 0)
        convHolder.bind(
            Conversation(
                id = "conv-99",
                participant1Id = "u1",
                participant2Id = "u2",
                lastMessageText = "See you at 5!",
                unreadCount = 3,
                otherUser = Profile(id = "u2", displayName = "Sirajul Islam", onlineStatus = "online")
            ),
            isSelected = false
        )
        val convBinding = ItemChatConversationBinding.bind(convHolder.itemView)
        assertEquals("Sirajul Islam", convBinding.chatTitle.text.toString())
        assertEquals("See you at 5!", convBinding.chatLastMessage.text.toString())
        assertEquals("3", convBinding.chatUnreadBadge.text.toString())
        assertEquals(View.VISIBLE, convBinding.chatUnreadBadge.visibility)
        assertEquals(View.VISIBLE, convBinding.chatOnlineIndicator.visibility)
        convBinding.rootConversationItem.performClick()
        assertEquals("conv-99", clickedConvId)

        // 2. CallHistoryAdapter (Video vs Audio)
        var callbackArgs: Triple<String, String, String>? = null
        val callAdapter = CallHistoryAdapter { id, name, type ->
            callbackArgs = Triple(id, name, type)
        }
        val callHolder = callAdapter.onCreateViewHolder(parent, 0)
        callHolder.bind(
            CallSession(
                id = "vid_call_1",
                callerId = "u2",
                receiverId = "u1",
                callType = "video",
                status = "ended",
                durationSeconds = 42,
                callerProfile = Profile(id = "u2", displayName = "Alex Smith", onlineStatus = "online")
            )
        )
        val callBinding = ItemContactActivityBinding.bind(callHolder.itemView)
        assertEquals("Alex Smith", callBinding.activityTitle.text.toString())
        assertTrue(callBinding.activitySubtitle.text.toString().contains("Video"))
        callBinding.activityAction.performClick()
        assertEquals(Triple("u2", "Alex Smith", "video"), callbackArgs)

        // 3. FriendAdapter (Online + Chat button + Avatar click)
        var clickedFriendId: String? = null
        var clickedAvatarId: String? = null
        val friendAdapter = FriendAdapter(
            onAvatarClick = { clickedAvatarId = it.id },
            onFriendClick = { clickedFriendId = it.id }
        )
        val friendHolder = friendAdapter.onCreateViewHolder(parent, 0)
        friendHolder.bind(
            Friendship(
                id = "f-1",
                user1Id = "u1",
                user2Id = "u3",
                friendProfile = Profile(
                    id = "u3",
                    username = "david",
                    displayName = "David Miller",
                    onlineStatus = "online"
                )
            )
        )
        val friendBinding = ItemFriendBinding.bind(friendHolder.itemView)
        assertEquals("David Miller", friendBinding.friendName.text.toString())
        assertEquals(ctx.getString(R.string.chat_status_online), friendBinding.friendPresence.text.toString())
        assertEquals(View.VISIBLE, friendBinding.friendOnlineIndicator.visibility)
        friendBinding.avatarContainer.performClick()
        assertEquals("u3", clickedAvatarId)
        friendBinding.friendChatButton.performClick()
        assertEquals("f-1", clickedFriendId)

        // 4. Deleted user rendering across adapters
        val deletedProfile = Profile(
            id = "u_del",
            displayName = "OpenChat User",
            username = "old_handle",
            avatarUrl = "https://example.com/old.png",
            onlineStatus = "online",
            isDeleted = true
        )
        friendHolder.bind(
            Friendship(
                id = "f-del",
                user1Id = "u1",
                user2Id = "u_del",
                friendProfile = deletedProfile
            )
        )
        assertEquals(ctx.getString(R.string.home_openchat_user), friendBinding.friendName.text.toString())
        assertEquals(ctx.getString(R.string.common_unavailable), friendBinding.friendPresence.text.toString())
        assertEquals(View.GONE, friendBinding.friendOnlineIndicator.visibility)

        convHolder.bind(
            Conversation(
                id = "conv-del",
                participant1Id = "u1",
                participant2Id = "u_del",
                lastMessageText = "Old msg",
                otherUser = deletedProfile
            ),
            isSelected = false
        )
        assertEquals(ctx.getString(R.string.home_openchat_user), convBinding.chatTitle.text.toString())
        assertEquals(View.GONE, convBinding.chatOnlineIndicator.visibility)

        callHolder.bind(
            CallSession(
                id = "call_del_1",
                callerId = "u_del",
                receiverId = "u1",
                callType = "audio",
                status = "ended",
                callerProfile = deletedProfile
            )
        )
        assertEquals(ctx.getString(R.string.home_openchat_user), callBinding.activityTitle.text.toString())
        assertEquals(View.GONE, callBinding.activityOnlineIndicator.visibility)
        assertEquals(View.GONE, callBinding.activityAction.visibility)
    }

    @Test
    fun testHomeFragmentBottomNavSyncPermanentSearchNavLabelToggleAndSelection() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ServiceLocator.initialize(context)
        val sessionManager = ServiceLocator.sessionManager
        val uid = "home_ui_test_user"
        ServiceLocator.themeRuntime.resetAll()
        sessionManager.saveSession("tok_home", "ref_home", uid, "home@openchat.app")
        ServiceLocator.onUserLoggedIn(uid)

        val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = controller.get()
        activity.setTheme(R.style.Theme_MyApplication)
        val container = FrameLayout(activity).apply { id = android.R.id.content }
        activity.setContentView(container)

        val homeFragment = HomeFragment.newInstance()
        activity.supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, homeFragment)
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()

        val homeBinding = FragmentHomeBinding.bind(homeFragment.requireView())

        // Verify 4 bottom nav items & labeled by default + overflow icon present
        assertEquals(4, homeBinding.homeBottomNavigation.menu.size())
        assertEquals(NavigationBarView.LABEL_VISIBILITY_LABELED, homeBinding.homeBottomNavigation.labelVisibilityMode)
        assertEquals(View.VISIBLE, homeBinding.btnHomeOverflow.visibility)
        assertEquals(View.VISIBLE, homeBinding.layoutSearchBox.visibility)

        // Toggle Show Navigation Text OFF then ON via CustomizeThemeViewModel + Apply and verify live update without recreate
        val customizeThemeVm = CustomizeThemeViewModel()
        assertTrue(customizeThemeVm.draftConfig.value.home.showNavLabels)
        customizeThemeVm.setShowNavLabels(false)
        assertTrue(sessionManager.isShowNavLabelsEnabled())
        customizeThemeVm.applyTheme()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(sessionManager.isShowNavLabelsEnabled())
        assertEquals(NavigationBarView.LABEL_VISIBILITY_UNLABELED, homeBinding.homeBottomNavigation.labelVisibilityMode)

        customizeThemeVm.setShowNavLabels(true)
        customizeThemeVm.applyTheme()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(sessionManager.isShowNavLabelsEnabled())
        assertEquals(NavigationBarView.LABEL_VISIBILITY_LABELED, homeBinding.homeBottomNavigation.labelVisibilityMode)

        // Selecting BottomNavigationView syncs ViewPager2 in Messages, Calls, Video Calls, Friends order
        homeBinding.homeBottomNavigation.selectedItemId = R.id.nav_video_calls
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, homeBinding.homePager.currentItem)

        homeBinding.homeBottomNavigation.selectedItemId = R.id.nav_friends
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(3, homeBinding.homePager.currentItem)

        // Return to Chats tab and test contextual selection toolbar + permanent search bar visibility
        homeBinding.homeBottomNavigation.selectedItemId = R.id.nav_chats
        shadowOf(Looper.getMainLooper()).idle()
        val vm: HomeViewModel by homeFragment.activityViewModels()
        vm.enterSelectionMode("conv_test_1")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.GONE, homeBinding.layoutHomeToolbarNormal.visibility)
        assertEquals(View.VISIBLE, homeBinding.layoutHomeToolbarSelection.visibility)
        assertEquals(View.GONE, homeBinding.layoutSearchBox.visibility)
        assertEquals(context.getString(R.string.home_selection_count, 1), homeBinding.textSelectionCount.text.toString())

        homeBinding.btnSelectionClose.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.VISIBLE, homeBinding.layoutHomeToolbarNormal.visibility)
        assertEquals(View.GONE, homeBinding.layoutHomeToolbarSelection.visibility)
        assertEquals(View.VISIBLE, homeBinding.layoutSearchBox.visibility)

        // Typing into permanent search bar updates searchQuery
        homeBinding.etSearchFilter.setText("sirajul")
        assertEquals("sirajul", vm.uiState.value.searchQuery)
        homeBinding.etSearchFilter.setText("")
        assertEquals("", vm.uiState.value.searchQuery)

        ServiceLocator.onUserLoggedOut()
        sessionManager.clearSession()
    }

    @Test
    fun testMainActivitySyncsSystemBarsForHomeAndChatInLightAndDarkModes() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        if (com.google.firebase.FirebaseApp.getApps(baseContext).isEmpty()) {
            com.google.firebase.FirebaseApp.initializeApp(
                baseContext,
                com.google.firebase.FirebaseOptions.Builder()
                    .setApiKey("AIzaSyDummyTestKeyForRobolectric000000")
                    .setApplicationId("1:1234567890:android:abcdef123456")
                    .setProjectId("openchat-test")
                    .setDatabaseUrl("https://openchat-test-default-rtdb.firebaseio.com")
                    .build()
            )
        }
        ServiceLocator.initialize(baseContext)
        val uid = "sync_bars_test_uid"
        ServiceLocator.sessionManager.saveSession("tok_sync", "ref_sync", uid, "sync@openchat.app")
        ServiceLocator.sessionManager.setPermissionOnboardingCompleted(true)
        ServiceLocator.onUserLoggedIn(uid)
        ServiceLocator.userEnvironmentSyncManager.markCompletedOfflineFallback(uid)

        // Check Light Mode
        ServiceLocator.themeManager.setThemeMode(com.msi.openchat.core.theme.AppThemeMode.LIGHT)
        val lightController = Robolectric.buildActivity(com.example.MainActivity::class.java).setup()
        val lightActivity = lightController.get()
        shadowOf(Looper.getMainLooper()).idle()

        @Suppress("DEPRECATION")
        assertEquals(
            ContextCompat.getColor(lightActivity, R.color.oc_toolbar_start),
            lightActivity.window.statusBarColor
        )
        @Suppress("DEPRECATION")
        assertEquals(
            ContextCompat.getColor(lightActivity, R.color.oc_bottom_nav_bg),
            lightActivity.window.navigationBarColor
        )
        val homeLightController = androidx.core.view.WindowInsetsControllerCompat(lightActivity.window, lightActivity.window.decorView)
        assertTrue(homeLightController.isAppearanceLightStatusBars)
        assertTrue(homeLightController.isAppearanceLightNavigationBars)

        // Navigate to ChatFragment in Light Mode
        lightActivity.navigateToChat("direct_${uid}_peer", "Peer", "peer")
        shadowOf(Looper.getMainLooper()).idle()
        @Suppress("DEPRECATION")
        assertEquals(
            ContextCompat.getColor(lightActivity, R.color.color_toolbar_background),
            lightActivity.window.statusBarColor
        )
        @Suppress("DEPRECATION")
        assertEquals(
            ContextCompat.getColor(lightActivity, R.color.color_composer_background),
            lightActivity.window.navigationBarColor
        )
        val chatLightController = androidx.core.view.WindowInsetsControllerCompat(lightActivity.window, lightActivity.window.decorView)
        assertTrue(chatLightController.isAppearanceLightStatusBars)
        assertTrue(chatLightController.isAppearanceLightNavigationBars)
        lightController.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()

        // Check Dark Mode
        ServiceLocator.themeManager.setThemeMode(com.msi.openchat.core.theme.AppThemeMode.DARK)
        shadowOf(Looper.getMainLooper()).idle()
        val darkController = Robolectric.buildActivity(com.example.MainActivity::class.java).setup()
        val darkActivity = darkController.get()
        shadowOf(Looper.getMainLooper()).idle()

        @Suppress("DEPRECATION")
        assertEquals(
            ContextCompat.getColor(darkActivity, R.color.oc_toolbar_start),
            darkActivity.window.statusBarColor
        )
        @Suppress("DEPRECATION")
        assertEquals(
            ContextCompat.getColor(darkActivity, R.color.oc_bottom_nav_bg),
            darkActivity.window.navigationBarColor
        )

        darkActivity.navigateToChat("direct_${uid}_peer", "Peer", "peer")
        shadowOf(Looper.getMainLooper()).idle()
        @Suppress("DEPRECATION")
        assertEquals(
            ContextCompat.getColor(darkActivity, R.color.color_toolbar_background),
            darkActivity.window.statusBarColor
        )
        @Suppress("DEPRECATION")
        assertEquals(
            ContextCompat.getColor(darkActivity, R.color.color_composer_background),
            darkActivity.window.navigationBarColor
        )
        val chatDarkController = androidx.core.view.WindowInsetsControllerCompat(darkActivity.window, darkActivity.window.decorView)
        assertFalse(chatDarkController.isAppearanceLightStatusBars)
        assertFalse(chatDarkController.isAppearanceLightNavigationBars)

        darkController.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
        ServiceLocator.themeManager.setThemeMode(com.msi.openchat.core.theme.AppThemeMode.SYSTEM)
        ServiceLocator.onUserLoggedOut()
        ServiceLocator.sessionManager.clearSession()
    }
}
