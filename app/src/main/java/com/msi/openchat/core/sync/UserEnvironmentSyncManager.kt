package com.msi.openchat.core.sync

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import com.example.R
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.common.sortConversationsDescending
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.data.local.UserEnvironmentSnapshot
import com.msi.openchat.data.local.entity.ConversationEntity
import com.msi.openchat.data.model.CallSession
import com.msi.openchat.data.model.Conversation
import com.msi.openchat.data.model.FriendRequest
import com.msi.openchat.data.model.Friendship
import com.msi.openchat.data.model.Profile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed class PostLoginSyncState {
    data object Idle : PostLoginSyncState()

    data class Syncing(
        val userId: String,
        val stepIndex: Int,
        val totalSteps: Int = 5,
        @StringRes val statusResId: Int,
        val progressPercent: Int
    ) : PostLoginSyncState()

    data class Completed(
        val userId: String,
        val usedOfflineFallback: Boolean = false
    ) : PostLoginSyncState()

    data class Failed(
        val userId: String,
        val message: String,
        val hasOfflineData: Boolean
    ) : PostLoginSyncState()
}

/**
 * Coordinates atomic post-login environment initialization and Firebase -> native JSON store patching.
 * Prevents startup UI races where older cached conversations flash first and newer ones arrive late out of order.
 */
