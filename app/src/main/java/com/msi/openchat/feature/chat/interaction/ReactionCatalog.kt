package com.msi.openchat.feature.chat.interaction

import com.msi.openchat.core.common.MessageReactionKeys
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.emoji.EmojiCategory
import com.msi.openchat.core.emoji.EmojiCategoryId
import com.msi.openchat.core.emoji.EmojiRepository

/**
 * Reaction catalog backed dynamically by the official Unicode Emoji 18.0 dataset
 * via [EmojiRepository] (replaces the old hardcoded emoji lists).
 */
object ReactionCatalog {

    val quickEmojis: List<String> = MessageReactionKeys.QUICK_REACTIONS

    const val defaultDoubleTapEmoji: String = MessageReactionKeys.DEFAULT_DOUBLE_TAP_EMOJI

    /**
     * Resolves the active [EmojiRepository] when [ServiceLocator] is initialized.
     */
    fun repositoryOrNull(): EmojiRepository? = runCatching {
        ServiceLocator.emojiRepository
    }.getOrNull()

    /**
     * Loads all Unicode 18.0 emoji categories (excluding empty sets) from [EmojiRepository].
     */
    suspend fun loadCategories(repository: EmojiRepository? = repositoryOrNull()): List<EmojiCategory> {
        return repository?.getCategories().orEmpty()
    }

    /**
     * Returns recently used emojis in MRU order from [EmojiRepository].
     */
    fun getRecentEmojis(repository: EmojiRepository? = repositoryOrNull()): List<String> {
        return repository?.getRecentEmojis().orEmpty()
    }

    /**
     * Returns skin-tone options (base + all variants) for an emoji from Unicode 18.0 metadata.
     */
    fun getSkinToneOptions(emoji: String, repository: EmojiRepository? = repositoryOrNull()): List<String> {
        return repository?.getSkinToneOptions(emoji)?.map { it.emoji }.orEmpty()
    }

    /**
     * Searches across all Unicode 18.0 categories, subcategories, flags, families, professions,
     * skin-tone variations, gender variations, and ZWJ sequences.
     */
    suspend fun searchEmojis(
        query: String,
        includeSkinToneVariants: Boolean = false,
        repository: EmojiRepository? = repositoryOrNull()
    ): List<String> {
        return repository?.search(query, includeSkinToneVariants)?.map { it.emoji }.orEmpty()
    }

    /**
     * Canonical category tab order matching all Unicode 18.0 groups plus Recent.
     */
    val tabOrder: List<EmojiCategoryId> = listOf(EmojiCategoryId.RECENT) + EmojiCategoryId.unicodeOrder
}
