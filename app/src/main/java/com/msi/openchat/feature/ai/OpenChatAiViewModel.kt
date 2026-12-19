package com.msi.openchat.feature.ai

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.msi.openchat.core.ai.AiChatSessionSummary
import com.msi.openchat.core.ai.OpenChatAiApiMessage
import com.msi.openchat.core.ai.OpenChatAiRepository
import com.msi.openchat.core.ai.OpenChatAiStreamEvent
import com.msi.openchat.core.ai.PreFlightSearchResult
import com.msi.openchat.core.ai.SelectableModelsResult
import com.msi.openchat.core.ai.request.AIResponse
import com.msi.openchat.core.ai.security.AIErrorManager
import com.msi.openchat.core.ai.tools.AIToolCall
import com.msi.openchat.core.ai.tools.AIToolResult
import com.msi.openchat.core.di.ServiceLocator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.UUID

private const val TAG = "OpenChatAiVM"
private const val STREAM_TIMEOUT_MS = 60_000L

sealed interface OpenChatAiUiState {
    data object Idle : OpenChatAiUiState
    data object Loading : OpenChatAiUiState
    data class Streaming(val text: String) : OpenChatAiUiState
    data class Success(val text: String) : OpenChatAiUiState
    data class Error(val message: String) : OpenChatAiUiState
}

enum class DeepSeekModelOption(val modelId: String) {
    CHAT(OpenChatAiRepository.MODEL_DEEPSEEK_CHAT),
    REASONER(OpenChatAiRepository.MODEL_DEEPSEEK_R1)
}

data class OpenChatAiMessage @JvmOverloads constructor(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val modelOption: DeepSeekModelOption = DeepSeekModelOption.CHAT,
    val isStreaming: Boolean = false,
    val resolvedAgentLabel: String? = null,
    val actionButtonLabel: String? = null,
    val actionTargetSection: String? = null,
    val activityStage: com.msi.openchat.core.web.AIWebIntegration.AIActivityStage =
        com.msi.openchat.core.web.AIWebIntegration.AIActivityStage.IDLE,
    val activityDetail: String? = null,
    val searchPreviewSources: List<com.msi.openchat.core.web.WebSearchManager.SearchSourceItem> = emptyList()
)

data class AiSessionExportFile(
    val sessionId: String,
    val title: String,
    val fileName: String,
    val content: String
)

data class OpenChatAiScreenState(
    val messages: List<OpenChatAiMessage> = emptyList(),
    val selectedModel: DeepSeekModelOption = DeepSeekModelOption.CHAT,
    val inferenceState: OpenChatAiUiState = OpenChatAiUiState.Idle,
    val lastFailedPrompt: String? = null,
    val activeRuntimeLabel: String? = null,
    val providerTitle: String = "Gemini",
    val modelShortName: String = "Auto",
    val isAgentActive: Boolean = true,
    val isGlobalAiEnabled: Boolean = false,
    val isWebSearchEnabled: Boolean = true,
    val selectableModelsResult: SelectableModelsResult? = null,
    val isModelsLoading: Boolean = false,
    val pendingConfirmationCall: AIToolCall? = null,
    val pendingConfirmationPrompt: String? = null,
    val activeSessionId: String? = null,
    val chatSessions: List<AiChatSessionSummary> = emptyList(),
    val selectedSessionIds: Set<String> = emptySet()
) {
    val isFastMode: Boolean
        get() = selectedModel == DeepSeekModelOption.REASONER

    val isHistorySelectionMode: Boolean
        get() = selectedSessionIds.isNotEmpty()
}

