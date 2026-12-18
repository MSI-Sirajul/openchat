package com.msi.openchat.core.backend

import com.google.firebase.database.DataSnapshot
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.core.common.MessageReactionKeys
import com.msi.openchat.data.model.Message

/**
 * Shared Firebase Realtime Database DataSnapshot -> Message parser used by both
 * BackendManager and ChatRepository so interaction metadata never diverges.
 */
object MessageSnapshotParser {
    fun parse(snapshot: DataSnapshot, conversationId: String, outboxStatus: String = "sent"): Message {
        val id = snapshot.child("id").value?.toString()?.takeIf { it.isNotBlank() } ?: snapshot.key.orEmpty()
        val senderId = snapshot.child("sender_id").value?.toString().orEmpty()
        val senderName = snapshot.child("sender_name").value?.toString()?.takeIf { it.isNotBlank() }
        val type = snapshot.child("type").value?.toString()?.takeIf { it.isNotBlank() } ?: "text"
        val content = snapshot.child("content").value?.toString()
        val mediaUrl = snapshot.child("media_url").value?.toString()
        val mediaDuration = (snapshot.child("media_duration_seconds").value as? Number)?.toInt() ?: 0
        val mediaSize = (snapshot.child("media_file_size").value as? Number)?.toLong() ?: 0L
        val status = snapshot.child("status").value?.toString()?.takeIf { it.isNotBlank() } ?: "sent"
        val rawCreatedAt = snapshot.child("created_at").value?.toString()
        val createdAt = DateTimeUtils.normalizeIsoTimestampOrNull(rawCreatedAt) ?: rawCreatedAt
        val seq = (snapshot.child("seq").value as? Number)?.toLong() ?: 0L
        val serverTs = (snapshot.child("server_timestamp").value as? Number)?.toLong() ?: 0L

        val reactions = parseReactions(snapshot.child("reactions"))
        val isEdited = snapshot.child("is_edited").value as? Boolean ?: false
        val editedAtMs = (snapshot.child("edited_at_ms").value as? Number)?.toLong() ?: 0L
        val isForwarded = snapshot.child("is_forwarded").value as? Boolean ?: false
        val forwardedFromName = snapshot.child("forwarded_from_name").value?.toString()?.takeIf { it.isNotBlank() }
        val isDeletedForEveryone = snapshot.child("is_deleted_for_everyone").value as? Boolean ?: false
        val deletedAtMs = (snapshot.child("deleted_at_ms").value as? Number)?.toLong() ?: 0L
        val deletedBy = snapshot.child("deleted_by").value?.toString()?.takeIf { it.isNotBlank() }
        val isPinned = snapshot.child("is_pinned").value as? Boolean ?: false
        val pinnedAtMs = (snapshot.child("pinned_at_ms").value as? Number)?.toLong() ?: 0L
        val pinnedBy = snapshot.child("pinned_by").value?.toString()?.takeIf { it.isNotBlank() }
        val replyToId = snapshot.child("reply_to_id").value?.toString()?.takeIf { it.isNotBlank() }
        val replyToSenderId = snapshot.child("reply_to_sender_id").value?.toString()?.takeIf { it.isNotBlank() }
        val replyToSenderName = snapshot.child("reply_to_sender_name").value?.toString()?.takeIf { it.isNotBlank() }
        val replyToText = snapshot.child("reply_to_text").value?.toString()
        val replyToType = snapshot.child("reply_to_type").value?.toString()?.takeIf { it.isNotBlank() }

        return Message(
            id = id,
            conversationId = conversationId,
            senderId = senderId,
            type = type,
            content = if (isDeletedForEveryone) "" else content,
            mediaUrl = if (isDeletedForEveryone) null else mediaUrl,
            mediaDurationSeconds = if (isDeletedForEveryone) 0 else mediaDuration,
            mediaFileSize = if (isDeletedForEveryone) 0L else mediaSize,
            status = status,
            createdAt = createdAt,
            seq = seq,
            serverTimestampMs = serverTs,
            outboxStatus = outboxStatus,
            senderName = senderName,
            reactions = if (isDeletedForEveryone) emptyMap() else reactions,
            isEdited = isEdited && !isDeletedForEveryone,
            editedAtMs = editedAtMs,
            isForwarded = isForwarded,
            forwardedFromName = forwardedFromName,
            isDeletedForEveryone = isDeletedForEveryone,
            deletedAtMs = deletedAtMs,
            deletedBy = deletedBy,
            isPinned = isPinned && !isDeletedForEveryone,
            pinnedAtMs = pinnedAtMs,
            pinnedBy = pinnedBy,
            replyToId = replyToId,
            replyToSenderId = replyToSenderId,
            replyToSenderName = replyToSenderName,
            replyToText = replyToText,
            replyToType = replyToType
        )
    }

    private fun parseReactions(reactionsSnap: DataSnapshot): Map<String, Map<String, Boolean>> {
        if (!reactionsSnap.exists()) return emptyMap()
        val result = linkedMapOf<String, Map<String, Boolean>>()
        for (emojiSnap in reactionsSnap.children) {
            val rawKey = emojiSnap.key ?: continue
            val emoji = MessageReactionKeys.decodeKey(rawKey)
            if (emoji.isBlank()) continue
            val users = linkedMapOf<String, Boolean>()
            for (userSnap in emojiSnap.children) {
                val uid = userSnap.key ?: continue
                val value = userSnap.value
                val active = when (value) {
                    is Boolean -> value
                    is Number -> value.toLong() > 0L
                    else -> false
                }
                if (active) users[uid] = true
            }
            if (users.isNotEmpty()) {
                result[emoji] = users
            }
        }
        return result
    }
}
