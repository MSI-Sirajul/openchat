package com.msi.openchat.data.local.dao

import com.msi.openchat.data.local.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Interface for lightweight local JSON message store.
 */
interface MessageDao {
    fun getMessagesForConversation(conversationId: String): Flow<List<MessageEntity>>
    fun getMessagesListSync(conversationId: String): List<MessageEntity>
    suspend fun getMessagesListForConversation(conversationId: String): List<MessageEntity>
    suspend fun getMessageById(id: String): MessageEntity?
    suspend fun getMaxSeq(conversationId: String): Long?
    suspend fun getPendingOutboxMessages(conversationId: String): List<MessageEntity>
    suspend fun getAllPendingOutboxMessages(): List<MessageEntity>
    suspend fun insertMessage(message: MessageEntity)
    suspend fun insertMessages(messages: List<MessageEntity>)
    suspend fun updateMessage(message: MessageEntity)
    suspend fun updateMessageStatus(id: String, status: String)
    suspend fun updateOutboxStatus(
        id: String,
        outboxStatus: String,
        status: String,
        retryCount: Int,
        lastAttemptMs: Long
    )
    suspend fun reconcileServerAck(
        id: String,
        serverTimestampMs: Long,
        mediaUrl: String? = null,
        status: String = "sent"
    )
    suspend fun updateUploadProgress(id: String, progress: Float, outboxStatus: String)
    suspend fun updateLocalFilePath(id: String, localPath: String)
    suspend fun getAllMessagesWithLocalPath(): List<MessageEntity>
    suspend fun updateMediaUrl(id: String, mediaUrl: String)
    suspend fun deleteMessageById(id: String)
    suspend fun deleteMessagesForConversation(conversationId: String)
    suspend fun deleteMessagesAtOrBefore(conversationId: String, cutoffMs: Long)
    suspend fun deleteExpiredMessages(conversationId: String, nowMs: Long): Int
    suspend fun getMaxEffectiveTimestampMs(conversationId: String): Long
    suspend fun clearMessagesForUser(userId: String)
    suspend fun clearAllMessages()
    fun searchMessages(conversationId: String, query: String): Flow<List<MessageEntity>>
    suspend fun getMessageCount(conversationId: String): Int
    suspend fun markMessagesAsDelivered(conversationId: String, currentUserId: String)
    suspend fun markMessagesAsRead(conversationId: String, currentUserId: String)
    suspend fun updateMessageReactions(id: String, reactions: Map<String, Map<String, Boolean>>)
    suspend fun editMessageContent(id: String, newContent: String, editedAtMs: Long)
    suspend fun markMessageDeletedForEveryone(id: String, deletedAtMs: Long, deletedBy: String?)
    suspend fun updateMessagePinned(id: String, isPinned: Boolean, pinnedAtMs: Long, pinnedBy: String?)
}
