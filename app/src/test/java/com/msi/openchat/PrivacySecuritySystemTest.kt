package com.msi.openchat

import android.content.Context
import android.net.Uri
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.databinding.ActivityPrivacySecurityBinding
import com.msi.openchat.core.notification.NotificationRepository
import com.msi.openchat.core.privacy.ChatPrivacyManager
import com.msi.openchat.core.privacy.LocalCryptoManager
import com.msi.openchat.core.privacy.LocalDataCleanupManager
import com.msi.openchat.core.privacy.NotificationPrivacyController
import com.msi.openchat.core.privacy.PrivacyConfig
import com.msi.openchat.core.privacy.PrivacyPinManager
import com.msi.openchat.core.privacy.PrivacyRepository
import com.msi.openchat.core.privacy.PrivateMediaVaultManager
import com.msi.openchat.core.privacy.ScreenSecurityManager
import com.msi.openchat.core.theme.AppThemeMode
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.theme.ThemeResolver
import com.msi.openchat.feature.privacy.PrivacySecurityActivity
import com.msi.openchat.feature.privacy.PrivacySecurityThemeApplier
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.nio.charset.StandardCharsets
import javax.crypto.AEADBadTagException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrivacySecuritySystemTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        LocalCryptoManager.setTestMasterKeyOverride(LocalCryptoManager.generateEphemeralTestAesKey())
        context.getSharedPreferences("openchat_privacy_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("openchat_privacy_pin_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        PrivacyRepository.resetInstanceForTests()
        ChatPrivacyManager.relockAllConversations()
        PrivateMediaVaultManager.wipeAllVaultContent(context)
    }

    @After
    fun tearDown() {
        PrivateMediaVaultManager.wipeAllVaultContent(context)
        ChatPrivacyManager.relockAllConversations()
        PrivacyRepository.resetInstanceForTests()
        LocalCryptoManager.setTestMasterKeyOverride(null)
    }

    @Test
    fun localCryptoManager_roundTripsAesGcmAndRejectsTamperingAndWrongAad() {
        val secret = "Top secret OpenChat local payload".toByteArray(StandardCharsets.UTF_8)
        val aad = "vault:item-1".toByteArray(StandardCharsets.UTF_8)

        val envelope = LocalCryptoManager.encryptBytes(secret, aad)
        assertFalse(envelope.contentEquals(secret))
        assertArrayEquals(secret, LocalCryptoManager.decryptBytes(envelope, aad))

        // Tamper ciphertext byte -> AEADBadTagException
        val tampered = envelope.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 0xFF).toByte()
        try {
            LocalCryptoManager.decryptBytes(tampered, aad)
            fail("Expected AEADBadTagException for tampered ciphertext")
        } catch (_: AEADBadTagException) {
            // expected
        }

        // Wrong AAD -> AEADBadTagException
        try {
            LocalCryptoManager.decryptBytes(envelope, "vault:item-2".toByteArray(StandardCharsets.UTF_8))
            fail("Expected AEADBadTagException for mismatched AAD")
        } catch (_: AEADBadTagException) {
            // expected
        }

        // UTF-8 helper round trip
        val encUtf8 = LocalCryptoManager.encryptUtf8("hello-privacy", "ctx")
        assertEquals("hello-privacy", LocalCryptoManager.decryptUtf8(encUtf8, "ctx"))

        // PBKDF2 constant-time compare
        val salt = LocalCryptoManager.generateRandomBytes(16)
        val h1 = LocalCryptoManager.derivePinHash("7391", salt, 10_000)
        val h2 = LocalCryptoManager.derivePinHash("7391", salt, 10_000)
        val h3 = LocalCryptoManager.derivePinHash("7392", salt, 10_000)
        assertTrue(LocalCryptoManager.constantTimeEquals(h1, h2))
        assertFalse(LocalCryptoManager.constantTimeEquals(h1, h3))
    }

    @Test
    fun privacyPinManager_neverStoresPlaintextPin_validatesChangePinAndRateLimits() {
        assertTrue(PrivacyPinManager.setNewPinAndEnableLock(context, "8426"))
        assertTrue(PrivacyPinManager.hasPinConfigured(context))

        val pinPrefs = context.getSharedPreferences("openchat_privacy_pin_prefs", Context.MODE_PRIVATE)
        pinPrefs.all.values.forEach { value ->
            assertFalse(
                "Plaintext PIN must never be stored in openchat_privacy_pin_prefs",
                value.toString().contains("8426")
            )
        }

        assertTrue(PrivacyPinManager.verifyPin(context, "8426").matched)
        assertFalse(PrivacyPinManager.verifyPin(context, "1111").matched)

        // changePin requires current PIN
        assertFalse(PrivacyPinManager.changePin(context, "0000", "9513"))
        assertTrue(PrivacyPinManager.changePin(context, "8426", "9513"))
        assertFalse(PrivacyPinManager.verifyPin(context, "8426").matched)
        assertTrue(PrivacyPinManager.verifyPin(context, "9513").matched)

        // Trigger rate limiting after 5 consecutive failures
        var lastResult = PrivacyPinManager.verifyPin(context, "0001")
        for (i in 2..5) {
            lastResult = PrivacyPinManager.verifyPin(context, "000$i")
        }
        assertTrue("Expected lockout after 5 wrong PIN attempts", lastResult.lockedOut)
        assertTrue(PrivacyPinManager.isLockedOut(context))
        assertTrue(PrivacyPinManager.getRemainingLockoutMs(context) > 0L)

        // Even the real PIN is rejected while locked out
        val blocked = PrivacyPinManager.verifyPin(context, "9513")
        assertFalse(blocked.matched)
        assertTrue(blocked.lockedOut)

        // Once lockout expires, reset clears it and real PIN succeeds
        val futureMs = System.currentTimeMillis() + 400_000L
        assertEquals(0L, PrivacyPinManager.getRemainingLockoutMs(context, futureMs))
        PrivacyPinManager.resetRateLimit(context)
        assertTrue(PrivacyPinManager.verifyPin(context, "9513").matched)
    }

    @Test
    fun privacyRepository_persistsAllSectionsAndSyncsLockScreenPrivacyWithNotifications() {
        val repo = PrivacyRepository.getInstance(context)
        repo.update { b ->
            b.appLockEnabled = true
            b.lockOnBackground = false
            b.lockOnScreenOff = true
            b.lockOnRestart = true
            b.inactivityTimeoutSeconds = 300
            b.globalScreenProtection = true
            b.screenRecordingProtection = true
            b.recentAppsProtection = true
            b.hideLockedChatPreviews = false
            b.autoRelockChats = true
            b.autoCleanupEnabled = false
            b.cleanupRetentionDays = 14
            b.cleanupOnLogout = true
            b.messagePrivacyMode = PrivacyConfig.NotificationPrivacyMode.SENDER_ONLY
            b.groupPrivacyMode = PrivacyConfig.NotificationPrivacyMode.HIDE_CONTENT
            b.socialPrivacyMode = PrivacyConfig.NotificationPrivacyMode.GENERIC_PRIVATE
            b.missedCallPrivacyMode = PrivacyConfig.NotificationPrivacyMode.SENDER_ONLY
            b.hideLockScreenContent = true
            b.autoLockRulesEnabled = true
            b.backgroundProtectionEnabled = true
            b.inactivityProtectionEnabled = true
        }

        // Reload fresh repository instance from SharedPreferences
        PrivacyRepository.resetInstanceForTests()
        val loaded = PrivacyRepository.getInstance(context).config
        assertTrue(loaded.appLockEnabled)
        assertFalse(loaded.lockOnBackground)
        assertEquals(300, loaded.inactivityTimeoutSeconds)
        assertTrue(loaded.globalScreenProtection)
        assertTrue(loaded.screenRecordingProtection)
        assertTrue(loaded.recentAppsProtection)
        assertFalse(loaded.hideLockedChatPreviews)
        assertEquals(14, loaded.cleanupRetentionDays)
        assertTrue(loaded.cleanupOnLogout)
        assertEquals(PrivacyConfig.NotificationPrivacyMode.SENDER_ONLY, loaded.messagePrivacyMode)
        assertEquals(PrivacyConfig.NotificationPrivacyMode.HIDE_CONTENT, loaded.groupPrivacyMode)
        assertEquals(PrivacyConfig.NotificationPrivacyMode.GENERIC_PRIVATE, loaded.socialPrivacyMode)
        assertEquals(PrivacyConfig.NotificationPrivacyMode.SENDER_ONLY, loaded.missedCallPrivacyMode)
        assertTrue(loaded.hideLockScreenContent)
        assertTrue(NotificationRepository.getInstance(context).config.hideLockScreenContent)
    }

    @Test
    fun screenSecurityManager_evaluatesGlobalRecordingPerScreenAndBackgroundRules() {
        val base = PrivacyConfig.Builder()
            .apply {
                globalScreenProtection = false
                screenRecordingProtection = false
                protectedChatScreenSecurity = true
                privateMediaViewerSecurity = true
                lockedSectionScreenSecurity = true
                recentAppsProtection = true
            }.build()

        assertFalse(ScreenSecurityManager.shouldApplyFlagSecure(base, ScreenSecurityManager.ScreenSurface.STANDARD, false))
        assertTrue(ScreenSecurityManager.shouldApplyFlagSecure(base, ScreenSecurityManager.ScreenSurface.STANDARD, true))
        assertTrue(ScreenSecurityManager.shouldApplyFlagSecure(base, ScreenSecurityManager.ScreenSurface.PROTECTED_CHAT, false))
        assertTrue(ScreenSecurityManager.shouldApplyFlagSecure(base, ScreenSecurityManager.ScreenSurface.PRIVATE_MEDIA_VIEWER, false))
        assertTrue(ScreenSecurityManager.shouldApplyFlagSecure(base, ScreenSecurityManager.ScreenSurface.LOCKED_SECTION, false))

        val global = PrivacyConfig.Builder(base).apply { globalScreenProtection = true }.build()
        assertTrue(ScreenSecurityManager.shouldApplyFlagSecure(global, ScreenSecurityManager.ScreenSurface.STANDARD, false))

        val recordingOnly = PrivacyConfig.Builder(base).apply { screenRecordingProtection = true }.build()
        assertTrue(ScreenSecurityManager.shouldApplyFlagSecure(recordingOnly, ScreenSecurityManager.ScreenSurface.STANDARD, false))
    }

    @Test
    fun chatPrivacyManager_handlesLockHideRedactAndAutoRelock() {
        PrivacyPinManager.setNewPinAndEnableLock(context, "1234")
        val convId = "conv_secret_42"

        assertFalse(ChatPrivacyManager.isLocked(context, convId))
        assertFalse(ChatPrivacyManager.requiresAuthToOpen(context, convId))

        ChatPrivacyManager.setLocked(context, convId, true)
        assertTrue(ChatPrivacyManager.isLocked(context, convId))
        assertTrue(ChatPrivacyManager.requiresAuthToOpen(context, convId))
        assertTrue(ChatPrivacyManager.shouldRedactPreview(context, convId))

        ChatPrivacyManager.markUnlocked(convId)
        assertFalse(ChatPrivacyManager.requiresAuthToOpen(context, convId))
        assertFalse(ChatPrivacyManager.shouldRedactPreview(context, convId))

        // Auto re-lock on chat exit
        ChatPrivacyManager.onChatClosed(context, convId)
        assertTrue(ChatPrivacyManager.requiresAuthToOpen(context, convId))

        // Hidden chat also requires auth and clears on relockAllConversations
        val hiddenId = "conv_hidden_99"
        ChatPrivacyManager.setHidden(context, hiddenId, true)
        assertTrue(ChatPrivacyManager.isHidden(context, hiddenId))
        assertTrue(ChatPrivacyManager.requiresAuthToOpen(context, hiddenId))
        ChatPrivacyManager.markUnlocked(hiddenId)
        ChatPrivacyManager.relockAllConversations()
        assertTrue(ChatPrivacyManager.requiresAuthToOpen(context, hiddenId))
    }

    @Test
    fun privateMediaVaultManager_encryptsWithoutDeletingOriginal_blocksTraversalAndWipes() {
        val originalDir = File(context.cacheDir, "user_gallery_sim").apply { mkdirs() }
        val originalFile = File(originalDir, "holiday.jpg")
        val rawPayload = "FAKE_JPEG_BYTES_1234567890_SECRET".toByteArray(StandardCharsets.UTF_8)
        originalFile.writeBytes(rawPayload)

        val item = PrivateMediaVaultManager.importFromUri(
            context,
            Uri.fromFile(originalFile),
            "holiday.jpg",
            "image/jpeg"
        )
        assertTrue("Original source file must never be deleted", originalFile.exists())
        assertEquals(1, PrivateMediaVaultManager.getItemCount(context))

        // Verify stored blob is encrypted (does not contain plaintext)
        val vaultDir = PrivateMediaVaultManager.getVaultDirectory(context)
        val storedBlob = File(vaultDir, item.fileName)
        assertTrue(storedBlob.exists())
        assertFalse(String(storedBlob.readBytes(), StandardCharsets.ISO_8859_1).contains("FAKE_JPEG_BYTES"))

        // Decrypt exact bytes
        val decrypted = PrivateMediaVaultManager.readDecryptedBytes(context, item.id)
        assertArrayEquals(rawPayload, decrypted)

        // Path traversal must be rejected
        val resolveMethod = PrivateMediaVaultManager::class.java.getDeclaredMethod(
            "resolveSafeVaultFile",
            File::class.java,
            String::class.java
        ).apply { isAccessible = true }
        try {
            resolveMethod.invoke(null, vaultDir, "../escape.enc")
            fail("Expected IOException / SecurityException for path traversal")
        } catch (e: InvocationTargetException) {
            assertTrue(e.targetException is IOException || e.targetException is SecurityException)
        }

        // Delete single item & verify wipe
        assertTrue(PrivateMediaVaultManager.deleteItem(context, item.id))
        assertEquals(0, PrivateMediaVaultManager.getItemCount(context))

        PrivateMediaVaultManager.importBytes(context, rawPayload, "second.png", "image/png")
        assertEquals(1, PrivateMediaVaultManager.getItemCount(context))
        PrivateMediaVaultManager.wipeAllVaultContent(context)
        assertEquals(0, PrivateMediaVaultManager.getItemCount(context))
        originalFile.delete()
    }

    @Test
    fun localDataCleanupManager_respectsRetentionCutoff_skipsVaultAndHonorsLogoutFlag() {
        val now = System.currentTimeMillis()
        val oldTime = now - (10L * 24L * 60L * 60L * 1000L)
        val cutoff = now - (7L * 24L * 60L * 60L * 1000L)

        val tempOld = File(context.cacheDir, "temp_old.tmp").apply {
            writeText("old temporary data")
            setLastModified(oldTime)
        }
        val tempFresh = File(context.cacheDir, "temp_fresh.tmp").apply {
            writeText("fresh temporary data")
            setLastModified(now)
        }
        val thumbDir = File(context.cacheDir, "openchat_image_cache").apply { mkdirs() }
        val thumbOld = File(thumbDir, "thumb_old.bin").apply {
            writeText("old thumbnail")
            setLastModified(oldTime)
        }

        // Add an encrypted vault item to guarantee cleanup NEVER touches vault files
        val vaultItem = PrivateMediaVaultManager.importBytes(
            context,
            "precious".toByteArray(),
            "keep.jpg",
            "image/jpeg"
        )
        val vaultFile = File(PrivateMediaVaultManager.getVaultDirectory(context), vaultItem.fileName)
        vaultFile.setLastModified(oldTime)

        val cfg = PrivacyConfig.Builder().apply {
            cleanupTempFiles = true
            cleanupThumbnails = true
            cleanupCachedMedia = false
            cleanupDownloads = false
            cleanupSecurityCaches = false
        }.build()

        val result = LocalDataCleanupManager.executeCleanup(context, cfg, cutoff, now)
        assertTrue(result.deletedFiles >= 2)
        assertFalse("Old temp file should be cleaned", tempOld.exists())
        assertTrue("Fresh temp file should be retained", tempFresh.exists())
        assertFalse("Old thumbnail should be cleaned", thumbOld.exists())
        assertTrue("Private vault file must NEVER be deleted by cache cleanup", vaultFile.exists())
        assertEquals(1, PrivateMediaVaultManager.getItemCount(context))

        // Logout cleanup only runs when enabled
        PrivacyRepository.getInstance(context).update { b -> b.cleanupOnLogout = false }
        val skipped = LocalDataCleanupManager.runLogoutCleanupIfEnabled(context)
        assertEquals(0, skipped.deletedFiles)
        assertTrue(tempFresh.exists())

        PrivacyRepository.getInstance(context).update { b ->
            b.cleanupOnLogout = true
            b.cleanupTempFiles = true
        }
        val ran = LocalDataCleanupManager.runLogoutCleanupIfEnabled(context)
        assertTrue(ran.deletedFiles >= 1)
        assertFalse(tempFresh.exists())
        assertTrue(vaultFile.exists())
    }

    @Test
    fun notificationPrivacyController_coversAllModesLockedChatsAndMandatoryIncomingCalls() {
        val fullCfg = PrivacyConfig.Builder().apply {
            messagePrivacyMode = PrivacyConfig.NotificationPrivacyMode.SHOW_FULL
            hideMessagePreview = false
            hideSenderInfo = false
            hideLockScreenContent = false
            disableSensitivePreviews = false
        }.build()

        val full = NotificationPrivacyController.resolve(
            context, fullCfg, NotificationPrivacyController.Category.DIRECT_MESSAGE, "c1", "Alice", "Meet at 5"
        )
        assertEquals("Alice", full.title)
        assertEquals("Meet at 5", full.body)
        assertTrue(full.allowDirectReply)
        assertEquals(NotificationCompat.VISIBILITY_PUBLIC, full.visibility)

        val senderOnly = NotificationPrivacyController.resolve(
            context,
            PrivacyConfig.Builder(fullCfg).apply {
                messagePrivacyMode = PrivacyConfig.NotificationPrivacyMode.SENDER_ONLY
            }.build(),
            NotificationPrivacyController.Category.DIRECT_MESSAGE, "c1", "Alice", "Meet at 5"
        )
        assertEquals("Alice", senderOnly.title)
        assertFalse(senderOnly.body.contains("Meet at 5"))
        assertFalse(senderOnly.allowDirectReply)

        val hideContent = NotificationPrivacyController.resolve(
            context,
            PrivacyConfig.Builder(fullCfg).apply {
                messagePrivacyMode = PrivacyConfig.NotificationPrivacyMode.HIDE_CONTENT
            }.build(),
            NotificationPrivacyController.Category.DIRECT_MESSAGE, "c1", "Alice", "Meet at 5"
        )
        assertFalse(hideContent.title.contains("Alice"))
        assertFalse(hideContent.body.contains("Meet at 5"))
        assertFalse(hideContent.allowDirectReply)

        val generic = NotificationPrivacyController.resolve(
            context,
            PrivacyConfig.Builder(fullCfg).apply {
                messagePrivacyMode = PrivacyConfig.NotificationPrivacyMode.GENERIC_PRIVATE
            }.build(),
            NotificationPrivacyController.Category.DIRECT_MESSAGE, "c1", "Alice", "Meet at 5"
        )
        assertFalse(generic.title.contains("Alice"))
        assertFalse(generic.body.contains("Meet at 5"))
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, generic.visibility)

        // Global toggles & locked/hidden chat redaction
        val lockedCfg = PrivacyConfig.Builder(fullCfg).apply {
            lockedConversationIds = linkedSetOf("conv_locked")
            hiddenConversationIds = linkedSetOf("conv_hidden")
            redactLockedChatNotifications = true
        }.build()
        val lockedNotif = NotificationPrivacyController.resolve(
            context, lockedCfg, NotificationPrivacyController.Category.DIRECT_MESSAGE, "conv_locked", "Bob", "Secret PIN"
        )
        assertFalse(lockedNotif.body.contains("Secret PIN"))
        assertFalse(lockedNotif.allowDirectReply)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, lockedNotif.visibility)

        val hiddenNotif = NotificationPrivacyController.resolve(
            context, lockedCfg, NotificationPrivacyController.Category.DIRECT_MESSAGE, "conv_hidden", "Eve", "Hidden"
        )
        assertEquals(PrivacyConfig.NotificationPrivacyMode.GENERIC_PRIVATE, hiddenNotif.effectiveMode)
        assertFalse(hiddenNotif.allowDirectReply)

        // Mandatory incoming call alert is always preserved with quick actions enabled
        val strictCfg = PrivacyConfig.Builder(fullCfg).apply {
            hideMessagePreview = true
            hideSenderInfo = true
            hideLockScreenContent = true
            disableSensitivePreviews = true
        }.build()
        val callNotif = NotificationPrivacyController.resolve(
            context, strictCfg, NotificationPrivacyController.Category.INCOMING_CALL, "c1", "Incoming Call", "Alice is calling"
        )
        assertEquals("Incoming Call", callNotif.title)
        assertEquals("Alice is calling", callNotif.body)
        assertTrue(callNotif.allowQuickActions)
        assertFalse(callNotif.redacted)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, callNotif.visibility)
    }

    @Test
    fun privacySecurityActivity_launchesAndAppliesLightDarkAndAmoledThemes() {
        val controller = Robolectric.buildActivity(PrivacySecurityActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity.findViewById(R.id.toolbar_privacy_security))
        assertNotNull(activity.findViewById(R.id.switch_privacy_app_lock))

        val themedCtx = ContextThemeWrapper(activity, R.style.Theme_MyApplication)
        val binding = ActivityPrivacySecurityBinding.inflate(LayoutInflater.from(themedCtx))

        val resolver = ThemeResolver()
        val defaultCfg = ThemeConfig()
        val light = resolver.resolve(context, defaultCfg.copy(mode = AppThemeMode.LIGHT), false)
        val dark = resolver.resolve(context, defaultCfg.copy(mode = AppThemeMode.DARK), true)
        val amoled = resolver.resolve(
            context,
            defaultCfg.copy(
                mode = AppThemeMode.DARK,
                global = defaultCfg.global.copy(amoledPureBlack = true)
            ),
            true
        )

        PrivacySecurityThemeApplier.applyDashboard(activity, binding, light)
        PrivacySecurityThemeApplier.applyDashboard(activity, binding, dark)
        PrivacySecurityThemeApplier.applyDashboard(activity, binding, amoled)
        controller.pause().stop().destroy()
    }

    @Test
    fun settingsLayout_migratedInlineLockControlsToPrivacySecurityCard() {
        val themedCtx = ContextThemeWrapper(context, R.style.Theme_MyApplication)
        val root = LayoutInflater.from(themedCtx).inflate(R.layout.fragment_settings, null, false)
        assertNotNull(root.findViewById<View>(R.id.card_privacy_security))
        assertNotNull(root.findViewById<View>(R.id.text_privacy_security_title))
        assertNotNull(root.findViewById<View>(R.id.text_privacy_security_summary))

        val pkg = context.packageName
        assertEquals(0, context.resources.getIdentifier("switch_app_lock", "id", pkg))
        assertEquals(0, context.resources.getIdentifier("btn_change_pin", "id", pkg))
        assertEquals(0, context.resources.getIdentifier("switch_biometric", "id", pkg))
        assertNull(root.findViewById<View?>(context.resources.getIdentifier("layout_biometric_toggle", "id", pkg)))
    }
}
