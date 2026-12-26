package com.msi.openchat.data.local

import android.content.Context
import android.util.Log
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.data.local.dao.ConversationDao
import com.msi.openchat.data.local.dao.MessageDao
import com.msi.openchat.data.local.entity.ConversationEntity
import com.msi.openchat.data.local.entity.MessageEntity
import com.msi.openchat.data.model.CallSession
import com.msi.openchat.data.model.FriendRequest
import com.msi.openchat.data.model.Friendship
import com.msi.openchat.data.model.Profile
import com.squareup.moshi.Json
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class ConversationsJsonPayload(
    val version: Int = 1,
    @param:Json(name = "user_id") val userId: String = "",
    @param:Json(name = "updated_at_ms") val updatedAtMs: Long = 0L,
    val conversations: List<ConversationEntity> = emptyList()
)

data class MessagesJsonPayload(
    val version: Int = 1,
    @param:Json(name = "conversation_id") val conversationId: String = "",
    @param:Json(name = "updated_at_ms") val updatedAtMs: Long = 0L,
    val messages: List<MessageEntity> = emptyList()
)

data class UserEnvironmentSnapshot(
    @param:Json(name = "user_id") val userId: String = "",
    @param:Json(name = "synced_at_ms") val syncedAtMs: Long = 0L,
    @param:Json(name = "current_user_profile") val currentUserProfile: Profile? = null,
    @param:Json(name = "peer_profiles") val peerProfiles: Map<String, Profile> = emptyMap(),
    val friends: List<Friendship> = emptyList(),
    @param:Json(name = "pending_requests") val pendingRequests: List<FriendRequest> = emptyList(),
    @param:Json(name = "call_history") val callHistory: List<CallSession> = emptyList(),
    @param:Json(name = "cleared_conversations") val clearedConversations: Map<String, Long> = emptyMap(),
    @param:Json(name = "audio_calls_cleared_at_ms") val audioCallsClearedAtMs: Long = 0L,
    @param:Json(name = "video_calls_cleared_at_ms") val videoCallsClearedAtMs: Long = 0L,
    @param:Json(name = "environment_ready") val environmentReady: Boolean = false
)

internal object OpenChatJsonMoshi {
    val moshi: Moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }
    val conversationsAdapter by lazy { moshi.adapter(ConversationsJsonPayload::class.java) }
    val messagesAdapter by lazy { moshi.adapter(MessagesJsonPayload::class.java) }
    val envAdapter by lazy { moshi.adapter(UserEnvironmentSnapshot::class.java) }

    fun writeAtomic(target: File, json: String) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.${UUID.randomUUID()}.tmp")
        try {
            temp.writeText(json, Charsets.UTF_8)
            if (!temp.renameTo(target)) {
                target.writeText(json, Charsets.UTF_8)
                temp.delete()
            }
        } catch (e: Exception) {
            try {
                temp.delete()
            } catch (_: Exception) {}
            throw e
        }
    }
}

/**
 * Lightweight native JSON store for a user's full app environment
 * (profile, peer profiles, friends, pending requests, call history).
 */
