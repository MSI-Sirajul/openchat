package com.msi.openchat

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.databinding.FragmentAuthBinding
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.feature.auth.AuthFragment
import com.msi.openchat.feature.auth.AuthViewModel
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
class AuthUiIntegrationTest {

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
        } catch (_: Exception) {}
    }

    @Test
    fun `fragment_auth binding includes all login and signup elements`() {
        context.setTheme(R.style.Theme_MyApplication)
        val binding = FragmentAuthBinding.inflate(LayoutInflater.from(context))

        // Login views
        assertNotNull(binding.viewLogin.inputLoginIdentity)
        assertNotNull(binding.viewLogin.inputLoginPassword)
        assertNotNull(binding.viewLogin.checkRememberMe)
        org.junit.Assert.assertNull(binding.viewLogin.checkRememberMe.buttonTintList)
        org.junit.Assert.assertNull(binding.viewLogin.checkRememberMe.buttonIconDrawable)
        val buttonDrawable = androidx.core.widget.CompoundButtonCompat.getButtonDrawable(binding.viewLogin.checkRememberMe)
        assertNotNull(buttonDrawable)
        org.junit.Assert.assertTrue(buttonDrawable is android.graphics.drawable.StateListDrawable)
        binding.viewLogin.checkRememberMe.isChecked = false
        org.junit.Assert.assertFalse(binding.viewLogin.checkRememberMe.isChecked)
        binding.viewLogin.checkRememberMe.isChecked = true
        org.junit.Assert.assertTrue(binding.viewLogin.checkRememberMe.isChecked)
        assertNotNull(binding.viewLogin.textForgotPassword)
        assertNotNull(binding.viewLogin.buttonLogin)
        assertNotNull(binding.viewLogin.textLoginSwitch)
        assertNotNull(binding.viewLogin.cardLoginError)
        assertNotNull(binding.viewLogin.textLoginError)
        assertNotNull(binding.viewLogin.cardLoginSuccess)
        assertNotNull(binding.viewLogin.textLoginSuccess)
        assertNotNull(binding.viewLogin.progressLogin)

        // Signup views
        assertNotNull(binding.viewSignup.buttonSignupBack)
        assertNotNull(binding.viewSignup.inputSignupName)
        assertNotNull(binding.viewSignup.inputSignupUsername)
        assertNotNull(binding.viewSignup.inputSignupEmail)
        assertNotNull(binding.viewSignup.inputSignupPhone)
        assertNotNull(binding.viewSignup.inputSignupPassword)
        assertNotNull(binding.viewSignup.inputSignupConfirmPassword)
        assertNotNull(binding.viewSignup.buttonCreateAccount)
        assertNotNull(binding.viewSignup.textSignupSwitch)
        assertNotNull(binding.viewSignup.cardSignupError)
        assertNotNull(binding.viewSignup.textSignupError)
        assertNotNull(binding.viewSignup.cardSignupSuccess)
        assertNotNull(binding.viewSignup.textSignupSuccess)
        assertNotNull(binding.viewSignup.progressSignup)
    }

    @Test
    fun `AuthFragment toggles between login and signup and shows validation errors`() {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        activity.setTheme(R.style.Theme_MyApplication)

        val fragment = AuthFragment.newInstance()
        activity.supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, fragment)
            .commitNow()

        val root = fragment.requireView()
        val loginRoot = root.findViewById<View>(R.id.view_login)
        val signupRoot = root.findViewById<View>(R.id.view_signup)

        assertEquals(View.VISIBLE, loginRoot.visibility)
        assertEquals(View.GONE, signupRoot.visibility)

        // Empty login submit shows error on login card
        root.findViewById<View>(R.id.buttonLogin).performClick()
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.cardLoginError).visibility)

        // Verify Sign Up text is highlighted in blue
        val switchText = root.findViewById<android.widget.TextView>(R.id.textLoginSwitch)
        val spanned = switchText.text as android.text.Spanned
        val colorSpans = spanned.getSpans(0, spanned.length, android.text.style.ForegroundColorSpan::class.java)
        assertEquals(1, colorSpans.size)
        val spanStart = spanned.getSpanStart(colorSpans[0])
        val spanEnd = spanned.getSpanEnd(colorSpans[0])
        assertEquals(activity.getString(R.string.auth_signup_highlight), spanned.substring(spanStart, spanEnd))

        // Switch to signup via textLoginSwitch
        switchText.performClick()
        assertEquals(View.GONE, loginRoot.visibility)
        assertEquals(View.VISIBLE, signupRoot.visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.cardLoginError).visibility)

        // Switch back to login via buttonSignupBack
        root.findViewById<View>(R.id.buttonSignupBack).performClick()
        assertEquals(View.VISIBLE, loginRoot.visibility)
        assertEquals(View.GONE, signupRoot.visibility)
    }

    @Test
    fun `auth layouts inflate cleanly in dark mode configuration`() {
        val nightConfig = android.content.res.Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        val nightContext = context.createConfigurationContext(nightConfig)
        nightContext.setTheme(R.style.Theme_MyApplication)
        val binding = FragmentAuthBinding.inflate(LayoutInflater.from(nightContext))
        assertNotNull(binding.viewLogin.imgLoginLogo)
        assertNotNull(binding.viewSignup.imgSignupLogo)
    }

    @Test
    fun `AuthViewModel validates signup username and confirm password`() {
        val vm = AuthViewModel()
        vm.resetForm()
        vm.toggleAuthMode() // Switch to signup

        vm.onDisplayNameChanged("Test User")
        vm.onEmailChanged("test@example.com")
        vm.onPasswordChanged("secret123")
        vm.onConfirmPasswordChanged("secret123")
        vm.submit()
        assertEquals(
            context.getString(R.string.auth_error_username_required),
            vm.uiState.value.errorMessage
        )

        vm.onUsernameChanged("testuser")
        vm.onConfirmPasswordChanged("different")
        vm.submit()
        assertEquals(
            context.getString(R.string.auth_error_password_mismatch),
            vm.uiState.value.errorMessage
        )
    }

    @Test
    fun `AuthRepository validates emails and guards RTDB keys`() = kotlinx.coroutines.test.runTest {
        val repo = ServiceLocator.authRepository
        org.junit.Assert.assertTrue(repo.isValidEmailFormat("user@example.com"))
        org.junit.Assert.assertFalse(repo.isValidEmailFormat("user@invalid"))
        org.junit.Assert.assertFalse(repo.isValidEmailFormat("user @example.com"))

        org.junit.Assert.assertTrue(repo.isSafeRtdbKey("munna_123"))
        org.junit.Assert.assertFalse(repo.isSafeRtdbKey("john.doe"))
        org.junit.Assert.assertFalse(repo.isSafeRtdbKey("user/path"))
        org.junit.Assert.assertFalse(repo.isSafeRtdbKey(""))

        val malformedRes = repo.signIn("bad@domain", "secret123", rememberMe = false)
        org.junit.Assert.assertTrue(malformedRes is com.msi.openchat.core.common.Resource.Error)
        assertEquals(
            context.getString(R.string.auth_error_invalid_email),
            (malformedRes as com.msi.openchat.core.common.Resource.Error).message
        )
    }

    @Test
    fun `AuthViewModel rejects invalid password reset email before Firebase call`() {
        val vm = AuthViewModel()
        vm.resetForm()
        vm.sendPasswordReset("not-an-email")
        assertEquals(
            context.getString(R.string.auth_error_enter_valid_reset_email),
            vm.uiState.value.errorMessage
        )
    }
}
