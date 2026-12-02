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
    val recordingDurationSeconds: Int = 0,
    val currentlyPlayingMessageId: String? = null,
    val playbackProgress: Float = 0f,
    val networkStatus: NetworkStatus = NetworkStatus(),
    val smartReplies: List<String> = emptyList(),
    val isGeneratingSmartReplies: Boolean = false,
    val isSummarizingChat: Boolean = false,
    val chatSummary: String? = null,
    val isPolishingDraft: Boolean = false,
    val polishedDraftResult: String? = null,
    val isClearing: Boolean = false,
    val isConversationDeleted: Boolean = false,
    val successMessage: String? = null
) {
    val isContactDeleted: Boolean
        get() = contactProfile?.isDeleted == true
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
            messages = initialCachedMessages
        )
    )
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    init {
        observeContactProfile()
        refreshContactProfile()
        observeLocalMessages()
        loadMessages()
        markMessagesAsRead()
        observeRealtimeMessages()
        observeTypingIndicators()
        observeAudioState()
        observeNetwork()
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
                val currentUid = sessionManager.getUserId()
                val hasUnreadIncoming = localList.any {
                    it.senderId != currentUid && it.status != com.msi.openchat.core.common.MessageStatusUtils.STATUS_READ
                }
                _uiState.value = _uiState.value.copy(
                    messages = localList,
                    isLoading = false
                )
                if (hasUnreadIncoming) {
                    if (isChatForeground) {
                        markMessagesAsRead()
                    } else if (localList.any {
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

    private fun observeNetwork() {
        viewModelScope.launch {
            networkMonitor.status.collect { status ->
                _uiState.value = _uiState.value.copy(networkStatus = status)
            }
        }
    }

    private fun applyContactProfile(profile: Profile) {
        if (profile.isDeleted) {
            typingStopJob?.cancel()
            if (audioRecorderHelper.isRecording.value) {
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
                            messages = res.data,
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
            audioRecorderHelper.recordingDurationSeconds.collect { sec ->
                _uiState.value = _uiState.value.copy(recordingDurationSeconds = sec)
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

        _uiState.value = _uiState.value.copy(inputText = "", isSending = true)
        viewModelScope.launch {
            when (val res = chatRepository.sendTextMessage(conversationId, text, recipientId = contactId)) {
                is Resource.Success -> {
                    val merged = mergeSortedMessages(_uiState.value.messages, res.data)
                    _uiState.value = _uiState.value.copy(
                        messages = merged,
                        isSending = false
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

    fun sendDirectMessage(text: String) {
        if (!guardContactNotDeleted()) return
        if (text.isBlank()) return
        viewModelScope.launch {
            when (val res = chatRepository.sendTextMessage(conversationId, text.trim(), recipientId = contactId)) {
                is Resource.Success -> {
                    val merged = mergeSortedMessages(_uiState.value.messages, res.data)
                    _uiState.value = _uiState.value.copy(
                        messages = merged,
                        isSending = false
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

    fun startVoiceRecording() {
        if (!guardContactNotDeleted()) return
        audioRecorderHelper.startRecording()
    }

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
        val duration = _uiState.value.recordingDurationSeconds
        val audioFile = audioRecorderHelper.stopRecording(discard = false) ?: return

        if (duration < 1) {
            audioFile.delete()
            return
        }

        // Cache permanently in offline media directory before sending
        val persistentAudio = com.msi.openchat.data.local.OfflineMediaManager.saveMediaLocally(
            ServiceLocator.context,
            audioFile,
            "${System.currentTimeMillis()}_voice.m4a"
        )
        audioFile.delete()

        _uiState.value = _uiState.value.copy(isSending = true)
        viewModelScope.launch {
            when (val res = chatRepository.sendVoiceMessage(conversationId, persistentAudio, duration)) {
                is Resource.Success -> {
                    val messageWithLocal = res.data.copy(localFilePath = persistentAudio.absolutePath)
                    ServiceLocator.messageDao.updateLocalFilePath(res.data.id, persistentAudio.absolutePath)
                    _uiState.value = _uiState.value.copy(
                        messages = mergeSortedMessages(_uiState.value.messages, messageWithLocal),
                        isSending = false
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

    fun playVoiceMessage(message: Message) {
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

    override fun onCleared() {
        super.onCleared()
        com.msi.openchat.core.common.ActiveChatTracker.clearActiveConversation(conversationId)
        markReadJob?.cancel()
        contactTypingTimeoutJob?.cancel()
        typingStopJob?.cancel()
        val currentUid = sessionManager.getUserId()
        if (!currentUid.isNullOrBlank()) {
            chatRepository.setTypingStatus(conversationId, false)
        }
        audioPlayerHelper.stopAudio()
    }
}