class OpenChatAiViewModel(
    private val aiRepository: OpenChatAiRepository = ServiceLocator.openChatAiRepository
) : ViewModel() {

    private var activeJob: Job? = null

    private val _screenState = MutableStateFlow(OpenChatAiScreenState())
    val screenState: StateFlow<OpenChatAiScreenState> = _screenState.asStateFlow()

    init {
        refreshRuntimeLabel()
        refreshChatSessions()
    }

    fun refreshRuntimeLabel() {
        viewModelScope.launch {
            val info = aiRepository.getActiveRuntimeInfo()
            applyRuntimeInfo(info)
        }
    }

    fun refreshChatSessions() {
        viewModelScope.launch {
            val sessions = aiRepository.getSavedChatSessions()
            val validIds = sessions.mapTo(HashSet(sessions.size)) { it.id }
            val filteredSelection = _screenState.value.selectedSessionIds.intersect(validIds)
            _screenState.value = _screenState.value.copy(
                chatSessions = sessions,
                selectedSessionIds = filteredSelection
            )
        }
    }

    private fun applyRuntimeInfo(info: com.msi.openchat.core.ai.ActiveRuntimeInfo) {
        val nextOption = if (info.isFastMode) DeepSeekModelOption.REASONER else DeepSeekModelOption.CHAT
        _screenState.value = _screenState.value.copy(
            selectedModel = nextOption,
            activeRuntimeLabel = info.displaySummary,
            providerTitle = info.providerShortName,
            modelShortName = info.modelShortName,
            isAgentActive = info.isReady,
            isGlobalAiEnabled = info.globalAiEnabled,
            isWebSearchEnabled = info.externalSearchEnabled
        )
    }

    fun toggleModel() {
        val nextFast = _screenState.value.selectedModel == DeepSeekModelOption.CHAT
        setFastMode(nextFast)
    }

    fun setFastMode(isFast: Boolean) {
        val nextOption = if (isFast) DeepSeekModelOption.REASONER else DeepSeekModelOption.CHAT
        _screenState.value = _screenState.value.copy(selectedModel = nextOption)
        viewModelScope.launch {
            val info = aiRepository.setExecutionModeFast(isFast)
            applyRuntimeInfo(info)
        }
    }

    fun setWebSearchEnabled(enabled: Boolean) {
        _screenState.value = _screenState.value.copy(isWebSearchEnabled = enabled)
        viewModelScope.launch {
            val info = aiRepository.setWebSearchEnabled(enabled)
            applyRuntimeInfo(info)
        }
    }

    fun setGlobalAiEnabled(enabled: Boolean) {
        _screenState.value = _screenState.value.copy(isGlobalAiEnabled = enabled)
        viewModelScope.launch {
            val info = aiRepository.setGlobalAiEnabled(enabled)
            applyRuntimeInfo(info)
        }
    }

    fun loadSelectableModels(forceRefresh: Boolean = false) {
        _screenState.value = _screenState.value.copy(isModelsLoading = true)
        viewModelScope.launch {
            try {
                val res = aiRepository.getSelectableModels(forceRefresh)
                _screenState.value = _screenState.value.copy(
                    selectableModelsResult = res,
                    isModelsLoading = false
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _screenState.value = _screenState.value.copy(isModelsLoading = false)
            }
        }
    }

    fun selectProviderModel(modelId: String?, autoSelectFree: Boolean) {
        viewModelScope.launch {
            val info = aiRepository.selectProviderModel(modelId, autoSelectFree)
            applyRuntimeInfo(info)
            val refreshed = aiRepository.getSelectableModels(forceRefresh = false)
            _screenState.value = _screenState.value.copy(selectableModelsResult = refreshed)
        }
    }

    fun clearError() {
        if (_screenState.value.inferenceState is OpenChatAiUiState.Error) {
            _screenState.value = _screenState.value.copy(
                inferenceState = OpenChatAiUiState.Idle,
                lastFailedPrompt = null
            )
        }
    }

    fun resetConversation() {
        val sessionToDelete = _screenState.value.activeSessionId
        startNewConversation()
        if (!sessionToDelete.isNullOrBlank()) {
            viewModelScope.launch {
                aiRepository.deleteChatSession(sessionToDelete)
                refreshChatSessions()
            }
        }
    }

    fun startNewConversation() {
        activeJob?.cancel()
        val prev = _screenState.value
        _screenState.value = OpenChatAiScreenState(
            selectedModel = prev.selectedModel,
            activeRuntimeLabel = prev.activeRuntimeLabel,
            providerTitle = prev.providerTitle,
            modelShortName = prev.modelShortName,
            isAgentActive = prev.isAgentActive,
            isGlobalAiEnabled = prev.isGlobalAiEnabled,
            isWebSearchEnabled = prev.isWebSearchEnabled,
            selectableModelsResult = prev.selectableModelsResult,
            activeSessionId = null,
            chatSessions = prev.chatSessions
        )
    }

    fun loadConversationSession(sessionId: String) {
        if (sessionId.isBlank()) return
        activeJob?.cancel()
        viewModelScope.launch {
            val records = aiRepository.getMessagesForChatSession(sessionId)
            val mapped = records.map { rec ->
                val opt = if (rec.modelOptionKey == DeepSeekModelOption.REASONER.name) {
                    DeepSeekModelOption.REASONER
                } else {
                    DeepSeekModelOption.CHAT
                }
                OpenChatAiMessage(
                    id = rec.id,
                    isUser = rec.isUser,
                    text = rec.content,
                    modelOption = opt,
                    isStreaming = false,
                    resolvedAgentLabel = rec.resolvedAgentLabel
                )
            }
            _screenState.value = _screenState.value.copy(
                messages = mapped,
                activeSessionId = sessionId,
                inferenceState = OpenChatAiUiState.Idle,
                lastFailedPrompt = null,
                pendingConfirmationCall = null,
                pendingConfirmationPrompt = null
            )
        }
    }

    fun deleteConversationSession(sessionId: String) {
        if (sessionId.isBlank()) return
        if (_screenState.value.activeSessionId == sessionId) {
            startNewConversation()
        }
        val remainingSel = _screenState.value.selectedSessionIds - sessionId
        _screenState.value = _screenState.value.copy(selectedSessionIds = remainingSel)
        viewModelScope.launch {
            aiRepository.deleteChatSession(sessionId)
            refreshChatSessions()
        }
    }

    fun enterSessionSelection(sessionId: String) {
        if (sessionId.isBlank()) return
        val updated = _screenState.value.selectedSessionIds + sessionId
        _screenState.value = _screenState.value.copy(selectedSessionIds = updated)
    }

    fun toggleSessionSelection(sessionId: String) {
        if (sessionId.isBlank()) return
        val current = _screenState.value.selectedSessionIds
        val updated = if (sessionId in current) current - sessionId else current + sessionId
        _screenState.value = _screenState.value.copy(selectedSessionIds = updated)
    }

    fun clearSessionSelection() {
        if (_screenState.value.selectedSessionIds.isNotEmpty()) {
            _screenState.value = _screenState.value.copy(selectedSessionIds = emptySet())
        }
    }

    fun deleteSelectedSessions(): Int {
        val ids = _screenState.value.selectedSessionIds.toList()
        if (ids.isEmpty()) return 0
        if (_screenState.value.activeSessionId in ids) {
            startNewConversation()
        }
        _screenState.value = _screenState.value.copy(selectedSessionIds = emptySet())
        viewModelScope.launch {
            aiRepository.deleteChatSessions(ids)
            refreshChatSessions()
        }
        return ids.size
    }

    suspend fun buildSessionExports(sessionIds: Set<String> = _screenState.value.selectedSessionIds): List<AiSessionExportFile> =
        withContext(Dispatchers.IO) {
            if (sessionIds.isEmpty()) return@withContext emptyList()
            val sessionsById = _screenState.value.chatSessions.associateBy { it.id }
            val dateFmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
            val stampFmt = java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.US)
            val usedNames = HashSet<String>()

            sessionIds.mapNotNull { id ->
                val summary = sessionsById[id]
                val records = aiRepository.getMessagesForChatSession(id)
                if (summary == null && records.isEmpty()) return@mapNotNull null

                val title = summary?.title?.takeIf { it.isNotBlank() } ?: "OpenChat AI"
                val updatedMs = summary?.updatedAtMs ?: records.lastOrNull()?.createdAtMs ?: System.currentTimeMillis()
                val headerDate = dateFmt.format(java.util.Date(updatedMs))

                val body = buildString {
                    append("# ").append(title).append('\n')
                    append("Updated: ").append(headerDate).append("\n\n")
                    records.forEach { rec ->
                        val speaker = if (rec.isUser) {
                            "You"
                        } else {
                            val label = OpenChatAiMessageAdapter.extractMainModelName(rec.resolvedAgentLabel)
                            "Assistant ($label)"
                        }
                        append("[").append(speaker).append("]\n")
                        append(rec.content.trim()).append("\n\n")
                    }
                }.trimEnd()

                val safeSlug = title.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_')
                    .take(40)
                    .ifBlank { "OpenChat_AI_${stampFmt.format(java.util.Date(updatedMs))}" }
                var candidate = "$safeSlug.txt"
                var suffix = 2
                while (!usedNames.add(candidate.lowercase(java.util.Locale.US))) {
                    candidate = "${safeSlug}_$suffix.txt"
                    suffix++
                }
                AiSessionExportFile(
                    sessionId = id,
                    title = title,
                    fileName = candidate,
                    content = body
                )
            }
        }

    fun dismissPendingConfirmation() {
        _screenState.value = _screenState.value.copy(
            pendingConfirmationCall = null,
            pendingConfirmationPrompt = null
        )
    }

    fun confirmPendingToolAction() {
        val call = _screenState.value.pendingConfirmationCall ?: return
        val sessionId = _screenState.value.activeSessionId ?: UUID.randomUUID().toString()
        _screenState.value = _screenState.value.copy(
            pendingConfirmationCall = null,
            pendingConfirmationPrompt = null,
            inferenceState = OpenChatAiUiState.Loading,
            activeSessionId = sessionId
        )
        viewModelScope.launch {
            try {
                val res = aiRepository.confirmPendingTool(call)
                val summary = if (res.status == AIToolResult.Status.SUCCESS) {
                    res.message.ifBlank { "Action completed." }
                } else {
                    res.message.ifBlank { "Action could not be completed." }
                }
                val confirmMsg = OpenChatAiMessage(
                    isUser = false,
                    text = summary,
                    modelOption = _screenState.value.selectedModel,
                    resolvedAgentLabel = _screenState.value.activeRuntimeLabel
                )
                _screenState.value = _screenState.value.copy(
                    messages = _screenState.value.messages + confirmMsg,
                    inferenceState = OpenChatAiUiState.Success(summary)
                )
                aiRepository.saveChatMessage(
                    sessionId = sessionId,
                    messageId = confirmMsg.id,
                    isUser = false,
                    content = summary,
                    modelOptionKey = confirmMsg.modelOption.name,
                    resolvedAgentLabel = confirmMsg.resolvedAgentLabel
                )
                refreshChatSessions()
            } catch (e: Exception) {
                _screenState.value = _screenState.value.copy(
                    inferenceState = OpenChatAiUiState.Error(
                        e.localizedMessage ?: "Failed running confirmed AI action."
                    )
                )
            }
        }
    }

    fun regenerateResponse(aiMessageId: String) {
        val currentMessages = _screenState.value.messages
        val aiIndex = currentMessages.indexOfFirst { it.id == aiMessageId && !it.isUser }
        if (aiIndex <= 0) return

        val userIndex = (aiIndex - 1 downTo 0).firstOrNull { currentMessages[it].isUser } ?: return
        val promptText = currentMessages[userIndex].text.trim()
        if (promptText.isBlank()) return

        activeJob?.cancel()
        val selectedModel = _screenState.value.selectedModel
        val currentRuntimeLabel = _screenState.value.activeRuntimeLabel
        val priorHistory = currentMessages
            .take(userIndex)
            .filter { !it.isStreaming && it.text.isNotBlank() }
            .map { msg ->
                OpenChatAiApiMessage(
                    role = if (msg.isUser) "user" else "assistant",
                    content = msg.text
                )
            }

        val placeholderMsg = OpenChatAiMessage(
            id = aiMessageId,
            isUser = false,
            text = "",
            modelOption = selectedModel,
            isStreaming = true,
            resolvedAgentLabel = currentRuntimeLabel,
            activityStage = com.msi.openchat.core.web.AIWebIntegration.AIActivityStage.THINKING
        )
        val sessionId = _screenState.value.activeSessionId ?: UUID.randomUUID().toString()
        val prefixWithoutOldReply = currentMessages.take(userIndex + 1)

        _screenState.value = _screenState.value.copy(
            messages = prefixWithoutOldReply + placeholderMsg,
            inferenceState = OpenChatAiUiState.Loading,
            lastFailedPrompt = null,
            pendingConfirmationCall = null,
            pendingConfirmationPrompt = null,
            activeSessionId = sessionId
        )

        activeJob = viewModelScope.launch {
            executeAssistantGeneration(
                sessionId = sessionId,
                assistantMsgId = aiMessageId,
                promptText = promptText,
                selectedModel = selectedModel,
                priorHistory = priorHistory,
                userTimestamp = System.currentTimeMillis(),
                persistUserPrompt = false
            )
        }
    }

    fun sendPrompt(rawPrompt: String) {
        val promptText = rawPrompt.trim()
        if (promptText.isBlank()) return

        activeJob?.cancel()
        val selectedModel = _screenState.value.selectedModel
        val currentRuntimeLabel = _screenState.value.activeRuntimeLabel
        val priorHistory = _screenState.value.messages
            .filter { !it.isStreaming && it.text.isNotBlank() }
            .map { msg ->
                OpenChatAiApiMessage(
                    role = if (msg.isUser) "user" else "assistant",
                    content = msg.text
                )
            }

        val userMsg = OpenChatAiMessage(
            isUser = true,
            text = promptText,
            modelOption = selectedModel
        )
        val assistantMsgId = UUID.randomUUID().toString()
        val placeholderAssistantMsg = OpenChatAiMessage(
            id = assistantMsgId,
            isUser = false,
            text = "",
            modelOption = selectedModel,
            isStreaming = true,
            resolvedAgentLabel = currentRuntimeLabel,
            activityStage = com.msi.openchat.core.web.AIWebIntegration.AIActivityStage.THINKING
        )
        val sessionId = _screenState.value.activeSessionId ?: UUID.randomUUID().toString()

        _screenState.value = _screenState.value.copy(
            messages = _screenState.value.messages + userMsg + placeholderAssistantMsg,
            inferenceState = OpenChatAiUiState.Loading,
            lastFailedPrompt = null,
            pendingConfirmationCall = null,
            pendingConfirmationPrompt = null,
            activeSessionId = sessionId
        )

        activeJob = viewModelScope.launch {
            executeAssistantGeneration(
                sessionId = sessionId,
                assistantMsgId = assistantMsgId,
                promptText = promptText,
                selectedModel = selectedModel,
                priorHistory = priorHistory,
                userTimestamp = System.currentTimeMillis(),
                persistUserPrompt = true,
                userMessageId = userMsg.id
            )
        }
    }

    private suspend fun executeAssistantGeneration(
        sessionId: String,
        assistantMsgId: String,
        promptText: String,
        selectedModel: DeepSeekModelOption,
        priorHistory: List<OpenChatAiApiMessage>,
        userTimestamp: Long,
        persistUserPrompt: Boolean,
        userMessageId: String = ""
    ) {
        if (persistUserPrompt && userMessageId.isNotBlank()) {
            aiRepository.saveChatMessage(
                sessionId = sessionId,
                messageId = userMessageId,
                isUser = true,
                content = promptText,
                modelOptionKey = selectedModel.name,
                timestampMs = userTimestamp
            )
            val sessionsAfterUser = aiRepository.getSavedChatSessions()
            _screenState.value = _screenState.value.copy(chatSessions = sessionsAfterUser)
        }

        val accumulated = StringBuilder()
        try {
            val requestHistory = priorHistory + OpenChatAiApiMessage(
                role = "user",
                content = promptText
            )

            val searchDecision = withContext(Dispatchers.IO) {
                aiRepository.prepareSearchGrounding(promptText, selectedModel.modelId) { stage, detail, previews ->
                    updateAssistantActivity(assistantMsgId, stage, detail, previews)
                }
            }
            if (searchDecision is PreFlightSearchResult.Unavailable) {
                val activeLabel = _screenState.value.activeRuntimeLabel
                updateAssistantMessage(
                    id = assistantMsgId,
                    text = searchDecision.message,
                    isStreaming = false,
                    resolvedAgentLabel = activeLabel,
                    actionButtonLabel = searchDecision.actionButtonLabel,
                    actionTargetSection = searchDecision.actionTargetSection
                )
                aiRepository.saveChatMessage(
                    sessionId = sessionId,
                    messageId = assistantMsgId,
                    isUser = false,
                    content = searchDecision.message,
                    modelOptionKey = selectedModel.name,
                    resolvedAgentLabel = activeLabel,
                    timestampMs = System.currentTimeMillis().coerceAtLeast(userTimestamp + 1L)
                )
                refreshChatSessions()
                _screenState.value = _screenState.value.copy(
                    inferenceState = OpenChatAiUiState.Success(searchDecision.message)
                )
                return
            }

            val groundedInfo = searchDecision as? PreFlightSearchResult.Grounded
            val groundingAddon = groundedInfo?.groundingAddon?.takeIf { it.isNotBlank() }
            val livePreviews = groundedInfo?.previewSources.orEmpty()
            updateAssistantActivity(
                id = assistantMsgId,
                stage = com.msi.openchat.core.web.AIWebIntegration.AIActivityStage.ANALYZING,
                detail = if (livePreviews.isNotEmpty()) {
                    "Analyzing ${livePreviews.size} source(s)…"
                } else {
                    "Preparing response…"
                },
                previews = livePreviews
            )

            val useTools = withContext(Dispatchers.IO) {
                aiRepository.shouldUseEngineTools(selectedModel.modelId)
            }

            if (useTools) {
                val outcome = withTimeout(STREAM_TIMEOUT_MS) {
                    aiRepository.executeChatWithTools(
                        conversationHistory = requestHistory,
                        model = selectedModel.modelId,
                        searchGroundingAddon = groundingAddon
                    )
                }
                if (!outcome.success) {
                    removeMessage(assistantMsgId)
                    _screenState.value = _screenState.value.copy(
                        inferenceState = OpenChatAiUiState.Error(
                            outcome.error?.userMessage ?: "Failed to generate response from OpenChat AI."
                        ),
                        lastFailedPrompt = promptText
                    )
                    return
                }
                val scopeBadge = if (_screenState.value.isGlobalAiEnabled) "Global" else "In-App"
                val actualLabel = buildString {
                    append(outcome.providerType.displayName)
                    if (outcome.modelId.isNotBlank()) {
                        append(" • ")
                        append(outcome.modelId)
                    }
                    append(" • ")
                    append(scopeBadge)
                }
                val text = outcome.responseText.trim()
                val shouldSuggestModelChange = groundedInfo != null &&
                    (OpenChatAiRepository.isSearchCapabilityRefusal(text) ||
                        (groundingAddon == null && !text.contains("https://")))
                val actionLabel = if (shouldSuggestModelChange) {
                    if (groundedInfo!!.plan.isBengali) "মডেল পরিবর্তন করুন" else "Change Model"
                } else null
                val actionSection = if (shouldSuggestModelChange) {
                    OpenChatAiRepository.SECTION_MODEL_SELECTION
                } else null

                if (text.isNotEmpty()) {
                    updateAssistantMessage(
                        assistantMsgId,
                        text,
                        isStreaming = false,
                        resolvedAgentLabel = actualLabel,
                        actionButtonLabel = actionLabel,
                        actionTargetSection = actionSection
                    )
                    aiRepository.saveChatMessage(
                        sessionId = sessionId,
                        messageId = assistantMsgId,
                        isUser = false,
                        content = text,
                        modelOptionKey = selectedModel.name,
                        resolvedAgentLabel = actualLabel,
                        timestampMs = System.currentTimeMillis().coerceAtLeast(userTimestamp + 1L)
                    )
                    refreshChatSessions()
                } else if (outcome.pendingConfirmationCall != null) {
                    val promptMsg = outcome.pendingConfirmationPrompt ?: "Confirmation required before proceeding."
                    updateAssistantMessage(
                        assistantMsgId,
                        promptMsg,
                        isStreaming = false,
                        resolvedAgentLabel = actualLabel
                    )
                    aiRepository.saveChatMessage(
                        sessionId = sessionId,
                        messageId = assistantMsgId,
                        isUser = false,
                        content = promptMsg,
                        modelOptionKey = selectedModel.name,
                        resolvedAgentLabel = actualLabel,
                        timestampMs = System.currentTimeMillis().coerceAtLeast(userTimestamp + 1L)
                    )
                    refreshChatSessions()
                } else {
                    removeMessage(assistantMsgId)
                }
                _screenState.value = _screenState.value.copy(
                    inferenceState = OpenChatAiUiState.Success(text),
                    activeRuntimeLabel = actualLabel,
                    isAgentActive = true,
                    pendingConfirmationCall = outcome.pendingConfirmationCall,
                    pendingConfirmationPrompt = outcome.pendingConfirmationPrompt
                )
            } else {
                var completedResponse: AIResponse? = null
                withTimeout(STREAM_TIMEOUT_MS) {
                    aiRepository.sendChatMessageStreamEvents(
                        conversationHistory = requestHistory,
                        model = selectedModel.modelId,
                        searchGroundingAddon = groundingAddon
                    ).collect { event ->
                        when (event) {
                            is OpenChatAiStreamEvent.Chunk -> {
                                val chunkText = event.textDelta
                                if (chunkText.isNotEmpty()) {
                                    accumulated.append(chunkText)
                                    val currentText = accumulated.toString()
                                    updateAssistantMessage(assistantMsgId, currentText, isStreaming = true)
                                    _screenState.value = _screenState.value.copy(
                                        inferenceState = OpenChatAiUiState.Streaming(currentText)
                                    )
                                }
                            }
                            is OpenChatAiStreamEvent.Completed -> {
                                completedResponse = event.response
                            }
                        }
                    }
                }

                val rawFinal = accumulated.toString().ifBlank { completedResponse?.text.orEmpty() }
                val finalText = AIErrorManager.sanitizeModelOutput(rawFinal)
                val scopeBadge = if (_screenState.value.isGlobalAiEnabled) "Global" else "In-App"
                val resolvedLabel = completedResponse?.let { resp ->
                    buildString {
                        append(resp.providerType.displayName)
                        if (resp.modelId.isNotBlank()) {
                            append(" • ")
                            append(resp.modelId)
                        }
                        append(" • ")
                        append(scopeBadge)
                    }
                }
                if (finalText.isNotBlank()) {
                    val shouldSuggestModelChange = groundedInfo != null &&
                        (OpenChatAiRepository.isSearchCapabilityRefusal(finalText) ||
                            (groundingAddon == null && !finalText.contains("https://")))
                    val actionLabel = if (shouldSuggestModelChange) {
                        if (groundedInfo!!.plan.isBengali) "মডেল পরিবর্তন করুন" else "Change Model"
                    } else null
                    val actionSection = if (shouldSuggestModelChange) {
                        OpenChatAiRepository.SECTION_MODEL_SELECTION
                    } else null

                    updateAssistantMessage(
                        id = assistantMsgId,
                        text = finalText,
                        isStreaming = false,
                        resolvedAgentLabel = resolvedLabel,
                        actionButtonLabel = actionLabel,
                        actionTargetSection = actionSection
                    )
                    _screenState.value = _screenState.value.copy(
                        inferenceState = OpenChatAiUiState.Success(finalText),
                        activeRuntimeLabel = resolvedLabel ?: _screenState.value.activeRuntimeLabel,
                        isAgentActive = true
                    )
                    aiRepository.saveChatMessage(
                        sessionId = sessionId,
                        messageId = assistantMsgId,
                        isUser = false,
                        content = finalText,
                        modelOptionKey = selectedModel.name,
                        resolvedAgentLabel = resolvedLabel ?: _screenState.value.activeRuntimeLabel,
                        timestampMs = System.currentTimeMillis().coerceAtLeast(userTimestamp + 1L)
                    )
                    refreshChatSessions()
                    if (resolvedLabel == null) {
                        refreshRuntimeLabel()
                    }
                } else {
                    removeMessage(assistantMsgId)
                    _screenState.value = _screenState.value.copy(
                        inferenceState = OpenChatAiUiState.Error("OpenChat AI returned an empty response."),
                        lastFailedPrompt = promptText
                    )
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "OpenChat AI streaming timed out", e)
            removeEmptyStreamingPlaceholder(assistantMsgId, accumulated.toString())
            _screenState.value = _screenState.value.copy(
                inferenceState = OpenChatAiUiState.Error(
                    "Request timed out after 60 seconds. Please try again."
                ),
                lastFailedPrompt = promptText
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "OpenChat AI generation failed", e)
            removeEmptyStreamingPlaceholder(assistantMsgId, accumulated.toString())
            _screenState.value = _screenState.value.copy(
                inferenceState = OpenChatAiUiState.Error(
                    e.localizedMessage ?: "Failed to generate response from OpenChat AI."
                ),
                lastFailedPrompt = promptText
            )
        }
    }

    private fun updateAssistantActivity(
        id: String,
        stage: com.msi.openchat.core.web.AIWebIntegration.AIActivityStage,
        detail: String?,
        previews: List<com.msi.openchat.core.web.WebSearchManager.SearchSourceItem>
    ) {
        val current = _screenState.value.messages
        val updated = current.map { msg ->
            if (msg.id == id && msg.text.isBlank()) {
                msg.copy(
                    activityStage = stage,
                    activityDetail = detail,
                    searchPreviewSources = if (previews.isNotEmpty()) previews else msg.searchPreviewSources
                )
            } else {
                msg
            }
        }
        _screenState.value = _screenState.value.copy(messages = updated)
    }

    private fun updateAssistantMessage(
        id: String,
        text: String,
        isStreaming: Boolean,
        resolvedAgentLabel: String? = null,
        actionButtonLabel: String? = null,
        actionTargetSection: String? = null
    ) {
        val updated = _screenState.value.messages.map { msg ->
            if (msg.id == id) {
                msg.copy(
                    text = text,
                    isStreaming = isStreaming,
                    resolvedAgentLabel = resolvedAgentLabel ?: msg.resolvedAgentLabel,
                    actionButtonLabel = actionButtonLabel,
                    actionTargetSection = actionTargetSection,
                    activityStage = if (isStreaming) {
                        com.msi.openchat.core.web.AIWebIntegration.AIActivityStage.PREPARING_RESPONSE
                    } else {
                        com.msi.openchat.core.web.AIWebIntegration.AIActivityStage.IDLE
                    },
                    activityDetail = null,
                    searchPreviewSources = if (isStreaming) msg.searchPreviewSources else emptyList()
                )
            } else {
                msg
            }
        }
        _screenState.value = _screenState.value.copy(messages = updated)
    }

    private fun removeMessage(id: String) {
        _screenState.value = _screenState.value.copy(
            messages = _screenState.value.messages.filterNot { it.id == id }
        )
    }

    private fun removeEmptyStreamingPlaceholder(id: String, partialText: String) {
        val cleaned = AIErrorManager.sanitizeModelOutput(partialText)
        if (cleaned.isBlank()) {
            removeMessage(id)
        } else {
            updateAssistantMessage(id, cleaned, isStreaming = false)
        }
    }
}
