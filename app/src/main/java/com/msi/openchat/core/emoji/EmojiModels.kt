package com.msi.openchat.core.emoji

/**
 * Qualification status defined by Unicode UTS #51 (`emoji-test.txt`).
 */
enum class EmojiStatus(val raw: String) {
    COMPONENT("component"),
    FULLY_QUALIFIED("fully-qualified"),
    MINIMALLY_QUALIFIED("minimally-qualified"),
    UNQUALIFIED("unqualified");

    companion object {
        fun fromRaw(raw: String): EmojiStatus? = when (raw.trim()) {
            "component" -> COMPONENT
            "fully-qualified" -> FULLY_QUALIFIED
            "minimally-qualified" -> MINIMALLY_QUALIFIED
            "unqualified" -> UNQUALIFIED
            else -> null
        }
    }
}

/**
 * Canonical Unicode Emoji category identifiers matching all 10 groups in `emoji-test.txt`,
 * plus a virtual [RECENT] tab for recently used emojis.
 */
enum class EmojiCategoryId(
    val id: String,
    val rawGroupName: String,
    val displayTitle: String
) {
    RECENT("recent", "Recent", "Recent"),
    SMILEYS_EMOTION("smileys_emotion", "Smileys & Emotion", "Smileys & Emotion"),
    PEOPLE_BODY("people_body", "People & Body", "People & Body"),
    ANIMALS_NATURE("animals_nature", "Animals & Nature", "Animals & Nature"),
    FOOD_DRINK("food_drink", "Food & Drink", "Food & Drink"),
    TRAVEL_PLACES("travel_places", "Travel & Places", "Travel & Places"),
    ACTIVITIES("activities", "Activities", "Activities"),
    OBJECTS("objects", "Objects", "Objects"),
    SYMBOLS("symbols", "Symbols", "Symbols"),
    FLAGS("flags", "Flags", "Flags"),
    COMPONENT("component", "Component", "Components");

    companion object {
        fun fromRawGroup(rawGroup: String): EmojiCategoryId? =
            entries.firstOrNull { it != RECENT && it.rawGroupName.equals(rawGroup.trim(), ignoreCase = true) }

        val unicodeOrder: List<EmojiCategoryId> = listOf(
            SMILEYS_EMOTION,
            PEOPLE_BODY,
            ANIMALS_NATURE,
            FOOD_DRINK,
            TRAVEL_PLACES,
            ACTIVITIES,
            OBJECTS,
            SYMBOLS,
            FLAGS,
            COMPONENT
        )
    }
}

/**
 * Single parsed emoji entry from Unicode Emoji 18.0 `emoji-test.txt`.
 */
data class EmojiEntry(
    val emoji: String,
    val codePointsHex: String,
    val status: EmojiStatus,
    val version: String,
    val name: String,
    val group: String,
    val subgroup: String,
    val categoryId: EmojiCategoryId,
    val isSkinToneVariant: Boolean,
    val isZwjSequence: Boolean,
    val isFlag: Boolean,
    val isGenderVariant: Boolean,
    val baseEmoji: String,
    val searchText: String,
    val searchTokens: List<String>
) {
    /** Stable key for deduplication and DiffUtil. */
    val id: String get() = emoji
}

/**
 * Subcategory block inside a Unicode category (e.g., `face-smiling`, `family`, `country-flag`).
 */
data class EmojiSubcategory(
    val id: String,
    val displayTitle: String,
    val categoryId: EmojiCategoryId,
    val entries: List<EmojiEntry>,
    val baseEntries: List<EmojiEntry>
)

/**
 * Complete Unicode category containing its ordered subcategories.
 */
data class EmojiCategory(
    val id: EmojiCategoryId,
    val displayTitle: String,
    val rawGroupName: String,
    val subcategories: List<EmojiSubcategory>
) {
    val allEntries: List<EmojiEntry> = subcategories.flatMap { it.entries }
    val baseEntries: List<EmojiEntry> = subcategories.flatMap { it.baseEntries }
}

/**
 * Full parsed result of `emoji-test.txt`.
 */
data class EmojiDataset(
    val unicodeVersion: String,
    val categories: List<EmojiCategory>,
    val allEntries: List<EmojiEntry>,
    val baseEntries: List<EmojiEntry>,
    val entryByEmoji: Map<String, EmojiEntry>,
    val canonicalByNormalizedKey: Map<String, String>,
    val skinToneVariantsByBase: Map<String, List<EmojiEntry>>
)

/**
 * RecyclerView row model for the native XML emoji picker grid.
 */
sealed class EmojiPickerItem {
    abstract val stableId: String

    data class CategoryHeader(
        val categoryId: EmojiCategoryId,
        val title: String
    ) : EmojiPickerItem() {
        override val stableId: String = "cat_${categoryId.id}"
    }

    data class SubcategoryHeader(
        val categoryId: EmojiCategoryId,
        val subcategoryId: String,
        val title: String
    ) : EmojiPickerItem() {
        override val stableId: String = "sub_${categoryId.id}_$subcategoryId"
    }

    data class EmojiCell(
        val entry: EmojiEntry,
        val sectionKey: String,
        val hasSkinToneVariants: Boolean,
        val isSelectedReaction: Boolean
    ) : EmojiPickerItem() {
        override val stableId: String = "emoji_${sectionKey}_${entry.emoji}"
    }

    data class EmptyState(
        val message: String
    ) : EmojiPickerItem() {
        override val stableId: String = "empty_state"
    }
}
