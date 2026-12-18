package com.msi.openchat.data.repository

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import com.example.R
import com.msi.openchat.core.common.ActiveChatTracker
import com.msi.openchat.core.common.Constants
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.core.common.MessageStatusUtils
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.common.sortConversationsDescending
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.data.local.OpenChatDatabase
import com.msi.openchat.data.local.UserEnvironmentJsonStore
import com.msi.openchat.data.local.dao.ConversationDao
import com.msi.openchat.data.local.dao.MessageDao
import com.msi.openchat.data.local.entity.ConversationEntity
import com.msi.openchat.data.local.entity.MessageEntity
import com.msi.openchat.data.model.Conversation
import com.msi.openchat.data.model.Message
import com.msi.openchat.data.remote.firebase.FirebaseManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/**
 * ChatRepository
 * Realtime 1-to-1 messaging, media uploads (images, voice notes, video, documents),
 * conversation indexing, typing indicators, and message status tracking via Firebase.
 */
class ChatRepository(
    private val sessionManager: SessionManager,
    private val userRepository: UserRepository,
    private val messageDao: MessageDao? = null,
    private val conversationDao: ConversationDao? = null
) {
    private val tag = "OpenChat_ChatRepo"
    private val conversationsRef get() = FirebaseManager.conversationsRef
    private val messagesRef get() = FirebaseManager.messagesRef
    private val typingRef get() = FirebaseManager.typingRef
    private val remoteSyncScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun getCurrentIsoTime(): String = DateTimeUtils.formatIsoCurrent()

    private suspend fun getSingleSnapshot(query: com.google.firebase.database.Query): DataSnapshot? =
        suspendCancellableCoroutine { continuation ->
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (continuation.isActive) continuation.resume(snapshot)
                }

                override fun onCancelled(error: DatabaseError) {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
            query.addListenerForSingleValueEvent(listener)
            continuation.invokeOnCancellation {
                query.removeEventListener(listener)
            }
        }

    private suspend fun getFreshSnapshot(
        query: com.google.firebase.database.Query,
        timeoutMs: Long = 3000L
    ): DataSnapshot? {
        val serverSnap = try {
            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<DataSnapshot?> { continuation ->
                    query.get().addOnCompleteListener { task ->
                        if (continuation.isActive) {
                            continuation.resume(if (task.isSuccessful) task.result else null)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
        if (serverSnap != null) return serverSnap
        return withTimeoutOrNull(1500L) {
            getSingleSnapshot(query)
        }
    }

    private suspend fun Task<*>.awaitTask(): Boolean =
        suspendCancellableCoroutine { continuation ->
            addOnCompleteListener { task ->
                if (continuation.isActive) {
                    continuation.resume(task.isSuccessful)
                }
            }
        }

    fun hasLocalStore(): Boolean = messageDao != null

    private fun getUserEnvStore(userId: String? = sessionManager.getUserId()): UserEnvironmentJsonStore? {
        val uid = userId?.takeIf { it.isNotBlank() } ?: return null
        val ctx = ServiceLocator.contextOrNull() ?: return null
        return try {
            OpenChatDatabase.getInstance(ctx, uid).userEnvironmentStore()
        } catch (_: Exception) {
            null
        }
    }

    private fun messageEffectiveTsMs(msg: Message): Long {
        if (msg.serverTimestampMs > 0L) return msg.serverTimestampMs
        return DateTimeUtils.parseTimestampEpochMsOrZero(msg.createdAt)
    }

    private suspend fun updateChildrenAwait(
        ref: com.google.firebase.database.DatabaseReference,
        updates: Map<String, Any?>,
        timeoutMs: Long = 5000L
    ): Boolean = kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { continuation ->
            ref.updateChildren(updates) { error, _ ->
                if (error != null) {
                    Log.w(tag, "updateChildren error on ${ref.key} code=${error.code}: ${error.message}")
                }
                if (continuation.isActive) {
                    continuation.resume(error == null)
                }
            }
        }
    } ?: false

    private suspend fun updateMessageStatuses(
        conversationId: String,
        statusUpdates: Map<String, String>
    ): Boolean {
        if (statusUpdates.isEmpty()) return true
        val convMessagesRef = messagesRef.child(conversationId)
        val batchMap = HashMap<String, Any?>(statusUpdates.size)
        statusUpdates.forEach { (msgKey, status) ->
            batchMap["$msgKey/status"] = status
        }
        if (updateChildrenAwait(convMessagesRef, batchMap, timeoutMs = 5000L)) {
            return true
        }
        if (statusUpdates.size <= 1) {
            return false
        }
        // Fallback: isolate individual writes so one legacy/missing node never blocks other statuses
        var anySucceeded = false
        for ((msgKey, targetStatus) in statusUpdates) {
            val singleOk = withTimeoutOrNull(2500L) {
                suspendCancellableCoroutine<Boolean> { continuation ->
                    convMessagesRef.child(msgKey).child("status").setValue(targetStatus) { error, _ ->
                        if (error != null) {
                            Log.w(tag, "Fallback status update error ($conversationId/$msgKey -> $targetStatus): ${error.message}")
                        }
                        if (continuation.isActive) {
                            continuation.resume(error == null)
                        }
                    }
                }
            } ?: false
            if (singleOk) anySucceeded = true
        }
        return anySucceeded
    }

    private suspend fun fetchLatestRemoteMessageTs(conversationId: String): Long {
        return try {
            val snap = kotlinx.coroutines.withTimeoutOrNull(1800L) {
                getSingleSnapshot(
                    messagesRef.child(conversationId)
                        .orderByChild("server_timestamp")
                        .limitToLast(1)
                )
            } ?: return 0L
            var maxTs = 0L
            for (child in snap.children) {
                val msg = parseMessageSnapshot(child, conversationId)
                maxTs = maxOf(maxTs, messageEffectiveTsMs(msg))
            }
            maxTs
        } catch (_: Exception) {
            0L
        }
    }

    private suspend fun fetchConversationWatermarkTs(currentUserId: String, otherUserId: String): Long {
        if (currentUserId.isBlank() || otherUserId.isBlank()) return 0L
        return try {
            val snap = kotlinx.coroutines.withTimeoutOrNull(1200L) {
                getSingleSnapshot(conversationsRef.child(currentUserId).child(otherUserId))
            } ?: return 0L
            if (!snap.exists()) return 0L
            val clearedAt = (snap.child("cleared_at_ms").value as? Number)?.toLong() ?: 0L
            val deletedAt = (snap.child("deleted_at_ms").value as? Number)?.toLong() ?: 0L
            val rawLastAt = snap.child("last_message_at").value?.toString()
            val rawCreatedAt = snap.child("created_at").value?.toString()
            val convTs = DateTimeUtils.conversationSortKeyMs(
                DateTimeUtils.normalizeIsoTimestampOrNull(rawLastAt) ?: rawLastAt,
                DateTimeUtils.normalizeIsoTimestampOrNull(rawCreatedAt) ?: rawCreatedAt
            )
            maxOf(clearedAt, deletedAt, convTs)
        } catch (_: Exception) {
            0L
        }
    }

    suspend fun syncUserChatStates(userId: String): Map<String, Long> = withContext(Dispatchers.IO) {
        if (userId.isBlank()) return@withContext emptyMap()
        val envStore = getUserEnvStore(userId)
        val merged = HashMap<String, Long>(envStore?.getAllClearedAtMs().orEmpty())

        val (stateSnap, convsSnap) = coroutineScope {
            val stateDeferred = async {
                try {
                    kotlinx.coroutines.withTimeoutOrNull(2500L) {
                        getSingleSnapshot(FirebaseManager.userChatStatesRef.child(userId))
                    }
                } catch (e: Exception) {
                    Log.w(tag, "syncUserChatStates user_chat_states notice: ${e.message}")
                    null
                }
            }
            val convsDeferred = async {
                try {
                    kotlinx.coroutines.withTimeoutOrNull(2500L) {
                        getSingleSnapshot(conversationsRef.child(userId))
                    }
                } catch (e: Exception) {
                    Log.w(tag, "syncUserChatStates conversations notice: ${e.message}")
                    null
                }
            }
            stateDeferred.await() to convsDeferred.await()
        }

        if (stateSnap != null) {
            for (convSnap in stateSnap.children) {
                val convId = convSnap.key.orEmpty()
                if (convId.startsWith("_")) continue
                val clearedAt = (convSnap.child("cleared_at_ms").value as? Number)?.toLong() ?: 0L
                val deletedAt = (convSnap.child("deleted_at_ms").value as? Number)?.toLong() ?: 0L
                val watermark = maxOf(clearedAt, deletedAt)
                if (convId.isNotBlank() && watermark > 0L) {
                    merged[convId] = maxOf(merged[convId] ?: 0L, watermark)
                }
            }
        }

        if (convsSnap != null) {
            for (child in convsSnap.children) {
                val otherId = child.child("other_user_id").value?.toString()?.takeIf { it.isNotBlank() }
                    ?: child.key.orEmpty()
                if (otherId.isBlank()) continue
                val canonicalId = if (userId < otherId) "direct_${userId}_${otherId}" else "direct_${otherId}_${userId}"
                val convId = child.child("id").value?.toString()?.takeIf { it.isNotBlank() } ?: canonicalId
                val clearedAt = (child.child("cleared_at_ms").value as? Number)?.toLong() ?: 0L
                val deletedAt = (child.child("deleted_at_ms").value as? Number)?.toLong() ?: 0L
                val watermark = maxOf(clearedAt, deletedAt)
                if (convId.isNotBlank() && watermark > 0L) {
                    merged[convId] = maxOf(merged[convId] ?: 0L, watermark)
                }
            }
        }

        if (merged.isNotEmpty()) {
            envStore?.mergeClearedAtMs(merged)
            merged.forEach { (convId, ts) ->
                if (ts > 0L) {
                    try {
                        messageDao?.deleteMessagesAtOrBefore(convId, ts)
                    } catch (_: Exception) {}
                }
            }
        }
        merged
    }

    private suspend fun getEffectiveClearedAtMs(conversationId: String, currentUserId: String?): Long {
        val envStore = getUserEnvStore(currentUserId)
        var clearedAt = envStore?.getClearedAtMs(conversationId) ?: 0L
        if (!currentUserId.isNullOrBlank()) {
            try {
                val snap = kotlinx.coroutines.withTimeoutOrNull(1500L) {
                    getSingleSnapshot(
                        FirebaseManager.userChatStatesRef
                            .child(currentUserId)
                            .child(conversationId)
                    )
                }
                val remoteCleared = (snap?.child("cleared_at_ms")?.value as? Number)?.toLong() ?: 0L
                val remoteDeleted = (snap?.child("deleted_at_ms")?.value as? Number)?.toLong() ?: 0L
                val stateWatermark = maxOf(remoteCleared, remoteDeleted)
                if (stateWatermark > clearedAt) {
                    clearedAt = stateWatermark
                    envStore?.setClearedAtMs(conversationId, stateWatermark)
                }
            } catch (_: Exception) {}

            try {
                val otherId = extractRecipientId(conversationId, currentUserId)
                if (otherId.isNotBlank() && otherId != conversationId) {
                    val convSnap = kotlinx.coroutines.withTimeoutOrNull(1500L) {
                        getSingleSnapshot(conversationsRef.child(currentUserId).child(otherId))
                    }
                    val convCleared = (convSnap?.child("cleared_at_ms")?.value as? Number)?.toLong() ?: 0L
                    val convDeleted = (convSnap?.child("deleted_at_ms")?.value as? Number)?.toLong() ?: 0L
                    val convWatermark = maxOf(convCleared, convDeleted)
                    if (convWatermark > clearedAt) {
                        clearedAt = convWatermark
                        envStore?.setClearedAtMs(conversationId, convWatermark)
                    }
                }
            } catch (_: Exception) {}
        }
        return clearedAt
    }

    fun observeLocalMessages(conversationId: String): Flow<List<Message>> {
        return messageDao?.getMessagesForConversation(conversationId)?.map { list ->
            list.map { it.toDomain() }
        } ?: emptyFlow()
    }

    fun observeLocalConversations(): Flow<List<Conversation>> {
        return conversationDao?.getAllConversations()?.map { list ->
            DateTimeUtils.sortConversationsDescending(list.map { it.toDomain() })
        } ?: emptyFlow()
    }

    suspend fun getConversations(): Resource<List<Conversation>> = withContext(Dispatchers.IO) {
        val currentUserId = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid
            ?: return@withContext Resource.Error(ServiceLocator.getString(R.string.common_not_authenticated))

        // 1. Load sorted conversations from local JSON store first for fallback
        val localEntities = conversationDao?.getConversationsForUserList(currentUserId).orEmpty()
        val localConversations = DateTimeUtils.sortConversationsDescending(localEntities.map { it.toDomain() })

        try {
            val envStore = getUserEnvStore(currentUserId)
            syncUserChatStates(currentUserId)

            val snapshot = getFreshSnapshot(conversationsRef.child(currentUserId), timeoutMs = 4500L)
            if (snapshot == null) {
                return@withContext Resource.Success(localConversations)
            }

            val rawList = mutableListOf<Conversation>()
            val otherUserIds = mutableListOf<String>()
            val nodeClearedWatermarks = HashMap<String, Long>()
            val deletedMetaMap = HashMap<String, Pair<Boolean, Long>>()

            for (child in snapshot.children) {
                val otherUserId = child.child("other_user_id").value?.toString()?.takeIf { it.isNotBlank() }
                    ?: child.key.orEmpty()
                if (otherUserId.isBlank()) continue

                val canonicalId = if (currentUserId < otherUserId) {
                    "direct_${currentUserId}_${otherUserId}"
                } else {
                    "direct_${otherUserId}_${currentUserId}"
                }
                val convId = child.child("id").value?.toString()?.takeIf { it.isNotBlank() } ?: canonicalId
                val p1 = child.child("participant1_id").value?.toString()?.takeIf { it.isNotBlank() } ?: currentUserId
                val p2 = child.child("participant2_id").value?.toString()?.takeIf { it.isNotBlank() } ?: otherUserId
                val lastText = child.child("last_message_text").value?.toString()
                val rawLastAt = child.child("last_message_at").value?.toString()
                val rawCreatedAt = child.child("created_at").value?.toString()
                val lastAt = DateTimeUtils.normalizeIsoTimestampOrNull(rawLastAt) ?: rawLastAt
                val createdAt = DateTimeUtils.normalizeIsoTimestampOrNull(rawCreatedAt) ?: rawCreatedAt
                val lastSender = child.child("last_message_sender_id").value?.toString()
                val unread = (child.child("unread_count").value as? Number)?.toInt() ?: 0
                val clearedAtMs = (child.child("cleared_at_ms").value as? Number)?.toLong() ?: 0L
                val deletedAtMs = (child.child("deleted_at_ms").value as? Number)?.toLong() ?: 0L
                val isDeletedForUser = child.child("is_deleted_for_user").getValue(Boolean::class.java) == true
                val watermark = maxOf(clearedAtMs, deletedAtMs)
                if (watermark > 0L) {
                    nodeClearedWatermarks[convId] = maxOf(nodeClearedWatermarks[convId] ?: 0L, watermark)
                }
                if (isDeletedForUser || deletedAtMs > 0L) {
                    deletedMetaMap[convId] = isDeletedForUser to deletedAtMs
                }

                rawList.add(
                    Conversation(
                        id = convId,
                        type = child.child("type").value?.toString()?.takeIf { it.isNotBlank() } ?: "direct",
                        participant1Id = p1,
                        participant2Id = p2,
                        lastMessageText = lastText,
                        lastMessageAt = lastAt,
                        lastMessageSenderId = lastSender,
                        createdAt = createdAt,
                        unreadCount = unread
                    )
                )
                otherUserIds.add(otherUserId)
            }

            if (nodeClearedWatermarks.isNotEmpty()) {
                envStore?.mergeClearedAtMs(nodeClearedWatermarks)
                nodeClearedWatermarks.forEach { (convId, ts) ->
                    try {
                        messageDao?.deleteMessagesAtOrBefore(convId, ts)
                    } catch (_: Exception) {}
                }
            }

            val profiles = kotlinx.coroutines.withTimeoutOrNull(4000L) {
                userRepository.getUserProfiles(otherUserIds)
            } ?: otherUserIds.distinct().mapNotNull { id ->
                userRepository.getCachedProfile(id)?.let { id to it }
            }.toMap()
            val populated = rawList.mapNotNull { conv ->
                val otherId = if (conv.participant1Id == currentUserId) conv.participant2Id else conv.participant1Id
                val clearedAt = envStore?.getClearedAtMs(conv.id) ?: 0L
                val cachedMsgs = try {
                    messageDao?.getMessagesListForConversation(conv.id).orEmpty()
                } catch (_: Exception) {
                    emptyList()
                }
                val latestCachedMsg = cachedMsgs.lastOrNull()
                val cachedMsgEpoch = latestCachedMsg?.effectiveTimestampMs() ?: 0L
                val convEpoch = DateTimeUtils.conversationSortKeyMs(conv.lastMessageAt, conv.createdAt)

                val deletedMeta = deletedMetaMap[conv.id]
                val isDeletedForUser = deletedMeta?.first == true
                val deletedAtMs = deletedMeta?.second ?: 0L
                val effectiveDeleteWatermark = maxOf(clearedAt, deletedAtMs)
                val hasNewerCached = latestCachedMsg != null && cachedMsgEpoch > effectiveDeleteWatermark
                val isStillDeleted = when {
                    hasNewerCached -> false
                    isDeletedForUser -> true
                    deletedAtMs > 0L && convEpoch <= deletedAtMs -> true
                    else -> false
                }
                if (isStillDeleted) {
                    return@mapNotNull null
                }

                val useCached = latestCachedMsg != null && cachedMsgEpoch > clearedAt && cachedMsgEpoch > convEpoch
                val isClearedPreview = clearedAt > 0L && (latestCachedMsg == null || cachedMsgEpoch <= clearedAt) && convEpoch <= clearedAt

                val cachedPreview = latestCachedMsg?.let { cached ->
                    when (cached.type) {
                        "image" -> "📷 Photo"
                        "audio" -> "🎤 Voice message"
                        "video" -> "📹 Video"
                        "file" -> "📎 Document"
                        else -> cached.content
                    }
                }
                val reconciledLastAt = when {
                    useCached -> DateTimeUtils.formatIsoFromEpochMs(cachedMsgEpoch)
                    else -> conv.lastMessageAt
                }
                val reconciledLastText = when {
                    useCached -> cachedPreview ?: conv.lastMessageText
                    isClearedPreview -> ""
                    else -> conv.lastMessageText
                }
                val reconciledLastSender = when {
                    useCached -> latestCachedMsg?.senderId
                    isClearedPreview -> null
                    else -> conv.lastMessageSenderId
                }

                conv.copy(
                    otherUser = profiles[otherId],
                    lastMessageText = reconciledLastText,
                    lastMessageAt = reconciledLastAt,
                    lastMessageSenderId = reconciledLastSender,
                    unreadCount = if (isClearedPreview) 0 else conv.unreadCount
                )
            }

            val sortedPopulated = DateTimeUtils.sortConversationsDescending(populated)

            // Atomically replace conversations in native JSON store
            try {
                val entities = sortedPopulated.map { ConversationEntity.fromDomain(it, currentUserId) }
                conversationDao?.replaceConversationsForUser(currentUserId, entities)
            } catch (e: Exception) {
                Log.w(tag, "JSON store caching notice: ${e.message}")
            }

            // Mark incoming unread conversations as delivered on background sync (without opening chat)
            val conversationsPendingDelivery = sortedPopulated.filter { conv ->
                conv.unreadCount > 0 &&
                    !conv.lastMessageSenderId.isNullOrBlank() &&
                    conv.lastMessageSenderId != currentUserId &&
                    !ActiveChatTracker.isActivelyViewing(conv.id)
            }
            if (conversationsPendingDelivery.isNotEmpty()) {
                remoteSyncScope.launch {
                    conversationsPendingDelivery.forEach { conv ->
                        try {
                            markMessagesAsDelivered(conv.id)
                        } catch (_: Exception) {}
                    }
                }
            }

            Resource.Success(sortedPopulated)
        } catch (e: Exception) {
            Log.e(tag, "getConversations error: ${e.message}", e)
            if (localConversations.isNotEmpty()) {
                Resource.Success(localConversations)
            } else {
                Resource.Error(e.message ?: ServiceLocator.getString(R.string.chat_conversations_load_failed), e)
            }
        }
    }

    suspend fun getOrCreateConversation(otherUserId: String): Resource<Conversation> = withContext(Dispatchers.IO) {
        val currentUserId = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid
            ?: return@withContext Resource.Error(ServiceLocator.getString(R.string.common_not_authenticated))

        val convId = if (currentUserId < otherUserId) "direct_${currentUserId}_${otherUserId}" else "direct_${otherUserId}_${currentUserId}"
        val now = getCurrentIsoTime()

        val existingSnap = try {
            kotlinx.coroutines.withTimeoutOrNull(1500L) {
                getSingleSnapshot(conversationsRef.child(currentUserId).child(otherUserId))
            }
        } catch (_: Exception) {
            null
        }

        val otherProfile = when (val p = userRepository.getUserProfile(otherUserId)) {
            is Resource.Success -> p.data
            else -> null
        }

        if (existingSnap != null && existingSnap.exists()) {
            val rawLastAt = existingSnap.child("last_message_at").value?.toString()
            val rawCreatedAt = existingSnap.child("created_at").value?.toString()
            val lastAt = DateTimeUtils.normalizeIsoTimestampOrNull(rawLastAt) ?: rawLastAt
            val createdAt = DateTimeUtils.normalizeIsoTimestampOrNull(rawCreatedAt) ?: rawCreatedAt
            val lastText = existingSnap.child("last_message_text").value?.toString()
            val lastSender = existingSnap.child("last_message_sender_id").value?.toString()
            val unread = (existingSnap.child("unread_count").value as? Number)?.toInt() ?: 0
            val clearedAt = (existingSnap.child("cleared_at_ms").value as? Number)?.toLong() ?: 0L
            val deletedAt = (existingSnap.child("deleted_at_ms").value as? Number)?.toLong() ?: 0L
            val isDeletedForUser = existingSnap.child("is_deleted_for_user").getValue(Boolean::class.java) == true
            val watermark = maxOf(clearedAt, deletedAt)
            if (watermark > 0L) {
                getUserEnvStore(currentUserId)?.setClearedAtMs(convId, watermark)
            }

            val conversation = Conversation(
                id = existingSnap.child("id").value?.toString()?.takeIf { it.isNotBlank() } ?: convId,
                type = existingSnap.child("type").value?.toString()?.takeIf { it.isNotBlank() } ?: "direct",
                participant1Id = currentUserId,
                participant2Id = otherUserId,
                lastMessageText = if (watermark > 0L && DateTimeUtils.conversationSortKeyMs(lastAt, createdAt) <= watermark) "" else lastText,
                lastMessageAt = lastAt,
                lastMessageSenderId = lastSender,
                createdAt = createdAt,
                otherUser = otherProfile,
                unreadCount = unread
            )
            if (!isDeletedForUser) {
                try {
                    conversationDao?.insertConversation(ConversationEntity.fromDomain(conversation, currentUserId))
                } catch (_: Exception) {}
            }
            return@withContext Resource.Success(conversation)
        }

        val convData = HashMap<String, Any?>()
        convData["id"] = convId
        convData["type"] = "direct"
        convData["participant1_id"] = currentUserId
        convData["participant2_id"] = otherUserId
        convData["other_user_id"] = otherUserId
        convData["created_at"] = now
        convData["last_message_at"] = now
        convData["unread_count"] = 0
        convData["is_deleted_for_user"] = false

        conversationsRef.child(currentUserId).child(otherUserId).updateChildren(convData)

        val conversation = Conversation(
            id = convId,
            type = "direct",
            participant1Id = currentUserId,
            participant2Id = otherUserId,
            lastMessageAt = now,
            createdAt = now,
            otherUser = otherProfile
        )
        try {
            conversationDao?.insertConversation(ConversationEntity.fromDomain(conversation, currentUserId))
        } catch (_: Exception) {}

        Resource.Success(conversation)
    }

    suspend fun getMessages(conversationId: String, limit: Int = 150): Resource<List<Message>> = withContext(Dispatchers.IO) {
        val currentUserId = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid
        val clearedAtMs = getEffectiveClearedAtMs(conversationId, currentUserId)
        if (clearedAtMs > 0L) {
            try {
                messageDao?.deleteMessagesAtOrBefore(conversationId, clearedAtMs)
            } catch (_: Exception) {}
        }

        // 1. Load existing messages from local JSON store first
        val localEntities = messageDao?.getMessagesListForConversation(conversationId).orEmpty()
        val localMessages = localEntities.map { it.toDomain() }

        try {
            val snapshot = getFreshSnapshot(
                messagesRef.child(conversationId)
                    .orderByChild("server_timestamp")
                    .limitToLast(limit),
                timeoutMs = 4500L
            )
            if (snapshot == null) {
                return@withContext Resource.Success(localMessages)
            }

            val remoteMessages = mutableListOf<Message>()
            for (child in snapshot.children) {
                val msg = parseMessageSnapshot(child, conversationId)
                val tsMs = messageEffectiveTsMs(msg)
                if (clearedAtMs > 0L && tsMs > 0L && tsMs <= clearedAtMs) {
                    continue
                }
                remoteMessages.add(msg)
            }

            val localMap = localEntities.associateBy { it.id }
            val missingOrUpdated = remoteMessages.filter { msg ->
                val localMatch = localMap[msg.id]
                val mergedStatus = MessageStatusUtils.mergeMonotonic(localMatch?.status, msg.status)
                localMatch == null ||
                    localMatch.status != mergedStatus ||
                    (msg.serverTimestampMs > 0L && localMatch.serverTimestampMs != msg.serverTimestampMs) ||
                    (msg.mediaUrl != null && localMatch.mediaUrl != msg.mediaUrl) ||
                    (msg.content != null && localMatch.content != msg.content)
            }

            if (missingOrUpdated.isNotEmpty()) {
                try {
                    val uid = currentUserId.orEmpty()
                    val entities = missingOrUpdated.map { msg ->
                        val existing = localMap[msg.id]
                        val resolvedSeq = if ((existing?.seq ?: 0L) > 0L) existing!!.seq else msg.seq
                        val resolvedStatus = MessageStatusUtils.mergeMonotonic(existing?.status, msg.status)
                        MessageEntity.fromDomain(
                            msg.copy(
                                seq = resolvedSeq,
                                status = resolvedStatus,
                                localFilePath = existing?.localFilePath ?: msg.localFilePath
                            ),
                            userId = uid
                        )
                    }
                    messageDao?.insertMessages(entities)
                } catch (_: Exception) {}
            }

            val updatedLocal = messageDao?.getMessagesListForConversation(conversationId)?.map { it.toDomain() }
            val resultList = updatedLocal ?: remoteMessages.sortedWith(
                compareBy<Message> { messageEffectiveTsMs(it) }
                    .thenBy { it.seq }
                    .thenBy { it.id }
            )
            Resource.Success(resultList)
        } catch (e: Exception) {
            Log.e(tag, "getMessages remote error: ${e.message}", e)
            if (localMessages.isNotEmpty()) {
                Resource.Success(localMessages)
            } else {
                Resource.Error(e.message ?: ServiceLocator.getString(R.string.chat_messages_load_failed), e)
            }
        }
    }

    suspend fun clearConversationForCurrentUser(
        conversationId: String,
        otherUserId: String
    ): Resource<Unit> = withContext(Dispatchers.IO) {
        val currentUserId = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid
            ?: return@withContext Resource.Error(ServiceLocator.getString(R.string.common_not_authenticated))
        val targetOtherId = otherUserId.takeIf { it.isNotBlank() } ?: extractRecipientId(conversationId, currentUserId)

        try {
            val maxLocalTs = try {
                messageDao?.getMaxEffectiveTimestampMs(conversationId) ?: 0L
            } catch (_: Exception) {
                0L
            }
            val serverNow = com.msi.openchat.core.backend.BackendManager.estimatedServerTimeMs()
            val localClearTs = maxOf(serverNow, maxLocalTs, 1L)

            // 1. Record per-user watermark locally and wipe local cached messages immediately
            val envStore = getUserEnvStore(currentUserId)
            envStore?.setClearedAtMs(conversationId, localClearTs)
            try {
                messageDao?.deleteMessagesForConversation(conversationId)
            } catch (_: Exception) {}
            try {
                conversationDao?.updateLastMessageWithUnread(
                    conversationId = conversationId,
                    lastText = "",
                    lastAt = DateTimeUtils.formatIsoFromEpochMs(localClearTs),
                    lastSenderId = "",
                    unreadCount = 0
                )
            } catch (_: Exception) {}

            // 2. Sync watermark and cleared state to RTDB asynchronously without blocking UI/offline state
            remoteSyncScope.launch {
                try {
                    val (maxRemoteTs, remoteConvTs) = coroutineScope {
                        val remoteMsgDeferred = async { fetchLatestRemoteMessageTs(conversationId) }
                        val remoteConvDeferred = async { fetchConversationWatermarkTs(currentUserId, targetOtherId) }
                        remoteMsgDeferred.await() to remoteConvDeferred.await()
                    }
                    val finalClearTs = maxOf(localClearTs, maxRemoteTs, remoteConvTs)
                    if (finalClearTs > localClearTs) {
                        envStore?.setClearedAtMs(conversationId, finalClearTs)
                    }

                    if (targetOtherId.isNotBlank() && targetOtherId != conversationId) {
                        val convUpdates = HashMap<String, Any?>()
                        convUpdates["id"] = conversationId
                        convUpdates["type"] = "direct"
                        convUpdates["participant1_id"] = currentUserId
                        convUpdates["participant2_id"] = targetOtherId
                        convUpdates["other_user_id"] = targetOtherId
                        convUpdates["last_message_text"] = ""
                        convUpdates["last_message_sender_id"] = ""
                        convUpdates["unread_count"] = 0
                        convUpdates["cleared_at_ms"] = finalClearTs
                        updateChildrenAwait(conversationsRef.child(currentUserId).child(targetOtherId), convUpdates)
                    }

                    val stateUpdates = HashMap<String, Any?>()
                    stateUpdates["cleared_at_ms"] = finalClearTs
                    stateUpdates["updated_at_ms"] = finalClearTs
                    updateChildrenAwait(
                        FirebaseManager.userChatStatesRef.child(currentUserId).child(conversationId),
                        stateUpdates
                    )
                } catch (e: Exception) {
                    Log.w(tag, "clearConversationForCurrentUser background sync notice: ${e.message}")
                }
            }

            Resource.Success(Unit)
        } catch (e: Exception) {
            Log.e(tag, "clearConversationForCurrentUser error: ${e.message}", e)
            Resource.Error(e.message ?: ServiceLocator.getString(R.string.chat_clear_failed), e)
        }
    }

    suspend fun deleteConversationForCurrentUser(
        conversationId: String,
        otherUserId: String
    ): Resource<Unit> {
        val currentUserId = (FirebaseManager.auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: sessionManager.getUserId()).orEmpty()
        val targetOtherId = otherUserId.takeIf { it.isNotBlank() } ?: extractRecipientId(conversationId, currentUserId)
        return deleteConversationsForCurrentUser(
            listOf(
                Conversation(
                    id = conversationId,
                    participant1Id = currentUserId,
                    participant2Id = targetOtherId
                )
            )
        )
    }

    suspend fun deleteConversationsForCurrentUser(conversations: List<Conversation>): Resource<Unit> =
        withContext(Dispatchers.IO) {
            if (conversations.isEmpty()) return@withContext Resource.Success(Unit)
            val currentUserId = FirebaseManager.auth.currentUser?.uid?.takeIf { it.isNotBlank() }
                ?: sessionManager.getUserId()?.takeIf { it.isNotBlank() }
                ?: return@withContext Resource.Error(ServiceLocator.getString(R.string.common_not_authenticated))

            try {
                val envStore = getUserEnvStore(currentUserId)
                val serverNow = com.msi.openchat.core.backend.BackendManager.estimatedServerTimeMs()
                val syncTargets = ArrayList<Triple<Conversation, String, Long>>(conversations.size)

                for (conv in conversations) {
                    val otherId = conv.otherUser?.id?.takeIf { it.isNotBlank() }
                        ?: (if (conv.participant1Id == currentUserId) conv.participant2Id else conv.participant1Id)
                            .takeIf { it.isNotBlank() }
                        ?: extractRecipientId(conv.id, currentUserId)

                    val maxLocalTs = try {
                        messageDao?.getMaxEffectiveTimestampMs(conv.id) ?: 0L
                    } catch (_: Exception) {
                        0L
                    }
                    val convSortTs = DateTimeUtils.conversationSortKeyMs(conv.lastMessageAt, conv.createdAt)
                    val localDeleteTs = maxOf(serverNow, maxLocalTs, convSortTs, 1L)

                    envStore?.setClearedAtMs(conv.id, localDeleteTs)
                    try {
                        messageDao?.deleteMessagesForConversation(conv.id)
                    } catch (_: Exception) {}
                    try {
                        conversationDao?.deleteConversationById(conv.id)
                    } catch (_: Exception) {}

                    syncTargets.add(Triple(conv, otherId, localDeleteTs))
                }

                // Sync watermarks & tombstones to RTDB asynchronously so UI navigation returns immediately
                // even offline or on slow connections while preserving Firebase disk persistence.
                remoteSyncScope.launch {
                    for ((conv, otherId, localDeleteTs) in syncTargets) {
                        try {
                            val (maxRemoteTs, remoteConvTs) = coroutineScope {
                                val remoteMsgDeferred = async { fetchLatestRemoteMessageTs(conv.id) }
                                val remoteConvDeferred = async { fetchConversationWatermarkTs(currentUserId, otherId) }
                                remoteMsgDeferred.await() to remoteConvDeferred.await()
                            }
                            val finalDeleteTs = maxOf(localDeleteTs, maxRemoteTs, remoteConvTs)
                            if (finalDeleteTs > localDeleteTs) {
                                envStore?.setClearedAtMs(conv.id, finalDeleteTs)
                            }

                            val convOk = if (otherId.isNotBlank() && otherId != conv.id) {
                                val tombstoneUpdates = HashMap<String, Any?>()
                                tombstoneUpdates["id"] = conv.id
                                tombstoneUpdates["type"] = "direct"
                                tombstoneUpdates["participant1_id"] = currentUserId
                                tombstoneUpdates["participant2_id"] = otherId
                                tombstoneUpdates["other_user_id"] = otherId
                                tombstoneUpdates["last_message_text"] = ""
                                tombstoneUpdates["last_message_sender_id"] = ""
                                tombstoneUpdates["unread_count"] = 0
                                tombstoneUpdates["cleared_at_ms"] = finalDeleteTs
                                tombstoneUpdates["deleted_at_ms"] = finalDeleteTs
                                tombstoneUpdates["is_deleted_for_user"] = true
                                updateChildrenAwait(conversationsRef.child(currentUserId).child(otherId), tombstoneUpdates)
                            } else {
                                true
                            }

                            try {
                                val stateUpdates = HashMap<String, Any?>()
                                stateUpdates["cleared_at_ms"] = finalDeleteTs
                                stateUpdates["deleted_at_ms"] = finalDeleteTs
                                updateChildrenAwait(
                                    FirebaseManager.userChatStatesRef.child(currentUserId).child(conv.id),
                                    stateUpdates
                                )
                            } catch (_: Exception) {}

                            if (!convOk) {
                                Log.w(tag, "deleteConversationsForCurrentUser completed locally; remote RTDB sync queued/skipped for ${conv.id}")
                            }
                        } catch (e: Exception) {
                            Log.w(tag, "deleteConversationsForCurrentUser background sync notice: ${e.message}")
                        }
                    }
                }

                Resource.Success(Unit)
            } catch (e: Exception) {
                Log.e(tag, "deleteConversationsForCurrentUser error: ${e.message}", e)
                Resource.Error(e.message ?: ServiceLocator.getString(R.string.home_delete_conv_failed), e)
            }
        }

    fun observeRealtimeMessages(conversationId: String): Flow<Message> {
        return com.msi.openchat.core.backend.BackendManager.subscribeConversation(conversationId)
    }

    suspend fun sendTextMessage(
        conversationId: String,
        content: String,
        recipientId: String? = null,
        replyTo: Message? = null,
        replySenderName: String? = null,
        isForwarded: Boolean = false,
        forwardedFromName: String? = null
    ): Resource<Message> = withContext(Dispatchers.IO) {
        try {
            val entity = com.msi.openchat.core.backend.BackendManager.sendMessage(
                conversationId = conversationId,
                type = "text",
                content = content,
                recipientId = recipientId,
                replyToId = replyTo?.id,
                replyToSenderId = replyTo?.senderId,
                replyToSenderName = replySenderName ?: replyTo?.senderName,
                replyToText = replyTo?.let { previewSnippetForReply(it) },
                replyToType = replyTo?.type,
                isForwarded = isForwarded,
                forwardedFromName = forwardedFromName
            )
            Resource.Success(entity.toDomain())
        } catch (e: Exception) {
            Log.e(tag, "sendTextMessage error: ${e.message}", e)
            Resource.Error(e.message ?: ServiceLocator.getString(R.string.chat_send_message_failed), e)
        }
    }

    suspend fun sendMediaMessage(
        conversationId: String,
        type: String,
        mediaUrl: String,
        content: String? = null,
        mediaDurationSeconds: Int? = null,
        mediaFileSize: Long? = null,
        recipientId: String? = null,
        localFilePath: String? = null,
        replyTo: Message? = null,
        replySenderName: String? = null,
        isForwarded: Boolean = false,
        forwardedFromName: String? = null
    ): Resource<Message> = withContext(Dispatchers.IO) {
        try {
            val entity = com.msi.openchat.core.backend.BackendManager.sendMessage(
                conversationId = conversationId,
                type = type,
                content = content,
                mediaUrl = mediaUrl,
                localFilePath = localFilePath,
                mediaDurationSeconds = mediaDurationSeconds ?: 0,
                mediaFileSize = mediaFileSize ?: 0L,
                recipientId = recipientId,
                replyToId = replyTo?.id,
                replyToSenderId = replyTo?.senderId,
                replyToSenderName = replySenderName ?: replyTo?.senderName,
                replyToText = replyTo?.let { previewSnippetForReply(it) },
                replyToType = replyTo?.type,
                isForwarded = isForwarded,
                forwardedFromName = forwardedFromName
            )
            Resource.Success(entity.toDomain())
        } catch (e: Exception) {
            Log.e(tag, "sendMediaMessage error: ${e.message}", e)
            Resource.Error(e.message ?: ServiceLocator.getString(R.string.chat_send_media_message_failed), e)
        }
    }

    private fun previewSnippetForReply(message: Message): String {
        if (message.isDeletedForEveryone) return ""
        val text = message.content?.trim().orEmpty()
        if (text.isNotEmpty() && message.type == "text") {
            return text.take(140)
        }
        return when (message.type) {
            "image", "photo" -> "Photo"
            "video" -> "Video"
            "audio", "voice" -> "Voice message"
            "file" -> text.ifBlank { "File" }
            else -> text.take(140)
        }
    }

    suspend fun toggleReaction(
        conversationId: String,
        messageId: String,
        emoji: String,
        currentReactions: Map<String, Map<String, Boolean>>
    ): Resource<Boolean> = withContext(Dispatchers.IO) {
        try {
            val uid = sessionManager.getUserId() ?: FirebaseManager.auth?.currentUser?.uid
                ?: return@withContext Resource.Error("User not signed in")
            val (updatedMap, added) = com.msi.openchat.core.common.MessageReactionKeys.toggleReactionLocally(
                currentReactions,
                emoji,
                uid
            )
            // Optimistic local update
            messageDao?.updateMessageReactions(messageId, updatedMap)

            val encodedKey = com.msi.openchat.core.common.MessageReactionKeys.encodeKey(emoji)
            if (encodedKey.isNotEmpty()) {
                val reactionRef = messagesRef
                    .child(conversationId)
                    .child(messageId)
                    .child("reactions")
                    .child(encodedKey)
                    .child(uid)
                val remoteOk = suspendCancellableCoroutine<Boolean> { cont ->
                    val task = if (added) reactionRef.setValue(true) else reactionRef.removeValue()
                    task.addOnCompleteListener { result ->
                        if (cont.isActive) cont.resume(result.isSuccessful)
                    }
                }
                if (!remoteOk) {
                    Log.w(tag, "toggleReaction remote sync pending for $messageId")
                }
            }
            Resource.Success(added)
        } catch (e: Exception) {
            Log.e(tag, "toggleReaction error: ${e.message}", e)
            Resource.Error(e.message ?: "Failed to update reaction", e)
        }
    }

    suspend fun editMessage(
        conversationId: String,
        messageId: String,
        newContent: String
    ): Resource<Unit> = withContext(Dispatchers.IO) {
        val trimmed = newContent.trim()
        if (trimmed.isEmpty()) return@withContext Resource.Error("Message cannot be empty")
        try {
            val nowMs = System.currentTimeMillis()
            messageDao?.editMessageContent(messageId, trimmed, nowMs)

            val updates = mapOf<String, Any?>(
                "content" to trimmed,
                "is_edited" to true,
                "edited_at_ms" to nowMs
            )
            val remoteOk = suspendCancellableCoroutine<Boolean> { cont ->
                messagesRef.child(conversationId).child(messageId)
                    .updateChildren(updates) { error, _ ->
                        if (cont.isActive) cont.resume(error == null)
                    }
            }
            if (!remoteOk) {
                Log.w(tag, "editMessage remote sync failed for $messageId")
            }
            Resource.Success(Unit)
        } catch (e: Exception) {
            Log.e(tag, "editMessage error: ${e.message}", e)
            Resource.Error(e.message ?: "Failed to edit message", e)
        }
    }

    suspend fun deleteMessageForEveryone(
        conversationId: String,
        messageId: String
    ): Resource<Unit> = withContext(Dispatchers.IO) {
        try {
            val uid = sessionManager.getUserId() ?: FirebaseManager.auth?.currentUser?.uid
                ?: return@withContext Resource.Error("User not signed in")
            val nowMs = System.currentTimeMillis()
            messageDao?.markMessageDeletedForEveryone(messageId, nowMs, uid)

            val updates = mapOf<String, Any?>(
                "/messages/$conversationId/$messageId/content" to "",
                "/messages/$conversationId/$messageId/media_url" to null,
                "/messages/$conversationId/$messageId/media_duration_seconds" to 0,
                "/messages/$conversationId/$messageId/media_file_size" to 0L,
                "/messages/$conversationId/$messageId/reactions" to null,
                "/messages/$conversationId/$messageId/is_edited" to false,
                "/messages/$conversationId/$messageId/is_pinned" to false,
                "/messages/$conversationId/$messageId/pinned_at_ms" to 0L,
                "/messages/$conversationId/$messageId/pinned_by" to null,
                "/messages/$conversationId/$messageId/is_deleted_for_everyone" to true,
                "/messages/$conversationId/$messageId/deleted_at_ms" to nowMs,
                "/messages/$conversationId/$messageId/deleted_by" to uid,
                "/pinned_messages/$conversationId/$messageId" to null
            )
            suspendCancellableCoroutine<Boolean> { cont ->
                FirebaseManager.database.reference.updateChildren(updates) { error, _ ->
                    if (cont.isActive) cont.resume(error == null)
                }
            }
            Resource.Success(Unit)
        } catch (e: Exception) {
            Log.e(tag, "deleteMessageForEveryone error: ${e.message}", e)
            Resource.Error(e.message ?: "Failed to delete message", e)
        }
    }

    suspend fun deleteMessagesForMe(
        conversationId: String,
        messageIds: Collection<String>
    ): Resource<Unit> = withContext(Dispatchers.IO) {
        if (messageIds.isEmpty()) return@withContext Resource.Success(Unit)
        try {
            val uid = sessionManager.getUserId() ?: FirebaseManager.auth?.currentUser?.uid
                ?: return@withContext Resource.Error("User not signed in")
            val nowMs = System.currentTimeMillis()
            val updates = hashMapOf<String, Any?>()
            messageIds.forEach { msgId ->
                if (msgId.isNotBlank()) {
                    updates[msgId] = nowMs
                }
            }
            if (updates.isNotEmpty()) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    FirebaseManager.userChatStatesRef
                        .child(uid)
                        .child(conversationId)
                        .child("hidden_messages")
                        .updateChildren(updates) { error, _ ->
                            if (cont.isActive) cont.resume(error == null)
                        }
                }
            }
            Resource.Success(Unit)
        } catch (e: Exception) {
            Log.w(tag, "deleteMessagesForMe remote sync notice: ${e.message}")
            Resource.Success(Unit)
        }
    }

    suspend fun togglePinMessage(
        conversationId: String,
        message: Message,
        pin: Boolean
    ): Resource<Boolean> = withContext(Dispatchers.IO) {
        try {
            val uid = sessionManager.getUserId() ?: FirebaseManager.auth?.currentUser?.uid
                ?: return@withContext Resource.Error("User not signed in")
            val nowMs = System.currentTimeMillis()
            messageDao?.updateMessagePinned(message.id, pin, if (pin) nowMs else 0L, if (pin) uid else null)

            val updates = hashMapOf<String, Any?>(
                "/messages/$conversationId/${message.id}/is_pinned" to pin,
                "/messages/$conversationId/${message.id}/pinned_at_ms" to if (pin) nowMs else 0L,
                "/messages/$conversationId/${message.id}/pinned_by" to if (pin) uid else null
            )
            if (pin) {
                updates["/pinned_messages/$conversationId/${message.id}"] = mapOf(
                    "message_id" to message.id,
                    "pinned_by" to uid,
                    "pinned_at_ms" to nowMs,
                    "preview_text" to previewSnippetForReply(message),
                    "sender_id" to message.senderId,
                    "type" to message.type
                )
            } else {
                updates["/pinned_messages/$conversationId/${message.id}"] = null
            }
            suspendCancellableCoroutine<Boolean> { cont ->
                FirebaseManager.database.reference.updateChildren(updates) { error, _ ->
                    if (cont.isActive) cont.resume(error == null)
                }
            }
            Resource.Success(pin)
        } catch (e: Exception) {
            Log.e(tag, "togglePinMessage error: ${e.message}", e)
            Resource.Error(e.message ?: "Failed to update pin", e)
        }
    }

    fun observePinnedMessageIds(conversationId: String): Flow<List<String>> = callbackFlow {
        val ref = FirebaseManager.pinnedMessagesRef.child(conversationId)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val items = snapshot.children.mapNotNull { child ->
                    val id = child.child("message_id").value?.toString()?.takeIf { it.isNotBlank() } ?: child.key
                    val ts = (child.child("pinned_at_ms").value as? Number)?.toLong() ?: 0L
                    if (id.isNullOrBlank()) null else id to ts
                }.sortedByDescending { it.second }.map { it.first }
                trySend(items)
            }

            override fun onCancelled(error: DatabaseError) {}
        }
        try {
            ref.addValueEventListener(listener)
        } catch (e: Exception) {
            close(e)
        }
        awaitClose { ref.removeEventListener(listener) }
    }

    suspend fun forwardMessages(
        messages: List<Message>,
        targetConversationId: String,
        targetRecipientId: String?,
        originalSenderNameResolver: (Message) -> String? = { it.senderName }
    ): Resource<Int> = withContext(Dispatchers.IO) {
        var sentCount = 0
        for (msg in messages) {
            if (msg.isDeletedForEveryone) continue
            val fromName = msg.forwardedFromName ?: originalSenderNameResolver(msg)
            val result = if (!msg.mediaUrl.isNullOrBlank() && msg.type != "text") {
                sendMediaMessage(
                    conversationId = targetConversationId,
                    type = msg.type,
                    mediaUrl = msg.mediaUrl,
                    content = msg.content,
                    mediaDurationSeconds = msg.mediaDurationSeconds,
                    mediaFileSize = msg.mediaFileSize,
                    recipientId = targetRecipientId,
                    isForwarded = true,
                    forwardedFromName = fromName
                )
            } else {
                val text = msg.content?.takeIf { it.isNotBlank() } ?: continue
                sendTextMessage(
                    conversationId = targetConversationId,
                    content = text,
                    recipientId = targetRecipientId,
                    isForwarded = true,
                    forwardedFromName = fromName
                )
            }
            if (result is Resource.Success) sentCount++
        }
        if (sentCount > 0) Resource.Success(sentCount)
        else Resource.Error("Could not forward selected messages")
    }

    suspend fun sendMediaFromUri(
        context: Context,
        conversationId: String,
        uri: Uri,
        fileName: String,
        mimeType: String,
        type: String,
        fileSize: Long,
        durationSeconds: Int = 0
    ): Resource<Message> = withContext(Dispatchers.IO) {
        try {
            val entity = com.msi.openchat.core.backend.BackendManager.sendMessage(
                conversationId = conversationId,
                type = type,
                content = fileName,
                localFilePath = uri.toString(),
                mediaDurationSeconds = durationSeconds,
                mediaFileSize = fileSize,
                mediaMimeType = mimeType
            )
            Resource.Success(entity.toDomain())
        } catch (e: Exception) {
            Log.e(tag, "sendMediaFromUri error: ${e.message}", e)
            Resource.Error(e.message ?: ServiceLocator.getString(R.string.chat_send_media_failed), e)
        }
    }

    suspend fun uploadMedia(file: File, type: String, conversationId: String): Resource<String> = withContext(Dispatchers.IO) {
        try {
            val bucketId = when (type) {
                "image" -> Constants.BUCKET_IMAGES
                "audio" -> Constants.BUCKET_AUDIO
                "video" -> Constants.BUCKET_VIDEOS
                else -> Constants.BUCKET_ATTACHMENTS
            }
            val ext = file.extension.lowercase()
            val mimeType = when (type) {
                "image" -> when (ext) {
                    "png" -> "image/png"
                    "webp" -> "image/webp"
                    "gif" -> "image/gif"
                    else -> "image/jpeg"
                }
                "audio" -> when (ext) {
                    "m4a", "mp4" -> "audio/mp4"
                    "aac" -> "audio/aac"
                    "ogg" -> "audio/ogg"
                    "wav" -> "audio/wav"
                    else -> "audio/mp4"
                }
                "video" -> when (ext) {
                    "webm" -> "video/webm"
                    "3gp" -> "video/3gpp"
                    else -> "video/mp4"
                }
                else -> "application/octet-stream"
            }

            Log.i(tag, "Uploading $type to bucket '$bucketId' (${file.length()} bytes)")

            val uploadRes = com.msi.openchat.core.backend.BackendManager.uploadFile(file, mimeType, bucketId)
            if (uploadRes is Resource.Success) {
                Log.i(tag, "Media uploaded successfully via BackendManager: ${uploadRes.data}")
                return@withContext uploadRes
            }

            val errorMsg = (uploadRes as? Resource.Error)?.message ?: ServiceLocator.getString(R.string.chat_media_upload_failed)
            Log.e(tag, "Upload failed for bucket '$bucketId': $errorMsg")
            Resource.Error(errorMsg)
        } catch (e: Exception) {
            Log.e(tag, "Upload error: ${e.message}", e)
            Resource.Error(e.message ?: ServiceLocator.getString(R.string.chat_upload_file_failed), e)
        }
    }

    suspend fun sendVoiceMessage(conversationId: String, audioFile: File, durationSeconds: Int): Resource<Message> = withContext(Dispatchers.IO) {
        when (val uploadRes = uploadMedia(audioFile, "audio", conversationId)) {
            is Resource.Success -> {
                sendMediaMessage(
                    conversationId = conversationId,
                    type = "audio",
                    mediaUrl = uploadRes.data,
                    mediaDurationSeconds = durationSeconds,
                    mediaFileSize = audioFile.length()
                )
            }
            is Resource.Error -> Resource.Error(uploadRes.message)
            else -> Resource.Error(ServiceLocator.getString(R.string.chat_upload_generic_failed))
        }
    }

    suspend fun sendImageMessage(conversationId: String, imageFile: File, mimeType: String): Resource<Message> = withContext(Dispatchers.IO) {
        when (val uploadRes = uploadMedia(imageFile, "image", conversationId)) {
            is Resource.Success -> {
                sendMediaMessage(
                    conversationId = conversationId,
                    type = "image",
                    mediaUrl = uploadRes.data,
                    mediaFileSize = imageFile.length()
                )
            }
            is Resource.Error -> Resource.Error(uploadRes.message)
            else -> Resource.Error(ServiceLocator.getString(R.string.chat_upload_generic_failed))
        }
    }

    suspend fun sendVideoMessage(conversationId: String, videoFile: File, mimeType: String): Resource<Message> = withContext(Dispatchers.IO) {
        when (val uploadRes = uploadMedia(videoFile, "video", conversationId)) {
            is Resource.Success -> {
                sendMediaMessage(
                    conversationId = conversationId,
                    type = "video",
                    mediaUrl = uploadRes.data,
                    mediaFileSize = videoFile.length()
                )
            }
            is Resource.Error -> Resource.Error(uploadRes.message)
            else -> Resource.Error(ServiceLocator.getString(R.string.chat_upload_generic_failed))
        }
    }

    suspend fun sendFileMessage(conversationId: String, file: File, originalFileName: String, mimeType: String): Resource<Message> = withContext(Dispatchers.IO) {
        when (val uploadRes = uploadMedia(file, "file", conversationId)) {
            is Resource.Success -> {
                sendMediaMessage(
                    conversationId = conversationId,
                    type = "file",
                    mediaUrl = uploadRes.data,
                    content = originalFileName,
                    mediaFileSize = file.length()
                )
            }
            is Resource.Error -> Resource.Error(uploadRes.message)
            else -> Resource.Error(ServiceLocator.getString(R.string.chat_upload_generic_failed))
        }
    }

    suspend fun getAudioPlayableUrl(storagePath: String): Resource<String> = withContext(Dispatchers.IO) {
        if (storagePath.startsWith("http://") || storagePath.startsWith("https://")) {
            return@withContext Resource.Success(storagePath)
        }
        val url = com.msi.openchat.core.backend.BackendManager.getFileUrl(storagePath)
        Resource.Success(url)
    }

    suspend fun getMediaPlayableUrl(urlOrPath: String): Resource<String> = getAudioPlayableUrl(urlOrPath)

    /**
     * Query indexed media metadata for a user ("grep metadata") across all buckets or a specific bucket.
     */
    fun getUserMediaMetadata(userId: String, bucket: String? = null): Flow<List<Map<String, Any?>>> = callbackFlow {
        val queryNode = if (!bucket.isNullOrBlank()) {
            FirebaseManager.mediaMetadataRef.child(userId).child(bucket)
        } else {
            FirebaseManager.mediaMetadataRef.child(userId)
        }

        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val list = mutableListOf<Map<String, Any?>>()
                if (!bucket.isNullOrBlank()) {
                    for (item in snapshot.children) {
                        val map = item.value as? Map<String, Any?>
                        if (map != null) list.add(map)
                    }
                } else {
                    for (bkt in snapshot.children) {
                        for (item in bkt.children) {
                            val map = item.value as? Map<String, Any?>
                            if (map != null) list.add(map)
                        }
                    }
                }
                trySend(list)
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }

        try {
            queryNode.addValueEventListener(listener)
        } catch (e: Exception) {
            close(e)
        }
        awaitClose { queryNode.removeEventListener(listener) }
    }

    suspend fun markMessagesAsRead(conversationId: String) = withContext(Dispatchers.IO) {
        if (conversationId.isBlank()) return@withContext
        val currentUserId = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid ?: return@withContext

        try {
            messageDao?.markMessagesAsRead(conversationId, currentUserId)
        } catch (e: Exception) {
            Log.w(tag, "Local markMessagesAsRead notice: ${e.message}")
        }
        try {
            val localConv = conversationDao?.getConversationById(conversationId)
            if (localConv != null && localConv.unreadCount > 0) {
                conversationDao.updateConversation(localConv.copy(unreadCount = 0))
            }
        } catch (e: Exception) {
            Log.w(tag, "Local unread reset notice: ${e.message}")
        }

        val fbUser = try {
            if (FirebaseManager.auth.currentUser == null) {
                com.msi.openchat.core.backend.BackendManager.ensureAuthenticatedForBackgroundSync()
            }
            FirebaseManager.auth.currentUser
        } catch (_: Exception) {
            null
        }
        if (fbUser == null) return@withContext

        val recipientId = extractRecipientId(conversationId, currentUserId)
        if (recipientId.isNotBlank() && recipientId != conversationId) {
            val convUnreadOk = try {
                updateChildrenAwait(
                    conversationsRef.child(currentUserId).child(recipientId),
                    mapOf("unread_count" to 0)
                )
            } catch (e: Exception) {
                Log.w(tag, "Remote unread_count reset notice: ${e.message}")
                false
            }
            if (!convUnreadOk) {
                Log.w(tag, "Remote unread_count=0 sync incomplete for $conversationId")
            }
        }

        try {
            val snapshot = getFreshSnapshot(
                messagesRef.child(conversationId).orderByChild("server_timestamp").limitToLast(100),
                timeoutMs = 3500L
            ) ?: return@withContext
            val statusUpdates = LinkedHashMap<String, String>()
            for (child in snapshot.children) {
                val msgKey = child.key ?: continue
                val sender = child.child("sender_id").getValue(String::class.java)
                val status = child.child("status").getValue(String::class.java)
                if (!sender.isNullOrBlank() &&
                    sender != currentUserId &&
                    status != MessageStatusUtils.STATUS_READ
                ) {
                    statusUpdates[msgKey] = MessageStatusUtils.STATUS_READ
                }
            }
            if (statusUpdates.isNotEmpty()) {
                val ok = updateMessageStatuses(conversationId, statusUpdates)
                if (!ok) {
                    Log.w(tag, "markMessagesAsRead RTDB updateChildren incomplete for $conversationId (${statusUpdates.size} items)")
                }
            }
        } catch (e: Exception) {
            Log.w(tag, "markMessagesAsRead notice: ${e.message}")
        }
    }

    suspend fun markMessagesAsDelivered(conversationId: String) = withContext(Dispatchers.IO) {
        if (conversationId.isBlank()) return@withContext
        val currentUserId = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid ?: return@withContext

        try {
            messageDao?.markMessagesAsDelivered(conversationId, currentUserId)
        } catch (e: Exception) {
            Log.w(tag, "Local markMessagesAsDelivered notice: ${e.message}")
        }

        val fbUser = try {
            if (FirebaseManager.auth.currentUser == null) {
                com.msi.openchat.core.backend.BackendManager.ensureAuthenticatedForBackgroundSync()
            }
            FirebaseManager.auth.currentUser
        } catch (_: Exception) {
            null
        }
        if (fbUser == null) return@withContext

        try {
            val snapshot = getFreshSnapshot(
                messagesRef.child(conversationId).orderByChild("server_timestamp").limitToLast(100),
                timeoutMs = 3500L
            ) ?: return@withContext
            val statusUpdates = LinkedHashMap<String, String>()
            for (child in snapshot.children) {
                val msgKey = child.key ?: continue
                val sender = child.child("sender_id").getValue(String::class.java)
                val status = child.child("status").getValue(String::class.java)
                if (!sender.isNullOrBlank() &&
                    sender != currentUserId &&
                    MessageStatusUtils.isPendingDelivery(status)
                ) {
                    statusUpdates[msgKey] = MessageStatusUtils.STATUS_DELIVERED
                }
            }
            if (statusUpdates.isNotEmpty()) {
                val ok = updateMessageStatuses(conversationId, statusUpdates)
                if (!ok) {
                    Log.w(tag, "markMessagesAsDelivered RTDB updateChildren incomplete for $conversationId (${statusUpdates.size} items)")
                }
            }
        } catch (e: Exception) {
            Log.w(tag, "markMessagesAsDelivered notice: ${e.message}")
        }
    }

    fun setTypingStatus(conversationId: String, isTyping: Boolean) {
        val uid = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid ?: return
        val node = typingRef.child(conversationId).child(uid)
        if (isTyping) {
            node.setValue(true)
            node.onDisconnect().removeValue()
        } else {
            node.removeValue()
        }
    }

    fun observeTypingStatus(conversationId: String, otherUserId: String): Flow<Boolean> = callbackFlow {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                trySend(snapshot.getValue(Boolean::class.java) == true)
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        val node = typingRef.child(conversationId).child(otherUserId)
        try {
            node.addValueEventListener(listener)
        } catch (e: Exception) {
            close(e)
        }
        awaitClose { node.removeEventListener(listener) }
    }

    private fun extractRecipientId(conversationId: String, senderId: String): String {
        val parts = conversationId.removePrefix("direct_").split("_")
        return if (parts.size >= 2) {
            if (parts[0] == senderId) parts[1] else parts[0]
        } else {
            conversationId
        }
    }

    private fun parseMessageSnapshot(snapshot: DataSnapshot, conversationId: String): Message {
        return com.msi.openchat.core.backend.MessageSnapshotParser.parse(snapshot, conversationId)
    }
}
