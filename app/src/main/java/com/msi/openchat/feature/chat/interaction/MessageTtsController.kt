package com.msi.openchat.feature.chat.interaction

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Lifecycle-safe wrapper around Android TextToSpeech for reading messages aloud.
 */
class MessageTtsController(
    context: Context,
    private val onSpeakingStateChanged: (messageId: String?) -> Unit = {}
) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var isReady: Boolean = false
    private var pendingText: String? = null
    private var pendingMessageId: String? = null
    var currentlySpeakingMessageId: String? = null
        private set

    init {
        try {
            tts = TextToSpeech(context.applicationContext, this)
        } catch (_: Exception) {
            isReady = false
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val engine = tts ?: return
            try {
                val localeResult = engine.setLanguage(Locale.getDefault())
                isReady = localeResult != TextToSpeech.LANG_MISSING_DATA &&
                    localeResult != TextToSpeech.LANG_NOT_SUPPORTED
                if (!isReady) {
                    engine.setLanguage(Locale.US)
                    isReady = true
                }
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        currentlySpeakingMessageId = utteranceId
                        onSpeakingStateChanged(utteranceId)
                    }

                    override fun onDone(utteranceId: String?) {
                        if (currentlySpeakingMessageId == utteranceId) {
                            currentlySpeakingMessageId = null
                            onSpeakingStateChanged(null)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (currentlySpeakingMessageId == utteranceId) {
                            currentlySpeakingMessageId = null
                            onSpeakingStateChanged(null)
                        }
                    }
                })
                val pText = pendingText
                val pId = pendingMessageId
                pendingText = null
                pendingMessageId = null
                if (!pText.isNullOrBlank() && pId != null) {
                    speakNow(pId, pText)
                }
            } catch (_: Exception) {
                isReady = false
            }
        }
    }

    fun speak(messageId: String, text: String): Boolean {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return false
        if (currentlySpeakingMessageId == messageId) {
            stop()
            return false
        }
        return if (isReady && tts != null) {
            speakNow(messageId, cleaned)
            true
        } else {
            pendingMessageId = messageId
            pendingText = cleaned
            true
        }
    }

    private fun speakNow(messageId: String, text: String) {
        try {
            currentlySpeakingMessageId = messageId
            onSpeakingStateChanged(messageId)
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, messageId)
        } catch (_: Exception) {
            currentlySpeakingMessageId = null
            onSpeakingStateChanged(null)
        }
    }

    fun stop() {
        try {
            tts?.stop()
        } catch (_: Exception) {}
        currentlySpeakingMessageId = null
        pendingMessageId = null
        pendingText = null
        onSpeakingStateChanged(null)
    }

    fun release() {
        stop()
        try {
            tts?.shutdown()
        } catch (_: Exception) {}
        tts = null
        isReady = false
    }
}
