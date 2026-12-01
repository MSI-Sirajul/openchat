package com.msi.openchat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.msi.openchat.core.backend.BackendManager
import com.msi.openchat.core.backend.ConnectionState
import com.msi.openchat.core.common.NetworkMonitor
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.AppThemeMode
import com.msi.openchat.core.ui.AppBackgroundConfig
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.service.call.CallSessionCoordinator
import com.msi.openchat.service.call.CallSessionGuard
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuthSyncAndRulesAuditTest {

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
    }

    @After
    fun tearDown() {
        ServiceLocator.sessionManager.resetAppBackground()
        ServiceLocator.sessionManager.clearSession()
    }

    private fun loadDatabaseRulesJson(): JSONObject {
        val candidates = listOf(
            File("database.rules.json"),
            File("../database.rules.json"),
            File("../../database.rules.json")
        )
        val rulesFile = candidates.firstOrNull { it.exists() && it.isFile }
        assertNotNull("database.rules.json must exist at repository root", rulesFile)
        return JSONObject(rulesFile!!.readText())
    }

    @Test
    fun `database rules place message write and receipt rules under messageId and index server_timestamp`() {
        val root = loadDatabaseRulesJson().getJSONObject("rules")
        val messagesConv = root.getJSONObject("messages").getJSONObject("\$conversationId")

        // Must NOT evaluate sender_id at $conversationId (which broke all message sends)
        assertFalse(messagesConv.has(".write"))

        // Read must verify participant membership in conversationId
        val convRead = messagesConv.getString(".read")
        assertTrue(convRead.contains("auth != null"))
        assertTrue(convRead.contains("auth.uid"))

        // Must index server_timestamp for .orderByChild("server_timestamp") queries
        val indexOn = messagesConv.getJSONArray(".indexOn")
        val indexedFields = (0 until indexOn.length()).map { indexOn.getString(it) }
        assertTrue(indexedFields.contains("server_timestamp"))

        // Message writes live under $messageId and verify sender_id == auth.uid
        val messageNode = messagesConv.getJSONObject("\$messageId")
        val msgWrite = messageNode.getString(".write")
        assertTrue(msgWrite.contains("sender_id"))
        assertTrue(msgWrite.contains("auth.uid"))

        val msgValidate = messageNode.getString(".validate")
        assertTrue(msgValidate.contains(".isString()"))
        assertFalse(msgValidate.contains(" is string"))

        // Verify all rule strings in database.rules.json have balanced parentheses & no invalid Firestore 'is <type>' syntax
        fun assertValidRuleExpressions(obj: JSONObject) {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = obj.get(key)
                if (value is JSONObject) {
                    assertValidRuleExpressions(value)
                } else if (value is String && (key == ".read" || key == ".write" || key == ".validate")) {
                    var depth = 0
                    for (ch in value) {
                        if (ch == '(') depth++
                        else if (ch == ')') depth--
                        assertTrue("Unmatched ')' in $key: $value", depth >= 0)
                    }
                    assertEquals("Unclosed '(' in $key: $value", 0, depth)
                    assertFalse("Invalid RTDB 'is string/number/bool' in $key: $value", Regex("\\bis\\s+(string|number|bool|int|map|list)\\b").containsMatchIn(value))
                }
            }
        }
        assertValidRuleExpressions(root)

        // Delivery/read receipts require status write rule for the conversation participant
        val statusRule = messageNode.getJSONObject("status").getString(".write")
        assertTrue(statusRule.contains("delivered"))
        assertTrue(statusRule.contains("read"))
        assertTrue(statusRule.contains("data.parent().exists()"))
    }

    @Test
    fun `database rules prevent unauthenticated directory dumps and allow owner deletion`() {
        val root = loadDatabaseRulesJson().getJSONObject("rules")

        // usernames, phone_numbers, and login_lookup must NOT allow parent list reads
        listOf("usernames", "phone_numbers", "login_lookup").forEach { table ->
            val node = root.getJSONObject(table)
            assertFalse("$table root must not have .read", node.has(".read"))
        }

        // Leaf nodes permit point lookup & owner delete (!newData.exists())
        val usernameWrite = root.getJSONObject("usernames").getJSONObject("\$username").getString(".write")
        assertTrue(usernameWrite.contains("!newData.exists()"))
        assertTrue(usernameWrite.contains("data.val() == auth.uid"))

        val phoneWrite = root.getJSONObject("phone_numbers").getJSONObject("\$phone").getString(".write")
        assertTrue(phoneWrite.contains("!newData.exists()"))
        assertTrue(phoneWrite.contains("data.val() == auth.uid"))

        val lookupLeaf = root.getJSONObject("login_lookup").getJSONObject("\$lookupKey")
        assertTrue(lookupLeaf.getBoolean(".read"))
        assertTrue(lookupLeaf.getString(".write").contains("!newData.exists()"))
    }

    @Test
    fun `database rules scope calls, signaling, conversations, friend_requests, notifications, and media`() {
        val root = loadDatabaseRulesJson().getJSONObject("rules")

        // Calls must be query-scoped by caller_id / receiver_id
        listOf("audioCalls", "videoCalls", "calls").forEach { callTable ->
            val callNode = root.getJSONObject(callTable)
            assertTrue(callNode.getString(".read").contains("query.equalTo == auth.uid"))
            val idx = callNode.getJSONArray(".indexOn")
            val fields = (0 until idx.length()).map { idx.getString(it) }
            assertTrue(fields.contains("caller_id"))
            assertTrue(fields.contains("receiver_id"))
        }

        // Call signaling writes require membership in the parent call session
        assertTrue(
            root.getJSONObject("audioCallSignaling")
                .getJSONObject("\$callId")
                .getJSONObject("\$msgId")
                .getString(".write")
                .contains("audioCalls")
        )
        assertTrue(
            root.getJSONObject("videoCallSignaling")
                .getJSONObject("\$callId")
                .getJSONObject("\$msgId")
                .getString(".write")
                .contains("videoCalls")
        )

        // Conversations root only writable for owner delete; peer writes restricted to $otherUserId
        val convUser = root.getJSONObject("conversations").getJSONObject("\$userId")
        assertEquals("auth != null && auth.uid == \$userId && !newData.exists()", convUser.getString(".write"))
        assertTrue(convUser.has("\$otherUserId"))
        assertTrue(convUser.getJSONObject("\$otherUserId").getString(".write").contains("cleared_at_ms"))

        // friend_requests readable only by owner $userId
        val reqUser = root.getJSONObject("friend_requests").getJSONObject("\$userId")
        assertEquals("auth != null && auth.uid == \$userId", reqUser.getString(".read"))
        assertTrue(reqUser.has("\$requestId"))

        // incoming call banners cannot be hijacked by arbitrary callers
        val incomingAudio = root.getJSONObject("users")
            .getJSONObject("\$userId")
            .getJSONObject("incomingAudioCall")
        assertTrue(incomingAudio.getString(".write").contains("data.child('caller_id').val() == auth.uid"))

        // media_metadata & conversation_media cannot remain wide open at root
        val mediaMeta = root.getJSONObject("media_metadata")
        assertFalse(mediaMeta.has(".read"))
        assertEquals("auth != null && auth.uid == \$userId", mediaMeta.getJSONObject("\$userId").getString(".read"))

        val convMedia = root.getJSONObject("conversation_media")
        assertFalse(convMedia.has(".read"))
        assertTrue(convMedia.getJSONObject("\$conversationId").getString(".read").contains("auth.uid"))
    }

    @Test
    fun `AppBackgroundManager rejects cleartext http and external paths while caching allowed local bitmaps`() {
        assertFalse(AppBackgroundManager.isAllowedBackgroundSource("http://example.com/bg.jpg"))
        assertTrue(AppBackgroundManager.isAllowedBackgroundSource("https://example.com/bg.jpg"))
        assertTrue(AppBackgroundManager.isAllowedBackgroundSource("content://media/external/images/1"))

        val forbiddenFile = File("/etc/passwd")
        assertFalse(AppBackgroundManager.isAllowedLocalBackgroundFile(context, forbiddenFile))

        val traversalFile = File(context.filesDir, "backgrounds/../../outside.jpg")
        assertFalse(AppBackgroundManager.isAllowedLocalBackgroundFile(context, traversalFile))

        val bgDir = File(context.filesDir, "backgrounds").apply { mkdirs() }
        val allowedFile = File(bgDir, "unit_test_bg.png")
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.BLUE)
        FileOutputStream(allowedFile).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        assertTrue(AppBackgroundManager.isAllowedLocalBackgroundFile(context, allowedFile))

        val imageView = ImageView(context)
        // Cleartext http URL must be hidden
        AppBackgroundManager.applyBackground(
            imageView = imageView,
            scrimView = null,
            config = AppBackgroundConfig(type = AppBackgroundConfig.TYPE_IMAGE, value = "http://insecure.local/a.png"),
            isDark = false,
            forHome = false
        )
        assertEquals(View.GONE, imageView.visibility)

        // Allowed app-private image must display cleanly
        AppBackgroundManager.applyBackground(
            imageView = imageView,
            scrimView = null,
            config = AppBackgroundConfig(type = AppBackgroundConfig.TYPE_IMAGE, value = allowedFile.absolutePath),
            isDark = true,
            forHome = false
        )
        assertEquals(View.VISIBLE, imageView.visibility)
        assertNotNull(imageView.drawable)

        allowedFile.delete()
    }

    @Test
    fun `AuthRepository RTDB key validation and ThemeManager dark mode resolution remain consistent`() = runBlocking {
        val authRepo = ServiceLocator.authRepository
        assertTrue(authRepo.isSafeRtdbKey("uname_alice"))
        assertTrue(authRepo.isSafeRtdbKey("phone_p_15551234567"))
        assertFalse(authRepo.isSafeRtdbKey("alice.smith"))
        assertFalse(authRepo.isSafeRtdbKey("a/b"))
        assertFalse(authRepo.isSafeRtdbKey("   "))

        assertNull(authRepo.resolveEmailFromIdentifier("   "))

        ServiceLocator.themeManager.setThemeMode(AppThemeMode.DARK)
        assertTrue(ServiceLocator.themeManager.isDarkMode(context))

        ServiceLocator.themeManager.setThemeMode(AppThemeMode.LIGHT)
        assertFalse(ServiceLocator.themeManager.isDarkMode(context))
    }

    @Test
    fun `BackendManager outbox enqueues optimistic message and subscribeConversation closes cleanly`() = runBlocking {
        val uid = "audit_sender_1"
        val peer = "audit_peer_2"
        val convId = "direct_${uid}_${peer}"
        ServiceLocator.sessionManager.saveSession("tok_audit", null, uid, "audit@openchat.app")
        ServiceLocator.onUserLoggedIn(uid)

        val job = launch {
            BackendManager.subscribeConversation(convId).collect { }
        }
        val sent = BackendManager.sendMessage(
            conversationId = convId,
            type = "text",
            content = "Hello Audit",
            recipientId = peer
        )
        assertEquals("Hello Audit", sent.content)
        assertEquals(uid, sent.senderId)

        val stored = ServiceLocator.database.messageDao().getMessagesListForConversation(convId)
        assertTrue(stored.any { it.id == sent.id && it.content == "Hello Audit" })
        job.cancel()
    }

    @Test
    fun `CallSessionGuard and CallSessionCoordinator unregister cleanly on blank or matching callId`() {
        val audioId = CallSessionGuard.generateAudioCallId()
        assertTrue(CallSessionGuard.isAudioCallId(audioId))
        assertFalse(CallSessionGuard.isVideoCall(audioId, null))

        CallSessionGuard.registerAudioCall(audioId)
        assertTrue(CallSessionGuard.isAudioCallActive())
        assertFalse(CallSessionGuard.isVideoCallActive())

        // Passing blank callId to CallSessionCoordinator must clean up CallSessionGuard
        CallSessionCoordinator.unregisterActiveCall("")
        assertFalse(CallSessionGuard.isAnyCallActive())
        assertNull(CallSessionCoordinator.currentCallId.value)

        // Exact-ID unregister clears guard when only CallSessionGuard held it
        val videoId = CallSessionGuard.generateVideoCallId()
        assertTrue(CallSessionGuard.isVideoCall(videoId, null))
        CallSessionGuard.registerVideoCall(videoId)
        assertTrue(CallSessionGuard.isVideoCallActive())
        CallSessionCoordinator.unregisterActiveCall(videoId)
        assertFalse(CallSessionGuard.isAnyCallActive())
    }

    @Test
    fun `BackendManager logout resets connection state cleanly and NetworkMonitor exposes status`() = runBlocking {
        val uid = "audit_logout_user"
        ServiceLocator.sessionManager.saveSession("tok_logout", null, uid, "logout@openchat.app")
        BackendManager.onUserLoggedIn(context, uid)

        val job = launch {
            BackendManager.subscribeConversation("direct_${uid}_peer9").collect { }
        }
        BackendManager.onUserLoggedOut()
        assertEquals(ConnectionState.Offline, BackendManager.connectionState.value)
        assertNull(BackendManager.currentFirebaseUser.value)
        job.cancel()

        val monitor = NetworkMonitor(context)
        assertNotNull(monitor.status.value)
    }
}