class UserEnvironmentJsonStore(
    private val userDir: File,
    private val userKey: String
) {
    private val tag = "OpenChat_EnvJsonStore"
    private val envFile = File(userDir, "user_env.json")
    private val mutex = Mutex()

    private val clearedAtCache = ConcurrentHashMap<String, Long>()
    private val _snapshotFlow = MutableStateFlow<UserEnvironmentSnapshot?>(readFromDiskSafe()?.also {
        clearedAtCache.clear()
        clearedAtCache.putAll(it.clearedConversations)
    })
    val snapshotFlow: StateFlow<UserEnvironmentSnapshot?> = _snapshotFlow.asStateFlow()

    fun getCachedSnapshot(): UserEnvironmentSnapshot? = _snapshotFlow.value

    fun getClearedAtMs(conversationId: String): Long = clearedAtCache[conversationId] ?: 0L

    fun getAllClearedAtMs(): Map<String, Long> = clearedAtCache.toMap()

    suspend fun loadFromDiskIfNeeded(): UserEnvironmentSnapshot? = mutex.withLock {
        _snapshotFlow.value ?: readFromDiskSafe()?.also {
            _snapshotFlow.value = it
            clearedAtCache.clear()
            clearedAtCache.putAll(it.clearedConversations)
        }
    }

    suspend fun setClearedAtMs(conversationId: String, timestampMs: Long) = mutex.withLock {
        if (conversationId.isBlank() || timestampMs <= 0L) return@withLock
        val existing = clearedAtCache[conversationId] ?: 0L
        val effective = maxOf(existing, timestampMs)
        clearedAtCache[conversationId] = effective
        val current = _snapshotFlow.value ?: readFromDiskSafe() ?: UserEnvironmentSnapshot(userId = userKey)
        val mergedMap = current.clearedConversations.toMutableMap().apply {
            this[conversationId] = effective
        }
        val updated = current.copy(clearedConversations = mergedMap)
        _snapshotFlow.value = updated
        try {
            val json = OpenChatJsonMoshi.envAdapter.toJson(updated)
            OpenChatJsonMoshi.writeAtomic(envFile, json)
        } catch (e: Exception) {
            Log.w(tag, "Failed to update clearedAtMs in user_env.json for $userKey: ${e.message}")
        }
    }

    suspend fun mergeClearedAtMs(watermarks: Map<String, Long>) = mutex.withLock {
        if (watermarks.isEmpty()) return@withLock
        var changed = false
        val current = _snapshotFlow.value ?: readFromDiskSafe() ?: UserEnvironmentSnapshot(userId = userKey)
        val merged = current.clearedConversations.toMutableMap()
        watermarks.forEach { (convId, ts) ->
            if (convId.isNotBlank() && ts > 0L) {
                val prev = maxOf(merged[convId] ?: 0L, clearedAtCache[convId] ?: 0L)
                if (ts > prev) {
                    merged[convId] = ts
                    clearedAtCache[convId] = ts
                    changed = true
                }
            }
        }
        if (changed) {
            val updated = current.copy(clearedConversations = merged)
            _snapshotFlow.value = updated
            try {
                val json = OpenChatJsonMoshi.envAdapter.toJson(updated)
                OpenChatJsonMoshi.writeAtomic(envFile, json)
            } catch (e: Exception) {
                Log.w(tag, "Failed to merge cleared watermarks for $userKey: ${e.message}")
            }
        }
    }

    fun getAudioCallsClearedAtMs(): Long = (_snapshotFlow.value ?: readFromDiskSafe())?.audioCallsClearedAtMs ?: 0L

    fun getVideoCallsClearedAtMs(): Long = (_snapshotFlow.value ?: readFromDiskSafe())?.videoCallsClearedAtMs ?: 0L

    private fun isVideoCallSession(call: CallSession): Boolean =
        call.callType == "video" || call.id.startsWith("vid_")

    private fun callEffectiveTsMs(call: CallSession): Long =
        DateTimeUtils.parseTimestampEpochMsOrZero(call.startedAt ?: call.createdAt)

    private fun filterCallHistory(
        calls: List<CallSession>,
        audioClearedAtMs: Long,
        videoClearedAtMs: Long
    ): List<CallSession> {
        return calls.filter { call ->
            val watermark = if (isVideoCallSession(call)) videoClearedAtMs else audioClearedAtMs
            if (watermark <= 0L) {
                true
            } else {
                val ts = callEffectiveTsMs(call)
                ts > watermark
            }
        }
    }

    suspend fun clearCallHistoryByType(isVideo: Boolean, clearedAtMs: Long) = mutex.withLock {
        val current = _snapshotFlow.value ?: readFromDiskSafe() ?: UserEnvironmentSnapshot(userId = userKey)
        val effectiveAudio = if (!isVideo) maxOf(current.audioCallsClearedAtMs, clearedAtMs) else current.audioCallsClearedAtMs
        val effectiveVideo = if (isVideo) maxOf(current.videoCallsClearedAtMs, clearedAtMs) else current.videoCallsClearedAtMs
        val remainingCalls = current.callHistory.filter { call ->
            val callIsVideo = isVideoCallSession(call)
            if (callIsVideo != isVideo) {
                true
            } else {
                val ts = callEffectiveTsMs(call)
                ts > 0L && ts > clearedAtMs
            }
        }
        val updated = current.copy(
            callHistory = remainingCalls,
            audioCallsClearedAtMs = effectiveAudio,
            videoCallsClearedAtMs = effectiveVideo
        )
        _snapshotFlow.value = updated
        try {
            val json = OpenChatJsonMoshi.envAdapter.toJson(updated)
            OpenChatJsonMoshi.writeAtomic(envFile, json)
        } catch (e: Exception) {
            Log.w(tag, "Failed to update call clear watermark in user_env.json for $userKey: ${e.message}")
        }
    }

    suspend fun mergeCallClearedWatermarks(audioClearedAtMs: Long, videoClearedAtMs: Long) = mutex.withLock {
        val current = _snapshotFlow.value ?: readFromDiskSafe() ?: UserEnvironmentSnapshot(userId = userKey)
        val mergedAudio = maxOf(current.audioCallsClearedAtMs, audioClearedAtMs)
        val mergedVideo = maxOf(current.videoCallsClearedAtMs, videoClearedAtMs)
        if (mergedAudio == current.audioCallsClearedAtMs && mergedVideo == current.videoCallsClearedAtMs) {
            return@withLock
        }
        val filteredCalls = filterCallHistory(current.callHistory, mergedAudio, mergedVideo)
        val updated = current.copy(
            callHistory = filteredCalls,
            audioCallsClearedAtMs = mergedAudio,
            videoCallsClearedAtMs = mergedVideo
        )
        _snapshotFlow.value = updated
        try {
            val json = OpenChatJsonMoshi.envAdapter.toJson(updated)
            OpenChatJsonMoshi.writeAtomic(envFile, json)
        } catch (e: Exception) {
            Log.w(tag, "Failed to merge call clear watermarks in user_env.json for $userKey: ${e.message}")
        }
    }

    suspend fun removeFriendFromSnapshot(friendUserId: String) = mutex.withLock {
        if (friendUserId.isBlank()) return@withLock
        val current = _snapshotFlow.value ?: readFromDiskSafe() ?: return@withLock
        val remaining = current.friends.filterNot { friendship ->
            friendship.user2Id == friendUserId ||
                friendship.user1Id == friendUserId ||
                friendship.friendProfile?.id == friendUserId
        }
        if (remaining.size == current.friends.size) return@withLock
        val updated = current.copy(friends = remaining)
        _snapshotFlow.value = updated
        try {
            val json = OpenChatJsonMoshi.envAdapter.toJson(updated)
            OpenChatJsonMoshi.writeAtomic(envFile, json)
        } catch (e: Exception) {
            Log.w(tag, "Failed to remove friend from user_env.json for $userKey: ${e.message}")
        }
    }

    suspend fun saveSnapshot(snapshot: UserEnvironmentSnapshot) = mutex.withLock {
        val existing = _snapshotFlow.value ?: readFromDiskSafe()
        val mergedCleared = HashMap<String, Long>(clearedAtCache)
        snapshot.clearedConversations.forEach { (k, v) ->
            if (k.isNotBlank() && v > 0L) {
                mergedCleared[k] = maxOf(mergedCleared[k] ?: 0L, v)
            }
        }
        clearedAtCache.clear()
        clearedAtCache.putAll(mergedCleared)

        val mergedAudioClearedAtMs = maxOf(existing?.audioCallsClearedAtMs ?: 0L, snapshot.audioCallsClearedAtMs)
        val mergedVideoClearedAtMs = maxOf(existing?.videoCallsClearedAtMs ?: 0L, snapshot.videoCallsClearedAtMs)
        val filteredCallHistory = filterCallHistory(
            calls = snapshot.callHistory,
            audioClearedAtMs = mergedAudioClearedAtMs,
            videoClearedAtMs = mergedVideoClearedAtMs
        )

        val normalized = snapshot.copy(
            syncedAtMs = if (snapshot.syncedAtMs > 0L) snapshot.syncedAtMs else System.currentTimeMillis(),
            callHistory = filteredCallHistory,
            clearedConversations = mergedCleared,
            audioCallsClearedAtMs = mergedAudioClearedAtMs,
            videoCallsClearedAtMs = mergedVideoClearedAtMs
        )
        _snapshotFlow.value = normalized
        try {
            val json = OpenChatJsonMoshi.envAdapter.toJson(normalized)
            OpenChatJsonMoshi.writeAtomic(envFile, json)
        } catch (e: Exception) {
            Log.w(tag, "Failed to persist user_env.json for $userKey: ${e.message}")
        }
    }

    suspend fun clear() = mutex.withLock {
        _snapshotFlow.value = null
        clearedAtCache.clear()
        try {
            if (envFile.exists()) envFile.delete()
        } catch (_: Exception) {}
    }

    private fun readFromDiskSafe(): UserEnvironmentSnapshot? {
        if (!envFile.exists() || envFile.length() <= 0L) return null
        return try {
            val raw = envFile.readText(Charsets.UTF_8)
            OpenChatJsonMoshi.envAdapter.fromJson(raw)
        } catch (e: Exception) {
            Log.w(tag, "Failed to parse user_env.json for $userKey: ${e.message}")
            null
        }
    }
}

