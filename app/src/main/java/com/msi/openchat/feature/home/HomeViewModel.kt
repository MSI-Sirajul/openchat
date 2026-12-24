package com.msi.openchat.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.core.common.NetworkMonitor
import com.msi.openchat.core.common.NetworkStatus
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.common.sortConversationsDescending
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.data.model.CallSession
import com.msi.openchat.data.model.Conversation
import com.msi.openchat.data.model.Friendship
import com.msi.openchat.data.remote.firebase.FirebaseManager
import com.msi.openchat.data.repository.CallRepository
import com.msi.openchat.data.repository.ChatRepository
import com.msi.openchat.data.repository.FriendsRepository
import com.msi.openchat.data.repository.UserRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class HomeUiState(
    val selectedTab: Int = 0, // 0 = Chats, 1 = Calls
    val conversations: List<Conversation> = emptyList(),
    val callHistory: List<CallSession> = emptyList(),
    val friends: List<Friendship> = emptyList(),
    val pendingRequestCount: Int = 0,
    val isLoadingChats: Boolean = false,
    val isRefreshingChats: Boolean = false,
    val isLoadingCalls: Boolean = false,
    val errorMessage: String? = null,
    val isNewChatDialogOpen: Boolean = false,
    val searchQuery: String = "",
    val networkStatus: NetworkStatus = NetworkStatus(),
    val selectedConversationIds: Set<String> = emptySet(),
    val typingConversationIds: Set<String> = emptySet(),
    val isDeletingConversations: Boolean = false,
    val actionMessage: String? = null,
    val chatFilter: ChatListFilter = ChatListFilter.ALL,
    val localStateRevision: Int = 0
)

