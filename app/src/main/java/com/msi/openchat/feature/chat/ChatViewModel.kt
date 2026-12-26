package com.msi.openchat.feature.chat

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.data.model.Message
import com.msi.openchat.data.model.Profile
import com.msi.openchat.data.repository.ChatRepository
import com.msi.openchat.data.repository.UserRepository
import com.msi.openchat.feature.voice.AudioPlayerHelper
import com.msi.openchat.feature.voice.AudioRecorderHelper
import com.msi.openchat.feature.voice.VoiceRecordingManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.msi.openchat.core.security.SessionManager

import android.net.Uri
import com.msi.openchat.core.common.NetworkMonitor
import com.msi.openchat.core.common.NetworkStatus
import java.io.File

data class ChatUiState(
    val conversationId: String = "",
    val contactName: String = "",
    val contactId: String = "",
    val contactProfile: Profile? = null,
    val messages: List<Message> = emptyList(),
    val inputText: String = "",
    val isLoading: Boolean = false,
    val isSending: Boolean = false,
    val isUploadingMedia: Boolean = false,
    val isContactTyping: Boolean = false,
    val errorMessage: String? = null,
    val isRecordingVoice: Boolean = false,
    val recordingState: AudioRecorderHelper.RecordingState = AudioRecorderHelper.RecordingState.IDLE,
    val voiceRecorderState: VoiceRecordingManager.State = VoiceRecordingManager.State.IDLE,
    val recordingDurationSeconds: Int = 0,
    val recordingElapsedMs: Long = 0L,
    val recordingAmplitude: Float = 0f,
    val recordingWaveform: List<Float> = emptyList(),
    val isRecordingPreviewPlaying: Boolean = false,
    val recordingPreviewProgress: Float = 0f,
    val recordingPreviewPositionMs: Long = 0L,
    val recordingPreviewSpeed: Float = 1.0f,
    val lastSentMessageId: String? = null,
    val currentlyPlayingMessageId: String? = null,
    val playbackProgress: Float = 0f,
    val playbackSpeed: Float = 1.0f,
    val networkStatus: NetworkStatus = NetworkStatus(),
    val queuedOutgoingCount: Int = 0,
    val failedOutgoingCount: Int = 0,
    val firstUnreadMessageId: String? = null,
    val unreadDividerCount: Int = 0,
    val smartReplies: List<String> = emptyList(),
    val isGeneratingSmartReplies: Boolean = false,
    val isSummarizingChat: Boolean = false,
    val chatSummary: String? = null,
    val isPolishingDraft: Boolean = false,
    val polishedDraftResult: String? = null,
    val isClearing: Boolean = false,
    val isConversationDeleted: Boolean = false,
    val successMessage: String? = null,
    // Advanced Message Interaction & Action System state
    val replyTarget: Message? = null,
    val editingMessage: Message? = null,
    val pinnedMessageIds: List<String> = emptyList(),
    val selectedMessageIds: Set<String> = emptySet(),
    val starredMessageIds: Set<String> = emptySet(),
    val disappearingTimerSeconds: Long = 0L
) {
    val isContactDeleted: Boolean
        get() = contactProfile?.isDeleted == true
    val isSelectionMode: Boolean
        get() = selectedMessageIds.isNotEmpty()
    val pinnedMessage: Message?
        get() = pinnedMessageIds.firstOrNull()?.let { pid -> messages.firstOrNull { it.id == pid && !it.isDeletedForEveryone } }
            ?: messages.lastOrNull { it.isPinned && !it.isDeletedForEveryone }
}

