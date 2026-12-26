package com.msi.openchat.data.local.entity

import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.data.model.Message

/**
 * Lightweight JSON-serializable entity for local persistence of chat messages
 * with per-conversation monotonic ordering and outbox reconciliation.
 */
data class MessageEntity(
    val id: String,
    val userId: String = "",
    val conversationId: String,
    val senderId: String,
    val type: String = "text",
    val content: String? = null,
    val mediaUrl: String? = null,
    val localFilePath: String? = null,
    val mediaDurationSeconds: Int = 0,
    val mediaFileSize: Long = 0L,
    val mediaMimeType: String? = null,
    val status: String = "sent",
    val outboxStatus: String = "sent",
    val seq: Long = 0L,
    val serverTimestampMs: Long = 0L,
    val retryCount: Int = 0,
    val lastAttemptMs: Long = 0L,
    val uploadProgress: Float = 1.0f,
    val createdAt: String? = null,
    val timestampMs: Long = 0L,
    val senderName: String? = null,
    val reactions: Map<String, Map<String, Boolean>> = emptyMap(),
    val isEdited: Boolean = false,
    val editedAtMs: Long = 0L,
    val isForwarded: Boolean = false,
    val forwardedFromName: String? = null,
    val isDeletedForEveryone: Boolean = false,
    val deletedAtMs: Long = 0L,
    val deletedBy: String? = null,
    val isPinned: Boolean = false,
    val pinnedAtMs: Long = 0L,
    val pinnedBy: String? = null,
    val replyToId: String? = null,
    val replyToSenderId: String? = null,
    val replyToSenderName: String? = null,
    val replyToText: String? = null,
    val replyToType: String? = null,
    val expiresAtMs: Long = 0L,
    val disappearingTimerSeconds: Long = 0L
) {
    fun effectiveTimestampMs(): Long {
        return when {
            serverTimestampMs > 0L -> serverTimestampMs
            timestampMs > 0L -> timestampMs
            else -> DateTimeUtils.parseTimestampEpochMsOrZero(createdAt)
        }
    }

    fun effectiveCreatedAt(): String? {
        return if (serverTimestampMs > 0L) {
            try {
                DateTimeUtils.formatIsoFromEpochMs(serverTimestampMs)
            } catch (_: Exception) {
                createdAt
            }
        } else {
            createdAt
        }
    }

    fun toDomain(): Message = Message(
        id = id,
        conversationId = conversationId,
        senderId = senderId,
        type = type,
        content = content,
        mediaUrl = mediaUrl,
        mediaDurationSeconds = mediaDurationSeconds,
        mediaFileSize = mediaFileSize,
        status = status,
        createdAt = effectiveCreatedAt(),
        localFilePath = localFilePath,
        seq = seq,
        serverTimestampMs = serverTimestampMs,
        outboxStatus = outboxStatus,
        uploadProgress = uploadProgress,
        senderName = senderName,
        reactions = reactions,
        isEdited = isEdited,
        editedAtMs = editedAtMs,
        isForwarded = isForwarded,
        forwardedFromName = forwardedFromName,
        isDeletedForEveryone = isDeletedForEveryone,
        deletedAtMs = deletedAtMs,
        deletedBy = deletedBy,
        isPinned = isPinned,
        pinnedAtMs = pinnedAtMs,
        pinnedBy = pinnedBy,
        replyToId = replyToId,
        replyToSenderId = replyToSenderId,
        replyToSenderName = replyToSenderName,
        replyToText = replyToText,
        replyToType = replyToType,
        expiresAtMs = expiresAtMs,
        disappearingTimerSeconds = disappearingTimerSeconds
    )

    companion object {
        fun fromDomain(domain: Message, monotonicSeq: Long = 0L, userId: String = ""): MessageEntity {
            val parsedMs = DateTimeUtils.parseTimestampEpochMsOrZero(domain.createdAt)
            val effectiveTs = when {
                domain.serverTimestampMs > 0L -> domain.serverTimestampMs
                parsedMs > 0L -> parsedMs
                else -> 0L
            }
            val effectiveSeq = if (domain.seq > 0L) domain.seq else monotonicSeq
            val normalizedCreatedAt = DateTimeUtils.normalizeIsoTimestampOrNull(domain.createdAt) ?: domain.createdAt
            return MessageEntity(
                id = domain.id,
                userId = userId,
                conversationId = domain.conversationId,
                senderId = domain.senderId,
                type = domain.type,
                content = domain.content,
                mediaUrl = domain.mediaUrl,
                localFilePath = domain.localFilePath,
                mediaDurationSeconds = domain.mediaDurationSeconds,
                mediaFileSize = domain.mediaFileSize,
                mediaMimeType = null,
                status = domain.status,
                outboxStatus = domain.outboxStatus,
                seq = effectiveSeq,
                serverTimestampMs = domain.serverTimestampMs,
                retryCount = 0,
                lastAttemptMs = 0L,
                uploadProgress = domain.uploadProgress,
                createdAt = normalizedCreatedAt,
                timestampMs = effectiveTs,
                senderName = domain.senderName,
                reactions = domain.reactions,
                isEdited = domain.isEdited,
                editedAtMs = domain.editedAtMs,
                isForwarded = domain.isForwarded,
                forwardedFromName = domain.forwardedFromName,
                isDeletedForEveryone = domain.isDeletedForEveryone,
                deletedAtMs = domain.deletedAtMs,
                deletedBy = domain.deletedBy,
                isPinned = domain.isPinned,
                pinnedAtMs = domain.pinnedAtMs,
                pinnedBy = domain.pinnedBy,
                replyToId = domain.replyToId,
                replyToSenderId = domain.replyToSenderId,
                replyToSenderName = domain.replyToSenderName,
                replyToText = domain.replyToText,
                replyToType = domain.replyToType,
                expiresAtMs = domain.expiresAtMs,
                disappearingTimerSeconds = domain.disappearingTimerSeconds
            )
        }
    }
}