/**
 * Thread-safe, atomic JSON-backed ConversationDao implementation.
 * Guarantees deterministic chronological sorting on every read and emission.
 */
class JsonConversationDao(
    private val userDir: File,
    private val userKey: String
) : ConversationDao {

    private val tag = "OpenChat_ConvJsonDao"
    private val conversationsFile = File(userDir, "conversations.json")
    private val mutex = Mutex()

    private val conversationComparator = compareByDescending<ConversationEntity> {
        DateTimeUtils.conversationSortKeyMs(it.lastMessageAt, it.createdAt)
    }.thenBy { it.id }

    private val conversationsMap = ConcurrentHashMap<String, ConversationEntity>()
    private val _conversationsFlow = MutableStateFlow<List<ConversationEntity>>(emptyList())

    init {
        val initial = readFromDiskSafe()
        initial.forEach { conversationsMap[it.id] = it }
        _conversationsFlow.value = sortEntities(conversationsMap.values)
    }

    private fun sortEntities(values: Collection<ConversationEntity>): List<ConversationEntity> {
        return values.sortedWith(conversationComparator)
    }

    private fun readFromDiskSafe(): List<ConversationEntity> {
        if (!conversationsFile.exists() || conversationsFile.length() <= 0L) return emptyList()
        return try {
            val raw = conversationsFile.readText(Charsets.UTF_8)
            OpenChatJsonMoshi.conversationsAdapter.fromJson(raw)?.conversations.orEmpty()
        } catch (e: Exception) {
            Log.w(tag, "Failed reading conversations.json for $userKey: ${e.message}")
            emptyList()
        }
    }

    private fun persistLocked() {
        val sorted = sortEntities(conversationsMap.values)
        _conversationsFlow.value = sorted
        try {
            val payload = ConversationsJsonPayload(
                version = 1,
                userId = userKey,
                updatedAtMs = System.currentTimeMillis(),
                conversations = sorted
            )
            OpenChatJsonMoshi.writeAtomic(conversationsFile, OpenChatJsonMoshi.conversationsAdapter.toJson(payload))
        } catch (e: Exception) {
            Log.w(tag, "Failed persisting conversations.json for $userKey: ${e.message}")
        }
    }

    override fun getAllConversations(): Flow<List<ConversationEntity>> = _conversationsFlow.asStateFlow()

    override fun getConversationsForUser(userId: String): Flow<List<ConversationEntity>> {
        return _conversationsFlow.map { list ->
            list.filter { it.userId == userId || it.userId.isBlank() }
        }
    }

    override fun getAllConversationsListSync(): List<ConversationEntity> = _conversationsFlow.value

    override fun getConversationsForUserListSync(userId: String): List<ConversationEntity> {
        return _conversationsFlow.value.filter { it.userId == userId || it.userId.isBlank() }
    }

    override suspend fun getAllConversationsList(): List<ConversationEntity> = getAllConversationsListSync()

    override suspend fun getConversationsForUserList(userId: String): List<ConversationEntity> {
        return getConversationsForUserListSync(userId)
    }

    override suspend fun getConversationById(id: String): ConversationEntity? = conversationsMap[id]

    override suspend fun insertConversation(conversation: ConversationEntity) = mutex.withLock {
        conversationsMap[conversation.id] = conversation
        persistLocked()
    }

    override suspend fun insertConversations(conversations: List<ConversationEntity>) = mutex.withLock {
        conversations.forEach { conversationsMap[it.id] = it }
        persistLocked()
    }

    override suspend fun replaceConversationsForUser(userId: String, conversations: List<ConversationEntity>) =
        mutex.withLock {
            val keysToRemove = conversationsMap.entries
                .filter { it.value.userId == userId || it.value.userId.isBlank() }
                .map { it.key }
            keysToRemove.forEach { conversationsMap.remove(it) }
            conversations.forEach { conv ->
                conversationsMap[conv.id] = if (conv.userId.isBlank()) conv.copy(userId = userId) else conv
            }
            persistLocked()
        }

    override suspend fun updateConversation(conversation: ConversationEntity) = mutex.withLock {
        conversationsMap[conversation.id] = conversation
        persistLocked()
    }

    override suspend fun updateLastMessage(
        conversationId: String,
        lastText: String?,
        lastAt: String?,
        lastSenderId: String?
    ) = mutex.withLock {
        val existing = conversationsMap[conversationId] ?: return@withLock
        val normalizedAt = DateTimeUtils.normalizeIsoTimestampOrNull(lastAt) ?: lastAt
        val existingKey = DateTimeUtils.conversationSortKeyMs(existing.lastMessageAt, existing.createdAt)
        val incomingKey = DateTimeUtils.parseTimestampEpochMsOrZero(normalizedAt)
        val effectiveLastAt = if (incomingKey >= existingKey && !normalizedAt.isNullOrBlank()) {
            normalizedAt
        } else {
            existing.lastMessageAt
        }
        conversationsMap[conversationId] = existing.copy(
            lastMessageText = lastText ?: existing.lastMessageText,
            lastMessageAt = effectiveLastAt,
            lastMessageSenderId = lastSenderId ?: existing.lastMessageSenderId
        )
        persistLocked()
    }

    override suspend fun updateLastMessageWithUnread(
        conversationId: String,
        lastText: String?,
        lastAt: String?,
        lastSenderId: String?,
        unreadCount: Int
    ) = mutex.withLock {
        val existing = conversationsMap[conversationId] ?: return@withLock
        val normalizedAt = DateTimeUtils.normalizeIsoTimestampOrNull(lastAt) ?: lastAt
        val existingKey = DateTimeUtils.conversationSortKeyMs(existing.lastMessageAt, existing.createdAt)
        val incomingKey = DateTimeUtils.parseTimestampEpochMsOrZero(normalizedAt)
        val effectiveLastAt = if (incomingKey >= existingKey && !normalizedAt.isNullOrBlank()) {
            normalizedAt
        } else {
            existing.lastMessageAt
        }
        conversationsMap[conversationId] = existing.copy(
            lastMessageText = lastText ?: existing.lastMessageText,
            lastMessageAt = effectiveLastAt,
            lastMessageSenderId = lastSenderId ?: existing.lastMessageSenderId,
            unreadCount = unreadCount
        )
        persistLocked()
    }

    override suspend fun deleteConversationById(id: String) = mutex.withLock {
        conversationsMap.remove(id)
        persistLocked()
    }

    override suspend fun clearConversationsForUser(userId: String) = mutex.withLock {
        val toRemove = conversationsMap.entries
            .filter { it.value.userId == userId }
            .map { it.key }
        toRemove.forEach { conversationsMap.remove(it) }
        persistLocked()
    }

    override suspend fun clearAllConversations() = mutex.withLock {
        conversationsMap.clear()
        _conversationsFlow.value = emptyList()
        try {
            if (conversationsFile.exists()) conversationsFile.delete()
        } catch (_: Exception) {}
    }
}

