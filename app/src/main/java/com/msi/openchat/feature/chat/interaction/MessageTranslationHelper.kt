package com.msi.openchat.feature.chat.interaction

import com.msi.openchat.core.di.ServiceLocator

/**
 * In-app message translation helper backed by OpenChat AI repository.
 */
object MessageTranslationHelper {

    data class LanguageOption(val label: String, val name: String)

    val supportedLanguages: List<LanguageOption> = listOf(
        LanguageOption("English", "English"),
        LanguageOption("বাংলা (Bengali)", "Bengali"),
        LanguageOption("हिन्दी (Hindi)", "Hindi"),
        LanguageOption("العربية (Arabic)", "Arabic"),
        LanguageOption("Español (Spanish)", "Spanish"),
        LanguageOption("Français (French)", "French"),
        LanguageOption("Deutsch (German)", "German"),
        LanguageOption("日本語 (Japanese)", "Japanese")
    )

    sealed class Result {
        data class Success(val translatedText: String, val targetLanguage: String) : Result()
        data class Unavailable(val reason: String) : Result()
    }

    suspend fun translate(text: String, targetLanguage: String): Result {
        return try {
            val translated = ServiceLocator.openChatAiRepository.translateMessage(text, targetLanguage)
            Result.Success(translated.trim(), targetLanguage)
        } catch (e: Exception) {
            val msg = e.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "Translation requires OpenChat AI to be enabled in settings."
            Result.Unavailable(msg)
        }
    }
}
