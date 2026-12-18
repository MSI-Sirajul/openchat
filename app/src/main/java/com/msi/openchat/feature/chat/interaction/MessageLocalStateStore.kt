package com.msi.openchat.feature.chat.interaction

import android.content.Context
import android.content.SharedPreferences

/**
 * Local per-user persistence for app-side message interaction state:
 * - Starred message IDs
 * - Delete-for-Me hidden message IDs
 * - Cached inline message translations (keyed by messageId + targetLanguage)
 */
class MessageLocalStateStore(
    context: Context,
    private val userId: String
) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        "openchat_msg_interactions_${sanitize(userId)}",
        Context.MODE_PRIVATE
    )

    private fun sanitize(raw: String): String =
        raw.ifBlank { "default" }.replace("[^a-zA-Z0-9._-]".toRegex(), "_")

    // ---- Starred Messages ----

    fun getStarredMessageIds(): Set<String> {
        return prefs.getStringSet(KEY_STARRED_IDS, emptySet())?.toSet() ?: emptySet()
    }

    fun isStarred(messageId: String): Boolean {
        return getStarredMessageIds().contains(messageId)
    }

    fun toggleStar(messageId: String): Boolean {
        val current = getStarredMessageIds().toMutableSet()
        val nowStarred = if (current.contains(messageId)) {
            current.remove(messageId)
            false
        } else {
            current.add(messageId)
            true
        }
        prefs.edit().putStringSet(KEY_STARRED_IDS, current).apply()
        return nowStarred
    }

    fun setStarred(messageIds: Collection<String>, starred: Boolean) {
        val current = getStarredMessageIds().toMutableSet()
        if (starred) current.addAll(messageIds) else current.removeAll(messageIds.toSet())
        prefs.edit().putStringSet(KEY_STARRED_IDS, current).apply()
    }

    // ---- Delete for Me (Hidden Messages) ----

    fun getHiddenMessageIds(conversationId: String): Set<String> {
        val key = "${KEY_HIDDEN_PREFIX}${sanitize(conversationId)}"
        return prefs.getStringSet(key, emptySet())?.toSet() ?: emptySet()
    }

    fun hideMessages(conversationId: String, messageIds: Collection<String>) {
        if (messageIds.isEmpty()) return
        val key = "${KEY_HIDDEN_PREFIX}${sanitize(conversationId)}"
        val current = getHiddenMessageIds(conversationId).toMutableSet()
        current.addAll(messageIds)
        prefs.edit().putStringSet(key, current).apply()
    }

    fun clearHiddenForConversation(conversationId: String) {
        val key = "${KEY_HIDDEN_PREFIX}${sanitize(conversationId)}"
        prefs.edit().remove(key).apply()
    }

    // ---- Inline Translation Cache ----

    fun getTranslation(messageId: String): Pair<String, String>? {
        val text = prefs.getString("${KEY_TR_TEXT_PREFIX}${sanitize(messageId)}", null) ?: return null
        val lang = prefs.getString("${KEY_TR_LANG_PREFIX}${sanitize(messageId)}", null) ?: ""
        return if (text.isNotBlank()) lang to text else null
    }

    fun saveTranslation(messageId: String, language: String, translatedText: String) {
        prefs.edit()
            .putString("${KEY_TR_TEXT_PREFIX}${sanitize(messageId)}", translatedText)
            .putString("${KEY_TR_LANG_PREFIX}${sanitize(messageId)}", language)
            .apply()
    }

    fun removeTranslation(messageId: String) {
        prefs.edit()
            .remove("${KEY_TR_TEXT_PREFIX}${sanitize(messageId)}")
            .remove("${KEY_TR_LANG_PREFIX}${sanitize(messageId)}")
            .apply()
    }

    companion object {
        private const val KEY_STARRED_IDS = "starred_message_ids"
        private const val KEY_HIDDEN_PREFIX = "hidden_msgs_"
        private const val KEY_TR_TEXT_PREFIX = "tr_text_"
        private const val KEY_TR_LANG_PREFIX = "tr_lang_"
    }
}
