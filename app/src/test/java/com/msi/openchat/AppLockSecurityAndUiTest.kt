package com.msi.openchat

import android.content.Context
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.os.Looper
import android.view.View
import android.widget.TableLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.example.MainActivity
import com.example.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.shape.RelativeCornerSize
import com.google.android.material.textfield.TextInputEditText
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.common.NetworkMonitor
import com.msi.openchat.core.common.NetworkStatus
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.AppThemeMode
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.feature.security.AppLockFragment
import com.msi.openchat.feature.security.AppLockViewModel
import com.msi.openchat.feature.settings.CustomizeThemeActivity
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppLockSecurityAndUiTest {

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
            ServiceLocator.sessionManager.secureStorage.setAppLockEnabled(false)
            ServiceLocator.sessionManager.secureStorage.setAppPin(null)
            ServiceLocator.sessionManager.secureStorage.setBiometricEnabled(false)
            ServiceLocator.sessionManager.secureStorage.setAppUnlocked(true)
            ServiceLocator.sessionManager.secureStorage.resetFailedAttempts()
            ServiceLocator.themeRuntime.resetAll()
            ServiceLocator.sessionManager.clearSession()
            ServiceLocator.userEnvironmentSyncManager.reset()
        } catch (_: Exception) {}
    }

    private fun pumpMainLooper(rounds: Int = 5) {
        repeat(rounds) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(15)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun waitUntil(timeoutMs: Long = 2000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setOfflineNetworkStatus(isConnected: Boolean) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (!isConnected && cm != null) {
            try {
                shadowOf(cm).setActiveNetworkInfo(null)
            } catch (_: Exception) {}
        }
        val monitor = ServiceLocator.networkMonitor
        val statusField = NetworkMonitor::class.java.getDeclaredField("_status")
        statusField.isAccessible = true
        val flow = statusField.get(monitor) as MutableStateFlow<NetworkStatus>
        flow.value = flow.value.copy(isConnected = isConnected)
    }

    @Test
    fun `AppLockFragment renders strict 1to1 circular keypad keys and contrast-safe colors across Light, Dark, and AMOLED`() {
        val modes = listOf(
            ThemeConfig(mode = AppThemeMode.LIGHT),
            ThemeConfig(mode = AppThemeMode.DARK),
            ThemeConfig(mode = AppThemeMode.DARK, global = com.msi.openchat.core.theme.GlobalThemeTokens(amoledPureBlack = true))
        )
        val digitBgByMode = mutableListOf<Int>()
        val lockBadgeColorByMode = mutableListOf<Int>()

        modes.forEach { cfg ->
            ServiceLocator.themeRuntime.applyConfig(cfg)
            val hostController = Robolectric.buildActivity(FragmentActivity::class.java).setup()
            val host = hostController.get()
            host.setTheme(R.style.Theme_MyApplication)
            if (cfg.global.amoledPureBlack) {
                host.theme.applyStyle(R.style.ThemeOverlay_OpenChat_Amoled, true)
            }
            try {
                val fragment = AppLockFragment.newInstance()
                host.supportFragmentManager.beginTransaction()
                    .replace(android.R.id.content, fragment)
                    .commitNow()
                pumpMainLooper(4)

                val root = fragment.requireView()
                val tableKeypad = root.findViewById<TableLayout>(R.id.table_keypad)
                assertFalse("TableLayout must not stretch columns into capsules", tableKeypad.isStretchAllColumns)
                assertFalse("Column 0 must not stretch into a horizontal capsule", tableKeypad.isColumnStretchable(0))

                val lockError = root.findViewById<TextView>(R.id.text_lock_error)
                assertEquals("Error text must start INVISIBLE to avoid keypad jump", View.INVISIBLE, lockError.visibility)

                val lockIcon = root.findViewById<View>(R.id.img_lock_icon)
                val badgeDrawable = lockIcon.background as? GradientDrawable
                assertNotNull("Lock icon must have tonal oval badge", badgeDrawable)
                assertEquals(GradientDrawable.OVAL, badgeDrawable!!.shape)
                lockBadgeColorByMode.add(badgeDrawable.color!!.defaultColor)

                val keyIds = listOf(
                    R.id.btn_key_0, R.id.btn_key_1, R.id.btn_key_2, R.id.btn_key_3,
                    R.id.btn_key_4, R.id.btn_key_5, R.id.btn_key_6, R.id.btn_key_7,
                    R.id.btn_key_8, R.id.btn_key_9
                )
                keyIds.forEach { id ->
                    val btn = root.findViewById<MaterialButton>(id)
                    assertEquals("Digit key must have 1:1 width == height", btn.layoutParams.height, btn.layoutParams.width)
                    assertTrue("Digit key width must be > 0", btn.layoutParams.width > 0)
                    assertEquals("Digit key must use circular 50% RelativeCornerSize", RelativeCornerSize(0.5f), btn.shapeAppearanceModel.topLeftCornerSize)
                    assertNotNull("Digit key must define rippleColor", btn.rippleColor)
                    val bgColor = btn.backgroundTintList!!.defaultColor
                    val textColor = btn.currentTextColor
                    val contrast = ColorUtils.calculateContrast(textColor, bgColor)
                    assertTrue("Insufficient digit contrast ($contrast) for mode ${cfg.mode}, amoled=${cfg.global.amoledPureBlack}", contrast >= 4.5)
                }

                digitBgByMode.add(root.findViewById<MaterialButton>(R.id.btn_key_1).backgroundTintList!!.defaultColor)

                listOf(R.id.btn_key_biometric, R.id.btn_key_backspace).forEach { id ->
                    val actionBtn = root.findViewById<MaterialButton>(id)
                    assertEquals("Action key must have 1:1 width == height", actionBtn.layoutParams.height, actionBtn.layoutParams.width)
                    assertEquals("Action key must use circular 50% RelativeCornerSize", RelativeCornerSize(0.5f), actionBtn.shapeAppearanceModel.topLeftCornerSize)
                    assertNotNull("Action key must define hover/press backgroundTintList", actionBtn.backgroundTintList)
                    assertNotNull("Action key must define rippleColor", actionBtn.rippleColor)
                }
            } finally {
                hostController.pause().stop().destroy()
                shadowOf(Looper.getMainLooper()).idle()
            }
        }

        assertNotEquals("Light vs Dark digit key surface must adapt", digitBgByMode[0], digitBgByMode[1])
        assertNotEquals("Light vs AMOLED lock badge must adapt", lockBadgeColorByMode[0], lockBadgeColorByMode[2])
    }

    @Test
    fun `App Lock locks immediately on Home background, Back exit, and Recents clear without locking during internal navigation`() {
        val uid = "applock_lifecycle_user"
        ServiceLocator.sessionManager.saveSession("tok_lock", "ref_lock", uid, "lock@openchat.app")
        ServiceLocator.onUserLoggedIn(uid)
        ServiceLocator.userEnvironmentSyncManager.markCompletedOfflineFallback(uid)
        val secureStorage = ServiceLocator.sessionManager.secureStorage
        secureStorage.setAppLockEnabled(true)
        secureStorage.setAppPin("1234")
        secureStorage.setAppUnlocked(true)

        val mainController = Robolectric.buildActivity(MainActivity::class.java).create().start().resume()
        val mainActivity = mainController.get()
        try {
            pumpMainLooper(5)
            // 1. Internal navigation: another Activity starts BEFORE MainActivity stops -> stays unlocked
            val customizeController = Robolectric.buildActivity(CustomizeThemeActivity::class.java).create().start().resume()
            pumpMainLooper(3)
            mainController.pause().stop()
            pumpMainLooper(2)
            assertTrue("Internal navigation to CustomizeThemeActivity must NOT lock the app", secureStorage.isAppUnlocked())

            // Return to MainActivity via onRestart->onStart->onResume, then close secondary activity
            mainController.restart().resume()
            pumpMainLooper(2)
            customizeController.pause().stop().destroy()
            pumpMainLooper(2)
            assertTrue(secureStorage.isAppUnlocked())

            // 2. Pressing Home (all activities stopped) -> MUST lock IMMEDIATELY (no 60s grace period)
            mainController.pause().stop()
            pumpMainLooper(2)
            assertFalse("Leaving via Home must immediately clear unlocked state", secureStorage.isAppUnlocked())
            assertTrue(OpenChatApplication.shouldEnforceAppLock())

            // Returning from Home MUST immediately display AppLockFragment
            mainController.restart().resume()
            pumpMainLooper(4)
            val fragmentAfterReturn = mainActivity.supportFragmentManager.findFragmentById(R.id.fragment_container)
            assertTrue("Returning after Home must immediately show AppLockFragment", fragmentAfterReturn is AppLockFragment)

            // 3. Pressing Back to finish MainActivity -> MUST lock immediately
            secureStorage.setAppUnlocked(true)
            mainActivity.finish()
            mainController.pause().stop().destroy()
            pumpMainLooper(2)
            assertFalse("Back exit finishing MainActivity must immediately lock app", secureStorage.isAppUnlocked())

            // 4. Clearing from Recents (onTaskRemoved path via OpenChatApplication.lockAppImmediatelyIfEnabled)
            secureStorage.setAppUnlocked(true)
            assertTrue(secureStorage.isAppUnlocked())
            OpenChatApplication.lockAppImmediatelyIfEnabled()
            assertFalse("Clearing from Recents must immediately lock app", secureStorage.isAppUnlocked())
        } finally {
            if (!mainActivity.isDestroyed) {
                mainController.pause().stop().destroy()
            }
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `AppLock Forgot PIN verifies account password, handles errors cleanly, updates PIN in Step 2, and unlocks`() {
        val uid = "reset_pin_user"
        val email = "resetuser@openchat.app"
        ServiceLocator.sessionManager.saveSession("tok_rst", "ref_rst", uid, email)
        ServiceLocator.sessionManager.saveFullCredentials(
            identifier = "resetuser",
            password = "SecretPassword1!",
            email = email,
            userId = uid,
            username = "resetuser"
        )
        val secureStorage = ServiceLocator.sessionManager.secureStorage
        secureStorage.setAppLockEnabled(true)
        secureStorage.setAppPin("1111")
        secureStorage.setAppUnlocked(false)

        // Simulate offline so AuthRepository.verifyCredentials exercises deterministic cached credential verification
        setOfflineNetworkStatus(false)

        val hostController = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val host = hostController.get()
        host.setTheme(R.style.Theme_MyApplication)
        try {
            val fragment = AppLockFragment.newInstance()
            host.supportFragmentManager.beginTransaction()
                .replace(android.R.id.content, fragment)
                .commitNow()
            pumpMainLooper(4)

            val vm = ViewModelProvider(host)[AppLockViewModel::class.java]
            val forgotBtn = fragment.requireView().findViewById<View>(R.id.btn_forgot_pin)
            forgotBtn.performClick()
            pumpMainLooper(4)

            val dialog = ShadowAlertDialog.getLatestDialog() as AlertDialog
            assertTrue("Forgot PIN must open modal dialog", dialog.isShowing)
            assertTrue(vm.uiState.value.showResetModal)
            assertEquals(1, vm.uiState.value.resetStep)
            assertEquals(email, vm.uiState.value.resetEmail)

            val inputs = findViewsOfType(dialog.window!!.decorView, TextInputEditText::class.java)
            assertTrue("Expected at least 4 TextInputEditTexts across Steps 1 & 2, got ${inputs.size}", inputs.size >= 4)
            val accountInput = inputs[0]
            val passwordInput = inputs[1]
            val newPinInput = inputs[2]
            val confirmPinInput = inputs[3]

            // Wrong password keeps dialog open in Step 1 with inline error
            accountInput.setText(email)
            passwordInput.setText("WrongPassword")
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            waitUntil(timeoutMs = 5000L) { !vm.uiState.value.isResetting && vm.uiState.value.resetError != null }
            assertTrue("Failed password check must NOT dismiss dialog", dialog.isShowing)
            assertEquals(1, vm.uiState.value.resetStep)
            assertNotNull(vm.uiState.value.resetError)

            // Correct password advances modal in place to Step 2
            passwordInput.setText("SecretPassword1!")
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            waitUntil { vm.uiState.value.resetStep == 2 && !vm.uiState.value.isResetting }
            assertTrue("Advancing to Step 2 must keep dialog open", dialog.isShowing)
            assertEquals(2, vm.uiState.value.resetStep)
            assertTrue("Step 2 New PIN input should be visible", newPinInput.isShown)
            assertEquals(
                host.getString(R.string.applock_save_pin_unlock),
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).text.toString()
            )

            // Mismatched PINs show error and keep Step 2 open
            newPinInput.setText("4321")
            confirmPinInput.setText("9999")
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            waitUntil { vm.uiState.value.resetError != null }
            assertTrue(dialog.isShowing)
            assertEquals(2, vm.uiState.value.resetStep)
            assertNotNull(vm.uiState.value.resetError)

            // Matching new 4-digit PIN updates SecureStorage, closes dialog, and unlocks
            newPinInput.setText("4321")
            confirmPinInput.setText("4321")
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            waitUntil { vm.uiState.value.isUnlocked && !dialog.isShowing }

            assertEquals("4321", secureStorage.getAppPin())
            assertTrue(vm.uiState.value.isUnlocked)
            assertTrue(secureStorage.isAppUnlocked())
            assertFalse(vm.uiState.value.showResetModal)
            assertFalse(dialog.isShowing)
        } finally {
            setOfflineNetworkStatus(true)
            hostController.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun <T : View> findViewsOfType(root: View, clazz: Class<T>): List<T> {
        val results = mutableListOf<T>()
        if (clazz.isInstance(root)) {
            results.add(clazz.cast(root)!!)
        }
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                results.addAll(findViewsOfType(root.getChildAt(i), clazz))
            }
        }
        return results
    }
}
