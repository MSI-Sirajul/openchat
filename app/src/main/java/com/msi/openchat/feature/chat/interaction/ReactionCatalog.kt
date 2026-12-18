package com.msi.openchat.feature.chat.interaction

import com.msi.openchat.core.common.MessageReactionKeys

/**
 * Curated emoji reaction catalog for quick pill and extended custom reaction picker.
 */
object ReactionCatalog {
    val quickEmojis: List<String> = MessageReactionKeys.QUICK_REACTIONS

    const val defaultDoubleTapEmoji: String = MessageReactionKeys.DEFAULT_DOUBLE_TAP_EMOJI

    data class Category(val title: String, val emojis: List<String>)

    val extendedCategories: List<Category> = listOf(
        Category(
            title = "Popular",
            emojis = listOf(
                "❤️", "👍", "😂", "😮", "😢", "🙏",
                "🔥", "👏", "🎉", "💯", "😍", "🥰",
                "😁", "🤣", "😊", "😇", "😉", "😎",
                "🤔", "🤩", "😘", "🤗", "🥳", "😌"
            )
        ),
        Category(
            title = "Expressions",
            emojis = listOf(
                "😀", "😃", "😄", "😆", "😅", "🙂",
                "😏", "😐", "😑", "🙄", "😬", "😔",
                "😴", "🤤", "😷", "🤯", "😳", "🥺",
                "😭", "😤", "😡", "🤬", "😱", "😓"
            )
        ),
        Category(
            title = "Gestures & Hearts",
            emojis = listOf(
                "👍", "👎", "👌", "✌️", "🤞", "🤟",
                "🤘", "🤙", "👏", "🙌", "🤝", "🙏",
                "💪", "🫶", "🧡", "💛", "💚", "💙",
                "💜", "🖤", "🤍", "💔", "❣️", "💖"
            )
        ),
        Category(
            title = "Symbols",
            emojis = listOf(
                "⭐", "🌟", "✨", "⚡", "💥", "🔥",
                "🎉", "🎊", "🏆", "🥇", "✅", "❌",
                "❓", "❗", "💡", "📌", "🚀", "🌈"
            )
        )
    )
}