class ChatViewModel(
    val conversationId: String,
    val contactName: String,
    val contactId: String,
    private val chatRepository: ChatRepository = ServiceLocator.chatRepository,
    private val userRepository: UserRepository = ServiceLocator.userRepository,
    private val sessionManager: SessionManager = ServiceLocator.sessionManager,
    private val audioRecorderHelper: AudioRecorderHelper = ServiceLocator.audioRecorderHelper,
    private val audioPlayerHelper: AudioPlayerHelper = ServiceLocator.audioPlayerHelper,
    private val networkMonitor: NetworkMonitor = ServiceLocator.networkMonitor
) : ViewModel() {

    private var typingStopJob: Job? = null
    private var contactTypingTimeoutJob: Job? = null
    private var lastTypingSentTime: Long = 0L
    @Volatile
    private var isChatForeground: Boolean = true
    private var markReadJob: Job? = null
    @Volatile
    private var markReadPending: Boolean = false
    private val _callEventMessages = MutableStateFlow<List<Message>>(emptyList())
    private var callEventsJob: Job? = null
    private var expirySweepJob: Job? = null
    private var disappearingTimerListener: com.google.firebase.database.ValueEventListener? = null
    private var disappearingTimerRef: com.google.firebase.database.DatabaseReference? = null

    private val initialCachedMessages: List<Message> = try {
        if (chatRepository.hasLocalStore() && ServiceLocator.contextOrNull() != null) {
            ServiceLocator.messageDao.getMessagesListSync(conversationId).map { it.toDomain() }
        } else {
            emptyList()
        }
    } catch (_: Exception) {
        emptyList()
    }

    private val initialCachedProfile: Profile? = try {
        contactId.takeIf { it.isNotBlank() }?.let { userRepository.getCachedProfile(it) }
    } catch (_: Exception) {
        null
    }

    private val localStateStore: com.msi.openchat.feature.chat.interaction.MessageLocalStateStore? = try {
        ServiceLocator.contextOrNull()?.let { ctx ->
            com.msi.openchat.feature.chat.interaction.MessageLocalStateStore(
                ctx,
                sessionManager.getUserId().orEmpty()
            )
        }
    } catch (_: Exception) {
        null
    }

    private val initialHiddenIds: Set<String> = localStateStore?.getHiddenMessageIds(conversationId) ?: emptySet()
    private val initialStarredIds: Set<String> = localStateStore?.getStarredMessageIds() ?: emptySet()
    private val initialVisibleMessages: List<Message> = initialCachedMessages.filterNot { initialHiddenIds.contains(it.id) }
    private val initialCurrentUid: String? = sessionManager.getUserId()
    private val initialUnreadMessages: List<Message> = initialVisibleMessages.filter {
        !initialCurrentUid.isNullOrBlank() &&
            it.senderId != initialCurrentUid &&
            it.status != com.msi.openchat.core.common.MessageStatusUtils.STATUS_READ
    }
    private val initialFirstUnreadId: String? = initialUnreadMessages.firstOrNull()?.id
    private val initialUnreadCount: Int = initialUnreadMessages.size
    private var lastObservedConnected: Boolean? = null

    private val _uiState = MutableStateFlow(
        ChatUiState(
            conversationId = conversationId,
            contactName = if (initialCachedProfile?.isDeleted == true) {
                ServiceLocator.getString(R.string.home_openchat_user)
            } else {
                initialCachedProfile?.getResolvedName()?.takeIf { it.isNotBlank() } ?: contactName
            },
            contactId = contactId,
            contactProfile = initialCachedProfile,
            messages = initialVisibleMessages,
            starredMessageIds = initialStarredIds,
            firstUnreadMessageId = initialFirstUnreadId,
            unreadDividerCount = initialUnreadCount,
            queuedOutgoingCount = countQueuedOutgoing(initialVisibleMessages, initialCurrentUid),
            failedOutgoingCount = countFailedOutgoing(initialVisibleMessages, initialCurrentUid),
            playbackSpeed = audioPlayerHelper.playbackSpeed.value
        )
    )
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private fun countQueuedOutgoing(list: List<Message>, currentUid: String?): Int {
        if (currentUid.isNullOrBlank()) return 0
        return list.count {
            it.type != com.msi.openchat.feature.calls.CallEventFormatter.MESSAGE_TYPE_CALL_EVENT &&
                it.senderId == currentUid &&
                (it.outboxStatus in setOf("pending", "uploading", "sending", "failed") || it.status == "failed")
        }
    }

    private fun countFailedOutgoing(list: List<Message>, currentUid: String?): Int {
        if (currentUid.isNullOrBlank()) return 0
        return list.count {
            it.type != com.msi.openchat.feature.calls.CallEventFormatter.MESSAGE_TYPE_CALL_EVENT &&
                it.senderId == currentUid && (it.status == "failed" || it.outboxStatus == "failed")
        }
    }

    private fun mergeWithCallEvents(
        baseMessages: List<Message>,
        callMessages: List<Message> = _callEventMessages.value
    ): List<Message> {
        val hidden = localStateStore?.getHiddenMessageIds(conversationId) ?: emptySet()
        val combined = LinkedHashMap<String, Message>()
        baseMessages.forEach { msg ->
            if (msg.type != com.msi.openchat.feature.calls.CallEventFormatter.MESSAGE_TYPE_CALL_EVENT &&
                !hidden.contains(msg.id)
            ) {
                combined[msg.id] = msg
            }
        }
        callMessages.forEach { callMsg ->
            if (!hidden.contains(callMsg.id)) {
                combined[callMsg.id] = callMsg
            }
        }
        return combined.values.sortedWith(
            compareBy<Message> {
                if (it.serverTimestampMs > 0L) it.serverTimestampMs
                else com.msi.openchat.core.common.DateTimeUtils.parseTimestampEpochMsOrZero(it.createdAt)
            }.thenBy { it.seq }.thenBy { it.id }
        )
    }

    private fun observeConversationCallEvents() {
        if (contactId.isBlank()) return
        callEventsJob?.cancel()
        callEventsJob = viewModelScope.launch {
            try {
                ServiceLocator.callRepository.observeConversationCalls(contactId).collect { calls ->
                    val mapped = calls.map {
                        com.msi.openchat.feature.calls.CallEventFormatter.toCallMessage(it, conversationId)
                    }
                    _callEventMessages.value = mapped
                    val current = _uiState.value.messages
                    val merged = mergeWithCallEvents(current, mapped)
                    if (merged != current) {
                        _uiState.value = _uiState.value.copy(messages = merged)
                    }
                }
            } catch (_: Exception) {
                // Keep chat functional even if call observer is unavailable (e.g., offline/unit tests)
            }
        }
    }

    fun clearUnreadDivider() {
        if (_uiState.value.firstUnreadMessageId != null || _uiState.value.unreadDividerCount != 0) {
            _uiState.value = _uiState.value.copy(
                firstUnreadMessageId = null,
                unreadDividerCount = 0
            )
        }
    }

    init {
        observeContactProfile()
        refreshContactProfile()
        observeLocalMessages()
        observePinnedMessages()
        loadMessages()
        markMessagesAsRead()
        observeRealtimeMessages()
        observeConversationCallEvents()
        observeTypingIndicators()
        observeAudioState()
        observeNetwork()
        observeDisappearingTimer()
        startExpirySweepLoop()
    }

    fun setChatForeground(foreground: Boolean) {
        isChatForeground = foreground
        if (foreground) {
            com.msi.openchat.core.common.ActiveChatTracker.setActiveConversation(conversationId)
            val currentUid = sessionManager.getUserId()
            val hasUnreadIncoming = _uiState.value.messages.any {
                it.senderId != currentUid && it.status != com.msi.openchat.core.common.MessageStatusUtils.STATUS_READ
            }
            if (hasUnreadIncoming) {
                markMessagesAsRead()
            }
        } else {
            com.msi.openchat.core.common.ActiveChatTracker.clearActiveConversation(conversationId)
        }
    }

    fun markMessagesAsRead() {
        if (!isChatForeground) {
            markMessagesAsDelivered()
            return
        }
        if (markReadJob?.isActive == true) {
            markReadPending = true
            val uid = sessionManager.getUserId()
            if (!uid.isNullOrBlank() && chatRepository.hasLocalStore()) {
                viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        ServiceLocator.messageDao.markMessagesAsRead(conversationId, uid)
                    } catch (_: Exception) {}
                }
            }
            return
        }
        markReadPending = false
        markReadJob = viewModelScope.launch {
            do {
                markReadPending = false
                chatRepository.markMessagesAsRead(conversationId)
            } while (markReadPending && isChatForeground)
        }
    }

    fun markMessagesAsDelivered() {
        viewModelScope.launch {
            chatRepository.markMessagesAsDelivered(conversationId)
        }
    }

    private fun mergeSortedMessages(existing: List<Message>, incoming: Message): List<Message> {
        val list = existing.toMutableList()
        val index = list.indexOfFirst { it.id == incoming.id }
        val resolved = if (index != -1) {
            val prev = list[index]
            val mergedStatus = com.msi.openchat.core.common.MessageStatusUtils.mergeMonotonic(prev.status, incoming.status)
            val mergedOutbox = if (prev.outboxStatus == "sent" || incoming.outboxStatus == "sent") "sent" else incoming.outboxStatus
            incoming.copy(
                status = mergedStatus,
                outboxStatus = mergedOutbox,
                serverTimestampMs = maxOf(prev.serverTimestampMs, incoming.serverTimestampMs),
                seq = if (prev.seq > 0L) prev.seq else incoming.seq,
                localFilePath = prev.localFilePath ?: incoming.localFilePath
            )
        } else {
            incoming
        }
        if (index != -1) {
            list[index] = resolved
        } else {
            list.add(resolved)
        }
        return list.sortedWith(
            compareBy<Message> {
                if (it.serverTimestampMs > 0L) it.serverTimestampMs
                else com.msi.openchat.core.common.DateTimeUtils.parseTimestampEpochMsOrZero(it.createdAt)
            }.thenBy { it.seq }.thenBy { it.id }
        )
    }

    private fun observeLocalMessages() {
        if (!chatRepository.hasLocalStore()) return
        viewModelScope.launch {
            chatRepository.observeLocalMessages(conversationId).collect { localList ->
                val hidden = localStateStore?.getHiddenMessageIds(conversationId) ?: emptySet()
                val nowMs = System.currentTimeMillis()
                val activeLocal = com.msi.openchat.core.privacy.DisappearingMessagesManager.filterActive(localList, nowMs)
                val visibleList = if (hidden.isEmpty()) activeLocal else activeLocal.filterNot { hidden.contains(it.id) }
                val combinedList = mergeWithCallEvents(visibleList)
                val currentUid = sessionManager.getUserId()
                val hasUnreadIncoming = visibleList.any {
                    it.senderId != currentUid && it.status != com.msi.openchat.core.common.MessageStatusUtils.STATUS_READ
                }
                _uiState.value = _uiState.value.copy(
                    messages = combinedList,
                    queuedOutgoingCount = countQueuedOutgoing(visibleList, currentUid),
                    failedOutgoingCount = countFailedOutgoing(visibleList, currentUid),
                    isLoading = false
                )
                if (hasUnreadIncoming) {
                    if (isChatForeground) {
                        markMessagesAsRead()
                    } else if (visibleList.any {
                            it.senderId != currentUid &&
                                com.msi.openchat.core.common.MessageStatusUtils.isPendingDelivery(it.status)
                        }
                    ) {
                        markMessagesAsDelivered()
                    }
                }
            }
        }
    }

    private fun observePinnedMessages() {
        viewModelScope.launch {
            try {
                chatRepository.observePinnedMessageIds(conversationId).collect { ids ->
                    _uiState.value = _uiState.value.copy(pinnedMessageIds = ids)
                }
            } catch (_: Exception) {}
        }
    }

    private fun observeNetwork() {
        viewModelScope.launch {
            networkMonitor.status.collect { status ->
                val wasConnected = lastObservedConnected
                lastObservedConnected = status.isConnected
                _uiState.value = _uiState.value.copy(networkStatus = status)
                if (wasConnected == false && status.isConnected) {
                    try {
                        com.msi.openchat.core.backend.BackendManager.outbox.retryAllFailedAndDrain()
                    } catch (_: Exception) {}
                }
            }
        }
    }

    fun retryFailedMessage(message: Message) {
        viewModelScope.launch {
            try {
                com.msi.openchat.core.backend.BackendManager.outbox.retryFailedMessage(conversationId, message.id)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = e.message)
            }
        }
    }

    private fun applyContactProfile(profile: Profile) {
        if (profile.isDeleted) {
            typingStopJob?.cancel()
            if (audioRecorderHelper.hasActiveSession()) {
                audioRecorderHelper.stopRecording(discard = true)
            }
            chatRepository.setTypingStatus(conversationId, false)
            _uiState.value = _uiState.value.copy(
                contactProfile = profile,
                contactName = ServiceLocator.getString(R.string.home_openchat_user),
                smartReplies = emptyList(),
                isGeneratingSmartReplies = false,
                isContactTyping = false,
                inputText = ""
            )
        } else {
            _uiState.value = _uiState.value.copy(
                contactProfile = profile,
                contactName = profile.displayName.ifBlank { profile.username ?: ServiceLocator.getString(R.string.common_user) }
            )
        }
    }

    private fun refreshContactProfile() {
        if (contactId.isBlank()) return
        viewModelScope.launch {
            val res = userRepository.getUserProfile(contactId, forceRefresh = true)
            if (res is Resource.Success) {
                applyContactProfile(res.data)
            }
        }
    }

    private fun observeContactProfile() {
        viewModelScope.launch {
            userRepository.observeUserProfile(contactId).collect { profile ->
                if (profile != null) {
                    applyContactProfile(profile)
                }
            }
        }
    }

    fun loadMessages() {
        viewModelScope.launch {
            if (_uiState.value.messages.isEmpty()) {
                _uiState.value = _uiState.value.copy(isLoading = true)
            }
            when (val res = chatRepository.getMessages(conversationId)) {
                is Resource.Success -> {
                    if (!chatRepository.hasLocalStore()) {
                        _uiState.value = _uiState.value.copy(
                            messages = mergeWithCallEvents(res.data),
                            isLoading = false
                        )
                    } else {
                        _uiState.value = _uiState.value.copy(isLoading = false)
                    }
                    val currentUid = sessionManager.getUserId()
                    val hasUnreadIncoming = res.data.any {
                        it.senderId != currentUid && it.status != com.msi.openchat.core.common.MessageStatusUtils.STATUS_READ
                    }
                    if (hasUnreadIncoming) {
                        if (isChatForeground) {
                            markMessagesAsRead()
                        } else if (res.data.any {
                                it.senderId != currentUid &&
                                    com.msi.openchat.core.common.MessageStatusUtils.isPendingDelivery(it.status)
                            }
                        ) {
                            markMessagesAsDelivered()
                        }
                    }
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        errorMessage = res.message
                    )
                }
                else -> Unit
            }
        }
    }

    private fun observeRealtimeMessages() {
        viewModelScope.launch {
            chatRepository.observeRealtimeMessages(conversationId).collect { msg ->
                val currentUid = sessionManager.getUserId()
                if (msg.senderId != currentUid) {
                    if (isChatForeground && msg.status != com.msi.openchat.core.common.MessageStatusUtils.STATUS_READ) {
                        markMessagesAsRead()
                    } else if (!isChatForeground && com.msi.openchat.core.common.MessageStatusUtils.isPendingDelivery(msg.status)) {
                        markMessagesAsDelivered()
                    }
                }

                // Drop already-expired disappearing messages immediately
                if (com.msi.openchat.core.privacy.DisappearingMessagesManager.isExpired(msg.expiresAtMs)) {
                    if (chatRepository.hasLocalStore()) {
                        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            try { ServiceLocator.messageDao.deleteMessageById(msg.id) } catch (_: Exception) {}
                        }
                    }
                    return@collect
                }

                // Always ensure real-time incoming/echoed messages reflect in UI immediately;
                // DiffUtil & mergeSortedMessages deduplicate by ID if JsonMessageDao also emits.
                val updated = mergeSortedMessages(_uiState.value.messages, msg)
                if (updated != _uiState.value.messages) {
                    _uiState.value = _uiState.value.copy(messages = updated)
                }
            }
        }
    }

    private fun observeTypingIndicators() {
        viewModelScope.launch {
            chatRepository.observeTypingStatus(conversationId, contactId).collect { isTyping ->
                _uiState.value = _uiState.value.copy(isContactTyping = isTyping)
                if (isTyping) {
                    contactTypingTimeoutJob?.cancel()
                    contactTypingTimeoutJob = viewModelScope.launch {
                        delay(4000)
                        _uiState.value = _uiState.value.copy(isContactTyping = false)
                    }
                }
            }
        }
    }

    private fun observeAudioState() {
        viewModelScope.launch {
            audioRecorderHelper.isRecording.collect { rec ->
                _uiState.value = _uiState.value.copy(isRecordingVoice = rec)
            }
        }
        viewModelScope.launch {
            audioRecorderHelper.recordingState.collect { recState ->
                _uiState.value = _uiState.value.copy(recordingState = recState)
            }
        }
        viewModelScope.launch {
            audioRecorderHelper.recordingDurationSeconds.collect { sec ->
                _uiState.value = _uiState.value.copy(recordingDurationSeconds = sec)
            }
        }
        viewModelScope.launch {
            audioRecorderHelper.amplitudeFlow.collect { amp ->
                _uiState.value = _uiState.value.copy(recordingAmplitude = amp)
            }
        }
        viewModelScope.launch {
            audioRecorderHelper.recorderState.collect { recState ->
                _uiState.value = _uiState.value.copy(voiceRecorderState = recState)
            }
        }
        viewModelScope.launch {
            audioRecorderHelper.recordingElapsedMs.collect { ms ->
                _uiState.value = _uiState.value.copy(recordingElapsedMs = ms)
            }
        }
        viewModelScope.launch {
            audioRecorderHelper.waveformSamples.collect { samples ->
                _uiState.value = _uiState.value.copy(recordingWaveform = samples)
            }
        }
        viewModelScope.launch {
            audioRecorderHelper.isPreviewPlaying.collect { playing ->
                _uiState.value = _uiState.value.copy(isRecordingPreviewPlaying = playing)
            }
        }
        viewModelScope.launch {
            audioRecorderHelper.previewProgress.collect { prog ->
                _uiState.value = _uiState.value.copy(recordingPreviewProgress = prog)
            }
        }
        viewModelScope.launch {
            audioRecorderHelper.previewPositionMs.collect { pos ->
                _uiState.value = _uiState.value.copy(recordingPreviewPositionMs = pos)
            }
        }
        viewModelScope.launch {
            audioRecorderHelper.previewPlaybackSpeed.collect { speed ->
                _uiState.value = _uiState.value.copy(recordingPreviewSpeed = speed)
            }
        }
        viewModelScope.launch {
            audioRecorderHelper.recordingError.collect { err ->
                if (!err.isNullOrBlank()) {
                    _uiState.value = _uiState.value.copy(errorMessage = err)
                    audioRecorderHelper.clearError()
                }
            }
        }
        viewModelScope.launch {
            audioPlayerHelper.currentlyPlayingId.collect { id ->
                _uiState.value = _uiState.value.copy(currentlyPlayingMessageId = id)
            }
        }
        viewModelScope.launch {
            audioPlayerHelper.playbackProgress.collect { prog ->
                _uiState.value = _uiState.value.copy(playbackProgress = prog)
            }
        }
        viewModelScope.launch {
            audioPlayerHelper.playbackSpeed.collect { speed ->
                _uiState.value = _uiState.value.copy(playbackSpeed = speed)
            }
        }
    }

    fun seekVoice(message: Message, fraction: Float) {
        audioPlayerHelper.seekToFraction(fraction)
    }

    fun cycleVoiceSpeed() {
        audioPlayerHelper.cyclePlaybackSpeed()
    }

    private fun guardContactNotDeleted(): Boolean {
        if (_uiState.value.isContactDeleted) {
            _uiState.value = _uiState.value.copy(
                errorMessage = ServiceLocator.getString(R.string.chat_deleted_user_unavailable)
            )
            return false
        }
        return true
    }

    fun onInputTextChanged(text: String) {
        if (_uiState.value.isContactDeleted) return
        _uiState.value = _uiState.value.copy(inputText = text)
        if (text.isNotBlank()) {
            val now = System.currentTimeMillis()
            if (now - lastTypingSentTime > 2000L) {
                lastTypingSentTime = now
                chatRepository.setTypingStatus(conversationId, true)
            }
            typingStopJob?.cancel()
            typingStopJob = viewModelScope.launch {
                delay(3000)
                chatRepository.setTypingStatus(conversationId, false)
            }
        } else {
            typingStopJob?.cancel()
            chatRepository.setTypingStatus(conversationId, false)
        }
    }

    fun sendTextMessage() {
        if (!guardContactNotDeleted()) return
        val text = _uiState.value.inputText.trim()
        if (text.isBlank()) return

        typingStopJob?.cancel()
        chatRepository.setTypingStatus(conversationId, false)

        val editing = _uiState.value.editingMessage
        if (editing != null) {
            _uiState.value = _uiState.value.copy(inputText = "", editingMessage = null, isSending = true)
            viewModelScope.launch {
                val res = chatRepository.editMessage(conversationId, editing.id, text)
                _uiState.value = if (res is Resource.Success) {
                    val updatedList = _uiState.value.messages.map {
                        if (it.id == editing.id) it.copy(content = text, isEdited = true, editedAtMs = System.currentTimeMillis())
                        else it
                    }
                    _uiState.value.copy(
                        messages = updatedList,
                        isSending = false,
                        successMessage = ServiceLocator.getString(R.string.msg_action_edit_saved)
                    )
                } else {
                    _uiState.value.copy(
                        isSending = false,
                        errorMessage = (res as? Resource.Error)?.message
                    )
                }
            }
            return
        }

        val replyTarget = _uiState.value.replyTarget
        val currentUid = sessionManager.getUserId()
        val replySenderName = replyTarget?.let { target ->
            if (target.senderId == currentUid) ServiceLocator.getString(R.string.msg_action_you)
            else target.senderName ?: _uiState.value.contactName
        }

        _uiState.value = _uiState.value.copy(
            inputText = "",
            replyTarget = null,
            isSending = true,
            firstUnreadMessageId = null,
            unreadDividerCount = 0
        )
        viewModelScope.launch {
            when (val res = chatRepository.sendTextMessage(
                conversationId = conversationId,
                content = text,
                recipientId = contactId,
                replyTo = replyTarget,
                replySenderName = replySenderName
            )) {
                is Resource.Success -> {
                    val merged = mergeSortedMessages(_uiState.value.messages, res.data)
                    _uiState.value = _uiState.value.copy(
                        messages = merged,
                        isSending = false,
                        lastSentMessageId = res.data.id
                    )
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isSending = false,
                        errorMessage = res.message
                    )
                }
                else -> Unit
            }
        }
    }

    // ---- Advanced Message Interaction Engine Actions ----

    fun setReplyTarget(message: Message) {
        if (message.isDeletedForEveryone) return
        _uiState.value = _uiState.value.copy(
            replyTarget = message,
            editingMessage = null
        )
    }

    fun startEditing(message: Message) {
        val currentUid = sessionManager.getUserId()
        if (!com.msi.openchat.feature.chat.interaction.MessageInteractionPolicy.canEdit(message, currentUid)) return
        _uiState.value = _uiState.value.copy(
            editingMessage = message,
            replyTarget = null,
            inputText = message.content.orEmpty()
        )
    }

    fun cancelComposerMode() {
        val wasEditing = _uiState.value.editingMessage != null
        _uiState.value = _uiState.value.copy(
            replyTarget = null,
            editingMessage = null,
            inputText = if (wasEditing) "" else _uiState.value.inputText
        )
    }

    fun toggleReaction(message: Message, emoji: String) {
        if (!com.msi.openchat.feature.chat.interaction.MessageInteractionPolicy.canReact(message)) return
        val uid = sessionManager.getUserId() ?: return
        val currentMessage = _uiState.value.messages.firstOrNull { it.id == message.id } ?: message
        val manager = runCatching { ServiceLocator.reactionManager }.getOrNull()
        val canonicalEmoji = manager?.normalizeEmoji(emoji) ?: emoji.trim()
        val outcome = com.msi.openchat.feature.chat.interaction.ReactionManager.applyOneReactionPerUser(
            currentMessage.reactions,
            canonicalEmoji,
            uid
        )
        _uiState.value = _uiState.value.copy(
            messages = _uiState.value.messages.map {
                if (it.id == message.id) it.copy(reactions = outcome.reactions) else it
            }
        )
        viewModelScope.launch {
            val res = chatRepository.toggleReaction(
                conversationId,
                message.id,
                canonicalEmoji,
                currentMessage.reactions
            )
            if (res is Resource.Success) {
                val reconciled = res.data.updatedMap
                _uiState.value = _uiState.value.copy(
                    messages = _uiState.value.messages.map {
                        if (it.id == message.id) it.copy(reactions = reconciled) else it
                    }
                )
            }
        }
    }

    fun deleteMessagesForMe(messages: List<Message>) {
        if (messages.isEmpty()) return
        val ids = messages.map { it.id }.toSet()
        val remoteMessageIds = messages
            .filterNot { it.type == com.msi.openchat.feature.calls.CallEventFormatter.MESSAGE_TYPE_CALL_EVENT }
            .map { it.id }
            .toSet()
        localStateStore?.hideMessages(conversationId, ids)
        _uiState.value = _uiState.value.copy(
            messages = _uiState.value.messages.filterNot { ids.contains(it.id) },
            selectedMessageIds = _uiState.value.selectedMessageIds - ids,
            successMessage = ServiceLocator.getString(R.string.msg_action_deleted_toast)
        )
        if (remoteMessageIds.isNotEmpty()) {
            viewModelScope.launch {
                chatRepository.deleteMessagesForMe(conversationId, remoteMessageIds)
            }
        }
    }

    fun deleteMessagesForEveryone(messages: List<Message>) {
        if (messages.isEmpty()) return
        val uid = sessionManager.getUserId()
        val allowed = messages.filter {
            com.msi.openchat.feature.chat.interaction.MessageInteractionPolicy.canDeleteForEveryone(it, uid)
        }
        if (allowed.isEmpty()) {
            deleteMessagesForMe(messages)
            return
        }
        val ids = allowed.map { it.id }.toSet()
        _uiState.value = _uiState.value.copy(
            messages = _uiState.value.messages.map {
                if (ids.contains(it.id)) {
                    it.copy(
                        content = "",
                        mediaUrl = null,
                        localFilePath = null,
                        isDeletedForEveryone = true,
                        reactions = emptyMap(),
                        isPinned = false
                    )
                } else it
            },
            selectedMessageIds = emptySet(),
            pinnedMessageIds = _uiState.value.pinnedMessageIds.filterNot { ids.contains(it) },
            successMessage = ServiceLocator.getString(R.string.msg_action_deleted_toast)
        )
        viewModelScope.launch {
            allowed.forEach { msg ->
                chatRepository.deleteMessageForEveryone(conversationId, msg.id)
            }
        }
    }

    fun togglePinMessage(message: Message) {
        val pin = !message.isPinned
        _uiState.value = _uiState.value.copy(
            messages = _uiState.value.messages.map {
                if (it.id == message.id) it.copy(isPinned = pin) else it
            },
            pinnedMessageIds = if (pin) {
                listOf(message.id) + _uiState.value.pinnedMessageIds.filterNot { it == message.id }
            } else {
                _uiState.value.pinnedMessageIds.filterNot { it == message.id }
            },
            successMessage = ServiceLocator.getString(
                if (pin) R.string.msg_action_pinned_toast else R.string.msg_action_unpinned_toast
            )
        )
        viewModelScope.launch {
            chatRepository.togglePinMessage(conversationId, message, pin)
        }
    }

    fun toggleStarMessage(message: Message) {
        val nowStarred = localStateStore?.toggleStar(message.id) ?: false
        val updatedSet = localStateStore?.getStarredMessageIds() ?: emptySet()
        _uiState.value = _uiState.value.copy(
            starredMessageIds = updatedSet,
            successMessage = ServiceLocator.getString(
                if (nowStarred) R.string.msg_action_starred_toast else R.string.msg_action_unstarred_toast
            )
        )
    }

    fun starSelectedMessages() {
        val ids = _uiState.value.selectedMessageIds
        if (ids.isEmpty()) return
        val allStarred = ids.all { _uiState.value.starredMessageIds.contains(it) }
        localStateStore?.setStarred(ids, !allStarred)
        _uiState.value = _uiState.value.copy(
            starredMessageIds = localStateStore?.getStarredMessageIds() ?: emptySet(),
            selectedMessageIds = emptySet(),
            successMessage = ServiceLocator.getString(
                if (!allStarred) R.string.msg_action_starred_toast else R.string.msg_action_unstarred_toast
            )
        )
    }

    fun forwardMessages(
        messages: List<Message>,
        targetConversationId: String,
        targetRecipientId: String?
    ) {
        val currentUid = sessionManager.getUserId()
        viewModelScope.launch {
            val res = chatRepository.forwardMessages(
                messages = messages,
                targetConversationId = targetConversationId,
                targetRecipientId = targetRecipientId,
                originalSenderNameResolver = { msg ->
                    if (msg.senderId == currentUid) ServiceLocator.getString(R.string.msg_action_you)
                    else msg.senderName ?: _uiState.value.contactName
                }
            )
            _uiState.value = if (res is Resource.Success) {
                _uiState.value.copy(
                    selectedMessageIds = emptySet(),
                    successMessage = ServiceLocator.getString(R.string.msg_action_forwarded_count, res.data)
                )
            } else {
                _uiState.value.copy(
                    errorMessage = (res as? Resource.Error)?.message
                )
            }
        }
    }

    fun enterSelectionMode(message: Message) {
        _uiState.value = _uiState.value.copy(selectedMessageIds = setOf(message.id))
    }

    fun toggleMessageSelection(message: Message) {
        val current = _uiState.value.selectedMessageIds
        val updated = if (current.contains(message.id)) current - message.id else current + message.id
        _uiState.value = _uiState.value.copy(selectedMessageIds = updated)
    }

    fun clearSelection() {
        _uiState.value = _uiState.value.copy(selectedMessageIds = emptySet())
    }

    fun getSelectedMessages(): List<Message> {
        val ids = _uiState.value.selectedMessageIds
        return _uiState.value.messages.filter { ids.contains(it.id) }
    }

    fun saveMessageTranslation(messageId: String, language: String, translatedText: String) {
        localStateStore?.saveTranslation(messageId, language, translatedText)
    }

    fun removeMessageTranslation(messageId: String) {
        localStateStore?.removeTranslation(messageId)
    }

    fun getCachedTranslationsForLoadedMessages(): Map<String, Pair<String, String>> {
        val store = localStateStore ?: return emptyMap()
        val result = mutableMapOf<String, Pair<String, String>>()
        _uiState.value.messages.forEach { msg ->
            store.getTranslation(msg.id)?.let { result[msg.id] = it }
        }
        return result
    }

    fun resolveSenderName(userId: String): String {
        val currentUid = sessionManager.getUserId()
        return when {
            userId == currentUid -> ServiceLocator.getString(R.string.msg_action_you)
            userId == contactId -> _uiState.value.contactName
            else -> ServiceLocator.getString(R.string.common_contact)
        }
    }

    fun sendDirectMessage(text: String) {
        if (!guardContactNotDeleted()) return
        if (text.isBlank()) return
        viewModelScope.launch {
            when (val res = chatRepository.sendTextMessage(conversationId, text.trim(), recipientId = contactId)) {
                is Resource.Success -> {
                    val merged = mergeSortedMessages(_uiState.value.messages, res.data)
                    _uiState.value = _uiState.value.copy(
                        messages = merged,
                        isSending = false,
                        lastSentMessageId = res.data.id
                    )
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isSending = false,
                        errorMessage = res.message
                    )
                }
                else -> Unit
            }
        }
    }

    @JvmOverloads
    fun startVoiceRecording(
        initialState: AudioRecorderHelper.RecordingState = AudioRecorderHelper.RecordingState.RECORDING_LOCKED
    ): Boolean {
        if (!guardContactNotDeleted()) return false
        audioPlayerHelper.stopAudio()
        return audioRecorderHelper.startRecording(initialState)
    }

    fun pauseVoiceRecording() {
        audioRecorderHelper.pauseRecording()
    }

    fun resumeVoiceRecording() {
        if (!guardContactNotDeleted()) return
        audioPlayerHelper.stopAudio()
        audioRecorderHelper.resumeRecording()
    }

    fun toggleVoicePreviewPlayback() {
        audioPlayerHelper.stopAudio()
        audioRecorderHelper.togglePreviewPlayback()
    }

    fun pauseVoicePreviewPlayback() {
        audioRecorderHelper.pausePreviewPlayback()
    }

    fun seekVoicePreview(fraction: Float) {
        audioRecorderHelper.seekPreviewToFraction(fraction)
    }

    fun cycleVoicePreviewSpeed() {
        audioRecorderHelper.cyclePreviewSpeed()
    }

    fun hasActiveVoiceRecordingSession(): Boolean = audioRecorderHelper.hasActiveSession()

    fun lockVoiceRecording() {
        audioRecorderHelper.lockRecording()
    }

    fun getRecordingElapsedMs(): Long = audioRecorderHelper.getElapsedMs()

    fun cancelVoiceRecording() {
        audioRecorderHelper.stopRecording(discard = true)
    }

    fun finishAndSendVoiceRecording() {
        if (_uiState.value.isContactDeleted) {
            audioRecorderHelper.stopRecording(discard = true)
            _uiState.value = _uiState.value.copy(
                errorMessage = ServiceLocator.getString(R.string.chat_deleted_user_unavailable)
            )
            return
        }
        audioRecorderHelper.stopAndFinalize { result ->
            if (result == null) {
                _uiState.value = _uiState.value.copy(
                    errorMessage = ServiceLocator.getString(R.string.chat_voice_too_short)
                )
                return@stopAndFinalize
            }
            val audioFile = result.file
            val sendDuration = result.durationSeconds.coerceAtLeast(1)
            val ext = audioFile.extension.ifBlank { "aac" }

            // Cache permanently in offline media directory before sending
            val persistentAudio = com.msi.openchat.data.local.OfflineMediaManager.saveMediaLocally(
                ServiceLocator.context,
                audioFile,
                "${System.currentTimeMillis()}_voice.$ext"
            )
            audioFile.delete()

            _uiState.value = _uiState.value.copy(isSending = true)
            viewModelScope.launch {
                when (val res = chatRepository.sendVoiceMessage(conversationId, persistentAudio, sendDuration)) {
                    is Resource.Success -> {
                        val messageWithLocal = res.data.copy(localFilePath = persistentAudio.absolutePath)
                        ServiceLocator.messageDao.updateLocalFilePath(res.data.id, persistentAudio.absolutePath)
                        _uiState.value = _uiState.value.copy(
                            messages = mergeSortedMessages(_uiState.value.messages, messageWithLocal),
                            isSending = false,
                            lastSentMessageId = res.data.id
                        )
                    }
                    is Resource.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isSending = false,
                            errorMessage = res.message
                        )
                    }
                    else -> Unit
                }
            }
        }
    }

    fun playVoiceMessage(message: Message) {
        if (audioRecorderHelper.isPreviewPlaying.value) {
            audioRecorderHelper.pausePreviewPlayback()
        }
        if (_uiState.value.currentlyPlayingMessageId == message.id) {
            audioPlayerHelper.stopAudio()
            return
        }

        val localPath = message.localFilePath
        if (!localPath.isNullOrBlank()) {
            if (localPath.startsWith("content://")) {
                val uri = Uri.parse(localPath)
                if (com.msi.openchat.core.media.PersistableUriManager.isUriAccessible(ServiceLocator.context, uri)) {
                    audioPlayerHelper.playAudio(message.id, localPath)
                    return
                } else {
                    _uiState.value = _uiState.value.copy(errorMessage = ServiceLocator.getString(R.string.chat_audio_inaccessible))
                    return
                }
            } else {
                val localFile = File(localPath)
                if (localFile.exists() && localFile.length() > 0) {
                    audioPlayerHelper.playAudio(message.id, localFile.absolutePath)
                    return
                }
            }
        }

        // Cache lookup: check if audio is already cached locally
        val cached = com.msi.openchat.core.media.MediaDownloadManager.getCachedFile(
            context = ServiceLocator.context,
            messageId = message.id,
            remoteUrl = message.mediaUrl,
            type = "audio",
            originalName = message.content
        )
        if (cached != null && cached.exists() && cached.length() > 0) {
            audioPlayerHelper.playAudio(message.id, cached.absolutePath)
            return
        }

        val storagePath = message.mediaUrl ?: return
        viewModelScope.launch {
            // Download to cache first, then play strictly from cache
            val downloadRes = com.msi.openchat.core.media.MediaDownloadManager.downloadToCache(
                context = ServiceLocator.context,
                messageId = message.id,
                remoteUrl = storagePath,
                type = "audio",
                originalName = message.content
            )
            val downloadedFile = downloadRes.getOrNull()
            if (downloadedFile != null && downloadedFile.exists()) {
                audioPlayerHelper.playAudio(message.id, downloadedFile.absolutePath)
            } else if (storagePath.startsWith("data:") || storagePath.startsWith("http://") || storagePath.startsWith("https://")) {
                audioPlayerHelper.playAudio(message.id, storagePath)
            } else {
                when (val res = chatRepository.getAudioPlayableUrl(storagePath)) {
                    is Resource.Success -> {
                        audioPlayerHelper.playAudio(message.id, res.data)
                    }
                    is Resource.Error -> {
                        _uiState.value = _uiState.value.copy(errorMessage = res.message)
                    }
                    else -> Unit
                }
            }
        }
    }

    fun sendImageUri(context: Context, uri: Uri) {
        if (!guardContactNotDeleted()) return
        _uiState.value = _uiState.value.copy(isUploadingMedia = true)
        viewModelScope.launch {
            try {
                val meta = com.msi.openchat.core.media.PersistableUriManager.extractMetadata(context, uri)
                when (val res = chatRepository.sendMediaFromUri(
                    context = context,
                    conversationId = conversationId,
                    uri = uri,
                    fileName = meta.displayName,
                    mimeType = meta.mimeType.ifBlank { "image/jpeg" },
                    type = "image",
                    fileSize = meta.size
                )) {
                    is Resource.Success -> {
                        _uiState.value = _uiState.value.copy(
                            messages = mergeSortedMessages(_uiState.value.messages, res.data),
                            isUploadingMedia = false
                        )
                    }
                    is Resource.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isUploadingMedia = false,
                            errorMessage = res.message
                        )
                    }
                    else -> {
                        _uiState.value = _uiState.value.copy(isUploadingMedia = false)
                    }
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isUploadingMedia = false,
                    errorMessage = e.message ?: ServiceLocator.getString(R.string.chat_upload_image_failed)
                )
            }
        }
    }

    fun sendVideoUri(context: Context, uri: Uri) {
        if (!guardContactNotDeleted()) return
        val meta = com.msi.openchat.core.media.PersistableUriManager.extractMetadata(context, uri)
        val maxVideoSize = 100 * 1024 * 1024L // 100 MB limit
        if (meta.size > maxVideoSize) {
            val sizeMb = meta.size / (1024.0 * 1024.0)
            _uiState.value = _uiState.value.copy(
                errorMessage = ServiceLocator.getString(R.string.chat_video_size_limit, sizeMb)
            )
            return
        }

        _uiState.value = _uiState.value.copy(isUploadingMedia = true)
        viewModelScope.launch {
            try {
                when (val res = chatRepository.sendMediaFromUri(
                    context = context,
                    conversationId = conversationId,
                    uri = uri,
                    fileName = meta.displayName,
                    mimeType = meta.mimeType.ifBlank { "video/mp4" },
                    type = "video",
                    fileSize = meta.size,
                    durationSeconds = meta.durationSeconds
                )) {
                    is Resource.Success -> {
                        _uiState.value = _uiState.value.copy(
                            messages = mergeSortedMessages(_uiState.value.messages, res.data),
                            isUploadingMedia = false
                        )
                    }
                    is Resource.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isUploadingMedia = false,
                            errorMessage = res.message
                        )
                    }
                    else -> {
                        _uiState.value = _uiState.value.copy(isUploadingMedia = false)
                    }
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isUploadingMedia = false,
                    errorMessage = e.message ?: ServiceLocator.getString(R.string.chat_upload_video_failed)
                )
            }
        }
    }

    fun sendAudioUri(context: Context, uri: Uri) {
        if (!guardContactNotDeleted()) return
        val meta = com.msi.openchat.core.media.PersistableUriManager.extractMetadata(context, uri)
        _uiState.value = _uiState.value.copy(isUploadingMedia = true)
        viewModelScope.launch {
            try {
                when (val res = chatRepository.sendMediaFromUri(
                    context = context,
                    conversationId = conversationId,
                    uri = uri,
                    fileName = meta.displayName,
                    mimeType = meta.mimeType.ifBlank { "audio/mpeg" },
                    type = "audio",
                    fileSize = meta.size,
                    durationSeconds = meta.durationSeconds
                )) {
                    is Resource.Success -> {
                        _uiState.value = _uiState.value.copy(
                            messages = mergeSortedMessages(_uiState.value.messages, res.data),
                            isUploadingMedia = false
                        )
                    }
                    is Resource.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isUploadingMedia = false,
                            errorMessage = res.message
                        )
                    }
                    else -> {
                        _uiState.value = _uiState.value.copy(isUploadingMedia = false)
                    }
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isUploadingMedia = false,
                    errorMessage = e.message ?: ServiceLocator.getString(R.string.chat_upload_audio_failed)
                )
            }
        }
    }

    fun sendFileUri(context: Context, uri: Uri) {
        if (!guardContactNotDeleted()) return
        val meta = com.msi.openchat.core.media.PersistableUriManager.extractMetadata(context, uri)
        _uiState.value = _uiState.value.copy(isUploadingMedia = true)
        viewModelScope.launch {
            try {
                when (val res = chatRepository.sendMediaFromUri(
                    context = context,
                    conversationId = conversationId,
                    uri = uri,
                    fileName = meta.displayName,
                    mimeType = meta.mimeType.ifBlank { "application/octet-stream" },
                    type = "file",
                    fileSize = meta.size
                )) {
                    is Resource.Success -> {
                        _uiState.value = _uiState.value.copy(
                            messages = mergeSortedMessages(_uiState.value.messages, res.data),
                            isUploadingMedia = false
                        )
                    }
                    is Resource.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isUploadingMedia = false,
                            errorMessage = res.message
                        )
                    }
                    else -> {
                        _uiState.value = _uiState.value.copy(isUploadingMedia = false)
                    }
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isUploadingMedia = false,
                    errorMessage = e.message ?: ServiceLocator.getString(R.string.chat_upload_file_failed)
                )
            }
        }
    }

    fun sendImage(context: Context, uri: Uri) {
        sendImageUri(context, uri)
    }

    fun sendVideo(context: Context, uri: Uri) {
        sendVideoUri(context, uri)
    }

    fun sendFile(context: Context, uri: Uri) {
        sendFileUri(context, uri)
    }

    fun resolveMediaUrl(mediaUrl: String, onResolved: (String) -> Unit) {
        val matchingMessage = _uiState.value.messages.firstOrNull { it.mediaUrl == mediaUrl || it.id == mediaUrl }
        val localPath = matchingMessage?.localFilePath
        if (!localPath.isNullOrBlank()) {
            if (localPath.startsWith("content://")) {
                val uri = Uri.parse(localPath)
                if (com.msi.openchat.core.media.PersistableUriManager.isUriAccessible(ServiceLocator.context, uri)) {
                    onResolved(localPath)
                    return
                }
            } else {
                val localFile = File(localPath)
                if (localFile.exists() && localFile.length() > 0) {
                    onResolved("file://${localFile.absolutePath}")
                    return
                }
            }
        }

        if (mediaUrl.startsWith("file://") || mediaUrl.startsWith("content://")) {
            onResolved(mediaUrl)
            return
        }

        if (mediaUrl.startsWith("data:") || mediaUrl.startsWith("http://") || mediaUrl.startsWith("https://")) {
            onResolved(mediaUrl)
            return
        }

        viewModelScope.launch {
            when (val res = chatRepository.getMediaPlayableUrl(mediaUrl)) {
                is Resource.Success -> {
                    onResolved(res.data)
                }
                else -> Unit
            }
        }
    }

    fun generateSmartReplies() {
        if (!guardContactNotDeleted()) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isGeneratingSmartReplies = true,
                smartReplies = emptyList()
            )
            try {
                val currentUid = sessionManager.getUserId()
                val recent = _uiState.value.messages
                    .filter { it.type == "text" && !it.content.isNullOrBlank() }
                    .takeLast(10)
                    .map { msg ->
                        val speaker = if (msg.senderId == currentUid) "Me" else _uiState.value.contactName
                        "$speaker: ${msg.content.orEmpty()}"
                    }
                val suggestions = ServiceLocator.openChatAiRepository.generateSmartReplies(
                    recentMessages = recent,
                    contactName = _uiState.value.contactName
                )
                _uiState.value = _uiState.value.copy(
                    smartReplies = suggestions,
                    isGeneratingSmartReplies = false
                )
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                android.util.Log.e("ChatViewModel", "Smart replies timed out", e)
                _uiState.value = _uiState.value.copy(
                    isGeneratingSmartReplies = false,
                    errorMessage = "Smart reply generation timed out after 60 seconds."
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("ChatViewModel", "Smart replies failed", e)
                _uiState.value = _uiState.value.copy(
                    isGeneratingSmartReplies = false,
                    errorMessage = e.localizedMessage ?: "Failed to generate smart replies."
                )
            }
        }
    }

    fun dismissSmartReplies() {
        _uiState.value = _uiState.value.copy(
            smartReplies = emptyList(),
            isGeneratingSmartReplies = false
        )
    }

    fun summarizeConversation() {
        if (!guardContactNotDeleted()) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSummarizingChat = true, chatSummary = null)
            try {
                val currentUid = sessionManager.getUserId()
                val recent = _uiState.value.messages
                    .filter { it.type == "text" && !it.content.isNullOrBlank() }
                    .takeLast(30)
                    .map { msg ->
                        val speaker = if (msg.senderId == currentUid) "Me" else _uiState.value.contactName
                        "$speaker: ${msg.content.orEmpty()}"
                    }
                val summary = ServiceLocator.openChatAiRepository.summarizeConversation(
                    recentMessages = recent,
                    contactName = _uiState.value.contactName
                )
                _uiState.value = _uiState.value.copy(
                    isSummarizingChat = false,
                    chatSummary = summary
                )
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                android.util.Log.e("ChatViewModel", "Summary timed out", e)
                _uiState.value = _uiState.value.copy(
                    isSummarizingChat = false,
                    errorMessage = "Conversation summary timed out after 60 seconds."
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("ChatViewModel", "Summary failed", e)
                _uiState.value = _uiState.value.copy(
                    isSummarizingChat = false,
                    errorMessage = e.localizedMessage ?: "Failed to summarize conversation."
                )
            }
        }
    }

    fun clearChatSummary() {
        _uiState.value = _uiState.value.copy(chatSummary = null)
    }

    fun polishDraft(draftText: String) {
        if (!guardContactNotDeleted()) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isPolishingDraft = true, polishedDraftResult = null)
            try {
                val polished = ServiceLocator.openChatAiRepository.polishDraft(draftText)
                _uiState.value = _uiState.value.copy(
                    isPolishingDraft = false,
                    polishedDraftResult = polished
                )
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                android.util.Log.e("ChatViewModel", "Draft polish timed out", e)
                _uiState.value = _uiState.value.copy(
                    isPolishingDraft = false,
                    errorMessage = "Draft rewrite timed out after 60 seconds."
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("ChatViewModel", "Draft polish failed", e)
                _uiState.value = _uiState.value.copy(
                    isPolishingDraft = false,
                    errorMessage = e.localizedMessage ?: "Failed to polish draft."
                )
            }
        }
    }

    fun clearConversation() {
        if (_uiState.value.isClearing) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isClearing = true)
            when (val res = chatRepository.clearConversationForCurrentUser(conversationId, contactId)) {
                is Resource.Success -> {
                    _uiState.value = _uiState.value.copy(
                        isClearing = false,
                        messages = emptyList(),
                        smartReplies = emptyList(),
                        successMessage = ServiceLocator.getString(R.string.chat_toast_cleared)
                    )
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isClearing = false,
                        errorMessage = res.message
                    )
                }
                else -> {
                    _uiState.value = _uiState.value.copy(isClearing = false)
                }
            }
        }
    }

    fun deleteConversation() {
        if (_uiState.value.isClearing) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isClearing = true)
            when (val res = chatRepository.deleteConversationForCurrentUser(conversationId, contactId)) {
                is Resource.Success -> {
                    _uiState.value = _uiState.value.copy(
                        isClearing = false,
                        messages = emptyList(),
                        smartReplies = emptyList(),
                        isConversationDeleted = true,
                        successMessage = ServiceLocator.getString(R.string.home_conversations_deleted)
                    )
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isClearing = false,
                        errorMessage = res.message
                    )
                }
                else -> {
                    _uiState.value = _uiState.value.copy(isClearing = false)
                }
            }
        }
    }

    fun clearSuccessMessage() {
        _uiState.value = _uiState.value.copy(successMessage = null)
    }

    fun clearPolishedDraft() {
        _uiState.value = _uiState.value.copy(polishedDraftResult = null)
    }

    fun clearErrorMessage() {
        _uiState.value = _uiState.value.copy(errorMessage = null)
    }

    private fun observeDisappearingTimer() {
        val ctx = ServiceLocator.contextOrNull()
        if (ctx != null) {
            val localTimer = com.msi.openchat.core.privacy.DisappearingMessagesManager.getTimerSeconds(ctx, conversationId)
            _uiState.value = _uiState.value.copy(disappearingTimerSeconds = localTimer)
        }
        val uid = sessionManager.getUserId()?.takeIf { it.isNotBlank() } ?: return
        if (contactId.isBlank() || contactId == conversationId) return
        try {
            val ref = com.msi.openchat.data.remote.firebase.FirebaseManager.getConversationsRef()
                .child(uid)
                .child(contactId)
                .child("disappearing_timer_seconds")
            val listener = object : com.google.firebase.database.ValueEventListener {
                override fun onDataChange(snapshot: com.google.firebase.database.DataSnapshot) {
                    val raw = (snapshot.value as? Number)?.toLong() ?: 0L
                    val normalized = com.msi.openchat.core.privacy.DisappearingMessagesManager.normalizeTimerSeconds(raw)
                    ServiceLocator.contextOrNull()?.let { c ->
                        com.msi.openchat.core.privacy.DisappearingMessagesManager.setTimerSecondsLocal(c, conversationId, normalized)
                    }
                    _uiState.value = _uiState.value.copy(disappearingTimerSeconds = normalized)
                }

                override fun onCancelled(error: com.google.firebase.database.DatabaseError) {}
            }
            disappearingTimerRef = ref
            disappearingTimerListener = listener
            ref.addValueEventListener(listener)
        } catch (_: Exception) {}
    }

    private fun startExpirySweepLoop() {
        expirySweepJob?.cancel()
        expirySweepJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            while (true) {
                sweepExpiredMessagesNow()
                delay(30_000L)
            }
        }
    }

    private suspend fun sweepExpiredMessagesNow() {
        val nowMs = System.currentTimeMillis()
        if (chatRepository.hasLocalStore()) {
            try {
                ServiceLocator.messageDao.deleteExpiredMessages(conversationId, nowMs)
            } catch (_: Exception) {}
        }
        val currentMessages = _uiState.value.messages
        val filtered = com.msi.openchat.core.privacy.DisappearingMessagesManager.filterActive(currentMessages, nowMs)
        if (filtered.size != currentMessages.size) {
            _uiState.value = _uiState.value.copy(messages = filtered)
        }
    }

    fun setDisappearingTimer(seconds: Long) {
        val normalized = com.msi.openchat.core.privacy.DisappearingMessagesManager.normalizeTimerSeconds(seconds)
        val ctx = ServiceLocator.contextOrNull()
        if (ctx != null) {
            com.msi.openchat.core.privacy.DisappearingMessagesManager.setTimerSecondsLocal(ctx, conversationId, normalized)
        }
        _uiState.value = _uiState.value.copy(disappearingTimerSeconds = normalized)

        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val uid = sessionManager.getUserId()?.takeIf { it.isNotBlank() } ?: return@launch
            if (contactId.isNotBlank() && contactId != conversationId) {
                try {
                    val updates = mapOf<String, Any?>(
                        "/conversations/$uid/$contactId/disappearing_timer_seconds" to normalized,
                        "/conversations/$contactId/$uid/disappearing_timer_seconds" to normalized
                    )
                    com.msi.openchat.data.remote.firebase.FirebaseManager.getDatabase().reference.updateChildren(updates)
                } catch (_: Exception) {}
            }
            val noticeText = if (normalized > 0L && ctx != null) {
                val label = com.msi.openchat.core.privacy.DisappearingMessagesManager.formatDurationLabel(ctx, normalized)
                ctx.getString(R.string.disappearing_system_enabled, label)
            } else {
                ctx?.getString(R.string.disappearing_system_disabled) ?: "Disappearing messages turned off"
            }
            try {
                com.msi.openchat.core.backend.BackendManager.sendMessage(
                    conversationId = conversationId,
                    type = "system",
                    content = noticeText,
                    recipientId = contactId,
                    disappearingTimerSeconds = 0L
                )
            } catch (_: Exception) {}
            val toastText = if (normalized > 0L && ctx != null) {
                val label = com.msi.openchat.core.privacy.DisappearingMessagesManager.formatDurationLabel(ctx, normalized)
                ctx.getString(R.string.disappearing_toast_enabled, label)
            } else {
                ctx?.getString(R.string.disappearing_toast_disabled) ?: "Disappearing messages turned off"
            }
            _uiState.value = _uiState.value.copy(successMessage = toastText)
        }
    }

    override fun onCleared() {
        com.msi.openchat.core.common.ActiveChatTracker.clearActiveConversation(conversationId)
        markReadJob?.cancel()
        contactTypingTimeoutJob?.cancel()
        typingStopJob?.cancel()
        expirySweepJob?.cancel()
        callEventsJob?.cancel()
        val ref = disappearingTimerRef
        val listener = disappearingTimerListener
        if (ref != null && listener != null) {
            try { ref.removeEventListener(listener) } catch (_: Exception) {}
        }
        disappearingTimerRef = null
        disappearingTimerListener = null
        val currentUid = sessionManager.getUserId()
        if (!currentUid.isNullOrBlank()) {
            chatRepository.setTypingStatus(conversationId, false)
        }
        audioPlayerHelper.stopAudio()
    }
}
