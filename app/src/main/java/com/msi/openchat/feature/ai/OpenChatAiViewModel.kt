package com.msi.openchat.feature.ai

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.msi.openchat.core.ai.OpenChatAiApiMessage
import com.msi.openchat.core.ai.OpenChatAiRepository
import com.msi.openchat.core.ai.OpenChatAiStreamEvent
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

data class OpenChatAiMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val modelOption: DeepSeekModelOption = DeepSeekModelOption.CHAT,
    val isStreaming: Boolean = false,
    val resolvedAgentLabel: String? = null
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
    val pendingConfirmationPrompt: String? = null
) {
    val isFastMode: Boolean
        get() = selectedModel == DeepSeekModelOption.REASONER
}

class OpenChatAiViewModel(
    private val aiRepository: OpenChatAiRepository = ServiceLocator.openChatAiRepository
) : ViewModel() {

    private var activeJob: Job? = null

    private val _screenState = MutableStateFlow(OpenChatAiScreenState())
    val screenState: StateFlow<OpenChatAiScreenState> = _screenState.asStateFlow()

    init {
        refreshRuntimeLabel()
    }

    fun refreshRuntimeLabel() {
        viewModelScope.launch {
            val info = aiRepository.getActiveRuntimeInfo()
            applyRuntimeInfo(info)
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
            selectableModelsResult = prev.selectableModelsResult
        )
    }

    fun dismissPendingConfirmation() {
        _screenState.value = _screenState.value.copy(
            pendingConfirmationCall = null,
            pendingConfirmationPrompt = null
        )
    }

    fun confirmPendingToolAction() {
        val call = _screenState.value.pendingConfirmationCall ?: return
        _screenState.value = _screenState.value.copy(
            pendingConfirmationCall = null,
            pendingConfirmationPrompt = null,
            inferenceState = OpenChatAiUiState.Loading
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
            } catch (e: Exception) {
                _screenState.value = _screenState.value.copy(
                    inferenceState = OpenChatAiUiState.Error(
                        e.localizedMessage ?: "Failed running confirmed AI action."
                    )
                )
            }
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
            resolvedAgentLabel = currentRuntimeLabel
        )

        _screenState.value = _screenState.value.copy(
            messages = _screenState.value.messages + userMsg + placeholderAssistantMsg,
            inferenceState = OpenChatAiUiState.Loading,
            lastFailedPrompt = null,
            pendingConfirmationCall = null,
            pendingConfirmationPrompt = null
        )

        activeJob = viewModelScope.launch {
            val accumulated = StringBuilder()
            try {
                val requestHistory = priorHistory + OpenChatAiApiMessage(
                    role = "user",
                    content = promptText
                )

                val useTools = withContext(Dispatchers.IO) {
                    aiRepository.shouldUseEngineTools(selectedModel.modelId)
                }

                if (useTools) {
                    val outcome = withTimeout(STREAM_TIMEOUT_MS) {
                        aiRepository.executeChatWithTools(
                            conversationHistory = requestHistory,
                            model = selectedModel.modelId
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
                        return@launch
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
                    if (text.isNotEmpty()) {
                        updateAssistantMessage(assistantMsgId, text, isStreaming = false, resolvedAgentLabel = actualLabel)
                    } else if (outcome.pendingConfirmationCall != null) {
                        updateAssistantMessage(
                            assistantMsgId,
                            outcome.pendingConfirmationPrompt ?: "Confirmation required before proceeding.",
                            isStreaming = false,
                            resolvedAgentLabel = actualLabel
                        )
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
                            model = selectedModel.modelId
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
                        updateAssistantMessage(
                            id = assistantMsgId,
                            text = finalText,
                            isStreaming = false,
                            resolvedAgentLabel = resolvedLabel
                        )
                        _screenState.value = _screenState.value.copy(
                            inferenceState = OpenChatAiUiState.Success(finalText),
                            activeRuntimeLabel = resolvedLabel ?: _screenState.value.activeRuntimeLabel,
                            isAgentActive = true
                        )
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
    }

    private fun updateAssistantMessage(
        id: String,
        text: String,
        isStreaming: Boolean,
        resolvedAgentLabel: String? = null
    ) {
        val updated = _screenState.value.messages.map { msg ->
            if (msg.id == id) {
                msg.copy(
                    text = text,
                    isStreaming = isStreaming,
                    resolvedAgentLabel = resolvedAgentLabel ?: msg.resolvedAgentLabel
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
