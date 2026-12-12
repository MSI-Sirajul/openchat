package com.msi.openchat.core.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.msi.openchat.core.ai.provider.AIProviderType
import com.msi.openchat.core.ai.request.AIExecutionMode
import com.msi.openchat.core.ai.request.AIRequest
import com.msi.openchat.core.ai.request.AIStreamListener
import com.msi.openchat.core.ai.security.AIErrorManager
import com.msi.openchat.core.ai.tools.AIToolCall
import com.msi.openchat.core.ai.tools.AIToolResult
import com.msi.openchat.core.di.ServiceLocator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class OpenChatAiApiMessage(
    val role: String,
    val content: String
)

class OpenChatAiRepository {

    private val flashModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = MODEL_GEMINI_FLASH,
            systemInstruction = content { text(ASSISTANT_SYSTEM_PROMPT) }
        )
    }

    private val fastModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = MODEL_GEMINI_FLASH_LITE,
            systemInstruction = content { text(ASSISTANT_SYSTEM_PROMPT) }
        )
    }

    private val smartRepliesModel: GenerativeModel by lazy {
        val replySchema = Schema.obj(
            properties = mapOf(
                "replies" to Schema.array(
                    items = Schema.string(description = "A short natural reply under 12 words"),
                    description = "Exactly 3 short reply suggestions"
                )
            )
        )
        Firebase.ai.generativeModel(
            modelName = MODEL_GEMINI_FLASH_LITE,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = replySchema
            },
            systemInstruction = content {
                text("You generate concise JSON reply suggestions for OpenChat.")
            }
        )
    }

    private fun activeUserId(): String {
        return try {
            ServiceLocator.sessionManager.getUserId()?.trim().orEmpty().ifEmpty { "guest" }
        } catch (_: Exception) {
            "guest"
        }
    }

    fun isEngineConfiguredForActiveProvider(): Boolean {
        return try {
            val engine = ServiceLocator.openChatAIEngine
            val uid = activeUserId()
            val activeType = engine.providerManager.getActiveProviderType(uid)
            engine.providerManager.getProvider(activeType).isConfigured(uid)
        } catch (_: Exception) {
            false
        }
    }

    fun shouldUseEngineTools(requestedModel: String): Boolean {
        return try {
            val engine = ServiceLocator.openChatAIEngine
            val uid = activeUserId()
            val activeType = engine.providerManager.getActiveProviderType(uid)
            if (!engine.providerManager.getProvider(activeType).isConfigured(uid)) {
                return false
            }
            val ps = engine.getPersonalSettings(uid)
            val tools = engine.toolRegistry.getEnabledToolsForUser(uid, ps, engine.permissionManager)
            if (tools.isEmpty()) return false
            val mode = if (resolveModelName(requestedModel) == MODEL_GEMINI_FLASH_LITE) {
                AIExecutionMode.FAST
            } else {
                AIExecutionMode.fromKey(ps.executionMode)
            }
            val modelId = engine.providerManager.resolveModelId(uid, activeType, null, mode, true, false)
                ?: return false
            val caps = engine.providerManager.getCapabilities(uid, activeType, modelId)
            caps?.functionCallingSupported ?: true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun getActiveRuntimeLabel(): String = withContext(Dispatchers.IO) {
        try {
            val engine = ServiceLocator.openChatAIEngine
            val uid = activeUserId()
            val active = engine.providerManager.getActiveProviderType(uid)
            val configured = engine.providerManager.getProvider(active).isConfigured(uid)
            if (!configured && active == AIProviderType.GEMINI) {
                return@withContext "Gemini • Firebase AI"
            }
            val ps = engine.getPersonalSettings(uid)
            val mode = AIExecutionMode.fromKey(ps.executionMode)
            val model = engine.providerManager.resolveModelId(uid, active, null, mode, false, false)
            if (!model.isNullOrBlank()) {
                "${active.displayName} • $model"
            } else {
                "${active.displayName} • ${mode.label}"
            }
        } catch (_: Exception) {
            "OpenChat AI"
        }
    }

    suspend fun executeChatWithTools(
        conversationHistory: List<OpenChatAiApiMessage>,
        model: String = MODEL_GEMINI_FLASH
    ): OpenChatAIEngine.ChatExecutionOutcome = withContext(Dispatchers.IO) {
        ensureOpenChatAiEnabled()
        val engine = ServiceLocator.openChatAIEngine
        val uid = activeUserId()
        val overrideMode = if (resolveModelName(model) == MODEL_GEMINI_FLASH_LITE) {
            AIExecutionMode.FAST
        } else {
            null
        }
        val mappedHistory = conversationHistory
            .filter { it.content.isNotBlank() }
            .map { AIRequest.Message(it.role, it.content) }
        engine.chatWithTools(uid, mappedHistory, null, overrideMode, null, null, null)
    }

    suspend fun confirmPendingTool(call: AIToolCall): AIToolResult = withContext(Dispatchers.IO) {
        ensureOpenChatAiEnabled()
        ServiceLocator.openChatAIEngine.confirmPendingTool(activeUserId(), call)
    }

    fun sendChatMessageStream(
        conversationHistory: List<OpenChatAiApiMessage>,
        model: String = MODEL_GEMINI_FLASH,
        @Suppress("UNUSED_PARAMETER") maxTokens: Int = CHAT_MAX_TOKENS
    ): Flow<String> {
        val validMessages = conversationHistory.filter { it.content.isNotBlank() }
        if (isEngineConfiguredForActiveProvider()) {
            return streamViaOpenChatEngine(validMessages, model)
        }
        return streamViaFirebaseAi(validMessages, model)
    }

    private fun streamViaOpenChatEngine(
        validMessages: List<OpenChatAiApiMessage>,
        model: String
    ): Flow<String> = callbackFlow {
        ensureOpenChatAiEnabled()
        if (validMessages.isEmpty()) {
            close(IllegalArgumentException("Please enter a message for OpenChat AI."))
            return@callbackFlow
        }
        val engine = ServiceLocator.openChatAIEngine
        val uid = activeUserId()
        val mappedHistory = validMessages.map { AIRequest.Message(it.role, it.content) }
        val overrideMode = if (resolveModelName(model) == MODEL_GEMINI_FLASH_LITE) {
            AIExecutionMode.FAST
        } else {
            null
        }

        val handle = engine.chatStream(
            uid,
            mappedHistory,
            null,
            overrideMode,
            object : AIStreamListener {
                override fun onChunk(textDelta: String) {
                    if (textDelta.isNotEmpty()) {
                        trySend(textDelta)
                    }
                }

                override fun onComplete(response: com.msi.openchat.core.ai.request.AIResponse) {
                    close()
                }

                override fun onError(error: AIErrorManager.AIError) {
                    close(IllegalStateException(error.userMessage))
                }
            }
        )
        awaitClose {
            handle.cancel()
        }
    }.flowOn(Dispatchers.IO)

    private fun streamViaFirebaseAi(
        validMessages: List<OpenChatAiApiMessage>,
        model: String
    ): Flow<String> = flow {
        ensureOpenChatAiEnabled()
        if (validMessages.isEmpty()) {
            throw IllegalArgumentException("Please enter a message for OpenChat AI.")
        }

        val latestPrompt = validMessages.last().content
        val priorHistory: List<Content> = validMessages.dropLast(1).map { msg ->
            val mappedRole = if (msg.role.equals("user", ignoreCase = true)) "user" else "model"
            content(role = mappedRole) { text(msg.content) }
        }

        val activeModel = resolveModel(model)
        try {
            withTimeout(AI_TIMEOUT_MS) {
                val stream = if (priorHistory.isEmpty()) {
                    activeModel.generateContentStream(latestPrompt)
                } else {
                    activeModel.startChat(history = priorHistory).sendMessageStream(latestPrompt)
                }
                stream.collect { chunk ->
                    val chunkText = chunk.text.orEmpty()
                    if (chunkText.isNotEmpty()) {
                        emit(chunkText)
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "OpenChat AI streaming timed out", e)
            throw IllegalStateException("OpenChat AI timed out after 60 seconds. Please try again.", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "OpenChat AI streaming failed", e)
            throw IllegalStateException(
                e.localizedMessage ?: "Failed to generate response from OpenChat AI.",
                e
            )
        }
    }.flowOn(Dispatchers.IO)

    suspend fun generateSmartReplies(
        recentMessages: List<String>,
        contactName: String
    ): List<String> {
        ensureOpenChatAiEnabled()
        if (isEngineConfiguredForActiveProvider()) {
            return withContext(Dispatchers.IO) {
                ServiceLocator.openChatAIEngine.generateSmartReplies(
                    activeUserId(),
                    recentMessages,
                    contactName
                )
            }
        }
        val transcript = recentMessages.takeLast(10).joinToString("\n")
        val userPrompt = buildString {
            append("Generate exactly 3 short, natural reply suggestions for the user chatting with ")
            append(contactName.ifBlank { "this contact" })
            append(".\nKeep each reply under 12 words.\n")
            if (transcript.isNotBlank()) {
                append("Recent messages:\n")
                append(transcript)
            } else {
                append("No messages yet. Suggest 3 friendly conversation starters.")
            }
        }

        val rawJson = executeUnaryGeneration(smartRepliesModel, userPrompt)
        return parseSmartRepliesJson(rawJson)
    }

    suspend fun summarizeConversation(
        recentMessages: List<String>,
        contactName: String
    ): String {
        ensureOpenChatAiEnabled()
        if (recentMessages.isEmpty()) {
            throw IllegalStateException("There are no messages in this conversation to summarize yet.")
        }
        if (isEngineConfiguredForActiveProvider()) {
            return withContext(Dispatchers.IO) {
                ServiceLocator.openChatAIEngine.summarizeConversation(
                    activeUserId(),
                    recentMessages,
                    contactName
                )
            }
        }
        val transcript = recentMessages.takeLast(30).joinToString("\n")
        val prompt = "Summarize the key points and any action items from this conversation with " +
            "${contactName.ifBlank { "the contact" }} in 3-5 brief bullet points:\n\n$transcript"

        return executeUnaryGeneration(flashModel, prompt)
    }

    suspend fun polishDraft(draftText: String): String {
        ensureOpenChatAiEnabled()
        val cleaned = draftText.trim()
        if (cleaned.isBlank()) {
            throw IllegalArgumentException("Type a draft message first so OpenChat AI can polish it.")
        }
        if (isEngineConfiguredForActiveProvider()) {
            return withContext(Dispatchers.IO) {
                ServiceLocator.openChatAIEngine.polishDraft(activeUserId(), cleaned)
            }
        }
        val prompt = "Rewrite the following chat message to make it clear, natural, and polite while " +
            "keeping the exact same meaning and length. Return only the rewritten message text:\n\n$cleaned"

        return executeUnaryGeneration(fastModel, prompt)
    }

    private suspend fun executeUnaryGeneration(
        generativeModel: GenerativeModel,
        prompt: String
    ): String = withContext(Dispatchers.IO) {
        try {
            val response = withTimeout(AI_TIMEOUT_MS) {
                generativeModel.generateContent(prompt)
            }
            response.text?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw IllegalStateException("OpenChat AI returned an empty response.")
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "OpenChat AI request timed out", e)
            throw IllegalStateException("OpenChat AI timed out after 60 seconds. Please try again.", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            Log.e(TAG, "OpenChat AI generation failed", e)
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "OpenChat AI generation failed", e)
            throw IllegalStateException(
                e.localizedMessage ?: "OpenChat AI request failed.",
                e
            )
        }
    }

    private fun resolveModel(requestedModel: String): GenerativeModel {
        return when (resolveModelName(requestedModel)) {
            MODEL_GEMINI_FLASH_LITE -> fastModel
            else -> flashModel
        }
    }

    private fun ensureOpenChatAiEnabled() {
        if (!ServiceLocator.sessionManager.isOpenChatAiEnabled()) {
            throw IllegalStateException("OpenChat AI is turned off. Enable it in Settings to use AI features.")
        }
    }

    companion object {
        private const val TAG = "OpenChatAiRepo"

        const val MODEL_GEMINI_FLASH = "gemini-3.8-flash"
        const val MODEL_GEMINI_FLASH_LITE = "gemini-3.5-flash-lite"
        const val MODEL_DEEPSEEK_CHAT = MODEL_GEMINI_FLASH
        const val MODEL_DEEPSEEK_R1 = MODEL_GEMINI_FLASH_LITE

        internal const val CHAT_MAX_TOKENS = 2048
        internal const val SMART_REPLIES_MAX_TOKENS = 256
        internal const val SUMMARIZE_MAX_TOKENS = 512
        internal const val POLISH_DRAFT_MAX_TOKENS = 384

        private const val AI_TIMEOUT_MS = 60_000L

        private const val ASSISTANT_SYSTEM_PROMPT =
            "You are OpenChat AI, a helpful assistant built into the OpenChat messaging app. " +
                "Provide clear, natural, concise responses ready for chat."

        internal fun resolveModelName(requestedModel: String): String {
            return when (requestedModel) {
                MODEL_GEMINI_FLASH_LITE, "fast" -> MODEL_GEMINI_FLASH_LITE
                else -> MODEL_GEMINI_FLASH
            }
        }

        internal fun parseSmartRepliesJson(rawJson: String): List<String> {
            val json = JSONObject(rawJson.trim())
            val repliesArray = json.getJSONArray("replies")
            return buildList {
                for (i in 0 until repliesArray.length()) {
                    val item = repliesArray.optString(i).trim()
                    if (item.isNotBlank()) add(item)
                }
            }.take(3).ifEmpty {
                throw IllegalStateException("OpenChat AI returned no reply suggestions.")
            }
        }
    }
}
