package com.msi.openchat.data.local.entity

import com.example.R
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.data.model.Conversation
import com.msi.openchat.data.model.Profile

/**
 * Lightweight JSON-serializable entity for local persistence of chat conversations.
 */
data class ConversationEntity(
    val id: String,
    val userId: String = "",
    val type: String = "direct",
    val participant1Id: String,
    val participant2Id: String,
    val lastMessageText: String? = null,
    val lastMessageAt: String? = null,
    val lastMessageSenderId: String? = null,
    val createdAt: String? = null,
    val otherUserId: String = "",
    val otherUserName: String? = null,
    val otherUserUsername: String? = null,
    val otherUserAvatar: String? = null,
    val otherUserOnlineStatus: String? = null,
    val otherUserLastSeen: String? = null,
    val unreadCount: Int = 0,
    val isClearedConversation: Boolean = false
) {
    fun toDomain(): Conversation = Conversation(
        id = id,
        type = type,
        participant1Id = participant1Id,
        participant2Id = participant2Id,
        lastMessageText = lastMessageText,
        lastMessageAt = lastMessageAt,
        lastMessageSenderId = lastMessageSenderId,
        createdAt = createdAt,
        otherUser = if (otherUserId.isNotBlank()) {
            Profile(
                id = otherUserId,
                username = otherUserUsername,
                displayName = otherUserName ?: ServiceLocator.getString(R.string.common_user),
                avatarUrl = otherUserAvatar,
                onlineStatus = otherUserOnlineStatus ?: "offline",
                lastSeen = otherUserLastSeen
            )
        } else null,
        unreadCount = unreadCount,
        isClearedConversation = isClearedConversation
    )

    companion object {
        fun fromDomain(domain: Conversation, currentUserId: String): ConversationEntity {
            val otherUserId = if (domain.participant1Id == currentUserId) {
                domain.participant2Id
            } else {
                domain.participant1Id
            }

            val normalizedLastAt = DateTimeUtils.normalizeIsoTimestampOrNull(domain.lastMessageAt) ?: domain.lastMessageAt
            val normalizedCreatedAt = DateTimeUtils.normalizeIsoTimestampOrNull(domain.createdAt) ?: domain.createdAt

            return ConversationEntity(
                id = domain.id,
                userId = currentUserId,
                type = domain.type,
                participant1Id = domain.participant1Id,
                participant2Id = domain.participant2Id,
                lastMessageText = domain.lastMessageText,
                lastMessageAt = normalizedLastAt,
                lastMessageSenderId = domain.lastMessageSenderId,
                createdAt = normalizedCreatedAt,
                otherUserId = otherUserId,
                otherUserName = domain.otherUser?.displayName,
                otherUserUsername = domain.otherUser?.username,
                otherUserAvatar = domain.otherUser?.avatarUrl ?: domain.otherUser?.avatar,
                otherUserOnlineStatus = domain.otherUser?.onlineStatus,
                otherUserLastSeen = domain.otherUser?.lastSeen,
                unreadCount = domain.unreadCount,
                isClearedConversation = domain.isClearedConversation
            )
        }
    }
}
