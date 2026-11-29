package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.data.model.CallSession
import com.msi.openchat.data.model.Conversation
import com.msi.openchat.data.model.FriendRequest
import com.msi.openchat.data.model.Message
import com.msi.openchat.data.model.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OpenChatUnitTest {

    @Test
    fun testSessionManagerPersistence() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sessionManager = SessionManager(context)

        sessionManager.clearSession()
        assertFalse(sessionManager.isAuthenticated())
        assertNull(sessionManager.getAccessToken())
        assertNull(sessionManager.getUserId())

        sessionManager.saveSession(
            accessToken = "test_access_token_12345",
            refreshToken = "test_refresh_token_67890",
            userId = "uuid-1234-5678",
            email = "user@example.com"
        )

        assertTrue(sessionManager.isAuthenticated())
        assertEquals("test_access_token_12345", sessionManager.getAccessToken())
        assertEquals("test_refresh_token_67890", sessionManager.getRefreshToken())
        assertEquals("uuid-1234-5678", sessionManager.getUserId())
        assertEquals("user@example.com", sessionManager.getUserEmail())

        sessionManager.clearSession()
        assertFalse(sessionManager.isAuthenticated())
    }

    @Test
    fun testProfileDataModel() {
        val profile = Profile(
            id = "user-1",
            username = "johndoe",
            displayName = "John Doe",
            bio = "OpenChat enthusiast",
            onlineStatus = "online"
        )

        assertEquals("user-1", profile.id)
        assertEquals("johndoe", profile.username)
        assertEquals("John Doe", profile.displayName)
        assertEquals("online", profile.onlineStatus)
        assertTrue(profile.showLastSeen)
        assertTrue(profile.showReadReceipts)
    }

    @Test
    fun testMessageDataModel() {
        val textMessage = Message(
            id = "msg-1",
            conversationId = "conv-1",
            senderId = "user-1",
            type = "text",
            content = "Hello OpenChat!",
            status = "delivered"
        )

        assertEquals("text", textMessage.type)
        assertEquals("Hello OpenChat!", textMessage.content)

        val voiceMessage = Message(
            id = "msg-2",
            conversationId = "conv-1",
            senderId = "user-2",
            type = "audio",
            mediaUrl = "user-2/voice_123.m4a",
            mediaDurationSeconds = 7,
            status = "sent"
        )

        assertEquals("audio", voiceMessage.type)
        assertEquals(7, voiceMessage.mediaDurationSeconds)
        assertNotNull(voiceMessage.mediaUrl)
    }

    @Test
    fun testCallSessionDataModel() {
        val call = CallSession(
            id = "call-123",
            callerId = "user-1",
            receiverId = "user-2",
            callType = "audio",
            status = "connected",
            durationSeconds = 45
        )

        assertEquals("call-123", call.id)
        assertEquals("user-1", call.callerId)
        assertEquals("user-2", call.receiverId)
        assertEquals("connected", call.status)
        assertEquals(45, call.durationSeconds)
    }

    @Test
    fun testWebRtcNetworkStatsModel() {
        val stats = com.msi.openchat.service.call.CallNetworkStats(
            rttMs = 45,
            packetsLost = 1,
            jitterMs = 4,
            quality = com.msi.openchat.service.call.NetworkQuality.EXCELLENT
        )

        assertEquals(45, stats.rttMs)
        assertEquals(1, stats.packetsLost)
        assertEquals(4, stats.jitterMs)
        assertEquals(com.msi.openchat.service.call.NetworkQuality.EXCELLENT, stats.quality)
    }

    @Test
    fun testNativeLayoutInflations() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = androidx.appcompat.view.ContextThemeWrapper(baseContext, com.example.R.style.Theme_MyApplication)
        val inflater = android.view.LayoutInflater.from(themedContext)

        val convBinding = com.example.databinding.ItemChatConversationBinding.inflate(inflater)
        assertNotNull(convBinding.rootConversationItem)
        assertNotNull(convBinding.chatTitle)
        assertNotNull(convBinding.chatLastMessage)

        val callBinding = com.example.databinding.ItemContactActivityBinding.inflate(inflater)
        assertNotNull(callBinding.root)
        assertNotNull(callBinding.activityTitle)
        assertNotNull(callBinding.activityAction)

        val friendBinding = com.example.databinding.ItemFriendBinding.inflate(inflater)
        assertNotNull(friendBinding.root)
        assertNotNull(friendBinding.friendName)
        assertNotNull(friendBinding.friendPresence)
        assertNotNull(friendBinding.friendChatButton)

        val msgBinding = com.example.databinding.ItemChatMessageBinding.inflate(inflater)
        assertNotNull(msgBinding.root)
        assertNotNull(msgBinding.textMessageBody)
    }

    @Test
    fun testPermissionOnboardingFlow() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.msi.openchat.core.di.ServiceLocator.initialize(context)

        val sessionManager = com.msi.openchat.core.di.ServiceLocator.sessionManager
        sessionManager.setPermissionOnboardingCompleted(false)
        assertFalse(sessionManager.isPermissionOnboardingCompleted())

        // Should show onboarding because not yet completed
        assertTrue(com.msi.openchat.core.permission.PermissionManager.shouldShowOnboarding(context))

        val permissions = com.msi.openchat.core.permission.PermissionManager.getOnboardingPermissions(context)
        assertTrue(permissions.isNotEmpty())
        assertTrue(permissions.any { it.permission == android.Manifest.permission.RECORD_AUDIO })

        // Test ViewModel
        val viewModel = com.msi.openchat.feature.permission.PermissionOnboardingViewModel()
        viewModel.loadPermissions(context)

        val initialState = viewModel.uiState.value
        assertEquals(permissions.size, initialState.items.size)
        assertFalse(initialState.isCompleted)

        // Tapping a checkbox updates the permission
        viewModel.onPermissionResult(android.Manifest.permission.RECORD_AUDIO, true)
        val updatedState = viewModel.uiState.value
        assertTrue(updatedState.isDoneEnabled)
        assertTrue(updatedState.hasInteracted)
        val micItem = updatedState.items.find { it.permission == android.Manifest.permission.RECORD_AUDIO }
        assertNotNull(micItem)
        assertTrue(micItem!!.isGranted)

        // Done finishes onboarding and marks persisted
        viewModel.onDoneClicked()
        assertTrue(viewModel.uiState.value.isCompleted)
        assertTrue(sessionManager.isPermissionOnboardingCompleted())
    }

    @Test
    fun testPermissionItemInflation() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = androidx.appcompat.view.ContextThemeWrapper(baseContext, com.example.R.style.Theme_MyApplication)
        val inflater = android.view.LayoutInflater.from(themedContext)

        val itemBinding = com.example.databinding.ItemPermissionOnboardingBinding.inflate(inflater)
        assertNotNull(itemBinding.root)
        assertNotNull(itemBinding.textPermissionTitle)
        assertNotNull(itemBinding.textPermissionDesc)
        assertNotNull(itemBinding.imgPermissionIcon)
        assertNotNull(itemBinding.imgPermissionGranted)
        assertNotNull(itemBinding.layoutPermissionRow)

        val fragmentBinding = com.example.databinding.FragmentPermissionOnboardingBinding.inflate(inflater)
        assertNotNull(fragmentBinding.root)
        assertNotNull(fragmentBinding.recyclerPermissions)
        assertNotNull(fragmentBinding.btnAllowPermissions)
        assertNotNull(fragmentBinding.btnSkipPermissions)
    }

    @Test
    fun testPermissionOnboardingSkip() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.msi.openchat.core.di.ServiceLocator.initialize(context)

        val sessionManager = com.msi.openchat.core.di.ServiceLocator.sessionManager
        sessionManager.setPermissionOnboardingCompleted(false)

        val viewModel = com.msi.openchat.feature.permission.PermissionOnboardingViewModel()
        viewModel.loadPermissions(context)

        // Skip immediately proceeds without granting
        viewModel.onSkipClicked()
        assertTrue(viewModel.uiState.value.isCompleted)
        assertTrue(sessionManager.isPermissionOnboardingCompleted())
    }

    @Test
    fun testLogoutClearsSessionAndState() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.msi.openchat.core.di.ServiceLocator.initialize(context)
        val sessionManager = com.msi.openchat.core.di.ServiceLocator.sessionManager

        sessionManager.saveSession("token_123", "refresh_456", "user_789", "test@openchat.app")
        sessionManager.saveFullCredentials("test@openchat.app", "pass123", "test@openchat.app", "user_789")
        sessionManager.secureStorage.setRememberMeEnabled(true)
        assertTrue(sessionManager.isAuthenticated())
        assertTrue(sessionManager.hasSecureCredentials())
        assertTrue(sessionManager.secureStorage.isRememberMeEnabled())

        com.msi.openchat.core.di.ServiceLocator.authRepository.logout()

        assertFalse(sessionManager.isAuthenticated())
        assertFalse(sessionManager.hasSecureCredentials())
        assertFalse(sessionManager.secureStorage.isRememberMeEnabled())
        assertNull(sessionManager.getAccessToken())
        assertNull(sessionManager.getUserId())
        assertEquals(
            com.msi.openchat.core.security.AuthState.LoggedOut,
            com.msi.openchat.core.di.ServiceLocator.authRepository.authState.value
        )
    }

    @Test
    fun testRelationshipStatusAndSearchItemModel() {
        val userItemNone = com.msi.openchat.core.ui.adapter.UserSearchItem(
            profile = Profile(id = "user-1", username = "alice", displayName = "Alice"),
            status = com.msi.openchat.core.ui.adapter.RelationshipStatus.NONE
        )
        assertFalse(userItemNone.isAlreadyFriend)
        assertFalse(userItemNone.isPendingRequest)
        assertEquals("user-1", userItemNone.profile.id)

        val userItemRequested = com.msi.openchat.core.ui.adapter.UserSearchItem(
            profile = Profile(id = "user-2", username = "bob", displayName = "Bob"),
            status = com.msi.openchat.core.ui.adapter.RelationshipStatus.REQUESTED
        )
        assertFalse(userItemRequested.isAlreadyFriend)
        assertTrue(userItemRequested.isPendingRequest)

        val userItemFriends = com.msi.openchat.core.ui.adapter.UserSearchItem(
            profile = Profile(id = "user-3", username = "charlie", displayName = "Charlie"),
            status = com.msi.openchat.core.ui.adapter.RelationshipStatus.FRIENDS
        )
        assertTrue(userItemFriends.isAlreadyFriend)
        assertFalse(userItemFriends.isPendingRequest)
    }

    @Test
    fun testFriendSearchItemInflationAndButtonStates() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = androidx.appcompat.view.ContextThemeWrapper(baseContext, com.example.R.style.Theme_MyApplication)
        val inflater = android.view.LayoutInflater.from(themedContext)

        val itemBinding = com.example.databinding.ItemUserSearchBinding.inflate(inflater)
        assertNotNull(itemBinding.root)
        assertNotNull(itemBinding.textUserName)
        assertNotNull(itemBinding.textUserHandle)
        assertNotNull(itemBinding.btnActionFriend)
    }

    @Test
    fun testFriendNotificationChannelsInitialization() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.msi.openchat.service.notification.OpenChatNotificationManager.initChannels(context)

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val channelA = manager.getNotificationChannel(com.msi.openchat.core.common.Constants.CHANNEL_FRIEND_REQUESTS)
            assertNotNull(channelA)
            assertEquals("Friend Requests", channelA.name)
            assertEquals(android.app.NotificationManager.IMPORTANCE_HIGH, channelA.importance)

            val channelB = manager.getNotificationChannel(com.msi.openchat.core.common.Constants.CHANNEL_FRIEND_ACCEPTED)
            assertNotNull(channelB)
            assertEquals("Friend Accepted", channelB.name)
            assertEquals(android.app.NotificationManager.IMPORTANCE_HIGH, channelB.importance)
        }
    }

    @Test
    fun testFriendActionReceiverIntents() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val receiver = com.msi.openchat.service.notification.FriendActionReceiver()

        // Cancel friend request intent
        val cancelIntent = android.content.Intent(com.msi.openchat.service.notification.FriendActionReceiver.ACTION_CANCEL_FRIEND_REQUEST).apply {
            putExtra(com.msi.openchat.service.notification.FriendActionReceiver.EXTRA_REQUEST_ID, "req-123")
            putExtra(com.msi.openchat.service.notification.FriendActionReceiver.EXTRA_SENDER_ID, "sender-456")
            putExtra(com.msi.openchat.service.notification.FriendActionReceiver.EXTRA_NOTIFICATION_ID, 3050)
        }
        receiver.onReceive(context, cancelIntent)

        // Accept friend request intent
        val acceptIntent = android.content.Intent(com.msi.openchat.service.notification.FriendActionReceiver.ACTION_ACCEPT_FRIEND_REQUEST).apply {
            putExtra(com.msi.openchat.service.notification.FriendActionReceiver.EXTRA_REQUEST_ID, "req-123")
            putExtra(com.msi.openchat.service.notification.FriendActionReceiver.EXTRA_SENDER_ID, "sender-456")
            putExtra(com.msi.openchat.service.notification.FriendActionReceiver.EXTRA_NOTIFICATION_ID, 3050)
        }
        receiver.onReceive(context, acceptIntent)
    }

    @Test
    fun testUserScopedDatabaseIsolation() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbNameA = com.msi.openchat.data.local.OpenChatDatabase.getDatabaseNameForUser("user_alpha")
        val dbNameB = com.msi.openchat.data.local.OpenChatDatabase.getDatabaseNameForUser("user_beta")

        assertTrue(dbNameA.contains("user_alpha"))
        assertTrue(dbNameB.contains("user_beta"))
        org.junit.Assert.assertNotEquals(dbNameA, dbNameB)

        val dbA = com.msi.openchat.data.local.OpenChatDatabase.getInstance(context, "user_alpha")
        val dbB = com.msi.openchat.data.local.OpenChatDatabase.getInstance(context, "user_beta")

        val convA = com.msi.openchat.data.local.entity.ConversationEntity(
            id = "conv-alpha-1",
            type = "direct",
            userId = "user_alpha",
            participant1Id = "user_alpha",
            participant2Id = "user_target",
            otherUserId = "user_target",
            otherUserName = "Target User",
            lastMessageText = "Hello from alpha",
            lastMessageAt = "2026-11-07T12:00:00Z"
        )
        dbA.conversationDao().insertConversation(convA)

        val retrievedInA = dbA.conversationDao().getConversationById("conv-alpha-1")
        assertNotNull(retrievedInA)
        assertEquals("user_alpha", retrievedInA?.userId)

        // Must NOT appear in dbB
        val retrievedInB = dbB.conversationDao().getConversationById("conv-alpha-1")
        assertNull(retrievedInB)

        com.msi.openchat.data.local.OpenChatDatabase.closeAllDatabases()
    }

    @Test
    fun testUserScopedMediaDirectoryAndCleanup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val mediaDirA = com.msi.openchat.data.local.OfflineMediaManager.getUserMediaDirectory(context, "user_123")
        assertTrue(mediaDirA.exists())
        assertTrue(mediaDirA.path.contains("user_123"))

        val testFile = java.io.File(mediaDirA, "test_audio.m4a")
        testFile.writeText("sample audio content")
        assertTrue(testFile.exists())

        com.msi.openchat.data.local.OfflineMediaManager.deleteUserMedia(context, "user_123")
        assertFalse(testFile.exists())
    }

    @Test
    fun testUserScopedSharedPreferences() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sessionManager = SessionManager(context)

        val prefsA = sessionManager.getUserScopedPrefs("user_a")
        prefsA.edit().putString("draft_message", "Hello from A").commit()

        val prefsB = sessionManager.getUserScopedPrefs("user_b")
        val draftB = prefsB.getString("draft_message", null)
        assertNull(draftB)

        sessionManager.clearUserScopedPrefs("user_a")
        assertNull(prefsA.getString("draft_message", null))
    }

    @Test
    fun testServiceLocatorUserLifecycle() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.msi.openchat.core.di.ServiceLocator.initialize(context)

        com.msi.openchat.core.di.ServiceLocator.onUserLoggedIn("user_test_99")
        val db99 = com.msi.openchat.core.di.ServiceLocator.database
        assertNotNull(db99)

        // Cache a profile
        val profile = Profile(id = "user_test_99", username = "tester99", displayName = "Tester 99")
        com.msi.openchat.core.di.ServiceLocator.userRepository.cacheProfile(profile)
        assertNotNull(com.msi.openchat.core.di.ServiceLocator.userRepository.getCachedProfile("user_test_99"))

        // Logging out should wipe in-memory caches and close the database
        com.msi.openchat.core.di.ServiceLocator.onUserLoggedOut()
        assertNull(com.msi.openchat.core.di.ServiceLocator.userRepository.getCachedProfile("user_test_99"))
    }

    @Test
    fun testBiometricStatusAndMessages() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val status = com.msi.openchat.core.security.BiometricAuthHelper.getBiometricStatus(context)
        assertNotNull(status)

        // Status message should be non-empty and descriptive for all enum values
        com.msi.openchat.core.security.BiometricAuthHelper.BiometricStatus.values().forEach { s ->
            val msg = com.msi.openchat.core.security.BiometricAuthHelper.getBiometricStatusMessage(s)
            assertTrue(msg.isNotBlank())
        }
    }

    @Test
    fun testBiometricStartupLockRequirementAndUnlock() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sessionManager = SessionManager(context)
        val secureStorage = sessionManager.secureStorage

        // When neither PIN nor biometric is enabled, startup lock is not required
        secureStorage.setAppLockEnabled(false)
        secureStorage.setBiometricEnabled(false)
        assertFalse(secureStorage.isBiometricEnabled())
        assertFalse(secureStorage.isAppLockRequired())
        assertTrue(secureStorage.isAppUnlocked())

        // When biometric is enabled, app lock is required on startup
        secureStorage.setBiometricEnabled(true)
        assertTrue(secureStorage.isBiometricEnabled())
        assertTrue(secureStorage.isAppLockRequired())

        // Initial session status on cold startup is locked
        secureStorage.setAppUnlocked(false)
        assertFalse(secureStorage.isAppUnlocked())

        // Simulating successful biometric authentication unlocks the session
        secureStorage.setAppUnlocked(true)
        assertTrue(secureStorage.isAppUnlocked())

        // Reset
        secureStorage.setBiometricEnabled(false)
        secureStorage.setAppUnlocked(true)
    }

    @Test
    fun testAppLockViewModelBiometricFlow() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.msi.openchat.core.di.ServiceLocator.initialize(context)

        val sessionManager = com.msi.openchat.core.di.ServiceLocator.sessionManager
        sessionManager.secureStorage.setBiometricEnabled(true)
        sessionManager.secureStorage.setAppUnlocked(false)
        sessionManager.secureStorage.resetFailedAttempts()

        val viewModel = com.msi.openchat.feature.security.AppLockViewModel()
        val initialState = viewModel.uiState.value
        assertTrue(initialState.isBiometricEnabled)
        assertFalse(initialState.isUnlocked)
        assertEquals(0, initialState.failedAttempts)

        // Simulating biometric failure updates attempt counter
        viewModel.onBiometricFailed()
        assertEquals(1, viewModel.uiState.value.failedAttempts)
        assertFalse(viewModel.uiState.value.isUnlocked)

        // Simulating biometric success resets attempts and marks unlocked
        viewModel.onBiometricSuccess()
        assertTrue(viewModel.uiState.value.isUnlocked)
        assertEquals(0, viewModel.uiState.value.failedAttempts)
        assertTrue(sessionManager.secureStorage.isAppUnlocked())

        // Reset
        sessionManager.secureStorage.setBiometricEnabled(false)
    }

    @Test
    fun testAppLockFragmentLayoutInflation() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = androidx.appcompat.view.ContextThemeWrapper(baseContext, com.example.R.style.Theme_MyApplication)
        val inflater = android.view.LayoutInflater.from(themedContext)

        val lockBinding = com.example.databinding.FragmentAppLockBinding.inflate(inflater)
        assertNotNull(lockBinding.root)
        assertNotNull(lockBinding.imgLockIcon)
        assertNotNull(lockBinding.textLockTitle)
        assertNotNull(lockBinding.textLockSubtitle)
        assertNotNull(lockBinding.btnKeyBiometric)
        assertNotNull(lockBinding.tableKeypad)
        assertNotNull(lockBinding.btnForgotPin)
    }

    @Test
    fun testProfileFragmentLayoutInflation() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = androidx.appcompat.view.ContextThemeWrapper(baseContext, com.example.R.style.Theme_MyApplication)
        val inflater = android.view.LayoutInflater.from(themedContext)

        val profileBinding = com.example.databinding.FragmentProfileBinding.inflate(inflater)
        assertNotNull(profileBinding.root)
        assertNotNull(profileBinding.btnBack)
        assertNotNull(profileBinding.btnProfileMenu)
        assertNotNull(profileBinding.layoutAvatarContainer)
        assertNotNull(profileBinding.imgProfileAvatar)
        assertNotNull(profileBinding.btnChangePhoto)
        assertNotNull(profileBinding.layoutAvatarUploadProgress)
        assertNotNull(profileBinding.txtProfileName)
        assertNotNull(profileBinding.txtProfileUsername)
        assertNotNull(profileBinding.profileDetailsCard)
        assertNotNull(profileBinding.itemProfileName.profileNameValue)
        assertNotNull(profileBinding.itemProfileUsername.profileUsernameValue)
        assertNotNull(profileBinding.itemProfileEmail.profileEmailValue)
        assertNotNull(profileBinding.itemProfileBio.profileBioValue)
        assertNotNull(profileBinding.itemProfileStatus.profileDetailStatus)
        assertNotNull(profileBinding.btnEditProfile)
        assertNotNull(profileBinding.btnCancelEdit)
        assertNotNull(profileBinding.cardProfileEditForm)
        assertNotNull(profileBinding.tilEditBio)
        assertNotNull(profileBinding.tilEditPhone)
    }

    @Test
    fun testProfileViewModelEditModeAndUpdates() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.msi.openchat.core.di.ServiceLocator.initialize(context)

        val sessionManager = com.msi.openchat.core.di.ServiceLocator.sessionManager
        sessionManager.saveSession("token_abc", "refresh_def", "user_self_1", "self@openchat.app")

        val viewModel = com.msi.openchat.feature.profile.ProfileViewModel("user_self_1")
        assertTrue(viewModel.uiState.value.isSelf)
        assertFalse(viewModel.uiState.value.isEditMode)

        viewModel.setEditMode(true)
        assertTrue(viewModel.uiState.value.isEditMode)

        viewModel.toggleEditMode()
        assertFalse(viewModel.uiState.value.isEditMode)
    }

    @Test
    fun testAvatarHelperResolutionAndInitials() {
        val helper = com.msi.openchat.core.ui.AvatarHelper
        assertEquals("J", helper.extractInitial("John Doe"))
        assertEquals("A", helper.extractInitial("alice"))
        assertEquals("U", helper.extractInitial(null))
        assertEquals("U", helper.extractInitial("   "))

        assertNull(helper.resolveAvatarUrl(null as String?))
        assertNull(helper.resolveAvatarUrl("   "))
        assertEquals("https://example.com/avatar.jpg", helper.resolveAvatarUrl("https://example.com/avatar.jpg"))

        val profileWithUrl = com.msi.openchat.data.model.Profile(
            id = "u1",
            displayName = "Alice",
            avatarUrl = "https://example.com/alice.jpg"
        )
        assertEquals("https://example.com/alice.jpg", helper.resolveAvatarUrl(profileWithUrl))

        val profileWithoutUrl = com.msi.openchat.data.model.Profile(
            id = "u2",
            displayName = "Bob",
            avatarUrl = null,
            avatar = null
        )
        assertNull(helper.resolveAvatarUrl(profileWithoutUrl))

        // BackendManager and UserRepository helpers
        assertEquals("https://example.com/alice.jpg", com.msi.openchat.core.backend.BackendManager.getAvatarUrl(profileWithUrl))
        assertNull(com.msi.openchat.core.backend.BackendManager.getAvatarUrl(profileWithoutUrl))
    }

    @Test
    fun testAvatarLayoutViewsInflation() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = androidx.appcompat.view.ContextThemeWrapper(baseContext, com.example.R.style.Theme_MyApplication)
        val inflater = android.view.LayoutInflater.from(themedContext)

        // 1. Home header avatar image view
        val homeBinding = com.example.databinding.FragmentHomeBinding.inflate(inflater)
        assertNotNull(homeBinding.btnHomeProfile)
        assertNotNull(homeBinding.textHomeProfileAvatar)
        assertNotNull(homeBinding.imgHomeProfileAvatar)

        // 2. Friend item avatar
        val friendBinding = com.example.databinding.ItemFriendBinding.inflate(inflater)
        assertNotNull(friendBinding.avatarContainer)
        assertNotNull(friendBinding.friendAvatarLetter)
        assertNotNull(friendBinding.friendAvatar)

        // 3. Conversation item avatar
        val convBinding = com.example.databinding.ItemChatConversationBinding.inflate(inflater)
        assertNotNull(convBinding.avatarContainer)
        assertNotNull(convBinding.chatAvatarLetter)
        assertNotNull(convBinding.chatAvatar)

        // 4. Chat header avatar
        val chatBinding = com.example.databinding.FragmentChatBinding.inflate(inflater)
        assertNotNull(chatBinding.textChatAvatar)
        assertNotNull(chatBinding.imgChatAvatar)

        // 5. Default person avatar drawable
        val defaultAvatarDrawable = androidx.core.content.ContextCompat.getDrawable(themedContext, com.example.R.drawable.ic_default_avatar)
        assertNotNull(defaultAvatarDrawable)
    }

    @Test
    fun testPendingAvatarLocalPreviewAndSave() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.msi.openchat.core.di.ServiceLocator.initialize(context)

        val sessionManager = com.msi.openchat.core.di.ServiceLocator.sessionManager
        sessionManager.saveSession("token_abc", "refresh_def", "user_preview_1", "preview@openchat.app")

        val viewModel = com.msi.openchat.feature.profile.ProfileViewModel("user_preview_1")
        assertNull(viewModel.uiState.value.pendingAvatarUri)

        // 1. Selecting an image only updates pendingAvatarUri for local preview
        val dummyUri = android.net.Uri.parse("content://media/external/images/media/42")
        viewModel.setPendingAvatar(dummyUri)
        assertEquals(dummyUri, viewModel.uiState.value.pendingAvatarUri)

        // 2. Canceling edit mode discards the pending avatar
        viewModel.setEditMode(false)
        assertNull(viewModel.uiState.value.pendingAvatarUri)
    }

    @Test
    fun testOpenChatAiOpenRouterDeepSeekAndSettingsToggle() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.msi.openchat.core.di.ServiceLocator.initialize(context)
        val sessionManager = com.msi.openchat.core.di.ServiceLocator.sessionManager

        // Endpoint and DeepSeek model configuration
        assertEquals(
            "https://openrouter.ai/api/v1/chat/completions",
            com.msi.openchat.core.ai.OpenChatAiRepository.OPENROUTER_CHAT_COMPLETIONS_URL
        )
        assertEquals(
            "deepseek/deepseek-chat",
            com.msi.openchat.core.ai.OpenChatAiRepository.MODEL_DEEPSEEK_CHAT
        )
        assertEquals(
            "deepseek/deepseek-r1-0528",
            com.msi.openchat.core.ai.OpenChatAiRepository.MODEL_DEEPSEEK_R1
        )

        // Default should be enabled
        sessionManager.setOpenChatAiEnabled(true)
        assertTrue(sessionManager.isOpenChatAiEnabled())
        assertTrue(sessionManager.openChatAiEnabled.value)

        // Layouts inflate with OpenChat AI views
        val themedContext = androidx.appcompat.view.ContextThemeWrapper(context, com.example.R.style.Theme_MyApplication)
        val inflater = android.view.LayoutInflater.from(themedContext)
        val settingsBinding = com.example.databinding.FragmentSettingsBinding.inflate(inflater)
        assertNotNull(settingsBinding.switchOpenchatAiEnabled)

        val aiScreenBinding = com.example.databinding.FragmentOpenchatAiBinding.inflate(inflater)
        assertNotNull(aiScreenBinding.toolbarOpenchatAi)
        assertNotNull(aiScreenBinding.btnOpenchatAiModelToggle)
        assertNotNull(aiScreenBinding.etOpenchatAiPrompt)
        assertNotNull(aiScreenBinding.btnOpenchatAiSend)

        val aiItemBinding = com.example.databinding.ItemOpenchatAiMessageBinding.inflate(inflater)
        assertNotNull(aiItemBinding.layoutOpenchatAiUserBubble)
        assertNotNull(aiItemBinding.layoutOpenchatAiModelBubble)
        assertNotNull(aiItemBinding.btnOpenchatAiCopy)

        // ViewModel toggle updates session preference & repository blocks AI calls when off
        val settingsViewModel = com.msi.openchat.feature.settings.SettingsViewModel()
        assertTrue(settingsViewModel.uiState.value.isOpenChatAiEnabled)

        settingsViewModel.onToggleOpenChatAi(false)
        assertFalse(sessionManager.isOpenChatAiEnabled())
        assertFalse(sessionManager.openChatAiEnabled.value)
        assertFalse(settingsViewModel.uiState.value.isOpenChatAiEnabled)

        val repo = com.msi.openchat.core.ai.OpenChatAiRepository(apiKeyProvider = { "test-key" })
        var blocked = false
        try {
            repo.polishDraft("Hello")
        } catch (e: IllegalStateException) {
            blocked = e.message?.contains("turned off", ignoreCase = true) == true
        }
        assertTrue(blocked)

        // Placeholder / empty key validation
        val unconfiguredRepo = com.msi.openchat.core.ai.OpenChatAiRepository(
            apiKeyProvider = { "OPENROUTER_API_KEY_DEFAULT_VALUE" }
        )
        var missingKeyError = false
        try {
            unconfiguredRepo.requireConfiguredApiKey()
        } catch (e: IllegalStateException) {
            missingKeyError = e.message?.contains("OPENROUTER_API_KEY", ignoreCase = false) == true
        }
        assertTrue(missingKeyError)

        // Bounded max_tokens payload, affordable token extraction, and model fallback chain
        val payloadJson = org.json.JSONObject(
            repo.buildChatPayload(
                model = com.msi.openchat.core.ai.OpenChatAiRepository.MODEL_DEEPSEEK_CHAT,
                messages = listOf(com.msi.openchat.core.ai.OpenChatAiApiMessage("user", "Hi")),
                stream = false,
                maxTokens = com.msi.openchat.core.ai.OpenChatAiRepository.SMART_REPLIES_MAX_TOKENS
            )
        )
        assertEquals(256, payloadJson.getInt("max_tokens"))
        assertEquals(
            10854,
            com.msi.openchat.core.ai.OpenChatAiRepository.extractAffordableMaxTokens(
                "You requested up to 16384 tokens, but can only afford 10854."
            )
        )
        assertTrue(
            com.msi.openchat.core.ai.OpenChatAiRepository.isModelUnavailableError(
                404,
                "deepseek/deepseek-r1 is no longer available on OpenRouter: no provider serves this model anymore."
            )
        )
        val candidates = com.msi.openchat.core.ai.OpenChatAiRepository.resolveCandidateModels(
            com.msi.openchat.core.ai.OpenChatAiRepository.MODEL_DEEPSEEK_R1
        )
        assertEquals(
            listOf(
                "deepseek/deepseek-r1-0528",
                "deepseek/deepseek-r1-0528:free",
                "deepseek/deepseek-chat"
            ),
            candidates
        )

        // OpenRouter SSE & completion JSON parsing
        val delta = com.msi.openchat.core.ai.OpenChatAiRepository.extractStreamDeltaText(
            """{"choices":[{"delta":{"content":"Hello from DeepSeek"}}]}"""
        )
        assertEquals("Hello from DeepSeek", delta)
        val completion = com.msi.openchat.core.ai.OpenChatAiRepository.extractCompletionText(
            """{"choices":[{"message":{"content":"Polished reply"}}]}"""
        )
        assertEquals("Polished reply", completion)

        // Re-enable restores state
        settingsViewModel.onToggleOpenChatAi(true)
        assertTrue(sessionManager.isOpenChatAiEnabled())
        assertTrue(settingsViewModel.uiState.value.isOpenChatAiEnabled)
    }

    @Test
    fun testJsonStorePersistenceAndReload() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val uid = "user_json_reload_1"
        com.msi.openchat.data.local.OpenChatDatabase.deleteDatabaseForUser(context, uid)

        val db = com.msi.openchat.data.local.OpenChatDatabase.getInstance(context, uid)

        // 1. Persist conversations, messages, and user environment snapshot
        val convOlder = com.msi.openchat.data.local.entity.ConversationEntity(
            id = "conv-older",
            type = "direct",
            userId = uid,
            participant1Id = uid,
            participant2Id = "peer-1",
            otherUserId = "peer-1",
            otherUserName = "Older Peer",
            lastMessageText = "Older message",
            lastMessageAt = "2026-11-20T08:00:00Z",
            createdAt = "2026-11-19T08:00:00Z"
        )
        val convNewer = com.msi.openchat.data.local.entity.ConversationEntity(
            id = "conv-newer",
            type = "direct",
            userId = uid,
            participant1Id = uid,
            participant2Id = "peer-2",
            otherUserId = "peer-2",
            otherUserName = "Newer Peer",
            lastMessageText = "Latest message",
            lastMessageAt = "2026-11-22T10:30:00Z",
            createdAt = "2026-11-22T09:00:00Z"
        )
        db.conversationDao().replaceConversationsForUser(uid, listOf(convOlder, convNewer))

        val msg1 = com.msi.openchat.data.local.entity.MessageEntity(
            id = "m-1",
            conversationId = "conv-newer",
            userId = uid,
            senderId = "peer-2",
            type = "text",
            content = "First",
            createdAt = "2026-11-22T10:00:00Z",
            timestampMs = 1795341600000L,
            seq = 1L
        )
        val msg2 = com.msi.openchat.data.local.entity.MessageEntity(
            id = "m-2",
            conversationId = "conv-newer",
            userId = uid,
            senderId = uid,
            type = "text",
            content = "Second",
            createdAt = "2026-11-22T10:30:00Z",
            timestampMs = 1795343400000L,
            seq = 2L
        )
        db.messageDao().insertMessages(listOf(msg2, msg1))

        val envSnapshot = com.msi.openchat.data.local.UserEnvironmentSnapshot(
            userId = uid,
            syncedAtMs = 1795343500000L,
            currentUserProfile = Profile(id = uid, username = "mainuser", displayName = "Main User"),
            peerProfiles = mapOf(
                "peer-2" to Profile(id = "peer-2", username = "newerpeer", displayName = "Newer Peer")
            ),
            environmentReady = true
        )
        db.userEnvironmentStore().saveSnapshot(envSnapshot)

        // 2. Close in-memory instances and reopen fresh from JSON files on disk
        com.msi.openchat.data.local.OpenChatDatabase.closeDatabaseForUser(uid)
        val reloadedDb = com.msi.openchat.data.local.OpenChatDatabase.getInstance(context, uid)

        val reloadedConvs = reloadedDb.conversationDao().getConversationsForUserList(uid)
        assertEquals(2, reloadedConvs.size)
        assertEquals("conv-newer", reloadedConvs[0].id)
        assertEquals("conv-older", reloadedConvs[1].id)

        val reloadedMsgs = reloadedDb.messageDao().getMessagesListForConversation("conv-newer")
        assertEquals(2, reloadedMsgs.size)
        assertEquals("m-1", reloadedMsgs[0].id)
        assertEquals("m-2", reloadedMsgs[1].id)

        val reloadedEnv = reloadedDb.userEnvironmentStore().loadFromDiskIfNeeded()
        assertNotNull(reloadedEnv)
        assertTrue(reloadedEnv!!.environmentReady)
        assertEquals("Main User", reloadedEnv.currentUserProfile?.displayName)
        assertEquals("Newer Peer", reloadedEnv.peerProfiles["peer-2"]?.displayName)

        com.msi.openchat.data.local.OpenChatDatabase.deleteDatabaseForUser(context, uid)
    }

    @Test
    fun testConversationAndMessageDeterministicOrdering() = kotlinx.coroutines.runBlocking {
        val dt = com.msi.openchat.core.common.DateTimeUtils
        val context = ApplicationProvider.getApplicationContext<Context>()

        // Blank/null timestamps must never resolve to Instant.now() or format fake times
        assertNull(dt.parseTimestampOrNull(null))
        assertNull(dt.parseTimestampOrNull("   "))
        assertEquals(0L, dt.parseTimestampEpochMsOrZero(null))
        assertEquals(0L, dt.conversationSortKeyMs(null, ""))
        assertEquals("", dt.formatConversationTime(context, null))
        assertEquals("", dt.formatConversationTime(context, "invalid-date"))

        // Mixed formats: offset (+06:00 -> 04:00Z), UTC ISO Z (05:00Z), epoch seconds (06:00Z), epoch millis (07:00Z), createdAt-only (02:00Z), blank
        val uid = "user_sort_check"
        val peer = "peer_sort"
        val convOffset = Conversation(id = "c-offset", participant1Id = uid, participant2Id = peer, lastMessageAt = "2026-11-22T10:00:00+06:00") // 04:00Z
        val convUtc = Conversation(id = "c-utc", participant1Id = uid, participant2Id = peer, lastMessageAt = "2026-11-22T05:00:00Z") // 05:00Z
        val convEpochSec = Conversation(id = "c-sec", participant1Id = uid, participant2Id = peer, lastMessageAt = (java.time.Instant.parse("2026-11-22T06:00:00Z").epochSecond).toString()) // 06:00Z
        val convEpochMs = Conversation(id = "c-ms", participant1Id = uid, participant2Id = peer, lastMessageAt = (java.time.Instant.parse("2026-11-22T07:00:00Z").toEpochMilli()).toString()) // 07:00Z
        val convCreatedOnly = Conversation(id = "c-created", participant1Id = uid, participant2Id = peer, lastMessageAt = null, createdAt = "2026-11-22T02:00:00Z") // 02:00Z
        val convNoTs = Conversation(id = "c-none", participant1Id = uid, participant2Id = peer, lastMessageAt = null, createdAt = null) // 0L

        val sorted = dt.sortConversationsDescending(
            listOf(convNoTs, convOffset, convCreatedOnly, convUtc, convEpochMs, convEpochSec)
        )
        assertEquals(
            listOf("c-ms", "c-sec", "c-utc", "c-offset", "c-created", "c-none"),
            sorted.map { it.id }
        )

        // Verify JsonConversationDao preserves the same deterministic sort order on insertion
        com.msi.openchat.data.local.OpenChatDatabase.deleteDatabaseForUser(context, uid)
        val db = com.msi.openchat.data.local.OpenChatDatabase.getInstance(context, uid)
        db.conversationDao().insertConversations(
            listOf(convNoTs, convOffset, convCreatedOnly, convUtc, convEpochMs, convEpochSec)
                .map { com.msi.openchat.data.local.entity.ConversationEntity.fromDomain(it, uid) }
        )
        val fromDao = db.conversationDao().getConversationsForUserList(uid)
        assertEquals(
            listOf("c-ms", "c-sec", "c-utc", "c-offset", "c-created", "c-none"),
            fromDao.map { it.id }
        )
        com.msi.openchat.data.local.OpenChatDatabase.deleteDatabaseForUser(context, uid)
    }

    @Test
    fun testPostLoginSyncLayoutInflationAndStateManager() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = androidx.appcompat.view.ContextThemeWrapper(baseContext, com.example.R.style.Theme_MyApplication)
        val inflater = android.view.LayoutInflater.from(themedContext)

        val syncBinding = com.example.databinding.FragmentPostLoginSyncBinding.inflate(inflater)
        assertNotNull(syncBinding.root)
        assertNotNull(syncBinding.rootPostLoginSync)
        assertNotNull(syncBinding.progressSyncBar)
        assertNotNull(syncBinding.textSyncStep)
        assertNotNull(syncBinding.textSyncPercent)
        assertNotNull(syncBinding.cardSyncError)
        assertNotNull(syncBinding.btnSyncRetry)
        assertNotNull(syncBinding.btnSyncOffline)

        val manager = com.msi.openchat.core.sync.UserEnvironmentSyncManager(baseContext)
        assertEquals(com.msi.openchat.core.sync.PostLoginSyncState.Idle, manager.syncState.value)
        assertFalse(manager.isEnvironmentReadyFor("user-sync-1"))

        manager.markCompletedOfflineFallback("user-sync-1")
        assertTrue(manager.isEnvironmentReadyFor("user-sync-1"))
        val state = manager.syncState.value
        assertTrue(state is com.msi.openchat.core.sync.PostLoginSyncState.Completed)
        assertTrue((state as com.msi.openchat.core.sync.PostLoginSyncState.Completed).usedOfflineFallback)

        manager.reset()
        assertFalse(manager.isEnvironmentReadyFor("user-sync-1"))
        assertEquals(com.msi.openchat.core.sync.PostLoginSyncState.Idle, manager.syncState.value)
    }

    @Test
    fun testClearedWatermarkPersistenceAndMonotonicMerge() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val uid = "user_watermark_test_1"
        com.msi.openchat.data.local.OpenChatDatabase.deleteDatabaseForUser(context, uid)

        val db = com.msi.openchat.data.local.OpenChatDatabase.getInstance(context, uid)
        val envStore = db.userEnvironmentStore()

        envStore.setClearedAtMs("conv-a", 1_000_000L)
        assertEquals(1_000_000L, envStore.getClearedAtMs("conv-a"))

        // Attempting to regress watermark should keep monotonic max
        envStore.setClearedAtMs("conv-a", 500_000L)
        assertEquals(1_000_000L, envStore.getClearedAtMs("conv-a"))

        envStore.mergeClearedAtMs(mapOf("conv-a" to 2_000_000L, "conv-b" to 1_500_000L))
        assertEquals(2_000_000L, envStore.getClearedAtMs("conv-a"))
        assertEquals(1_500_000L, envStore.getClearedAtMs("conv-b"))

        // saveSnapshot must preserve cleared watermarks even if snapshot map omits them
        envStore.saveSnapshot(
            com.msi.openchat.data.local.UserEnvironmentSnapshot(
                userId = uid,
                syncedAtMs = 2_100_000L,
                environmentReady = true
            )
        )
        assertEquals(2_000_000L, envStore.getClearedAtMs("conv-a"))

        // Reload fresh from disk
        com.msi.openchat.data.local.OpenChatDatabase.closeDatabaseForUser(uid)
        val reloadedDb = com.msi.openchat.data.local.OpenChatDatabase.getInstance(context, uid)
        val reloadedSnapshot = reloadedDb.userEnvironmentStore().loadFromDiskIfNeeded()
        assertNotNull(reloadedSnapshot)
        assertEquals(2_000_000L, reloadedDb.userEnvironmentStore().getClearedAtMs("conv-a"))
        assertEquals(1_500_000L, reloadedDb.userEnvironmentStore().getClearedAtMs("conv-b"))

        com.msi.openchat.data.local.OpenChatDatabase.deleteDatabaseForUser(context, uid)
    }

    @Test
    fun testMessageClearWatermarkAndDeterministicOrdering() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val uid = "user_inbox_order_1"
        val convId = "conv_order_1"
        com.msi.openchat.data.local.OpenChatDatabase.deleteDatabaseForUser(context, uid)

        val db = com.msi.openchat.data.local.OpenChatDatabase.getInstance(context, uid)
        val envStore = db.userEnvironmentStore()
        val msgDao = db.messageDao()
        val convDao = db.conversationDao()

        envStore.setClearedAtMs(convId, 1795342000000L)

        val processor = com.msi.openchat.core.backend.inbox.ConversationInboxProcessor(
            context = context,
            messageDao = msgDao,
            conversationDao = convDao,
            currentUserIdProvider = { uid },
            clearedAtMsProvider = { cid -> envStore.getClearedAtMs(cid) },
            serverTimeOffsetProvider = { 0L }
        )

        // Message at/before cleared watermark must be rejected
        val staleMsg = Message(
            id = "m-stale",
            conversationId = convId,
            senderId = "peer-1",
            type = "text",
            content = "Old cleared text",
            createdAt = "2026-11-22T10:00:00Z",
            serverTimestampMs = 1795341500000L,
            seq = 1L
        )
        assertFalse(processor.processIncomingMessage(convId, staleMsg))
        assertEquals(0, msgDao.getMessageCount(convId))

        // Out-of-order delivery of newer messages must end up strictly chronological
        val msgLate = Message(
            id = "m-late",
            conversationId = convId,
            senderId = "peer-1",
            type = "text",
            content = "Third message",
            createdAt = "2026-11-22T10:25:00Z",
            serverTimestampMs = 1795343100000L,
            seq = 3L
        )
        val msgEarly = Message(
            id = "m-early",
            conversationId = convId,
            senderId = uid,
            type = "text",
            content = "First message",
            createdAt = "2026-11-22T10:15:00Z",
            serverTimestampMs = 1795342500000L,
            seq = 1L
        )
        val msgMidNoServerTs = Message(
            id = "m-mid",
            conversationId = convId,
            senderId = "peer-1",
            type = "text",
            content = "Second message",
            createdAt = "2026-11-22T10:20:00Z",
            serverTimestampMs = 0L,
            seq = 2L
        )

        assertTrue(processor.processIncomingMessage(convId, msgLate))
        assertTrue(processor.processIncomingMessage(convId, msgEarly))
        assertTrue(processor.processIncomingMessage(convId, msgMidNoServerTs))

        val stored = msgDao.getMessagesListForConversation(convId)
        assertEquals(listOf("m-early", "m-mid", "m-late"), stored.map { it.id })
        assertEquals(1795343100000L, msgDao.getMaxEffectiveTimestampMs(convId))

        // Partial deleteMessagesAtOrBefore removes early+mid while preserving late
        msgDao.deleteMessagesAtOrBefore(convId, 1795342900000L)
        val remaining = msgDao.getMessagesListForConversation(convId)
        assertEquals(listOf("m-late"), remaining.map { it.id })

        com.msi.openchat.data.local.OpenChatDatabase.deleteDatabaseForUser(context, uid)
    }

    @Test
    fun testHomeViewModelSelectionAndTabClear() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.msi.openchat.core.di.ServiceLocator.initialize(context)
        val sessionManager = com.msi.openchat.core.di.ServiceLocator.sessionManager
        val uid = "user_home_sel_1"
        sessionManager.saveSession("tok", "ref", uid, "sel@openchat.app")
        com.msi.openchat.core.di.ServiceLocator.onUserLoggedIn(uid)

        val vm = com.msi.openchat.feature.home.HomeViewModel()
        assertTrue(vm.uiState.value.selectedConversationIds.isEmpty())

        vm.enterSelectionMode("conv_1")
        assertEquals(setOf("conv_1"), vm.uiState.value.selectedConversationIds)

        vm.toggleConversationSelection("conv_2")
        assertEquals(setOf("conv_1", "conv_2"), vm.uiState.value.selectedConversationIds)

        vm.toggleConversationSelection("conv_1")
        assertEquals(setOf("conv_2"), vm.uiState.value.selectedConversationIds)

        // Switching away from Chats tab clears selection
        vm.selectTab(1)
        assertTrue(vm.uiState.value.selectedConversationIds.isEmpty())

        vm.selectTab(0)
        vm.enterSelectionMode("conv_3")
        assertEquals(setOf("conv_3"), vm.uiState.value.selectedConversationIds)
        vm.clearSelection()
        assertTrue(vm.uiState.value.selectedConversationIds.isEmpty())

        com.msi.openchat.core.di.ServiceLocator.onUserLoggedOut()
        sessionManager.clearSession()
    }

    @Test
    fun testHomeAndProfileAccountActionLayouts() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = androidx.appcompat.view.ContextThemeWrapper(baseContext, com.example.R.style.Theme_MyApplication)
        val inflater = android.view.LayoutInflater.from(themedContext)

        val homeBinding = com.example.databinding.FragmentHomeBinding.inflate(inflater)
        assertNotNull(homeBinding.layoutHomeToolbarNormal)
        assertNotNull(homeBinding.layoutHomeToolbarSelection)
        assertNotNull(homeBinding.btnSelectionClose)
        assertNotNull(homeBinding.textSelectionCount)
        assertNotNull(homeBinding.btnSelectionDelete)
        assertNotNull(homeBinding.layoutSearchBox)
        assertNotNull(homeBinding.etSearchFilter)
        assertNotNull(homeBinding.homePager)
        assertNotNull(homeBinding.homeBottomNavigation)

        val convBinding = com.example.databinding.ItemChatConversationBinding.inflate(inflater)
        assertNotNull(convBinding.rootConversationItem)
        assertNotNull(convBinding.imgSelectedCheck)

        val profileBinding = com.example.databinding.FragmentProfileBinding.inflate(inflater)
        assertNotNull(profileBinding.btnProfileMenu)
        assertNotNull(profileBinding.btnEditProfile)
        assertNotNull(profileBinding.layoutOtherUserActions)
        assertNotNull(profileBinding.btnProfileChat)
        assertNotNull(profileBinding.btnProfileCall)
    }

    @Test
    fun testChatsTabSwipeRefreshIntegration() = kotlinx.coroutines.runBlocking {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = androidx.appcompat.view.ContextThemeWrapper(baseContext, com.example.R.style.Theme_MyApplication)
        val inflater = android.view.LayoutInflater.from(themedContext)

        val chatsBinding = com.example.databinding.FragmentChatsBinding.inflate(inflater)
        assertNotNull(chatsBinding.swipeRefreshChats)
        assertNotNull(chatsBinding.chatRecyclerView)
        assertNotNull(chatsBinding.layoutEmptyChatsContainer)
        assertNotNull(chatsBinding.textEmptyChats)
        assertNotNull(chatsBinding.fabNewMessage)
        // Verify SwipeRefreshLayout directly wraps a container containing both RecyclerView and empty container
        assertTrue(chatsBinding.swipeRefreshChats.childCount >= 1)
        assertEquals(
            chatsBinding.chatRecyclerView.parent,
            chatsBinding.layoutEmptyChatsContainer.parent
        )
        assertEquals(
            chatsBinding.swipeRefreshChats,
            chatsBinding.chatRecyclerView.parent.parent
        )

        com.msi.openchat.core.di.ServiceLocator.initialize(baseContext)
        val sessionManager = com.msi.openchat.core.di.ServiceLocator.sessionManager
        val uid = "user_chats_refresh_1"
        sessionManager.saveSession("tok", "ref", uid, "refresh@openchat.app")
        com.msi.openchat.core.di.ServiceLocator.onUserLoggedIn(uid)

        val vm = com.msi.openchat.feature.home.HomeViewModel()
        assertFalse(vm.uiState.value.isRefreshingChats)

        // Trigger refresh and wait until coroutine settles while pumping Main Looper for ViewModelScope
        vm.refreshConversations()
        assertTrue(vm.uiState.value.isRefreshingChats)
        val deadline = System.currentTimeMillis() + 12000L
        while (vm.uiState.value.isRefreshingChats && System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            kotlinx.coroutines.delay(50)
        }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse(vm.uiState.value.isRefreshingChats)

        com.msi.openchat.core.di.ServiceLocator.onUserLoggedOut()
        sessionManager.clearSession()
    }
}
