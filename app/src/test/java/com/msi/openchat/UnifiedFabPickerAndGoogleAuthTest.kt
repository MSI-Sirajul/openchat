package com.msi.openchat

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.databinding.FragmentAuthBinding
import com.example.databinding.FragmentNewChatBinding
import com.example.databinding.ItemFriendBinding
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.ui.adapter.FriendAdapter
import com.msi.openchat.data.model.Friendship
import com.msi.openchat.data.model.Profile
import com.msi.openchat.feature.auth.AuthViewModel
import com.msi.openchat.feature.auth.DeviceTrustManager
import com.msi.openchat.feature.auth.GoogleAuthStep
import com.msi.openchat.feature.auth.PendingGoogleAuth
import com.msi.openchat.feature.chat.NewChatFragment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UnifiedFabPickerAndGoogleAuthTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.setTheme(R.style.Theme_MyApplication)
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApiKey("AIzaSyDummyTestKeyForRobolectric000000")
                    .setApplicationId("1:610942504921:android:79c60acb8ad7a63f81d3c8")
                    .setProjectId("msi-dev-2705a")
                    .setDatabaseUrl("https://msi-dev-2705a-default-rtdb.asia-southeast1.firebasedatabase.app")
                    .build()
            )
        }
        ServiceLocator.initialize(context)
        ServiceLocator.sessionManager.clearSession()
        DeviceTrustManager.clearCacheForTesting()
    }

    @After
    fun tearDown() {
        try {
            ServiceLocator.sessionManager.clearSession()
        } catch (_: Exception) {}
        DeviceTrustManager.clearCacheForTesting()
    }

    @Test
    fun `FriendAdapter shows 48dp audio and video call buttons and routes callbacks properly`() {
        val parent = FrameLayout(context)
        var chatClicked: String? = null
        var audioClicked: String? = null
        var videoClicked: String? = null

        val adapter = FriendAdapter(
            onAudioCallClick = { audioClicked = it.id },
            onVideoCallClick = { videoClicked = it.id },
            onFriendClick = { chatClicked = it.id }
        )

        val holder = adapter.onCreateViewHolder(parent, 0)
        val friendship = Friendship(
            id = "f-10",
            user1Id = "u1",
            user2Id = "u2",
            friendProfile = Profile(
                id = "u2",
                username = "rafiq",
                displayName = "Rafiq Hasan",
                onlineStatus = "online"
            )
        )
        holder.bind(friendship)

        val binding = ItemFriendBinding.bind(holder.itemView)
        assertEquals(View.VISIBLE, binding.btnFriendAudioCall.visibility)
        assertEquals(View.VISIBLE, binding.btnFriendVideoCall.visibility)
        assertEquals(View.GONE, binding.friendChatButton.visibility)

        val minTouchPx = context.resources.getDimensionPixelSize(R.dimen.oc_min_touch_target)
        assertEquals(minTouchPx, binding.btnFriendAudioCall.layoutParams.width)
        assertEquals(minTouchPx, binding.btnFriendAudioCall.layoutParams.height)
        assertEquals(minTouchPx, binding.btnFriendVideoCall.layoutParams.width)
        assertEquals(minTouchPx, binding.btnFriendVideoCall.layoutParams.height)

        assertTrue(binding.btnFriendAudioCall.contentDescription.toString().contains("Rafiq Hasan"))
        assertTrue(binding.btnFriendVideoCall.contentDescription.toString().contains("Rafiq Hasan"))

        binding.btnFriendAudioCall.performClick()
        assertEquals("f-10", audioClicked)
        binding.btnFriendVideoCall.performClick()
        assertEquals("f-10", videoClicked)
        binding.root.performClick()
        assertEquals("f-10", chatClicked)

        // Deleted user hides call icons
        holder.bind(
            friendship.copy(
                friendProfile = friendship.friendProfile!!.copy(isDeleted = true)
            )
        )
        assertEquals(View.GONE, binding.btnFriendAudioCall.visibility)
        assertEquals(View.GONE, binding.btnFriendVideoCall.visibility)
    }

    @Test
    fun `NewChatFragment supports all unified picker modes with proper titles`() {
        val cases = listOf(
            NewChatFragment.MODE_CHAT to R.string.new_chat_select_contact,
            NewChatFragment.MODE_AUDIO_CALL to R.string.new_chat_audio_call_title,
            NewChatFragment.MODE_VIDEO_CALL to R.string.new_chat_video_call_title,
            NewChatFragment.MODE_FRIENDS to R.string.new_chat_friends_title
        )

        for ((mode, expectedTitleRes) in cases) {
            val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
            activity.setTheme(R.style.Theme_MyApplication)
            val container = FrameLayout(activity).apply { id = View.generateViewId() }
            activity.setContentView(container)

            val fragment = NewChatFragment.newInstance(mode)
            activity.supportFragmentManager.beginTransaction()
                .replace(container.id, fragment)
                .commitNow()

            val binding = FragmentNewChatBinding.bind(fragment.requireView())
            assertEquals(activity.getString(expectedTitleRes), binding.textNewChatTitle.text.toString())
            assertEquals(View.VISIBLE, binding.btnActionNewContact.visibility)
            assertEquals(View.VISIBLE, binding.btnActionNewGroup.visibility)
        }
    }

    @Test
    fun `DeviceTrustManager persists stable app-scoped SHA-256 device key`() {
        val first = DeviceTrustManager.getDeviceId(context)
        assertTrue(first.startsWith("dev_"))
        assertTrue(DeviceTrustManager.isValidKey(first))

        DeviceTrustManager.clearCacheForTesting()
        val second = DeviceTrustManager.getDeviceId(context)
        assertEquals(first, second)

        val hashedA = DeviceTrustManager.hashToSafeKey("seed-a")
        val hashedB = DeviceTrustManager.hashToSafeKey("seed-b")
        assertNotEquals(hashedA, hashedB)
    }

    @Test
    fun `default_web_client_id matches google-services project and is not stale override`() {
        val webClientId = context.getString(R.string.default_web_client_id)
        assertTrue("Expected webClientId from google-services.json, got: $webClientId", webClientId.startsWith("610942504921-"))
        assertFalse(webClientId.startsWith("25829883247-"))
    }

    @Test
    fun `AuthFragment includes Google password setup view and AuthViewModel validates steps`() {
        val authBinding = FragmentAuthBinding.inflate(LayoutInflater.from(context))
        assertNotNull(authBinding.viewGooglePassword.scrollGooglePassword)
        assertNotNull(authBinding.viewGooglePassword.inputGooglePassword)
        assertNotNull(authBinding.viewGooglePassword.inputGoogleConfirmPassword)
        assertNotNull(authBinding.viewGooglePassword.buttonGooglePasswordSubmit)
        assertNotNull(authBinding.viewGooglePassword.buttonGooglePasswordCancel)
        assertEquals(View.GONE, authBinding.viewGooglePassword.root.visibility)

        val vm = AuthViewModel()
        val pending = PendingGoogleAuth(
            uid = "uid_test_1",
            email = "testuser@gmail.com",
            displayName = "Test User",
            username = "testuser",
            photoUrl = null,
            deviceId = DeviceTrustManager.getDeviceId(context),
            isNewUser = true
        )

        // New Google user setup validation
        vm.setPendingGoogleStateForTesting(GoogleAuthStep.SET_PASSWORD_NEW_USER, pending)
        assertEquals(GoogleAuthStep.SET_PASSWORD_NEW_USER, vm.uiState.value.googleAuthStep)
        vm.onGooglePasswordChanged("123")
        vm.submitGooglePasswordStep()
        assertEquals(context.getString(R.string.auth_error_short_password), vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.isLoading)

        vm.onGooglePasswordChanged("StrongPass123")
        vm.onGoogleConfirmPasswordChanged("Mismatch123")
        vm.submitGooglePasswordStep()
        assertEquals(context.getString(R.string.auth_error_password_mismatch), vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.isLoading)

        // New device verification blank check
        vm.setPendingGoogleStateForTesting(GoogleAuthStep.VERIFY_PASSWORD_NEW_DEVICE, pending.copy(isNewUser = false))
        assertEquals(GoogleAuthStep.VERIFY_PASSWORD_NEW_DEVICE, vm.uiState.value.googleAuthStep)
        vm.onGooglePasswordChanged("")
        vm.submitGooglePasswordStep()
        assertEquals(context.getString(R.string.auth_google_password_required), vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.isLoading)

        // Cancel clears pending state
        vm.cancelGooglePasswordStep()
        assertNull(vm.uiState.value.pendingGoogleAuth)
        assertEquals(GoogleAuthStep.NONE, vm.uiState.value.googleAuthStep)
        assertFalse(vm.uiState.value.isLoading)
    }
}
