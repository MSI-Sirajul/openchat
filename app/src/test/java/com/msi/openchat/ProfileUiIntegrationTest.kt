package com.msi.openchat

import android.content.Context
import android.content.res.Configuration
import android.view.LayoutInflater
import android.view.View
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.databinding.FragmentProfileBinding
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.data.model.Profile
import com.msi.openchat.feature.profile.ProfileFragment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProfileUiIntegrationTest {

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
                    .build()
            )
        }
        ServiceLocator.initialize(context)
        ServiceLocator.sessionManager.clearSession()
    }

    @After
    fun tearDown() {
        try {
            ServiceLocator.sessionManager.clearSession()
            ServiceLocator.userRepository.clearCache()
        } catch (_: Exception) {}
    }

    @Test
    fun `fragment_profile binding resolves all profile ids and detail rows`() {
        context.setTheme(R.style.Theme_MyApplication)
        val binding = FragmentProfileBinding.inflate(LayoutInflater.from(context))

        assertNotNull(binding.profileScrollView)
        assertNotNull(binding.btnBack)
        assertNotNull(binding.btnProfileMenu)
        assertNotNull(binding.imgProfileAvatar)
        assertNotNull(binding.btnChangePhoto)
        assertNotNull(binding.txtProfileName)
        assertNotNull(binding.txtProfileUsername)
        assertNotNull(binding.profileDetailsCard)
        assertNotNull(binding.itemProfileName.profileNameValue)
        assertNotNull(binding.itemProfileUsername.profileUsernameValue)
        assertNotNull(binding.itemProfileEmail.profileEmailValue)
        assertNotNull(binding.itemProfileBio.profileBioValue)
        assertNotNull(binding.itemProfileStatus.profileDetailStatus)
        assertNotNull(binding.itemProfileStatus.profileStatusDot)
        assertNotNull(binding.btnEditProfile)
        assertNotNull(binding.btnCancelEdit)
        assertNotNull(binding.cardProfileEditForm)
        assertNotNull(binding.cardProfileUnavailable)
        assertNotNull(binding.layoutOtherUserActions)
    }

    @Test
    fun `fragment_profile inflates cleanly in dark mode configuration`() {
        val nightConfig = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                Configuration.UI_MODE_NIGHT_YES
        }
        val nightContext = context.createConfigurationContext(nightConfig)
        nightContext.setTheme(R.style.Theme_MyApplication)

        val binding = FragmentProfileBinding.inflate(LayoutInflater.from(nightContext))
        assertNotNull(binding.profileDetailsCard)
        assertNotNull(binding.btnEditProfile)
        assertNotNull(binding.itemProfileBio.profileBioValue)
    }

    @Test
    fun `ProfileFragment renders self profile and toggles edit mode cleanly`() {
        val testUserId = "user_test_profile_1"
        ServiceLocator.sessionManager.saveSession(
            accessToken = "test_token",
            refreshToken = "test_refresh",
            userId = testUserId,
            email = "sirajul@example.com"
        )
        ServiceLocator.userRepository.cacheProfile(
            Profile(
                id = testUserId,
                displayName = "Sirajul Islam",
                username = "sirajul_islam",
                email = "sirajul@example.com",
                bio = "Building OpenChat",
                onlineStatus = "online"
            )
        )

        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        activity.setTheme(R.style.Theme_MyApplication)

        val fragment = ProfileFragment.newInstance(testUserId)
        activity.supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, fragment)
            .commitNow()

        val root = fragment.requireView()
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.profileDetailsCard).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.cardProfileEditForm).visibility)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.btnEditProfile).visibility)

        root.findViewById<View>(R.id.btnEditProfile).performClick()
        assertEquals(View.GONE, root.findViewById<View>(R.id.profileDetailsCard).visibility)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.cardProfileEditForm).visibility)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.btnCancelEdit).visibility)

        root.findViewById<View>(R.id.btnCancelEdit).performClick()
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.profileDetailsCard).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.cardProfileEditForm).visibility)
    }

    @Test
    fun `ProfileFragment shows Profile Unavailable and hides actions for deleted peer`() {
        val currentUid = "user_viewer_1"
        val deletedPeerId = "user_deleted_peer_1"
        ServiceLocator.sessionManager.saveSession(
            accessToken = "test_token",
            refreshToken = "test_refresh",
            userId = currentUid,
            email = "viewer@example.com"
        )
        ServiceLocator.userRepository.cacheProfile(
            Profile(
                id = deletedPeerId,
                displayName = "OpenChat User",
                isDeleted = true,
                onlineStatus = "offline"
            )
        )

        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        activity.setTheme(R.style.Theme_MyApplication)

        val fragment = ProfileFragment.newInstance(deletedPeerId)
        activity.supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, fragment)
            .commitNow()

        val root = fragment.requireView()
        assertEquals(
            context.getString(R.string.home_openchat_user),
            root.findViewById<android.widget.TextView>(R.id.txtProfileName).text.toString()
        )
        assertEquals(View.GONE, root.findViewById<View>(R.id.txtProfileUsername).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.profileDetailsCard).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.cardProfileEditForm).visibility)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.cardProfileUnavailable).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.layoutOtherUserActions).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.btnEditProfile).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.btnProfileMenu).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.btnChangePhoto).visibility)
    }
}