class UserEnvironmentSyncManager(
    private val context: Context
) {
    private val tag = "UserEnvSyncManager"
    private val syncMutex = Mutex()

    private val _syncState = MutableStateFlow<PostLoginSyncState>(PostLoginSyncState.Idle)
    val syncState: StateFlow<PostLoginSyncState> = _syncState.asStateFlow()

    private val setupPrefs by lazy {
        context.applicationContext.getSharedPreferences(SETUP_PREFS_NAME, Context.MODE_PRIVATE)
    }

    @Volatile
    private var readyUserId: String? = null

    fun hasCompletedOneTimeSetup(userId: String?): Boolean {
        if (userId.isNullOrBlank()) return false
        if (readyUserId == userId) return true
        if (setupPrefs.getBoolean(oneTimeSetupKey(userId), false)) {
            readyUserId = userId
            return true
        }
        val persistedReady = try {
            if (ServiceLocator.sessionManager.getUserId() == userId) {
                val cached = ServiceLocator.database.userEnvironmentStore().getCachedSnapshot()
                cached?.userId == userId && cached.environmentReady
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
        if (persistedReady) {
            markOneTimeSetupDone(userId)
            return true
        }
        return false
    }

    fun isEnvironmentReadyFor(userId: String?): Boolean {
        return hasCompletedOneTimeSetup(userId)
    }

    private fun markOneTimeSetupDone(userId: String) {
        if (userId.isBlank()) return
        readyUserId = userId
        setupPrefs.edit().putBoolean(oneTimeSetupKey(userId), true).apply()
    }

    fun reset() {
        // Only reset in-memory sync state; never wipe the persisted one-time setup flag.
        readyUserId = null
        _syncState.value = PostLoginSyncState.Idle
    }

    fun markCompletedOfflineFallback(userId: String) {
        if (userId.isBlank()) return
        markOneTimeSetupDone(userId)
        _syncState.value = PostLoginSyncState.Completed(userId = userId, usedOfflineFallback = true)
    }

    suspend fun syncUserEnvironment(
        userId: String,
        forceRemoteRefresh: Boolean = true
    ): Boolean = withContext(Dispatchers.IO) {
        if (userId.isBlank()) return@withContext false

        syncMutex.withLock {
            if (!forceRemoteRefresh && isEnvironmentReadyFor(userId)) {
                _syncState.value = PostLoginSyncState.Completed(userId = userId, usedOfflineFallback = false)
                return@withLock true
            }

            ServiceLocator.onUserLoggedIn(userId)
            val db = ServiceLocator.database
            val envStore = db.userEnvironmentStore()
            val cachedEnv = envStore.loadFromDiskIfNeeded()

            // Preload any saved JSON profiles immediately so UI/adapters never show blank placeholders
            if (cachedEnv != null) {
                val cachedProfiles = HashMap<String, Profile>()
                cachedEnv.currentUserProfile?.let { cachedProfiles[it.id] = it }
                cachedProfiles.putAll(cachedEnv.peerProfiles)
                ServiceLocator.userRepository.preloadCachedProfiles(cachedProfiles)
            }

            val hasSavedLocalData = (cachedEnv?.environmentReady == true) ||
                db.conversationDao().getConversationsForUserList(userId).isNotEmpty()

            val isOnline = ServiceLocator.networkMonitor.status.value.isConnected
            if (!forceRemoteRefresh && cachedEnv?.environmentReady == true && !isOnline) {
                markOneTimeSetupDone(userId)
                _syncState.value = PostLoginSyncState.Completed(userId = userId, usedOfflineFallback = true)
                return@withLock true
            }

            try {
                // Step 1: Session, profile & preferences
                _syncState.value = PostLoginSyncState.Syncing(
                    userId = userId,
                    stepIndex = 1,
                    statusResId = R.string.sync_step_session,
                    progressPercent = 18
                )

                val currentProfile = withTimeoutOrNull(10_000L) {
                    try {
                        ServiceLocator.authManager.getValidAccessToken()
                    } catch (_: Exception) {}
                    try {
                        ServiceLocator.authRepository.syncAppLockFromRemote(userId)
                    } catch (_: Exception) {}
                    try {
                        com.msi.openchat.core.ai.sync.AICloudSyncManager.getInstance(context).syncOnLogin(userId)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {}
                    try {
                        com.msi.openchat.core.backend.BackendManager.refreshFcmToken()
                    } catch (_: Exception) {}
                    try {
                        ServiceLocator.userRepository.updateOnlineStatus("online")
                    } catch (_: Exception) {}

                    when (val profileRes = ServiceLocator.userRepository.getUserProfile(userId, forceRefresh = true)) {
                        is Resource.Success -> profileRes.data
                        else -> cachedEnv?.currentUserProfile
                    }
                } ?: cachedEnv?.currentUserProfile

                // Step 2: Contacts & friend requests
                _syncState.value = PostLoginSyncState.Syncing(
                    userId = userId,
                    stepIndex = 2,
                    statusResId = R.string.sync_step_contacts,
                    progressPercent = 38
                )

                var friendsList: List<Friendship> = cachedEnv?.friends.orEmpty()
                var pendingList: List<FriendRequest> = cachedEnv?.pendingRequests.orEmpty()
                var remoteContactsOk = false

                withTimeoutOrNull(12_000L) {
                    coroutineScope {
                        val friendsDeferred = async { ServiceLocator.friendsRepository.getFriends() }
                        val requestsDeferred = async { ServiceLocator.friendsRepository.getReceivedRequests() }
                        val fRes = friendsDeferred.await()
                        val rRes = requestsDeferred.await()
                        if (fRes is Resource.Success) {
                            friendsList = fRes.data
                            remoteContactsOk = true
                        }
                        if (rRes is Resource.Success) {
                            pendingList = rRes.data
                            remoteContactsOk = true
                        }
                    }
                }

                // Step 3: Sync cleared/deleted chat states, then patch conversations & sort chronologically
                _syncState.value = PostLoginSyncState.Syncing(
                    userId = userId,
                    stepIndex = 3,
                    statusResId = R.string.sync_step_conversations,
                    progressPercent = 62
                )

                withTimeoutOrNull(8_000L) {
                    try {
                        ServiceLocator.chatRepository.syncUserChatStates(userId)
                    } catch (_: Exception) {}
                }

                var remoteConvsOk = false
                val patchedConversations: List<Conversation> = withTimeoutOrNull(15_000L) {
                    when (val convRes = ServiceLocator.chatRepository.getConversations()) {
                        is Resource.Success -> {
                            remoteConvsOk = true
                            convRes.data
                        }
                        else -> db.conversationDao().getConversationsForUserList(userId).map { it.toDomain() }
                    }
                } ?: db.conversationDao().getConversationsForUserList(userId).map { it.toDomain() }

                // Step 4: Patch recent messages & call history, then reconcile conversation dates/positions
                _syncState.value = PostLoginSyncState.Syncing(
                    userId = userId,
                    stepIndex = 4,
                    statusResId = R.string.sync_step_messages,
                    progressPercent = 84
                )

                var callHistoryList: List<CallSession> = cachedEnv?.callHistory.orEmpty()
                withTimeoutOrNull(18_000L) {
                    coroutineScope {
                        val callsDeferred = async { ServiceLocator.callRepository.getCallHistory() }

                        val topConvs = patchedConversations.take(15)
                        val msgSemaphore = Semaphore(4)
                        val msgJobs = topConvs.map { conv ->
                            async {
                                msgSemaphore.withPermit {
                                    ServiceLocator.chatRepository.getMessages(conv.id, limit = 40)
                                }
                            }
                        }
                        msgJobs.awaitAll()

                        val cRes = callsDeferred.await()
                        if (cRes is Resource.Success) {
                            callHistoryList = cRes.data
                        }
                    }
                }

                // Reconcile conversation lastMessageAt / lastMessageText from patched messages so ordering is 100% exact
                val reconciledConversations = reconcileAndSortConversations(
                    userId = userId,
                    conversations = patchedConversations,
                    db = db
                )

                // Step 5: Persist full user environment JSON snapshot & start background services
                _syncState.value = PostLoginSyncState.Syncing(
                    userId = userId,
                    stepIndex = 5,
                    statusResId = R.string.sync_step_saving,
                    progressPercent = 96
                )

                val peerProfiles = LinkedHashMap<String, Profile>()
                cachedEnv?.peerProfiles?.let { peerProfiles.putAll(it) }
                reconciledConversations.forEach { conv ->
                    conv.otherUser?.let { peerProfiles[it.id] = it }
                }
                friendsList.forEach { f ->
                    f.friendProfile?.let { peerProfiles[it.id] = it }
                }
                pendingList.forEach { r ->
                    r.sender?.let { peerProfiles[it.id] = it }
                }
                callHistoryList.forEach { c ->
                    c.callerProfile?.let { peerProfiles[it.id] = it }
                    c.receiverProfile?.let { peerProfiles[it.id] = it }
                }

                val canProceed = remoteConvsOk || remoteContactsOk || currentProfile != null || hasSavedLocalData
                if (!canProceed && !isOnline) {
                    _syncState.value = PostLoginSyncState.Failed(
                        userId = userId,
                        message = context.getString(R.string.sync_error_network),
                        hasOfflineData = hasSavedLocalData
                    )
                    return@withLock false
                }

                val snapshot = UserEnvironmentSnapshot(
                    userId = userId,
                    syncedAtMs = System.currentTimeMillis(),
                    currentUserProfile = currentProfile,
                    peerProfiles = peerProfiles,
                    friends = friendsList,
                    pendingRequests = pendingList,
                    callHistory = callHistoryList,
                    clearedConversations = envStore.getAllClearedAtMs(),
                    audioCallsClearedAtMs = envStore.getAudioCallsClearedAtMs(),
                    videoCallsClearedAtMs = envStore.getVideoCallsClearedAtMs(),
                    environmentReady = true
                )
                envStore.saveSnapshot(snapshot)

                try {
                    com.msi.openchat.core.media.PersistableUriManager.migrateLegacyMediaToUris(
                        context,
                        db.messageDao()
                    )
                } catch (_: Exception) {}

                try {
                    com.msi.openchat.service.sync.DataSyncWorker.schedulePeriodicSync(context)
                    com.msi.openchat.core.backend.BackendManager.outbox.drainAll()
                } catch (_: Exception) {}

                markOneTimeSetupDone(userId)
                _syncState.value = PostLoginSyncState.Completed(
                    userId = userId,
                    usedOfflineFallback = !remoteConvsOk && hasSavedLocalData
                )
                Log.i(
                    tag,
                    "Completed user environment setup for $userId (${reconciledConversations.size} convs, ${friendsList.size} friends)"
                )
                true
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.e(tag, "syncUserEnvironment error: ${e.message}", e)
                if (hasSavedLocalData) {
                    markOneTimeSetupDone(userId)
                    _syncState.value = PostLoginSyncState.Completed(userId = userId, usedOfflineFallback = true)
                    true
                } else {
                    _syncState.value = PostLoginSyncState.Failed(
                        userId = userId,
                        message = e.message ?: context.getString(R.string.sync_error_network),
                        hasOfflineData = hasSavedLocalData
                    )
                    false
                }
            }
        }
    }

    private suspend fun reconcileAndSortConversations(
        userId: String,
        conversations: List<Conversation>,
        db: com.msi.openchat.data.local.OpenChatDatabase
    ): List<Conversation> {
        val messageDao = db.messageDao()
        val conversationDao = db.conversationDao()
        val envStore = db.userEnvironmentStore()

        val updated = conversations.map { conv ->
            val clearedAt = envStore.getClearedAtMs(conv.id)
            val msgs = messageDao.getMessagesListForConversation(conv.id)
            val latest = msgs.lastOrNull()
            val msgTsMs = latest?.effectiveTimestampMs() ?: 0L
            val convTsMs = DateTimeUtils.conversationSortKeyMs(conv.lastMessageAt, conv.createdAt)

            if (clearedAt > 0L && (latest == null || msgTsMs <= clearedAt) && convTsMs <= clearedAt) {
                conv.copy(
                    lastMessageText = "",
                    lastMessageSenderId = null,
                    unreadCount = 0
                )
            } else if (latest != null && msgTsMs > convTsMs && msgTsMs > clearedAt && msgTsMs > 0L) {
                val summaryText = when (latest.type) {
                    "image" -> "📷 Photo"
                    "audio" -> "🎤 Voice message"
                    "video" -> "📹 Video"
                    "file" -> "📎 Document"
                    else -> latest.content ?: conv.lastMessageText
                }
                conv.copy(
                    lastMessageText = summaryText,
                    lastMessageAt = DateTimeUtils.formatIsoFromEpochMs(msgTsMs),
                    lastMessageSenderId = latest.senderId
                )
            } else {
                conv
            }
        }

        val sorted = DateTimeUtils.sortConversationsDescending(updated)
        if (sorted.isNotEmpty()) {
            conversationDao.replaceConversationsForUser(
                userId = userId,
                conversations = sorted.map { ConversationEntity.fromDomain(it, userId) }
            )
        }
        return sorted
    }

    companion object {
        private const val SETUP_PREFS_NAME = "openchat_one_time_setup_prefs"
        private const val KEY_ONE_TIME_SETUP_PREFIX = "one_time_setup_done_"

        private fun oneTimeSetupKey(userId: String): String = "$KEY_ONE_TIME_SETUP_PREFIX$userId"
    }
}
