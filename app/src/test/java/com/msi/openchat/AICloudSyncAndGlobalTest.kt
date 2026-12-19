package com.msi.openchat

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.databinding.FragmentSettingsBinding
import com.msi.openchat.core.ai.OpenChatAIEngine
import com.msi.openchat.core.ai.context.AIPromptManager
import com.msi.openchat.core.ai.provider.AIProviderType
import com.msi.openchat.core.ai.request.AIExecutionMode
import com.msi.openchat.core.ai.security.AICredentialManager
import com.msi.openchat.core.ai.security.NativeCredentialManager
import com.msi.openchat.core.ai.storage.OpenChatAIDatabase
import com.msi.openchat.core.ai.sync.AICloudSyncManager
import com.msi.openchat.core.ai.tools.AIToolCall
import com.msi.openchat.core.ai.tools.AIToolResult
import com.msi.openchat.core.ai.tools.AIWebToolsHelper
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.privacy.LocalCryptoManager
import com.msi.openchat.feature.ai.settings.OpenChatAISettingsActivity
import com.msi.openchat.feature.ai.settings.OpenChatAISettingsSection
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AICloudSyncAndGlobalTest {

    private lateinit var context: Context
    private lateinit var engine: OpenChatAIEngine
    private val testUid = "sync_user_alpha"

    private class FakeCloudBackend : AICloudSyncManager.CloudBackend {
        var authenticated = true
        var storedDoc: MutableMap<String, Any?>? = null
        var createCount = 0
        var updateCount = 0
        var lastCreatePayload: Map<String, Any?>? = null
        var lastUpdatePayload: Map<String, Any?>? = null

        override fun hasAuthenticatedSession(userId: String): Boolean = authenticated

        override suspend fun fetchDocument(userId: String): AICloudSyncManager.RemoteSnapshot {
            val doc = storedDoc ?: return AICloudSyncManager.RemoteSnapshot(exists = false)
            return AICloudSyncManager.RemoteSnapshot(
                exists = true,
                data = doc.toMap(),
                updatedAtMs = (doc["updatedAtMs"] as? Number)?.toLong() ?: 0L
            )
        }

        override suspend fun createDocument(userId: String, data: Map<String, Any?>) {
            createCount++
            lastCreatePayload = data.toMap()
            val resolved = data.toMutableMap()
            if (resolved["createdAt"] != null && resolved["createdAt"] !is com.google.firebase.Timestamp) {
                resolved["createdAt"] = com.google.firebase.Timestamp.now()
            }
            if (resolved["updatedAt"] != null && resolved["updatedAt"] !is com.google.firebase.Timestamp) {
                resolved["updatedAt"] = com.google.firebase.Timestamp.now()
            }
            storedDoc = resolved
        }

        override suspend fun updateDocument(userId: String, data: Map<String, Any?>) {
            updateCount++
            lastUpdatePayload = data.toMap()
            val merged = (storedDoc ?: mutableMapOf()).toMutableMap()
            merged.putAll(data)
            if (merged["updatedAt"] != null && merged["updatedAt"] !is com.google.firebase.Timestamp) {
                merged["updatedAt"] = com.google.firebase.Timestamp.now()
            }
            storedDoc = merged
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ServiceLocator.initialize(context)
        LocalCryptoManager.setTestMasterKeyOverride(LocalCryptoManager.generateEphemeralTestAesKey())
        clearLocalAiPrefs()
        OpenChatAIDatabase.setInMemoryInstanceForTests(context)
        engine = OpenChatAIEngine(context)
    }

    @After
    fun tearDown() {
        AIWebToolsHelper.setAllowLoopbackForTests(false)
        AIWebToolsHelper.setSearchEndpointsForTests(null, null)
        NativeCredentialManager.setDelegateOverride(null)
        engine.cloudSyncManager.resetForTesting()
        clearLocalAiPrefs()
        OpenChatAIDatabase.resetForTests()
    }

    private fun clearLocalAiPrefs() {
        context.getSharedPreferences("openchat_ai_encrypted_credentials", Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("openchat_ai_cloud_sync_meta", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun `cloud sync create and update match firestore schema and preserve user api keys`() = runBlocking {
        val backend = FakeCloudBackend()
        engine.cloudSyncManager.setBackendForTesting(backend)

        engine.providerManager.saveProviderApiKey(testUid, AIProviderType.OPENROUTER, "sk-or-v1-sync-secret")
        engine.providerManager.setActiveProvider(testUid, AIProviderType.OPENROUTER)
        engine.providerManager.saveSelectedModel(testUid, AIProviderType.OPENROUTER, "qwen/qwen3-coder:free", false)

        val settings = engine.getPersonalSettings(testUid)
        settings.globalAiEnabled = true
        settings.externalSearchEnabled = true
        settings.webReaderEnabled = false
        settings.externalCommandEnabled = true
        engine.savePersonalSettings(settings)

        val first = engine.cloudSyncManager.syncNow(testUid)
        assertTrue(first.success)
        assertTrue(first.uploadedToCloud)
        assertEquals(1, backend.createCount)
        assertEquals(0, backend.updateCount)

        val created = backend.lastCreatePayload!!
        assertEquals(testUid, created["userId"])
        assertNotNull(created["createdAt"])
        assertNotNull(created["updatedAt"])
        assertEquals("openrouter", created["activeProvider"])
        assertEquals(true, created["globalAiEnabled"])
        assertEquals(false, created["webReaderEnabled"])
        @Suppress("UNCHECKED_CAST")
        val providers = created["providers"] as Map<String, Map<String, Any?>>
        val openRouterMap = providers["openrouter"]!!
        assertEquals("sk-or-v1-sync-secret", openRouterMap["apiKey"])
        assertEquals("qwen/qwen3-coder:free", openRouterMap["selectedModelId"])
        assertNotNull(created["prefs"])

        // Modify model & resync -> must call updateDocument WITHOUT userId or createdAt
        engine.providerManager.saveSelectedModel(testUid, AIProviderType.OPENROUTER, "meta-llama/llama-3.3-70b-instruct:free", false)
        val second = engine.cloudSyncManager.syncNow(testUid)
        assertTrue(second.success)
        assertEquals(1, backend.createCount)
        assertEquals(1, backend.updateCount)

        val updated = backend.lastUpdatePayload!!
        assertFalse("updateDocument must omit immutable userId", updated.containsKey("userId"))
        assertFalse("updateDocument must omit immutable createdAt", updated.containsKey("createdAt"))
        assertNotNull(updated["updatedAt"])
    }

    @Test
    fun `legacy or incomplete remote document is repaired cleanly via full set instead of failing update`() = runBlocking {
        val backend = FakeCloudBackend()
        // Simulate a legacy doc missing createdAt/userId and containing a stale extra field
        backend.storedDoc = mutableMapOf(
            "activeProvider" to "gemini",
            "legacyExtraField" to "stale",
            "updatedAtMs" to 100L
        )
        engine.cloudSyncManager.setBackendForTesting(backend)
        engine.providerManager.setActiveProvider(testUid, AIProviderType.OPENROUTER)

        val result = engine.cloudSyncManager.syncNow(testUid, forceUpload = true)
        assertTrue(result.success)
        assertTrue(result.uploadedToCloud)
        assertEquals(1, backend.createCount)
        assertEquals(0, backend.updateCount)

        val repaired = backend.storedDoc!!
        assertEquals(testUid, repaired["userId"])
        assertTrue(repaired["createdAt"] is com.google.firebase.Timestamp)
        assertFalse(repaired.containsKey("legacyExtraField"))
    }

    @Test
    fun `built in native jni credentials are never uploaded to cloud sync`() = runBlocking {
        NativeCredentialManager.setDelegateOverride(object : NativeCredentialManager.NativeCredentialDelegate {
            override fun isAvailable(): Boolean = true
            override fun hasCredential(providerId: String): Boolean = providerId == "gemini"
            override fun getCredentialChars(providerId: String): CharArray? =
                if (providerId == "gemini") "AIzaNativeOnlyDoNotSync".toCharArray() else null
        })

        val backend = FakeCloudBackend()
        engine.cloudSyncManager.setBackendForTesting(backend)
        engine.providerManager.setActiveProvider(testUid, AIProviderType.GEMINI)

        val result = engine.cloudSyncManager.syncNow(testUid)
        assertTrue(result.success)

        @Suppress("UNCHECKED_CAST")
        val providers = backend.lastCreatePayload!!["providers"] as Map<String, Map<String, Any?>>
        val geminiMap = providers["gemini"]!!
        assertFalse("Built-in JNI credential must NOT leak into Firestore", geminiMap.containsKey("apiKey"))
    }

    @Test
    fun `fresh device login restores active provider, settings, global flags, and encrypted user key`() = runBlocking {
        val backend = FakeCloudBackend()
        val nowMs = System.currentTimeMillis()
        backend.storedDoc = mutableMapOf(
            "userId" to testUid,
            "masterAiEnabled" to true,
            "activeProvider" to "custom_openai",
            "executionMode" to "ADVANCED",
            "personality" to "CONCISE",
            "responseLength" to "SHORT",
            "responseLanguage" to "Bengali",
            "globalAiEnabled" to true,
            "externalSearchEnabled" to true,
            "webReaderEnabled" to true,
            "externalCommandEnabled" to false,
            "autoCloudSyncEnabled" to true,
            "updatedAtMs" to nowMs,
            "prefs" to mapOf(
                "memoryEnabled" to true,
                "userProfileMemoryEnabled" to false,
                "conversationMemoryEnabled" to true,
                "taskMemoryEnabled" to true,
                "smartSuggestionsEnabled" to false,
                "messageAssistanceEnabled" to true,
                "friendSearchEnabled" to true,
                "themeAssistanceEnabled" to true,
                "automationEnabled" to false,
                "streamingEnabled" to true,
                "allowFallback" to false,
                "syncPreferencesWithAccount" to true
            ),
            "providers" to mapOf(
                "gemini" to mapOf(
                    "providerType" to "gemini",
                    "displayName" to "Google Gemini",
                    "endpointUrl" to "https://generativelanguage.googleapis.com",
                    "selectedModelId" to "gemini-2.5-pro",
                    "autoSelectFree" to false,
                    "enabled" to true,
                    "updatedAtMs" to nowMs
                ),
                "openrouter" to mapOf(
                    "providerType" to "openrouter",
                    "displayName" to "OpenRouter",
                    "endpointUrl" to "https://openrouter.ai/api",
                    "autoSelectFree" to true,
                    "enabled" to true,
                    "apiKey" to "sk-or-restored-device2",
                    "updatedAtMs" to nowMs
                ),
                "custom_openai" to mapOf(
                    "providerType" to "custom_openai",
                    "displayName" to "Private Inference",
                    "endpointUrl" to "https://llm.example.org/v1",
                    "chatCompletionPath" to "/chat/completions",
                    "modelsPath" to "/models",
                    "selectedModelId" to "qwen2.5-72b",
                    "autoSelectFree" to false,
                    "enabled" to true,
                    "apiKey" to "sk-custom-restored-secret",
                    "updatedAtMs" to nowMs
                )
            )
        )

        // Wipe local DB & prefs to simulate logging in on a brand-new device
        clearLocalAiPrefs()
        OpenChatAIDatabase.setInMemoryInstanceForTests(context)
        val freshEngine = OpenChatAIEngine(context)
        freshEngine.cloudSyncManager.setBackendForTesting(backend)

        val restoreResult = freshEngine.cloudSyncManager.syncOnLogin(testUid)
        assertTrue(restoreResult.success)
        assertTrue(restoreResult.restoredFromCloud)

        assertEquals(AIProviderType.CUSTOM_OPENAI, freshEngine.providerManager.getActiveProviderType(testUid))
        val restoredSettings = freshEngine.getPersonalSettings(testUid)
        assertEquals("ADVANCED", restoredSettings.executionMode)
        assertEquals("Bengali", restoredSettings.responseLanguage)
        assertTrue(restoredSettings.globalAiEnabled)
        assertTrue(restoredSettings.externalSearchEnabled)
        assertFalse(restoredSettings.externalCommandEnabled)
        assertFalse(restoredSettings.allowFallback)

        val restoredCustomCfg = freshEngine.providerManager.getOrCreateProviderConfig(testUid, AIProviderType.CUSTOM_OPENAI)
        assertEquals("https://llm.example.org/v1", restoredCustomCfg.endpointUrl)
        assertEquals("qwen2.5-72b", restoredCustomCfg.selectedModelId)

        val customCred = freshEngine.credentialManager.inspectCredential(testUid, AIProviderType.CUSTOM_OPENAI)
        assertTrue(customCred.configured)
        assertEquals(AICredentialManager.CredentialSource.ENCRYPTED_LOCAL_STORAGE, customCred.source)
        val openRouterCred = freshEngine.credentialManager.inspectCredential(testUid, AIProviderType.OPENROUTER)
        assertTrue(openRouterCred.configured)
        assertEquals(AICredentialManager.CredentialSource.ENCRYPTED_LOCAL_STORAGE, openRouterCred.source)
    }

    @Test
    fun `global ai toggle gates prompt scope, tool registry, executor, and ssrf safe web reading`() {
        val settings = engine.getPersonalSettings(testUid)
        settings.globalAiEnabled = false
        engine.savePersonalSettings(settings)

        // 1. In-App Strict Mode check
        val inAppTools = engine.toolRegistry
            .getEnabledToolsForUser(testUid, settings, engine.permissionManager)
            .map { it.name }
        assertFalse(inAppTools.contains("web_search"))
        assertFalse(inAppTools.contains("read_website"))

        val deniedResult = engine.toolExecutor.execute(
            testUid,
            AIToolCall("call_web_1", "web_search", JSONObject().put("query", "latest android")),
            false
        )
        assertEquals(AIToolResult.Status.PERMISSION_DENIED, deniedResult.status)

        val inAppPrompt = AIPromptManager.buildSystemPrompt(settings, AIExecutionMode.BALANCED, emptyList(), null)
        assertTrue(inAppPrompt.contains("IN-APP ONLY MODE (STRICT)"))

        // 2. Enable Global AI Mode
        settings.globalAiEnabled = true
        settings.externalSearchEnabled = true
        settings.webReaderEnabled = true
        settings.externalCommandEnabled = true
        engine.savePersonalSettings(settings)

        val globalTools = engine.toolRegistry
            .getEnabledToolsForUser(testUid, settings, engine.permissionManager)
            .map { it.name }
        assertTrue(globalTools.contains("web_search"))
        assertTrue(globalTools.contains("read_website"))

        val globalPrompt = AIPromptManager.buildSystemPrompt(settings, AIExecutionMode.BALANCED, emptyList(), null)
        assertTrue(globalPrompt.contains("GLOBAL AI MODE ACTIVE"))

        // 3. SSRF guards (production validation with loopback disallowed)
        AIWebToolsHelper.setAllowLoopbackForTests(false)
        assertFalse(AIWebToolsHelper.validatePublicWebUrl("http://example.com").valid)
        assertFalse(AIWebToolsHelper.validatePublicWebUrl("https://127.0.0.1/admin").valid)
        assertFalse(AIWebToolsHelper.validatePublicWebUrl("https://169.254.169.254/latest/meta-data").valid)
        assertFalse(AIWebToolsHelper.validatePublicWebUrl("https://10.0.0.1/internal").valid)
        assertFalse(AIWebToolsHelper.validatePublicWebUrl("https://localhost:8080/health").valid)
        assertTrue(AIWebToolsHelper.validatePublicWebUrl("https://en.wikipedia.org/wiki/Android").valid)

        // 4. Local HttpServer end-to-end HTML extraction & Wikipedia OpenSearch fallback
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/article") { exchange ->
            val html = """
                <html><head><title>OpenChat Spec</title>
                <script>alert('xss');</script><style>.x{color:red;}</style></head>
                <body><h1>Global AI</h1><p>Works safely with verified public links.</p></body></html>
            """.trimIndent().toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, html.size.toLong())
            exchange.responseBody.use { it.write(html) }
        }
        server.createContext("/ddg") { exchange ->
            exchange.sendResponseHeaders(500, 0)
            exchange.responseBody.close()
        }
        server.createContext("/wiki") { exchange ->
            val json = """["openchat",["OpenChat AI"],["Secure messaging app"],["https://example.org/openchat"]]""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, json.size.toLong())
            exchange.responseBody.use { it.write(json) }
        }
        server.createContext("/news") { exchange ->
            exchange.sendResponseHeaders(500, 0)
            exchange.responseBody.close()
        }
        server.start()
        try {
            val port = server.address.port
            AIWebToolsHelper.setAllowLoopbackForTests(true)
            AIWebToolsHelper.setSearchEndpointsForTests(
                "http://127.0.0.1:$port/ddg",
                "http://127.0.0.1:$port/wiki"
            )
            AIWebToolsHelper.setExtendedSearchEndpointsForTests(
                "http://127.0.0.1:$port/news",
                null,
                null,
                null
            )

            val readJson = AIWebToolsHelper.readWebsite("http://127.0.0.1:$port/article")
            assertEquals("OpenChat Spec", readJson.getString("title"))
            val content = readJson.getString("content")
            assertTrue(content.contains("Global AI"))
            assertTrue(content.contains("Works safely"))
            assertFalse(content.contains("alert("))

            val searchJson = AIWebToolsHelper.searchWeb("openchat", 3)
            assertEquals("wikipedia_opensearch", searchJson.getString("source"))
            assertEquals(1, searchJson.getInt("count"))
        } finally {
            AIWebToolsHelper.resetTestHooks()
            server.stop(0)
        }
    }

    @Test
    fun `settings sync card and global ai panel ui render cleanly`() {
        val themedContext = ContextThemeWrapper(context, R.style.Theme_MyApplication)
        val settingsBinding = FragmentSettingsBinding.inflate(LayoutInflater.from(themedContext))
        assertNotNull(settingsBinding.cardSettingsAiSync)
        assertNotNull(settingsBinding.imgSettingsAiSyncArrow)
        assertEquals(View.VISIBLE, settingsBinding.cardSettingsAiSync.visibility)

        val controller = Robolectric.buildActivity(OpenChatAISettingsActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity.findViewById<View>(R.id.btn_ai_dash_sync))
        assertNotNull(activity.findViewById<View>(R.id.btn_providers_cloud_sync))

        activity.openSection(OpenChatAISettingsSection.GLOBAL_AI)
        assertEquals(OpenChatAISettingsSection.GLOBAL_AI, activity.getCurrentSection())
        assertNotNull(activity.findViewById<View>(R.id.switch_ai_global_master))
        assertNotNull(activity.findViewById<View>(R.id.btn_ai_global_sync_now))
    }

    @Test
    fun `backupNow checkCloudBackup restoreFromCloud and autoBackup toggle work end to end`() = runBlocking {
        val backend = FakeCloudBackend()
        engine.cloudSyncManager.setBackendForTesting(backend)

        // Initially nothing in cloud
        val emptyCheck = engine.cloudSyncManager.checkCloudBackup(testUid)
        assertTrue(emptyCheck.success)
        assertFalse(emptyCheck.found)

        // Configure OpenRouter + user key and run backupNow
        engine.providerManager.setActiveProvider(testUid, AIProviderType.OPENROUTER)
        engine.providerManager.saveProviderApiKey(testUid, AIProviderType.OPENROUTER, "sk-or-backup-now-123")

        val backupRes = engine.cloudSyncManager.backupNow(testUid)
        assertTrue(backupRes.success)
        assertTrue(backupRes.uploadedToCloud)

        // Mutate local provider to GEMINI, then call checkCloudBackup -> must NOT overwrite local state
        engine.providerManager.setActiveProvider(testUid, AIProviderType.GEMINI)
        val checkInfo = engine.cloudSyncManager.checkCloudBackup(testUid)
        assertTrue(checkInfo.success)
        assertTrue(checkInfo.found)
        assertTrue(checkInfo.backedUpAtMs > 0L)
        assertEquals("OpenRouter", checkInfo.activeProvider)
        assertEquals(1, checkInfo.configuredKeyCount)
        assertEquals(AIProviderType.GEMINI, engine.providerManager.getActiveProviderType(testUid))

        // Restore -> brings back OPENROUTER + encrypted key
        engine.credentialManager.clearUserApiKey(testUid, AIProviderType.OPENROUTER)
        val restoreRes = engine.cloudSyncManager.restoreFromCloud(testUid)
        assertTrue(restoreRes.success)
        assertTrue(restoreRes.restoredFromCloud)
        assertEquals(AIProviderType.OPENROUTER, engine.providerManager.getActiveProviderType(testUid))
        assertTrue(engine.credentialManager.hasEncryptedUserKey(testUid, AIProviderType.OPENROUTER))

        // Disable auto-backup -> persisted cleanly
        engine.cloudSyncManager.setAutoBackupEnabled(testUid, false)
        assertFalse(engine.cloudSyncManager.isAutoBackupEnabled(testUid))

        // Re-enable auto-backup -> persists & uploads immediately
        val reenableRes = engine.cloudSyncManager.setAutoBackupEnabled(testUid, true)
        assertTrue(engine.cloudSyncManager.isAutoBackupEnabled(testUid))
        assertNotNull(reenableRes)
        assertTrue(reenableRes!!.success)
    }

    @Test
    fun `rtdb payload converter strips firestore sentinels and extracts timestamp safely`() {
        val sample = mapOf(
            "userId" to testUid,
            "activeProvider" to "gemini",
            "updatedAtMs" to 1_750_000_000_000L,
            "createdAt" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
            "updatedAt" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
            "providers" to mapOf(
                "gemini" to mapOf("apiKey" to "sk-rtdb-test", "enabled" to true)
            )
        )
        val rtdb = AICloudSyncManager.toRtdbPayload(testUid, sample, includeCreatedAt = true)
        assertFalse(rtdb.containsKey("createdAt"))
        assertFalse(rtdb.containsKey("updatedAt"))
        assertEquals(testUid, rtdb["userId"])
        assertEquals(1_750_000_000_000L, rtdb["createdAtMs"])
        assertNotNull(rtdb["serverUpdatedAtMs"])

        val extracted = AICloudSyncManager.extractRemoteTimestampMs(
            mapOf("serverUpdatedAtMs" to 1_760_000_123_000L)
        )
        assertEquals(1_760_000_123_000L, extracted)
    }

    @Test
    fun `backup restore activity uses flat list design without cardviews and supports all 4 actions`() {
        val singletonSync = ServiceLocator.openChatAIEngine.cloudSyncManager
        val backend = FakeCloudBackend()
        singletonSync.setBackendForTesting(backend)
        ServiceLocator.openChatAIEngine.providerManager.setActiveProvider(testUid, AIProviderType.OPENROUTER)
        ServiceLocator.openChatAIEngine.providerManager.saveProviderApiKey(testUid, AIProviderType.OPENROUTER, "sk-ui-backup-test")

        try {
            val controller = Robolectric.buildActivity(com.msi.openchat.feature.backup.BackupRestoreActivity::class.java).setup()
            val activity = controller.get()
            activity.testUserIdOverride = testUid

            // Verify zero CardView / MaterialCardView in hierarchy
            fun hasAnyCardView(view: View): Boolean {
                if (view is androidx.cardview.widget.CardView) return true
                if (view is android.view.ViewGroup) {
                    for (i in 0 until view.childCount) {
                        if (hasAnyCardView(view.getChildAt(i))) return true
                    }
                }
                return false
            }
            val root = activity.findViewById<View>(R.id.backup_restore_root)
            assertFalse("Backup & Restore must use flat list rows without CardView", hasAnyCardView(root))

            val switchAuto = activity.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.switch_auto_backup)
            val btnBackupNow = activity.findViewById<View>(R.id.btn_backup_now)
            val btnCheck = activity.findViewById<View>(R.id.btn_check_cloud_backup)
            val btnRestore = activity.findViewById<View>(R.id.btn_restore_backup)
            val descCheck = activity.findViewById<android.widget.TextView>(R.id.desc_check_cloud_backup)

            assertNotNull(switchAuto)
            assertNotNull(btnBackupNow)
            assertNotNull(btnCheck)
            assertNotNull(btnRestore)

            fun waitUntil(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    org.robolectric.shadows.ShadowLooper.idleMainLooper()
                    if (predicate()) return
                    Thread.sleep(20L)
                }
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
            }

            // 1. Trigger Backup Now
            activity.runBackupNow()
            waitUntil { backend.createCount >= 1 }
            assertTrue(backend.createCount >= 1)

            // 2. Trigger Check Cloud Backup -> displays formatted date & time
            activity.runCheckCloudBackup()
            waitUntil { descCheck.text.toString().contains("Last backup:") }
            val checkText = descCheck.text.toString()
            assertTrue("Expected formatted backup timestamp in check description, got: $checkText", checkText.contains("Last backup:"))

            // 3. Mutate local state and restore via Restore action
            ServiceLocator.openChatAIEngine.providerManager.setActiveProvider(testUid, AIProviderType.GEMINI)
            activity.runRestoreBackup()
            waitUntil {
                ServiceLocator.openChatAIEngine.providerManager.getActiveProviderType(testUid) == AIProviderType.OPENROUTER
            }
            assertEquals(AIProviderType.OPENROUTER, ServiceLocator.openChatAIEngine.providerManager.getActiveProviderType(testUid))
        } finally {
            singletonSync.resetForTesting()
        }
    }

    @Test
    fun `room migration 1 to 2 adds global ai and cloud sync columns safely`() {
        val dbFile = File(context.cacheDir, "migration_test_v1_v2.db")
        if (dbFile.exists()) dbFile.delete()

        val rawDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        rawDb.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ai_personal_settings (
                userId TEXT NOT NULL PRIMARY KEY,
                activeProvider TEXT NOT NULL DEFAULT 'gemini',
                executionMode TEXT NOT NULL DEFAULT 'BALANCED',
                personality TEXT NOT NULL DEFAULT 'HELPFUL',
                responseLength TEXT NOT NULL DEFAULT 'BALANCED',
                responseLanguage TEXT NOT NULL DEFAULT 'Auto',
                memoryEnabled INTEGER NOT NULL DEFAULT 1,
                userProfileMemoryEnabled INTEGER NOT NULL DEFAULT 1,
                conversationMemoryEnabled INTEGER NOT NULL DEFAULT 1,
                taskMemoryEnabled INTEGER NOT NULL DEFAULT 1,
                smartSuggestionsEnabled INTEGER NOT NULL DEFAULT 1,
                messageAssistanceEnabled INTEGER NOT NULL DEFAULT 1,
                friendSearchEnabled INTEGER NOT NULL DEFAULT 1,
                themeAssistanceEnabled INTEGER NOT NULL DEFAULT 1,
                automationEnabled INTEGER NOT NULL DEFAULT 1,
                streamingEnabled INTEGER NOT NULL DEFAULT 1,
                allowFallback INTEGER NOT NULL DEFAULT 1,
                syncPreferencesWithAccount INTEGER NOT NULL DEFAULT 1,
                updatedAtMs INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        rawDb.execSQL("INSERT INTO ai_personal_settings (userId) VALUES ('mig_user')")
        rawDb.version = 1
        rawDb.close()

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(
                        db: androidx.sqlite.db.SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int
                    ) {
                        OpenChatAIDatabase.MIGRATION_1_2.migrate(db)
                    }
                })
                .build()
        )
        val migrated = helper.writableDatabase
        migrated.query("SELECT globalAiEnabled, externalSearchEnabled, webReaderEnabled, externalCommandEnabled, autoCloudSyncEnabled FROM ai_personal_settings WHERE userId = 'mig_user'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
            assertEquals(1, cursor.getInt(1))
            assertEquals(1, cursor.getInt(2))
            assertEquals(1, cursor.getInt(3))
            assertEquals(1, cursor.getInt(4))
        }
        helper.close()
        dbFile.delete()
    }
}
