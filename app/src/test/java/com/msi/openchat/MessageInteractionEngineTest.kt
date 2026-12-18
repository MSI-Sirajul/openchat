package com.msi.openchat

import com.msi.openchat.core.common.MessageReactionKeys
import com.msi.openchat.data.local.JsonMessageDao
import com.msi.openchat.data.local.entity.MessageEntity
import com.msi.openchat.data.model.Message
import com.msi.openchat.feature.chat.interaction.MessageAction
import com.msi.openchat.feature.chat.interaction.MessageInteractionPolicy
import com.msi.openchat.feature.chat.interaction.MessageLinkPreviewEngine
import com.msi.openchat.feature.chat.interaction.MessageLocalStateStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageInteractionEngineTest {

    private fun sampleMessage(
        id: String = UUID.randomUUID().toString(),
        senderId: String = "u1",
        type: String = "text",
        content: String = "Hello OpenChat!",
        mediaUrl: String? = null,
        isDeleted: Boolean = false
    ) = Message(
        id = id,
        conversationId = "direct_u1_u2",
        senderId = senderId,
        type = type,
        content = content,
        mediaUrl = mediaUrl,
        isDeletedForEveryone = isDeleted
    )

    @Test
    fun policy_outgoingVsIncoming_permissionsAreStrict() {
        val outgoing = sampleMessage(senderId = "me")
        val incoming = sampleMessage(senderId = "friend")

        // Outgoing can edit & delete for everyone
        assertTrue(MessageInteractionPolicy.canEdit(outgoing, "me"))
        assertTrue(MessageInteractionPolicy.canDeleteForEveryone(outgoing, "me"))

        // Incoming cannot edit or delete for everyone by default
        assertFalse(MessageInteractionPolicy.canEdit(incoming, "me"))
        assertFalse(MessageInteractionPolicy.canDeleteForEveryone(incoming, "me"))
        // Unless explicitly granted moderator permission
        assertTrue(MessageInteractionPolicy.canDeleteForEveryone(incoming, "me", hasModeratorDeletePermission = true))

        // Both can react, reply, forward, copy, pin, star, translate, speak
        assertTrue(MessageInteractionPolicy.canReact(incoming))
        assertTrue(MessageInteractionPolicy.canReply(incoming))
        assertTrue(MessageInteractionPolicy.canForward(incoming))
        assertTrue(MessageInteractionPolicy.canCopy(incoming))
        assertTrue(MessageInteractionPolicy.canPin(incoming))
        assertTrue(MessageInteractionPolicy.canStar(incoming))
        assertTrue(MessageInteractionPolicy.canTranslate(incoming))
        assertTrue(MessageInteractionPolicy.canSpeak(incoming))

        // Primary menu includes Edit for outgoing, excludes Edit for incoming
        assertTrue(MessageInteractionPolicy.primaryActions(outgoing, "me", false).contains(MessageAction.EDIT))
        assertFalse(MessageInteractionPolicy.primaryActions(incoming, "me", false).contains(MessageAction.EDIT))

        // Deleted tombstone disables react/reply/forward/edit/pin
        val deleted = sampleMessage(senderId = "me", isDeleted = true)
        assertFalse(MessageInteractionPolicy.canReact(deleted))
        assertFalse(MessageInteractionPolicy.canReply(deleted))
        assertFalse(MessageInteractionPolicy.canForward(deleted))
        assertFalse(MessageInteractionPolicy.canEdit(deleted, "me"))
    }

    @Test
    fun reactions_encodeDecodeAndToggleCounts() {
        val heart = "❤️"
        assertEquals(heart, MessageReactionKeys.decodeKey(MessageReactionKeys.encodeKey(heart)))

        val special = "a.b/c#d[e]\$f"
        val encoded = MessageReactionKeys.encodeKey(special)
        assertFalse(encoded.contains('.'))
        assertFalse(encoded.contains('/'))
        assertFalse(encoded.contains('#'))
        assertFalse(encoded.contains('['))
        assertFalse(encoded.contains(']'))
        assertFalse(encoded.contains('$'))
        assertEquals(special, MessageReactionKeys.decodeKey(encoded))

        // Toggle add -> count 1 -> add second user -> count 2 -> remove first user -> count 1 -> remove second -> empty
        val (m1, added1) = MessageReactionKeys.toggleReactionLocally(emptyMap(), "👍", "u1")
        assertTrue(added1)
        val (m2, added2) = MessageReactionKeys.toggleReactionLocally(m1, "👍", "u2")
        assertTrue(added2)
        val msg = sampleMessage().copy(reactions = m2)
        assertEquals(2, msg.totalReactions())
        assertTrue(msg.hasUserReacted("👍", "u1"))
        assertEquals(listOf("👍" to 2), msg.reactionCounts())

        val (m3, added3) = MessageReactionKeys.toggleReactionLocally(m2, "👍", "u1")
        assertFalse(added3)
        assertEquals(1, m3["👍"]?.size)

        val (m4, added4) = MessageReactionKeys.toggleReactionLocally(m3, "👍", "u2")
        assertFalse(added4)
        assertTrue(m4.isEmpty())

        // Strict one-user-one-reaction: selecting another emoji replaces the previous one completely
        val (m5, added5) = MessageReactionKeys.toggleReactionLocally(m1, "❤️", "u1")
        assertTrue(added5)
        assertFalse(m5.containsKey("👍"))
        assertEquals(mapOf("❤️" to mapOf("u1" to true)), m5)
    }

    @Test
    fun linkPreview_extractsSafePublicUrlsAndRejectsUnsafe() {
        val urls = MessageLinkPreviewEngine.extractUrls(
            "Check https://github.com/openchat and http://127.0.0.1/admin and http://localhost:8080 and javascript:alert(1) and https://example.org/docs"
        )
        assertEquals(listOf("https://github.com/openchat", "https://example.org/docs"), urls)
        assertFalse(MessageLinkPreviewEngine.isSafePublicHttpUrl("http://192.168.1.1/status"))
        assertFalse(MessageLinkPreviewEngine.isSafePublicHttpUrl("http://10.0.0.1/internal"))
        assertFalse(MessageLinkPreviewEngine.isSafePublicHttpUrl("file:///etc/passwd"))
        assertEquals("github.com", MessageLinkPreviewEngine.extractDomain("https://www.github.com/openchat"))
    }

    @Test
    fun jsonMessageDao_persistsReactionsEditPinAndDeleteForEveryone() = runBlocking {
        val tempDir = File(RuntimeEnvironment.getApplication().cacheDir, "test_msg_${UUID.randomUUID()}")
        tempDir.mkdirs()
        try {
            val dao = JsonMessageDao(tempDir, "u1")
            val msg = sampleMessage(id = "m_100", senderId = "u1", content = "Original").copy(
                isForwarded = true,
                forwardedFromName = "Alex",
                replyToId = "m_99",
                replyToSenderId = "u2",
                replyToSenderName = "Bob",
                replyToText = "Hey!"
            )
            dao.insertMessage(MessageEntity.fromDomain(msg, monotonicSeq = 1L, userId = "u1"))

            // Reactions
            dao.updateMessageReactions("m_100", mapOf("❤️" to mapOf("u1" to true, "u2" to true)))
            var loaded = dao.getMessageById("m_100")!!.toDomain()
            assertEquals(2, loaded.totalReactions())
            assertTrue(loaded.isForwarded)
            assertEquals("Alex", loaded.forwardedFromName)
            assertEquals("m_99", loaded.replyToId)

            // Edit
            dao.editMessageContent("m_100", "Edited text", 123456L)
            loaded = dao.getMessageById("m_100")!!.toDomain()
            assertEquals("Edited text", loaded.content)
            assertTrue(loaded.isEdited)
            assertEquals(123456L, loaded.editedAtMs)

            // Pin
            dao.updateMessagePinned("m_100", true, 234567L, "u1")
            loaded = dao.getMessageById("m_100")!!.toDomain()
            assertTrue(loaded.isPinned)

            // Delete for everyone clears content, reactions, and pin
            dao.markMessageDeletedForEveryone("m_100", 345678L, "u1")
            loaded = dao.getMessageById("m_100")!!.toDomain()
            assertTrue(loaded.isDeletedForEveryone)
            assertEquals("", loaded.content)
            assertTrue(loaded.reactions.isEmpty())
            assertFalse(loaded.isPinned)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun localStateStore_managesStarHiddenAndTranslations() {
        val store = MessageLocalStateStore(RuntimeEnvironment.getApplication(), "test_user_${UUID.randomUUID()}")
        assertFalse(store.isStarred("m1"))
        assertTrue(store.toggleStar("m1"))
        assertTrue(store.isStarred("m1"))
        assertFalse(store.toggleStar("m1"))
        assertFalse(store.isStarred("m1"))

        store.hideMessages("conv_1", listOf("m2", "m3"))
        assertEquals(setOf("m2", "m3"), store.getHiddenMessageIds("conv_1"))

        store.saveTranslation("m1", "Bengali", "হ্যালো")
        val tr = store.getTranslation("m1")
        assertNotNull(tr)
        assertEquals("Bengali", tr!!.first)
        assertEquals("হ্যালো", tr.second)
        store.removeTranslation("m1")
        assertNull(store.getTranslation("m1"))
    }
}
