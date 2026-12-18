package com.msi.openchat.core.common

import com.msi.openchat.feature.chat.interaction.ReactionManager

/**
 * Utility for encoding/decoding emoji reaction keys safely for Firebase Realtime Database.
 * RTDB forbids '.', '$', '#', '[', ']', and '/' in node keys.
 *
 * All reaction toggle state transitions delegate strictly to [ReactionManager] to enforce
 * **ONE USER = ONE REACTION PER MESSAGE** with zero duplicated logic.
 */
object MessageReactionKeys {
    private const val ESCAPE_PREFIX = "rx_"

    /**
     * Quick reaction bar emojis in canonical display order.
     */
    val QUICK_REACTIONS: List<String> = listOf(
        "❤️", // Love
        "👍", // Like
        "😂", // Haha
        "😮", // Wow
        "😢", // Sad
        "🙏"  // Thanks
    )

    const val DEFAULT_DOUBLE_TAP_EMOJI = "👍"

    /**
     * Encodes an emoji (or arbitrary short token) into a Firebase-RTDB-safe key.
     * Standard emojis pass through cleanly unless they contain forbidden RTDB characters.
     */
    fun encodeKey(rawEmoji: String): String {
        val trimmed = rawEmoji.trim()
        if (trimmed.isEmpty()) return ""
        val hasForbidden = trimmed.any { it == '.' || it == '$' || it == '#' || it == '[' || it == ']' || it == '/' }
        if (!hasForbidden && !trimmed.startsWith(ESCAPE_PREFIX)) {
            return trimmed
        }
        val hex = trimmed.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }
        return "$ESCAPE_PREFIX$hex"
    }

    /**
     * Decodes a Firebase-RTDB key back into its original emoji string.
     */
    fun decodeKey(key: String): String {
        if (!key.startsWith(ESCAPE_PREFIX)) return key
        val hex = key.removePrefix(ESCAPE_PREFIX)
        if (hex.isEmpty() || hex.length % 2 != 0) return key
        return try {
            val bytes = ByteArray(hex.length / 2) { i ->
                hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            key
        }
    }

    /**
     * Delegates to [ReactionManager.applyOneReactionPerUser] so duplicate reaction logic
     * never diverges across repositories, ViewModels, or tests.
     */
    fun toggleReactionLocally(
        current: Map<String, Map<String, Boolean>>,
        emoji: String,
        userId: String
    ): Pair<Map<String, Map<String, Boolean>>, Boolean> {
        val outcome = ReactionManager.applyOneReactionPerUser(current, emoji, userId)
        return outcome.reactions to outcome.added
    }
}