class HomeViewModel(
    private val chatRepository: ChatRepository = ServiceLocator.chatRepository,
    private val callRepository: CallRepository = ServiceLocator.callRepository,
    private val friendsRepository: FriendsRepository = ServiceLocator.friendsRepository,
    private val userRepository: UserRepository = ServiceLocator.userRepository,
    private val sessionManager: SessionManager = ServiceLocator.sessionManager,
    private val networkMonitor: NetworkMonitor = ServiceLocator.networkMonitor
) : ViewModel() {

    private val _uiState = MutableStateFlow(buildInitialStateFromJsonStore())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()
    private var observedProfilesJob: Job? = null
    private var realtimeAttachedAtMs: Long = 0L
    private var attachedUserId: String? = null
    private var convListener: ValueEventListener? = null
    private var friendListener: ValueEventListener? = null
    private var reqListener: ValueEventListener? = null
    private val typingListeners = HashMap<String, Pair<String, ValueEventListener>>()

    private fun buildInitialStateFromJsonStore(): HomeUiState {
        return try {
            val db = ServiceLocator.database
            val envSnapshot = db.userEnvironmentStore().getCachedSnapshot()
            val cachedConvs = DateTimeUtils.sortConversationsDescending(
                db.conversationDao()
                    .let { dao ->
                        val uid = sessionManager.getUserId().orEmpty()
                        if (uid.isNotBlank()) dao.getConversationsForUserListSync(uid) else dao.getAllConversationsListSync()
                    }
                    .map { it.toDomain() }
            )
            HomeUiState(
                conversations = cachedConvs,
                callHistory = envSnapshot?.callHistory.orEmpty(),
                friends = envSnapshot?.friends.orEmpty(),
                pendingRequestCount = envSnapshot?.pendingRequests?.size ?: 0
            )
        } catch (_: Exception) {
            HomeUiState()
        }
    }

    init {
        observeLocalConversations()
        observeEnvironmentSnapshot()
        val uid = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid
        if (!ServiceLocator.userEnvironmentSyncManager.isEnvironmentReadyFor(uid)) {
            loadData()
        } else {
            refreshObservedContactProfiles()
        }
        observeRealtime()
        observeAuthRecovery()
        observeNetwork()
        updatePresence()
    }

    private fun observeAuthRecovery() {
        viewModelScope.launch {
            var lastUid: String? = FirebaseManager.auth?.currentUser?.uid
            com.msi.openchat.core.backend.BackendManager.currentFirebaseUser.collect { fbUser ->
                val newUid = fbUser?.uid
                if (newUid != null && newUid != lastUid) {
                    lastUid = newUid
                    observeRealtime()
                    loadData()
                    updatePresence()
                } else if (newUid == null) {
                    lastUid = null
                }
            }
        }
    }

    private fun observeLocalConversations() {
        viewModelScope.launch {
            chatRepository.observeLocalConversations().collect { localChats ->
                val sorted = DateTimeUtils.sortConversationsDescending(localChats)
                val existingProfileMap = _uiState.value.conversations
                    .mapNotNull { it.otherUser?.let { p -> p.id to p } }
                    .toMap()
                val currentUserId = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid.orEmpty()
                val enriched = sorted.map { conv ->
                    val otherId = if (conv.participant1Id == currentUserId) conv.participant2Id else conv.participant1Id
                    val bestProfile = userRepository.getCachedProfile(otherId)
                        ?: existingProfileMap[otherId]
                        ?: conv.otherUser
                    if (bestProfile != null) conv.copy(otherUser = bestProfile) else conv
                }
                val validIds = enriched.map { it.id }.toSet()
                val prunedSelection = _uiState.value.selectedConversationIds.filter { it in validIds }.toSet()
                _uiState.value = _uiState.value.copy(
                    conversations = enriched,
                    isLoadingChats = false,
                    selectedConversationIds = prunedSelection
                )
                if (enriched.isNotEmpty()) {
                    refreshObservedContactProfiles()
                }
                syncTypingListeners(enriched, currentUserId)
            }
        }
    }

    private fun observeEnvironmentSnapshot() {
        viewModelScope.launch {
            try {
                ServiceLocator.database.userEnvironmentStore().snapshotFlow.collect { env ->
                    if (env != null && env.environmentReady) {
                        _uiState.value = _uiState.value.copy(
                            callHistory = env.callHistory,
                            friends = env.friends,
                            pendingRequestCount = env.pendingRequests.size
                        )
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun selectTab(tabIndex: Int) {
        _uiState.value = _uiState.value.copy(
            selectedTab = tabIndex,
            selectedConversationIds = if (tabIndex == 0) _uiState.value.selectedConversationIds else emptySet()
        )
    }

    fun setSearchQuery(query: String) {
        _uiState.value = _uiState.value.copy(searchQuery = query)
    }

    fun enterSelectionMode(conversationId: String) {
        if (conversationId.isBlank()) return
        _uiState.value = _uiState.value.copy(
            selectedConversationIds = _uiState.value.selectedConversationIds + conversationId
        )
    }

    fun toggleConversationSelection(conversationId: String) {
        if (conversationId.isBlank()) return
        val current = _uiState.value.selectedConversationIds
        val updated = if (conversationId in current) {
            current - conversationId
        } else {
            current + conversationId
        }
        _uiState.value = _uiState.value.copy(selectedConversationIds = updated)
    }

    fun clearSelection() {
        if (_uiState.value.selectedConversationIds.isEmpty()) return
        _uiState.value = _uiState.value.copy(selectedConversationIds = emptySet())
    }

    fun setChatFilter(filter: ChatListFilter) {
        if (_uiState.value.chatFilter == filter) return
        _uiState.value = _uiState.value.copy(chatFilter = filter)
    }

    fun bumpLocalStateRevision() {
        _uiState.value = _uiState.value.copy(localStateRevision = _uiState.value.localStateRevision + 1)
    }

    fun togglePinConversation(conversationId: String) {
        if (conversationId.isBlank()) return
        val ctx = ServiceLocator.contextOrNull() ?: return
        val store = ConversationLocalStateStore.forUser(ctx, sessionManager.getUserId())
        val nowPinned = store.togglePinned(conversationId)
        _uiState.value = _uiState.value.copy(
            localStateRevision = _uiState.value.localStateRevision + 1,
            actionMessage = ServiceLocator.getString(
                if (nowPinned) R.string.home_chat_pinned_toast else R.string.home_chat_unpinned_toast
            )
        )
    }

    fun toggleMuteConversation(conversationId: String) {
        if (conversationId.isBlank()) return
        val ctx = ServiceLocator.contextOrNull() ?: return
        val wasMuted = com.msi.openchat.core.notification.ConversationMuteManager.isMuted(ctx, conversationId)
        if (wasMuted) {
            com.msi.openchat.core.notification.ConversationMuteManager.unmuteConversation(ctx, conversationId)
        } else {
            com.msi.openchat.core.notification.ConversationMuteManager.muteConversation(
                ctx,
                conversationId,
                com.msi.openchat.core.notification.ConversationMuteManager.MuteDuration.ALWAYS
            )
        }
        _uiState.value = _uiState.value.copy(
            localStateRevision = _uiState.value.localStateRevision + 1,
            actionMessage = ServiceLocator.getString(
                if (wasMuted) R.string.home_chats_unmuted_toast else R.string.home_chats_muted_toast
            )
        )
    }

    fun togglePinSelectedConversations() {
        val selected = _uiState.value.selectedConversationIds
        if (selected.isEmpty()) return
        val ctx = ServiceLocator.contextOrNull() ?: return
        val store = ConversationLocalStateStore.forUser(ctx, sessionManager.getUserId())
        val allPinned = selected.all { store.isPinned(it) }
        store.setPinnedBatch(selected, pinned = !allPinned)
        val message = when {
            selected.size == 1 && !allPinned -> ServiceLocator.getString(R.string.home_chat_pinned_toast)
            selected.size == 1 && allPinned -> ServiceLocator.getString(R.string.home_chat_unpinned_toast)
            !allPinned -> ServiceLocator.getString(R.string.home_chats_pinned_toast, selected.size)
            else -> ServiceLocator.getString(R.string.home_chats_unpinned_toast, selected.size)
        }
        _uiState.value = _uiState.value.copy(
            selectedConversationIds = emptySet(),
            localStateRevision = _uiState.value.localStateRevision + 1,
            actionMessage = message
        )
    }

    fun toggleMuteSelectedConversations() {
        val selected = _uiState.value.selectedConversationIds
        if (selected.isEmpty()) return
        val ctx = ServiceLocator.contextOrNull() ?: return
        val allMuted = selected.all {
            com.msi.openchat.core.notification.ConversationMuteManager.isMuted(ctx, it)
        }
        for (id in selected) {
            if (allMuted) {
                com.msi.openchat.core.notification.ConversationMuteManager.unmuteConversation(ctx, id)
            } else {
                com.msi.openchat.core.notification.ConversationMuteManager.muteConversation(
                    ctx,
                    id,
                    com.msi.openchat.core.notification.ConversationMuteManager.MuteDuration.ALWAYS
                )
            }
        }
        _uiState.value = _uiState.value.copy(
            selectedConversationIds = emptySet(),
            localStateRevision = _uiState.value.localStateRevision + 1,
            actionMessage = ServiceLocator.getString(
                if (allMuted) R.string.home_chats_unmuted_toast else R.string.home_chats_muted_toast
            )
        )
    }

    fun toggleMarkReadSelectedConversations() {
        val selected = _uiState.value.selectedConversationIds
        if (selected.isEmpty()) return
        val ctx = ServiceLocator.contextOrNull() ?: return
        val store = ConversationLocalStateStore.forUser(ctx, sessionManager.getUserId())
        val convMap = _uiState.value.conversations.associateBy { it.id }
        val anyUnread = selected.any { id ->
            (convMap[id]?.unreadCount ?: 0) > 0 || store.isMarkedUnread(id)
        }
        if (anyUnread) {
            store.setMarkedUnreadBatch(selected, unread = false)
            viewModelScope.launch {
                for (id in selected) {
                    runCatching { chatRepository.markMessagesAsRead(id) }
                }
            }
            _uiState.value = _uiState.value.copy(
                selectedConversationIds = emptySet(),
                localStateRevision = _uiState.value.localStateRevision + 1,
                actionMessage = ServiceLocator.getString(R.string.home_chats_marked_read_toast)
            )
        } else {
            store.setMarkedUnreadBatch(selected, unread = true)
            _uiState.value = _uiState.value.copy(
                selectedConversationIds = emptySet(),
                localStateRevision = _uiState.value.localStateRevision + 1,
                actionMessage = ServiceLocator.getString(R.string.home_chats_marked_unread_toast)
            )
        }
    }

    fun clearManualUnread(conversationId: String) {
        if (conversationId.isBlank()) return
        val ctx = ServiceLocator.contextOrNull() ?: return
        val store = ConversationLocalStateStore.forUser(ctx, sessionManager.getUserId())
        if (store.isMarkedUnread(conversationId)) {
            store.setMarkedUnread(conversationId, false)
            _uiState.value = _uiState.value.copy(
                localStateRevision = _uiState.value.localStateRevision + 1
            )
        }
    }

    fun deleteSelectedConversations() {
        val selectedIds = _uiState.value.selectedConversationIds
        if (selectedIds.isEmpty() || _uiState.value.isDeletingConversations) return

        val targets = _uiState.value.conversations.filter { it.id in selectedIds }
        if (targets.isEmpty()) {
            _uiState.value = _uiState.value.copy(selectedConversationIds = emptySet())
            return
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isDeletingConversations = true,
                selectedConversationIds = emptySet(),
                errorMessage = null
            )
            when (val res = chatRepository.deleteConversationsForCurrentUser(targets)) {
                is Resource.Success -> {
                    val remaining = _uiState.value.conversations.filterNot { it.id in selectedIds }
                    _uiState.value = _uiState.value.copy(
                        conversations = remaining,
                        isDeletingConversations = false,
                        actionMessage = ServiceLocator.getString(R.string.home_conversations_deleted)
                    )
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isDeletingConversations = false,
                        errorMessage = res.message
                    )
                }
                else -> {
                    _uiState.value = _uiState.value.copy(isDeletingConversations = false)
                }
            }
        }
    }

    fun clearActionMessage() {
        _uiState.value = _uiState.value.copy(actionMessage = null)
    }

    fun clearErrorMessage() {
        _uiState.value = _uiState.value.copy(errorMessage = null)
    }

    fun setNewChatDialogOpen(open: Boolean) {
        _uiState.value = _uiState.value.copy(isNewChatDialogOpen = open)
    }

    fun loadData() {
        loadConversations()
        loadCalls()
        loadFriends()
        loadPendingRequests()
    }

    fun refreshConversations() {
        if (_uiState.value.isRefreshingChats) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isRefreshingChats = true,
                errorMessage = null
            )
            try {
                when (val res = chatRepository.getConversations()) {
                    is Resource.Success -> {
                        val sorted = DateTimeUtils.sortConversationsDescending(res.data)
                        val validIds = sorted.map { it.id }.toSet()
                        val prunedSelection = _uiState.value.selectedConversationIds.filter { it in validIds }.toSet()
                        _uiState.value = _uiState.value.copy(
                            conversations = sorted,
                            isLoadingChats = false,
                            isRefreshingChats = false,
                            selectedConversationIds = prunedSelection
                        )
                        refreshObservedContactProfiles()
                    }
                    is Resource.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isLoadingChats = false,
                            isRefreshingChats = false,
                            errorMessage = res.message
                        )
                    }
                    else -> {
                        _uiState.value = _uiState.value.copy(isRefreshingChats = false)
                    }
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoadingChats = false,
                    isRefreshingChats = false,
                    errorMessage = e.message
                )
            } finally {
                if (_uiState.value.isRefreshingChats) {
                    _uiState.value = _uiState.value.copy(isRefreshingChats = false)
                }
            }
        }
        loadCalls()
        loadFriends()
        loadPendingRequests()
    }

    private fun updatePresence() {
        viewModelScope.launch {
            com.msi.openchat.core.backend.BackendManager.connectionManager.touchAppEntry()
        }
    }

    private fun observeNetwork() {
        viewModelScope.launch {
            networkMonitor.status.collect { status ->
                _uiState.value = _uiState.value.copy(networkStatus = status)
            }
        }
    }

    fun loadConversations() {
        viewModelScope.launch {
            val showSpinner = _uiState.value.conversations.isEmpty()
            if (showSpinner) {
                _uiState.value = _uiState.value.copy(isLoadingChats = true, errorMessage = null)
            } else {
                _uiState.value = _uiState.value.copy(errorMessage = null)
            }
            when (val res = chatRepository.getConversations()) {
                is Resource.Success -> {
                    val sorted = DateTimeUtils.sortConversationsDescending(res.data)
                    val validIds = sorted.map { it.id }.toSet()
                    val prunedSelection = _uiState.value.selectedConversationIds.filter { it in validIds }.toSet()
                    _uiState.value = _uiState.value.copy(
                        conversations = sorted,
                        isLoadingChats = false,
                        selectedConversationIds = prunedSelection
                    )
                    refreshObservedContactProfiles()
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isLoadingChats = false,
                        errorMessage = res.message
                    )
                }
                else -> Unit
            }
        }
    }

    fun loadCalls() {
        viewModelScope.launch {
            val showSpinner = _uiState.value.callHistory.isEmpty()
            if (showSpinner) {
                _uiState.value = _uiState.value.copy(isLoadingCalls = true)
            }
            when (val res = callRepository.getCallHistory()) {
                is Resource.Success -> {
                    _uiState.value = _uiState.value.copy(
                        callHistory = res.data,
                        isLoadingCalls = false
                    )
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(isLoadingCalls = false)
                }
                else -> Unit
            }
        }
    }

    fun clearAudioCallHistory() {
        viewModelScope.launch {
            when (val res = callRepository.clearCallHistory(isVideo = false)) {
                is Resource.Success -> {
                    val remaining = _uiState.value.callHistory.filter {
                        it.callType == "video" || it.id.startsWith("vid_")
                    }
                    _uiState.value = _uiState.value.copy(
                        callHistory = remaining,
                        actionMessage = ServiceLocator.getString(R.string.calls_cleared_toast)
                    )
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(errorMessage = res.message)
                }
                else -> Unit
            }
        }
    }

    fun clearVideoCallHistory() {
        viewModelScope.launch {
            when (val res = callRepository.clearCallHistory(isVideo = true)) {
                is Resource.Success -> {
                    val remaining = _uiState.value.callHistory.filter {
                        it.callType != "video" && !it.id.startsWith("vid_")
                    }
                    _uiState.value = _uiState.value.copy(
                        callHistory = remaining,
                        actionMessage = ServiceLocator.getString(R.string.video_calls_cleared_toast)
                    )
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(errorMessage = res.message)
                }
                else -> Unit
            }
        }
    }

    fun loadFriends() {
        viewModelScope.launch {
            when (val res = friendsRepository.getFriends()) {
                is Resource.Success -> {
                    _uiState.value = _uiState.value.copy(friends = res.data)
                    refreshObservedContactProfiles()
                }
                else -> Unit
            }
        }
    }

    fun loadPendingRequests() {
        viewModelScope.launch {
            when (val res = friendsRepository.getReceivedRequests()) {
                is Resource.Success -> {
                    _uiState.value = _uiState.value.copy(pendingRequestCount = res.data.size)
                }
                else -> Unit
            }
        }
    }

    private fun refreshObservedContactProfiles() {
        val currentUserId = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid.orEmpty()
        val convUserIds = _uiState.value.conversations.mapNotNull { conv ->
            val otherId = if (conv.participant1Id == currentUserId) conv.participant2Id else conv.participant1Id
            otherId.takeIf { it.isNotBlank() && it != currentUserId }
        }
        val friendUserIds = _uiState.value.friends.mapNotNull { friendship ->
            val fid = if (friendship.user1Id == currentUserId) friendship.user2Id else friendship.user1Id
            fid.takeIf { it.isNotBlank() && it != currentUserId }
        }
        val allUserIds = (convUserIds + friendUserIds).distinct()
        if (allUserIds.isEmpty()) return

        observedProfilesJob?.cancel()
        observedProfilesJob = viewModelScope.launch {
            userRepository.observeUserProfiles(allUserIds).collect { profileMap ->
                if (profileMap.isNotEmpty()) {
                    val updatedConvs = DateTimeUtils.sortConversationsDescending(
                        _uiState.value.conversations.map { conv ->
                            val otherId = if (conv.participant1Id == currentUserId) conv.participant2Id else conv.participant1Id
                            val newProfile = profileMap[otherId]
                            if (newProfile != null) conv.copy(otherUser = newProfile) else conv
                        }
                    )
                    val updatedFriends = _uiState.value.friends.map { friendship ->
                        val fid = if (friendship.user1Id == currentUserId) friendship.user2Id else friendship.user1Id
                        val newProfile = profileMap[fid]
                        if (newProfile != null) friendship.copy(friendProfile = newProfile) else friendship
                    }
                    _uiState.value = _uiState.value.copy(
                        conversations = updatedConvs,
                        friends = updatedFriends
                    )
                }
            }
        }
    }

    private fun syncTypingListeners(conversations: List<Conversation>, currentUserId: String) {
        if (currentUserId.isBlank()) return
        val desired = conversations.associate { conv ->
            val otherId = if (conv.participant1Id == currentUserId) conv.participant2Id else conv.participant1Id
            conv.id to otherId
        }.filter { (cid, oid) -> cid.isNotBlank() && oid.isNotBlank() && oid != currentUserId }

        val toRemove = typingListeners.keys.filter { it !in desired.keys }
        toRemove.forEach { cid ->
            val removed = typingListeners.remove(cid) ?: return@forEach
            runCatching {
                FirebaseManager.typingRef.child(cid).child(removed.first).removeEventListener(removed.second)
            }
            val currentTyping = _uiState.value.typingConversationIds
            if (cid in currentTyping) {
                _uiState.value = _uiState.value.copy(typingConversationIds = currentTyping - cid)
            }
        }

        desired.forEach { (cid, otherId) ->
            val existing = typingListeners[cid]
            if (existing != null && existing.first == otherId) return@forEach
            if (existing != null) {
                runCatching {
                    FirebaseManager.typingRef.child(cid).child(existing.first).removeEventListener(existing.second)
                }
                typingListeners.remove(cid)
            }
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val isTyping = snapshot.getValue(Boolean::class.java) == true
                    val current = _uiState.value.typingConversationIds
                    val alreadyTyping = cid in current
                    if (isTyping && !alreadyTyping) {
                        _uiState.value = _uiState.value.copy(typingConversationIds = current + cid)
                    } else if (!isTyping && alreadyTyping) {
                        _uiState.value = _uiState.value.copy(typingConversationIds = current - cid)
                    }
                }
                override fun onCancelled(error: DatabaseError) {
                    val current = _uiState.value.typingConversationIds
                    if (cid in current) {
                        _uiState.value = _uiState.value.copy(typingConversationIds = current - cid)
                    }
                }
            }
            typingListeners[cid] = otherId to listener
            runCatching {
                FirebaseManager.typingRef.child(cid).child(otherId).addValueEventListener(listener)
            }
        }
    }

    private fun observeRealtime() {
        val currentUserId = sessionManager.getUserId() ?: FirebaseManager.auth.currentUser?.uid.orEmpty()
        if (currentUserId.isBlank()) return

        removeFirebaseListeners()
        attachedUserId = currentUserId
        realtimeAttachedAtMs = System.currentTimeMillis()

        val initialBurstGuardMs = if (ServiceLocator.userEnvironmentSyncManager.isEnvironmentReadyFor(currentUserId)) {
            1500L
        } else {
            0L
        }

        // 1. Observe real-time conversation changes
        val cl = object : ValueEventListener {
            private var skippedInitial = false
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!skippedInitial && System.currentTimeMillis() - realtimeAttachedAtMs < initialBurstGuardMs) {
                    skippedInitial = true
                    return
                }
                skippedInitial = true
                loadConversations()
            }
            override fun onCancelled(error: DatabaseError) {
                android.util.Log.w("HomeViewModel", "Conversation listener cancelled: ${error.message}")
            }
        }
        convListener = cl
        try {
            FirebaseManager.conversationsRef.child(currentUserId).addValueEventListener(cl)
        } catch (e: Exception) {
            android.util.Log.w("HomeViewModel", "Failed to add conversation listener: ${e.message}")
        }

        // 2. Observe real-time friend requests and friendships
        val fl = object : ValueEventListener {
            private var skippedInitial = false
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!skippedInitial && System.currentTimeMillis() - realtimeAttachedAtMs < initialBurstGuardMs) {
                    skippedInitial = true
                    return
                }
                skippedInitial = true
                loadFriends()
                loadPendingRequests()
            }
            override fun onCancelled(error: DatabaseError) {
                android.util.Log.w("HomeViewModel", "Friends listener cancelled: ${error.message}")
            }
        }
        friendListener = fl
        try {
            FirebaseManager.friendsRef.child(currentUserId).addValueEventListener(fl)
        } catch (e: Exception) {
            android.util.Log.w("HomeViewModel", "Failed to add friends listener: ${e.message}")
        }

        val rl = object : ValueEventListener {
            private var skippedInitial = false
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!skippedInitial && System.currentTimeMillis() - realtimeAttachedAtMs < initialBurstGuardMs) {
                    skippedInitial = true
                    return
                }
                skippedInitial = true
                loadFriends()
                loadPendingRequests()
            }
            override fun onCancelled(error: DatabaseError) {
                android.util.Log.w("HomeViewModel", "Friend requests listener cancelled: ${error.message}")
            }
        }
        reqListener = rl
        try {
            FirebaseManager.friendRequestsRef.child(currentUserId).addValueEventListener(rl)
        } catch (e: Exception) {
            android.util.Log.w("HomeViewModel", "Failed to add friend requests listener: ${e.message}")
        }
    }

    private fun removeFirebaseListeners() {
        typingListeners.forEach { (cid, pair) ->
            runCatching {
                FirebaseManager.typingRef.child(cid).child(pair.first).removeEventListener(pair.second)
            }
        }
        typingListeners.clear()
        val uid = attachedUserId
        if (!uid.isNullOrBlank()) {
            convListener?.let { FirebaseManager.conversationsRef.child(uid).removeEventListener(it) }
            friendListener?.let { FirebaseManager.friendsRef.child(uid).removeEventListener(it) }
            reqListener?.let { FirebaseManager.friendRequestsRef.child(uid).removeEventListener(it) }
            convListener = null
            friendListener = null
            reqListener = null
            attachedUserId = null
        }
    }

    fun startConversationWithFriend(friendId: String, onConversationReady: (String, String) -> Unit) {
        viewModelScope.launch {
            when (val res = chatRepository.getOrCreateConversation(friendId)) {
                is Resource.Success -> {
                    _uiState.value = _uiState.value.copy(isNewChatDialogOpen = false)
                    val conv = res.data
                    val contactName = conv.otherUser?.displayName ?: ServiceLocator.getString(R.string.common_friend)
                    onConversationReady(conv.id, contactName)
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(errorMessage = res.message)
                }
                else -> Unit
            }
        }
    }

    override fun onCleared() {
        observedProfilesJob?.cancel()
        removeFirebaseListeners()
    }
}
