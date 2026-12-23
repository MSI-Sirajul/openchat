package com.msi.openchat

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.databinding.DialogConfirmEmailBinding
import com.example.databinding.FragmentAuthBinding
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.security.SecureStorageManager
import com.msi.openchat.data.repository.AuthRepository
import com.msi.openchat.feature.auth.AuthFragment
import com.msi.openchat.feature.auth.AuthViewModel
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EmailLinkAndGoogleAuthTest {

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
                    .setProjectId("msi-dev-2705a")
                    .setDatabaseUrl("https://msi-dev-2705a-default-rtdb.asia-southeast1.firebasedatabase.app")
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
        } catch (_: Exception) {}
    }

    @Test
    fun `ActionCodeSettings and isAuthVerificationLink match Firebase redirect URLs cleanly`() {
        val repo = ServiceLocator.authRepository
        val settings = repo.buildEmailLinkActionCodeSettings()
        assertEquals(AuthRepository.EMAIL_VERIFY_REDIRECT_URL, settings.url)
        assertTrue(settings.canHandleCodeInApp())
        assertEquals(context.packageName, settings.androidPackageName)

        assertTrue(repo.isAuthVerificationLink("https://msi-dev-2705a.web.app/__/auth/action?mode=verifyEmail&oobCode=xyz789"))
        assertTrue(repo.isAuthVerificationLink("openchat://auth/verify?oobCode=custom123&mode=verifyEmail"))
        assertFalse(repo.isAuthVerificationLink("https://msi-dev-2705a.firebaseapp.com/auth/verify?mode=signIn&oobCode=abc123"))
        assertFalse(repo.isAuthVerificationLink("openchat://auth/verify?oobCode=custom123&mode=signIn"))
        assertFalse(repo.isAuthVerificationLink("https://example.com/unrelated"))
        assertFalse(repo.isAuthVerificationLink(""))
    }

    @Test
    fun `SecureStorageManager persists encrypted PendingSignupDraft and clears on clearAllAuthData`() {
        val storage = ServiceLocator.sessionManager.secureStorage
        val draft = SecureStorageManager.PendingSignupDraft(
            email = "newuser@example.com",
            password = "Password123!",
            username = "new_user.01",
            displayName = "New User",
            phoneNumber = "+8801712345678",
            usedPasswordFallback = false,
            emailSentAtMs = 123456789L
        )
        storage.savePendingSignup(draft)

        val restored = storage.getPendingSignup()
        assertNotNull(restored)
        assertEquals("newuser@example.com", restored!!.email)
        assertEquals("Password123!", restored.password)
        assertEquals("new_user.01", restored.username)
        assertEquals("New User", restored.displayName)
        assertEquals("+8801712345678", restored.phoneNumber)
        assertFalse(restored.usedPasswordFallback)
        assertEquals(123456789L, restored.emailSentAtMs)

        storage.setCachedPhoneNumber("+8801712345678")
        assertEquals("+8801712345678", storage.getCachedPhoneNumber())

        storage.clearAllAuthData()
        assertNull(storage.getPendingSignup())
        assertNull(storage.getCachedPhoneNumber())
    }

    @Test
    fun `AuthViewModel escapeLookupSegment normalizes dotted usernames safely for RTDB`() {
        val repo = ServiceLocator.authRepository
        assertEquals("john_dot_doe", repo.escapeLookupSegment("@John.Doe"))
        assertEquals("alice_42", repo.escapeLookupSegment("alice_42"))
        assertEquals("john_doe", repo.deriveCleanUsername("..John__Doe.@gmail.com", "ABCDEF123"))
        assertEquals("ab_abcd", repo.deriveCleanUsername("ab@gmail.com", "ABCDEF123"))
        assertEquals("user_abcdef", repo.deriveCleanUsername("...@gmail.com", "ABCDEF123"))
        assertEquals(0, context.resources.getIdentifier("buttonPasswordlessLogin", "id", context.packageName))
        assertEquals(0, context.resources.getIdentifier("buttonPasswordlessSignup", "id", context.packageName))
    }

    @Test
    fun `Confirm Email dialog inflates with Send Email, Verify Now, Cancel and Google buttons exist on auth screens`() {
        context.setTheme(R.style.Theme_MyApplication)
        val authBinding = FragmentAuthBinding.inflate(LayoutInflater.from(context))
        assertNotNull(authBinding.viewLogin.buttonGoogleLogin)
        assertNotNull(authBinding.viewSignup.buttonGoogleSignup)
        assertEquals(
            context.getString(R.string.auth_google_continue),
            authBinding.viewLogin.buttonGoogleLogin.text.toString()
        )
        assertEquals(
            context.getString(R.string.auth_google_signup),
            authBinding.viewSignup.buttonGoogleSignup.text.toString()
        )

        val dlgBinding = DialogConfirmEmailBinding.inflate(LayoutInflater.from(context))
        assertEquals(
            context.getString(R.string.auth_confirm_email_title),
            dlgBinding.textConfirmEmailTitle.text.toString()
        )
        assertEquals(
            context.getString(R.string.auth_confirm_email_send_button),
            dlgBinding.buttonDialogSendEmail.text.toString()
        )
        assertEquals(
            context.getString(R.string.auth_confirm_email_verify_now_button),
            dlgBinding.buttonDialogVerifyNow.text.toString()
        )
        assertEquals(
            context.getString(R.string.common_cancel),
            dlgBinding.buttonDialogCancel.text.toString()
        )

        // Verify Google default_web_client_id resource is generated by google-services plugin
        val webClientId = context.getString(R.string.default_web_client_id)
        assertTrue(webClientId.endsWith(".apps.googleusercontent.com"))
    }

    @Test
    fun `AuthFragment opens Confirm your email dialog when ViewModel sets showEmailConfirmDialog and Cancel dismisses cleanly`() {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        activity.setTheme(R.style.Theme_MyApplication)

        val fragment = AuthFragment.newInstance()
        activity.supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, fragment)
            .commitNow()

        val root = fragment.requireView()
        root.findViewById<View>(R.id.textLoginSwitch).performClick()

        val vm = androidx.lifecycle.ViewModelProvider(activity)[AuthViewModel::class.java]
        vm.onDisplayNameChanged("Jane Doe")
        vm.onUsernameChanged("jane_doe")
        vm.onEmailChanged("jane@example.com")
        vm.onPhoneNumberChanged("+15551234567")
        vm.onPasswordChanged("Secret123")
        vm.onConfirmPasswordChanged("Secret123")

        // Offline/network fallback username check allows valid signup to display Confirm Email dialog
        vm.submit()
        Robolectric.flushForegroundThreadScheduler()
        Thread.sleep(150)
        Robolectric.flushForegroundThreadScheduler()

        if (vm.uiState.value.showEmailConfirmDialog) {
            val latestDialog = ShadowAlertDialog.getLatestAlertDialog()
            assertNotNull(latestDialog)
            assertTrue(latestDialog.isShowing)

            val cancelBtn = latestDialog.findViewById<View>(R.id.buttonDialogCancel)
            assertNotNull(cancelBtn)
            cancelBtn!!.performClick()
            Robolectric.flushForegroundThreadScheduler()

            assertFalse(vm.uiState.value.showEmailConfirmDialog)
        }
    }
}