/**
 * Thread-safe, atomic per-conversation JSON-backed MessageDao implementation.
 */
class JsonMessageDao(
    private val userDir: File,
    private val userKey: String
) : MessageDao {

    private val tag = "OpenChat_MsgJsonDao"
    private val messagesDir = File(userDir, "messages")
    private val mutex = Mutex()

    private val messageComparator = compareBy<MessageEntity> { it.effectiveTimestampMs() }
        .thenBy { it.seq }
        .thenBy { it.timestampMs }
        .thenBy { it.id }

    private val messagesByConversation = ConcurrentHashMap<String, MutableMap<String, MessageEntity>>()
    private val messageToConvIndex = ConcurrentHashMap<String, String>()
    private val conversationFlows = ConcurrentHashMap<String, MutableStateFlow<List<MessageEntity>>>()

    init {
        loadAllExistingConversations()
    }

    private fun sanitizeFileKey(raw: String): String = raw.replace("[^a-zA-Z0-9._-]".toRegex(), "_")

    private fun convFile(conversationId: String): File =
        File(messagesDir, "${sanitizeFileKey(conversationId)}.json")

    private fun loadAllExistingConversations() {
        if (!messagesDir.exists() || !messagesDir.isDirectory) return
        val files = messagesDir.listFiles() ?: return
        for (file in files) {
            if (!file.isFile || !file.name.endsWith(".json")) continue
            try {
                val payload = OpenChatJsonMoshi.messagesAdapter.fromJson(file.readText(Charsets.UTF_8)) ?: continue
                val convId = payload.conversationId.ifBlank {
                    payload.messages.firstOrNull()?.conversationId.orEmpty()
                }
                if (convId.isBlank()) continue
                val map = messagesByConversation.computeIfAbsent(convId) { ConcurrentHashMap() }
                payload.messages.forEach { entity ->
                    map[entity.id] = entity
                    messageToConvIndex[entity.id] = convId
                }
                emitConversation(convId)
            } catch (e: Exception) {
                Log.w(tag, "Failed reading ${file.name} for $userKey: ${e.message}")
            }
        }
    }

    private fun sortedListForConversation(conversationId: String): List<MessageEntity> {
        return messagesByConversation[conversationId]?.values?.sortedWith(messageComparator) ?: emptyList()
    }

    private fun emitConversation(conversationId: String): List<MessageEntity> {
        val sorted = sortedListForConversation(conversationId)
        conversationFlows.computeIfAbsent(conversationId) { MutableStateFlow(sorted) }.value = sorted
        return sorted
    }

    private fun persistConversationLocked(conversationId: String) {
        val sorted = emitConversation(conversationId)
        val file = convFile(conversationId)
        if (sorted.isEmpty()) {
            try {
                if (file.exists()) file.delete()
            } catch (_: Exception) {}
            return
        }
        try {
            val payload = MessagesJsonPayload(
                version = 1,
                conversationId = conversationId,
                updatedAtMs = System.currentTimeMillis(),
                messages = sorted
            )
            OpenChatJsonMoshi.writeAtomic(file, OpenChatJsonMoshi.messagesAdapter.toJson(payload))
        } catch (e: Exception) {
            Log.w(tag, "Failed persisting messages for $conversationId: ${e.message}")
        }
    }

    override fun getMessagesForConversation(conversationId: String): Flow<List<MessageEntity>> {
        return conversationFlows.computeIfAbsent(conversationId) {
            MutableStateFlow(sortedListForConversation(conversationId))
        }.asStateFlow()
    }

    override fun getMessagesListSync(conversationId: String): List<MessageEntity> {
        return sortedListForConversation(conversationId)
    }

    override suspend fun getMessagesListForConversation(conversationId: String): List<MessageEntity> {
        return getMessagesListSync(conversationId)
    }

    override suspend fun getMessageById(id: String): MessageEntity? {
        val convId = messageToConvIndex[id] ?: return null
        return messagesByConversation[convId]?.get(id)
    }

    override suspend fun getMaxSeq(conversationId: String): Long? {
        return messagesByConversation[conversationId]?.values?.maxOfOrNull { it.seq }
    }

    private val pendingStatuses = setOf("pending", "uploading", "sending", "failed")

    override suspend fun getPendingOutboxMessages(conversationId: String): List<MessageEntity> {
        return messagesByConversation[conversationId]?.values
            ?.filter { it.outboxStatus in pendingStatuses }
            ?.sortedWith(compareBy<MessageEntity> { it.seq }.thenBy { it.timestampMs })
            ?: emptyList()
    }

    override suspend fun getAllPendingOutboxMessages(): List<MessageEntity> {
        return messagesByConversation.values
            .flatMap { it.values }
            .filter { it.outboxStatus in pendingStatuses }
            .sortedWith(compareBy<MessageEntity> { it.conversationId }.thenBy { it.seq }.thenBy { it.timestampMs })
    }

    override suspend fun insertMessage(message: MessageEntity) = mutex.withLock {
        val map = messagesByConversation.computeIfAbsent(message.conversationId) { ConcurrentHashMap() }
        map[message.id] = message
        messageToConvIndex[message.id] = message.conversationId
        persistConversationLocked(message.conversationId)
    }

    override suspend fun insertMessages(messages: List<MessageEntity>) = mutex.withLock {
        if (messages.isEmpty()) return@withLock
        val touchedConversations = mutableSetOf<String>()
        for (msg in messages) {
            val map = messagesByConversation.computeIfAbsent(msg.conversationId) { ConcurrentHashMap() }
            map[msg.id] = msg
            messageToConvIndex[msg.id] = msg.conversationId
            touchedConversations.add(msg.conversationId)
        }
        touchedConversations.forEach { persistConversationLocked(it) }
    }

    override suspend fun updateMessage(message: MessageEntity) = insertMessage(message)

    private inline fun mutateMessageLocked(id: String, transform: (MessageEntity) -> MessageEntity) {
        val convId = messageToConvIndex[id] ?: return
        val map = messagesByConversation[convId] ?: return
        val existing = map[id] ?: return
        map[id] = transform(existing)
        persistConversationLocked(convId)
    }

    override suspend fun updateMessageStatus(id: String, status: String) = mutex.withLock {
        mutateMessageLocked(id) { it.copy(status = status) }
    }

    override suspend fun updateOutboxStatus(
        id: String,
        outboxStatus: String,
        status: String,
        retryCount: Int,
        lastAttemptMs: Long
    ) = mutex.withLock {
        mutateMessageLocked(id) {
            it.copy(
                outboxStatus = outboxStatus,
                status = status,
                retryCount = retryCount,
                lastAttemptMs = lastAttemptMs
            )
        }
    }

    override suspend fun reconcileServerAck(
        id: String,
        serverTimestampMs: Long,
        mediaUrl: String?,
        status: String
    ) = mutex.withLock {
        mutateMessageLocked(id) {
            val bestServerTs = when {
                it.serverTimestampMs > 0L -> it.serverTimestampMs
                serverTimestampMs > 0L -> serverTimestampMs
                else -> it.timestampMs
            }
            val resolvedStatus = com.msi.openchat.core.common.MessageStatusUtils.mergeMonotonic(
                it.status,
                status.ifBlank { com.msi.openchat.core.common.MessageStatusUtils.STATUS_SENT }
            )
            it.copy(
                outboxStatus = "sent",
                status = resolvedStatus,
                serverTimestampMs = bestServerTs,
                mediaUrl = mediaUrl ?: it.mediaUrl
            )
        }
    }

    override suspend fun updateUploadProgress(id: String, progress: Float, outboxStatus: String) =
        mutex.withLock {
            mutateMessageLocked(id) {
                it.copy(uploadProgress = progress, outboxStatus = outboxStatus)
            }
        }

    override suspend fun updateLocalFilePath(id: String, localPath: String) = mutex.withLock {
        mutateMessageLocked(id) { it.copy(localFilePath = localPath) }
    }

    override suspend fun getAllMessagesWithLocalPath(): List<MessageEntity> {
        return messagesByConversation.values.flatMap { it.values }.filter { !it.localFilePath.isNullOrBlank() }
    }

    override suspend fun updateMediaUrl(id: String, mediaUrl: String) = mutex.withLock {
        mutateMessageLocked(id) { it.copy(mediaUrl = mediaUrl) }
    }

    override suspend fun deleteMessageById(id: String) = mutex.withLock {
        val convId = messageToConvIndex.remove(id) ?: return@withLock
        messagesByConversation[convId]?.remove(id)
        persistConversationLocked(convId)
    }

    override suspend fun deleteMessagesForConversation(conversationId: String) = mutex.withLock {
        val removed = messagesByConversation.remove(conversationId)
        removed?.keys?.forEach { messageToConvIndex.remove(it) }
        persistConversationLocked(conversationId)
    }

    override suspend fun deleteMessagesAtOrBefore(conversationId: String, cutoffMs: Long) = mutex.withLock {
        if (cutoffMs <= 0L) return@withLock
        val map = messagesByConversation[conversationId] ?: return@withLock
        val toRemove = map.entries.filter { (_, entity) ->
            val ts = entity.effectiveTimestampMs()
            ts > 0L && ts <= cutoffMs
        }.map { it.key }
        if (toRemove.isNotEmpty()) {
            toRemove.forEach {
                map.remove(it)
                messageToConvIndex.remove(it)
            }
            persistConversationLocked(conversationId)
        }
    }

    override suspend fun deleteExpiredMessages(conversationId: String, nowMs: Long): Int = mutex.withLock {
        if (nowMs <= 0L) return@withLock 0
        val map = messagesByConversation[conversationId] ?: return@withLock 0
        val toRemove = map.entries.filter { (_, entity) ->
            entity.expiresAtMs > 0L && entity.expiresAtMs <= nowMs
        }.map { it.key }
        if (toRemove.isNotEmpty()) {
            toRemove.forEach {
                map.remove(it)
                messageToConvIndex.remove(it)
            }
            persistConversationLocked(conversationId)
        }
        toRemove.size
    }

    override suspend fun getMaxEffectiveTimestampMs(conversationId: String): Long {
        return messagesByConversation[conversationId]?.values?.maxOfOrNull { it.effectiveTimestampMs() } ?: 0L
    }

    override suspend fun clearMessagesForUser(userId: String) = mutex.withLock {
        val touched = mutableSetOf<String>()
        messagesByConversation.forEach { (convId, map) ->
            val toRemove = map.entries.filter { it.value.userId == userId }.map { it.key }
            if (toRemove.isNotEmpty()) {
                toRemove.forEach {
                    map.remove(it)
                    messageToConvIndex.remove(it)
                }
                touched.add(convId)
            }
        }
        touched.forEach { persistConversationLocked(it) }
    }

    override suspend fun clearAllMessages() = mutex.withLock {
        val allConvs = messagesByConversation.keys.toList()
        messagesByConversation.clear()
        messageToConvIndex.clear()
        allConvs.forEach { convId ->
            conversationFlows[convId]?.value = emptyList()
        }
        try {
            if (messagesDir.exists()) messagesDir.deleteRecursively()
        } catch (_: Exception) {}
    }

    override fun searchMessages(conversationId: String, query: String): Flow<List<MessageEntity>> {
        val q = query.trim().lowercase()
        return getMessagesForConversation(conversationId).map { list ->
            list.filter { it.content?.lowercase()?.contains(q) == true }
                .sortedByDescending { it.effectiveTimestampMs() }
        }
    }

    override suspend fun getMessageCount(conversationId: String): Int {
        return messagesByConversation[conversationId]?.size ?: 0
    }

    override suspend fun markMessagesAsDelivered(conversationId: String, currentUserId: String) = mutex.withLock {
        val map = messagesByConversation[conversationId] ?: return@withLock
        var changed = false
        map.forEach { (id, entity) ->
            if (entity.senderId != currentUserId &&
                com.msi.openchat.core.common.MessageStatusUtils.isPendingDelivery(entity.status)
            ) {
                map[id] = entity.copy(status = com.msi.openchat.core.common.MessageStatusUtils.STATUS_DELIVERED)
                changed = true
            }
        }
        if (changed) {
            persistConversationLocked(conversationId)
        }
    }

    override suspend fun markMessagesAsRead(conversationId: String, currentUserId: String) = mutex.withLock {
        val map = messagesByConversation[conversationId] ?: return@withLock
        var changed = false
        map.forEach { (id, entity) ->
            if (entity.senderId != currentUserId && entity.status != com.msi.openchat.core.common.MessageStatusUtils.STATUS_READ) {
                map[id] = entity.copy(status = com.msi.openchat.core.common.MessageStatusUtils.STATUS_READ)
                changed = true
            }
        }
        if (changed) {
            persistConversationLocked(conversationId)
        }
    }

    override suspend fun updateMessageReactions(
        id: String,
        reactions: Map<String, Map<String, Boolean>>
    ) = mutex.withLock {
        mutateMessageLocked(id) { it.copy(reactions = reactions) }
    }

    override suspend fun editMessageContent(
        id: String,
        newContent: String,
        editedAtMs: Long
    ) = mutex.withLock {
        mutateMessageLocked(id) {
            it.copy(
                content = newContent,
                isEdited = true,
                editedAtMs = editedAtMs
            )
        }
    }

    override suspend fun markMessageDeletedForEveryone(
        id: String,
        deletedAtMs: Long,
        deletedBy: String?
    ) = mutex.withLock {
        mutateMessageLocked(id) {
            it.copy(
                content = "",
                mediaUrl = null,
                localFilePath = null,
                isDeletedForEveryone = true,
                deletedAtMs = deletedAtMs,
                deletedBy = deletedBy,
                reactions = emptyMap(),
                isPinned = false,
                pinnedAtMs = 0L,
                pinnedBy = null
            )
        }
    }

    override suspend fun updateMessagePinned(
        id: String,
        isPinned: Boolean,
        pinnedAtMs: Long,
        pinnedBy: String?
    ) = mutex.withLock {
        mutateMessageLocked(id) {
            it.copy(
                isPinned = isPinned,
                pinnedAtMs = if (isPinned) pinnedAtMs else 0L,
                pinnedBy = if (isPinned) pinnedBy else null
            )
        }
    }
}
