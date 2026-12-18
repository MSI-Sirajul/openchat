package com.msi.openchat.core.backend.inbox

import android.content.Context
import android.util.Log
import com.example.R
import com.msi.openchat.data.local.dao.ConversationDao
import com.msi.openchat.data.local.dao.MessageDao
import com.msi.openchat.data.local.entity.MessageEntity
import com.msi.openchat.data.model.Message
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * WhatsApp/Telegram Inbox Processor:
 * 1. Deduplicates incoming messages by client-generated UUID.
 * 2. Applies messages strictly per-conversation — rejects out-of-order or cross-conversation writes.
 * 3. Reconciles serverTimestampMs so UI ordering is always deterministic: (serverTimestamp, seq).
 * 4. Updates unread counts and conversation preview metadata atomically.
 */
class ConversationInboxProcessor(
    private val context: Context,
    private val messageDao: MessageDao,
    private val conversationDao: ConversationDao?,
    private val currentUserIdProvider: () -> String?,
    private val clearedAtMsProvider: (String) -> Long = { 0L },
    private val serverTimeOffsetProvider: () -> Long = { 0L }
) {
    private val tag = "InboxProcessor"
    private val inboxScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val conversationLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()

    private fun getLockForConversation(conversationId: String): Mutex {
        return conversationLocks.computeIfAbsent(conversationId) { Mutex() }
    }

    /**
     * Process an incoming message received via WebSocket, Firebase Realtime Database, or sync reconciliation.
     * Returns true if the message was accepted (false if filtered out by integrity check or user clear watermark).
     */
    suspend fun processIncomingMessage(
        expectedConversationId: String,
        message: Message
    ): Boolean {
        // Strict boundary check: Reject any message not belonging to this conversation
        if (message.conversationId != expectedConversationId) {
            Log.e(tag, "Security/Integrity violation: Message ${message.id} target conv ${message.conversationId} does not match expected $expectedConversationId! Rejecting cross-conversation write.")
            return false
        }

        val mutex = getLockForConversation(expectedConversationId)
        return mutex.withLock {
            try {
                val clearedAtMs = clearedAtMsProvider(expectedConversationId)
                val parsedCreatedMs = com.msi.openchat.core.common.DateTimeUtils.parseTimestampEpochMsOrZero(message.createdAt)
                val msgEffectiveTs = when {
                    message.serverTimestampMs > 0L -> message.serverTimestampMs
                    parsedCreatedMs > 0L -> parsedCreatedMs
                    else -> 0L
                }
                if (clearedAtMs > 0L && msgEffectiveTs > 0L && msgEffectiveTs <= clearedAtMs) {
                    return@withLock false
                }

                val currentUid = currentUserIdProvider()
                val existing = messageDao.getMessageById(message.id)
                val isNewMessage = existing == null

                if (existing != null) {
                    // Message already exists locally. Deduplicate and reconcile.
                    // Preserve higher status monotonically (read > delivered > sent).
                    val isLocalOutgoing = existing.senderId == currentUid
                    if (isLocalOutgoing && existing.outboxStatus in listOf("pending", "uploading", "sending")) {
                        // Server is broadcasting our own pending message back!
                        val serverTs = when {
                            message.serverTimestampMs > 0L -> message.serverTimestampMs
                            existing.serverTimestampMs > 0L -> existing.serverTimestampMs
                            parsedCreatedMs > 0L -> parsedCreatedMs
                            else -> System.currentTimeMillis() + serverTimeOffsetProvider()
                        }
                        messageDao.reconcileServerAck(
                            id = existing.id,
                            serverTimestampMs = serverTs,
                            mediaUrl = message.mediaUrl ?: existing.mediaUrl,
                            status = message.status
                        )
                        Log.d(tag, "Reconciled local pending message ${existing.id} with server status=${message.status}.")
                        return@withLock true
                    }

                    // Existing message update (status, reactions, edit, pin, delete-for-everyone, reply/forward)
                    val effectiveStatus = com.msi.openchat.core.common.MessageStatusUtils.mergeMonotonic(
                        existing.status,
                        message.status
                    )

                    val isDeletedNow = existing.isDeletedForEveryone || message.isDeletedForEveryone
                    val updatedEntity = existing.copy(
                        status = effectiveStatus,
                        outboxStatus = if (existing.outboxStatus == "sent" || isLocalOutgoing) "sent" else existing.outboxStatus,
                        serverTimestampMs = if (message.serverTimestampMs > 0L) message.serverTimestampMs else existing.serverTimestampMs,
                        mediaUrl = if (isDeletedNow) null else (message.mediaUrl ?: existing.mediaUrl),
                        localFilePath = if (isDeletedNow) null else existing.localFilePath,
                        content = if (isDeletedNow) "" else (message.content ?: existing.content),
                        seq = if (existing.seq > 0L) existing.seq else message.seq,
                        senderName = message.senderName ?: existing.senderName,
                        reactions = if (isDeletedNow) emptyMap() else message.reactions,
                        isEdited = if (isDeletedNow) false else (existing.isEdited || message.isEdited),
                        editedAtMs = maxOf(existing.editedAtMs, message.editedAtMs),
                        isForwarded = existing.isForwarded || message.isForwarded,
                        forwardedFromName = message.forwardedFromName ?: existing.forwardedFromName,
                        isDeletedForEveryone = isDeletedNow,
                        deletedAtMs = maxOf(existing.deletedAtMs, message.deletedAtMs),
                        deletedBy = message.deletedBy ?: existing.deletedBy,
                        isPinned = if (isDeletedNow) false else message.isPinned,
                        pinnedAtMs = if (isDeletedNow || !message.isPinned) 0L else message.pinnedAtMs,
                        pinnedBy = if (isDeletedNow || !message.isPinned) null else message.pinnedBy,
                        replyToId = message.replyToId ?: existing.replyToId,
                        replyToSenderId = message.replyToSenderId ?: existing.replyToSenderId,
                        replyToSenderName = message.replyToSenderName ?: existing.replyToSenderName,
                        replyToText = message.replyToText ?: existing.replyToText,
                        replyToType = message.replyToType ?: existing.replyToType
                    )
                    if (updatedEntity != existing) {
                        messageDao.updateMessage(updatedEntity)
                    }
                } else {
                    // Brand new incoming message.
                    val maxSeq = messageDao.getMaxSeq(expectedConversationId) ?: 0L
                    val assignedSeq = if (message.seq > 0L) message.seq else maxSeq + 1L
                    val fallbackTs = if (parsedCreatedMs > 0L) parsedCreatedMs else (System.currentTimeMillis() + serverTimeOffsetProvider())

                    val entity = MessageEntity(
                        id = message.id,
                        userId = currentUid.orEmpty(),
                        conversationId = expectedConversationId,
                        senderId = message.senderId,
                        type = message.type,
                        content = if (message.isDeletedForEveryone) "" else message.content,
                        mediaUrl = if (message.isDeletedForEveryone) null else message.mediaUrl,
                        localFilePath = if (message.isDeletedForEveryone) null else message.localFilePath,
                        mediaDurationSeconds = if (message.isDeletedForEveryone) 0 else message.mediaDurationSeconds,
                        mediaFileSize = if (message.isDeletedForEveryone) 0L else message.mediaFileSize,
                        mediaMimeType = null,
                        status = message.status,
                        outboxStatus = "sent",
                        seq = assignedSeq,
                        serverTimestampMs = if (message.serverTimestampMs > 0L) message.serverTimestampMs else 0L,
                        retryCount = 0,
                        lastAttemptMs = 0L,
                        uploadProgress = 1.0f,
                        createdAt = message.createdAt,
                        timestampMs = if (message.serverTimestampMs > 0L) message.serverTimestampMs else fallbackTs,
                        senderName = message.senderName,
                        reactions = if (message.isDeletedForEveryone) emptyMap() else message.reactions,
                        isEdited = message.isEdited && !message.isDeletedForEveryone,
                        editedAtMs = message.editedAtMs,
                        isForwarded = message.isForwarded,
                        forwardedFromName = message.forwardedFromName,
                        isDeletedForEveryone = message.isDeletedForEveryone,
                        deletedAtMs = message.deletedAtMs,
                        deletedBy = message.deletedBy,
                        isPinned = message.isPinned && !message.isDeletedForEveryone,
                        pinnedAtMs = message.pinnedAtMs,
                        pinnedBy = message.pinnedBy,
                        replyToId = message.replyToId,
                        replyToSenderId = message.replyToSenderId,
                        replyToSenderName = message.replyToSenderName,
                        replyToText = message.replyToText,
                        replyToType = message.replyToType
                    )
                    messageDao.insertMessage(entity)
                    Log.i(tag, "Inserted incoming message ${message.id} into conv $expectedConversationId with seq $assignedSeq")

                    // Automatic background download for incoming media (receiver-side caching)
                    if (!message.mediaUrl.isNullOrBlank() && message.type in listOf("image", "photo", "video", "audio", "voice", "file")) {
                        com.msi.openchat.core.media.MediaDownloadManager.enqueueBackgroundDownload(context, message)
                    }
                }

                // Update conversation summary without inflating unread count on status-only updates
                updateConversationSummary(expectedConversationId, message, isNewMessage = isNewMessage)
                true
            } catch (e: Exception) {
                Log.e(tag, "Failed to process incoming message ${message.id}: ${e.message}", e)
                false
            }
        }
    }

    private suspend fun updateConversationSummary(
        conversationId: String,
        message: Message,
        isNewMessage: Boolean
    ) {
        if (conversationDao == null) return
        try {
            val conv = conversationDao.getConversationById(conversationId)
            val currentUid = currentUserIdProvider()
            val isFromOther = message.senderId != currentUid

            if (conv != null) {
                val isoAt = if (message.serverTimestampMs > 0L) {
                    com.msi.openchat.core.common.DateTimeUtils.formatIsoFromEpochMs(message.serverTimestampMs)
                } else {
                    message.createdAt ?: ""
                }
                val newUnread = if (isNewMessage && isFromOther && message.status != "read") {
                    conv.unreadCount + 1
                } else {
                    conv.unreadCount
                }
                conversationDao.updateLastMessageWithUnread(
                    conversationId = conversationId,
                    lastText = message.content ?: context.getString(R.string.notif_new_message),
                    lastAt = isoAt,
                    lastSenderId = message.senderId,
                    unreadCount = newUnread
                )
            }
        } catch (e: Exception) {
            Log.w(tag, "Error updating conversation summary: ${e.message}")
        }
    }
}
