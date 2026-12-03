package com.msi.openchat.data.model

import com.example.R
import com.msi.openchat.core.di.ServiceLocator
import com.squareup.moshi.Json

data class AuthSession(
    @param:Json(name = "access_token") val accessToken: String,
    @param:Json(name = "refresh_token") val refreshToken: String? = null,
    @param:Json(name = "expires_in") val expiresIn: Long? = null,
    @param:Json(name = "token_type") val tokenType: String? = "bearer",
    val user: AuthUser? = null
)

data class AuthUser(
    val id: String,
    val email: String? = null,
    @param:Json(name = "user_metadata") val userMetadata: Map<String, Any>? = null
)

data class Profile(
    val id: String,
    val username: String? = null,
    @param:Json(name = "display_name") val displayName: String = "",
    val name: String? = null,
    val email: String? = null,
    @param:Json(name = "phone_number") val phoneNumber: String? = null,
    val phone: String? = null,
    @param:Json(name = "avatar_url") val avatarUrl: String? = null,
    val avatar: String? = null,
    val bio: String? = null,
    @param:Json(name = "status_message") val statusMessage: String? = "Available",
    @param:Json(name = "online_status") val onlineStatus: String = "offline",
    @param:Json(name = "last_seen") val lastSeen: String? = null,
    @param:Json(name = "show_last_seen") val showLastSeen: Boolean = true,
    @param:Json(name = "show_read_receipts") val showReadReceipts: Boolean = true,
    @param:Json(name = "email_confirmed") val emailConfirmed: Boolean = true,
    @param:Json(name = "created_at") val createdAt: String? = null,
    @param:Json(name = "is_deleted") val isDeleted: Boolean = false
) {
    fun getResolvedName(): String = when {
        isDeleted -> ServiceLocator.getString(R.string.home_openchat_user)
        !name.isNullOrBlank() -> name
        displayName.isNotBlank() -> displayName
        !username.isNullOrBlank() -> username
        else -> ServiceLocator.getString(R.string.common_user)
    }

    fun getResolvedAvatar(): String? = if (isDeleted) {
        null
    } else {
        avatar?.takeIf { it.isNotBlank() } ?: avatarUrl?.takeIf { it.isNotBlank() }
    }
    fun getResolvedPhone(): String? = if (isDeleted) null else (phone?.takeIf { it.isNotBlank() } ?: phoneNumber?.takeIf { it.isNotBlank() })
}

enum class FriendRequestStatus {
    PENDING, ACCEPTED, DECLINED, CANCELLED
}

data class FriendRequest(
    val id: String,
    @param:Json(name = "sender_id") val senderId: String,
    @param:Json(name = "receiver_id") val receiverId: String,
    val status: String = "pending",
    @param:Json(name = "created_at") val createdAt: String? = null,
    @param:Json(name = "updated_at") val updatedAt: String? = null,
    // Populated profiles for UI presentation
    val sender: Profile? = null,
    val receiver: Profile? = null
)

data class Friendship(
    val id: String,
    @param:Json(name = "user1_id") val user1Id: String,
    @param:Json(name = "user2_id") val user2Id: String,
    @param:Json(name = "created_at") val createdAt: String? = null,
    val friendProfile: Profile? = null
)

data class Conversation(
    val id: String,
    val type: String = "direct",
    @param:Json(name = "participant1_id") val participant1Id: String,
    @param:Json(name = "participant2_id") val participant2Id: String,
    @param:Json(name = "last_message_text") val lastMessageText: String? = null,
    @param:Json(name = "last_message_at") val lastMessageAt: String? = null,
    @param:Json(name = "last_message_sender_id") val lastMessageSenderId: String? = null,
    @param:Json(name = "created_at") val createdAt: String? = null,
    // Transient UI fields
    val otherUser: Profile? = null,
    val unreadCount: Int = 0
)

data class Message(
    val id: String,
    @param:Json(name = "conversation_id") val conversationId: String,
    @param:Json(name = "sender_id") val senderId: String,
    val type: String = "text", // "text", "audio", "image", "system"
    val content: String? = null,
    @param:Json(name = "media_url") val mediaUrl: String? = null,
    @param:Json(name = "media_duration_seconds") val mediaDurationSeconds: Int = 0,
    @param:Json(name = "media_file_size") val mediaFileSize: Long = 0,
    val status: String = "sent", // "sending", "sent", "delivered", "read"
    @param:Json(name = "created_at") val createdAt: String? = null,
    // Offline local caching field
    @param:Json(name = "local_file_path") val localFilePath: String? = null,
    val seq: Long = 0L,
    @param:Json(name = "server_timestamp_ms") val serverTimestampMs: Long = 0L,
    @param:Json(name = "outbox_status") val outboxStatus: String = "sent",
    val uploadProgress: Float = 1.0f,
    // Transient fields for local recording/playback
    val isPlaying: Boolean = false,
    val playbackProgress: Float = 0f,
    @param:Json(name = "sender_name") val senderName: String? = null
)

data class CallSession(
    val id: String,
    @param:Json(name = "caller_id") val callerId: String,
    @param:Json(name = "receiver_id") val receiverId: String,
    @param:Json(name = "call_type") val callType: String = "audio",
    val status: String = "calling", // calling, ringing, connecting, connected, declined, busy, missed, ended, failed
    @param:Json(name = "started_at") val startedAt: String? = null,
    @param:Json(name = "connected_at") val connectedAt: String? = null,
    @param:Json(name = "ended_at") val endedAt: String? = null,
    @param:Json(name = "duration_seconds") val durationSeconds: Int = 0,
    @param:Json(name = "end_reason") val endReason: String? = null,
    @param:Json(name = "created_at") val createdAt: String? = null,
    val callerProfile: Profile? = null,
    val receiverProfile: Profile? = null
)

data class CallSignalingMessage(
    val id: String? = null,
    @param:Json(name = "call_id") val callId: String,
    @param:Json(name = "sender_id") val senderId: String,
    @param:Json(name = "receiver_id") val receiverId: String,
    val type: String, // "offer", "answer", "ice_candidate", "bye"
    val payload: String, // JSON payload representing SDP or ICE Candidate
    @param:Json(name = "created_at") val createdAt: String? = null
)

data class IceServerConfig(
    val urls: List<String>,
    val username: String? = null,
    val credential: String? = null
)
