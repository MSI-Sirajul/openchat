package com.msi.openchat.data.local.dao

import com.msi.openchat.data.local.entity.ConversationEntity
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Interface for lightweight local JSON conversation store.
 */
interface ConversationDao {
    fun getAllConversations(): Flow<List<ConversationEntity>>
    fun getConversationsForUser(userId: String): Flow<List<ConversationEntity>>
    fun getAllConversationsListSync(): List<ConversationEntity>
    fun getConversationsForUserListSync(userId: String): List<ConversationEntity>
    suspend fun getAllConversationsList(): List<ConversationEntity>
    suspend fun getConversationsForUserList(userId: String): List<ConversationEntity>
    suspend fun getConversationById(id: String): ConversationEntity?
    suspend fun insertConversation(conversation: ConversationEntity)
    suspend fun insertConversations(conversations: List<ConversationEntity>)
    suspend fun replaceConversationsForUser(userId: String, conversations: List<ConversationEntity>)
    suspend fun updateConversation(conversation: ConversationEntity)
    suspend fun updateLastMessage(conversationId: String, lastText: String?, lastAt: String?, lastSenderId: String?)
    suspend fun updateLastMessageWithUnread(conversationId: String, lastText: String?, lastAt: String?, lastSenderId: String?, unreadCount: Int)
    suspend fun deleteConversationById(id: String)
    suspend fun clearConversationsForUser(userId: String)
    suspend fun clearAllConversations()
}
