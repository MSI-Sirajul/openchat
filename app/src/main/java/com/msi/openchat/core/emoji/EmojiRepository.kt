package com.msi.openchat.core.emoji

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Thread-safe repository for the official Unicode Emoji 18.0 dataset (`assets/emoji-test.txt`).
 *
 * Responsibilities:
 * - Lazy background loading and in-memory caching of all parsed categories & entries
 * - Fast multi-token emoji search across names, subgroups, categories, and flags/professions/families
 * - Skin-tone variation lookup linked to base emojis
 * - Persistent recently-used emoji history (MRU order, deduplicated, capped)
 * - Canonical emoji normalization (minimally-qualified / unqualified -> fully-qualified)
 */
class EmojiRepository(
    context: Context,
    private val assetPath: String = DEFAULT_ASSET_PATH,
    prefsName: String = PREFS_NAME
) {
    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val loadMutex = Mutex()

    @Volatile
    private var cachedDataset: EmojiDataset? = null

    private val _recentEmojisFlow = MutableStateFlow(loadRecentEmojisFromPrefs())
    val recentEmojisFlow: StateFlow<List<String>> = _recentEmojisFlow.asStateFlow()

    val isLoaded: Boolean get() = cachedDataset != null

    /**
     * Loads and caches `assets/emoji-test.txt` on [Dispatchers.IO].
     * Subsequent calls return immediately from memory.
     */
    suspend fun loadDataset(): EmojiDataset {
        cachedDataset?.let { return it }
        return loadMutex.withLock {
            cachedDataset?.let { return@withLock it }
            withContext(Dispatchers.IO) {
                loadDatasetSyncLocked()
            }
        }
    }

    /**
     * Synchronous loader for callers already on a background thread or tests.
     */
    fun loadDatasetBlocking(): EmojiDataset {
        cachedDataset?.let { return it }
        synchronized(this) {
            cachedDataset?.let { return it }
            return loadDatasetSyncLocked()
        }
    }

    private fun loadDatasetSyncLocked(): EmojiDataset {
        val dataset = appContext.assets.open(assetPath).use { stream ->
            EmojiDatasetParser.parse(stream)
        }
        cachedDataset = dataset
        return dataset
    }

    fun getDatasetOrNull(): EmojiDataset? = cachedDataset

    /**
     * Returns all Unicode 18.0 categories in CLDR order.
     */
    suspend fun getCategories(): List<EmojiCategory> = loadDataset().categories

    /**
     * Returns a single Unicode category by ID.
     */
    suspend fun getCategory(categoryId: EmojiCategoryId): EmojiCategory? {
        return loadDataset().categories.firstOrNull { it.id == categoryId }
    }

    /**
     * Searches across ALL Unicode 18.0 emojis (including skin tones, ZWJ sequences, families,
     * professions, gender variations, flags, and components).
     *
     * Multi-word queries require every token to match name/subgroup/group/keywords.
     * When [includeSkinToneVariants] is `false`, skin-tone duplicates are filtered out unless
     * the query explicitly mentions skin tone or a modifier word.
     */
    suspend fun search(
        query: String,
        includeSkinToneVariants: Boolean = false,
        maxResults: Int = DEFAULT_MAX_SEARCH_RESULTS
    ): List<EmojiEntry> {
        val dataset = loadDataset()
        return searchInDataset(dataset, query, includeSkinToneVariants, maxResults)
    }

    fun searchInDataset(
        dataset: EmojiDataset,
        query: String,
        includeSkinToneVariants: Boolean = false,
        maxResults: Int = DEFAULT_MAX_SEARCH_RESULTS
    ): List<EmojiEntry> {
        val trimmed = query.trim().lowercase(Locale.ROOT)
        if (trimmed.isEmpty()) {
            return if (includeSkinToneVariants) dataset.allEntries else dataset.baseEntries
        }

        // Exact emoji match shortcut
        val canonicalExact = canonicalize(trimmed, dataset)
        dataset.entryByEmoji[canonicalExact]?.let { return listOf(it) }

        val queryTokens = trimmed
            .split(QUERY_SPLIT_REGEX)
            .filter { it.isNotBlank() }
        if (queryTokens.isEmpty()) return emptyList()

        val queryRequestsSkinTone = queryTokens.any {
            it == "skin" || it == "tone" || it == "light" || it == "medium" || it == "dark"
        }
        val pool = if (includeSkinToneVariants || queryRequestsSkinTone) {
            dataset.allEntries
        } else {
            dataset.baseEntries
        }

        val exactPrefixMatches = ArrayList<EmojiEntry>()
        val tokenPrefixMatches = ArrayList<EmojiEntry>()
        val substringMatches = ArrayList<EmojiEntry>()

        for (entry in pool) {
            if (entry.emoji == trimmed) {
                exactPrefixMatches.add(0, entry)
                continue
            }
            val allMatch = queryTokens.all { q ->
                entry.searchText.contains(q)
            }
            if (!allMatch) continue

            val lowerName = entry.name.lowercase(Locale.ROOT)
            when {
                lowerName.startsWith(trimmed) -> exactPrefixMatches.add(entry)
                queryTokens.all { q -> entry.searchTokens.any { t -> t.startsWith(q) } } -> {
                    tokenPrefixMatches.add(entry)
                }
                else -> substringMatches.add(entry)
            }
        }

        val combined = ArrayList<EmojiEntry>(
            (exactPrefixMatches.size + tokenPrefixMatches.size + substringMatches.size).coerceAtMost(maxResults)
        )
        for (list in listOf(exactPrefixMatches, tokenPrefixMatches, substringMatches)) {
            for (item in list) {
                if (combined.size >= maxResults) return combined
                combined.add(item)
            }
        }
        return combined
    }

    /**
     * Returns the base emoji followed by all skin-tone variations for [emoji] (if any exist).
     */
    fun getSkinToneOptions(emoji: String): List<EmojiEntry> {
        val dataset = cachedDataset ?: return emptyList()
        val entry = dataset.entryByEmoji[canonicalize(emoji, dataset)] ?: return emptyList()
        val baseKey = entry.baseEmoji
        val baseEntry = dataset.entryByEmoji[baseKey] ?: entry
        val variants = dataset.skinToneVariantsByBase[baseKey].orEmpty()
        if (variants.isEmpty()) return emptyList()
        return buildList(1 + variants.size) {
            add(baseEntry)
            variants.forEach { if (it.emoji != baseEntry.emoji) add(it) }
        }
    }

    fun hasSkinToneVariants(emoji: String): Boolean {
        val dataset = cachedDataset ?: return false
        val canonical = canonicalize(emoji, dataset)
        val entry = dataset.entryByEmoji[canonical] ?: return false
        return !dataset.skinToneVariantsByBase[entry.baseEmoji].isNullOrEmpty()
    }

    /**
     * Normalizes an emoji string to its fully-qualified Unicode 18.0 representation when known.
     */
    fun canonicalize(rawEmoji: String, dataset: EmojiDataset? = cachedDataset): String {
        val trimmed = rawEmoji.trim()
        if (trimmed.isEmpty()) return ""
        val ds = dataset ?: return trimmed
        if (ds.entryByEmoji.containsKey(trimmed)) return trimmed
        return ds.canonicalByNormalizedKey[EmojiDatasetParser.normalizeEmojiKey(trimmed)] ?: trimmed
    }

    /**
     * Looks up full metadata for a single emoji, if present in the dataset.
     */
    fun findEntry(rawEmoji: String): EmojiEntry? {
        val dataset = cachedDataset ?: return null
        return dataset.entryByEmoji[canonicalize(rawEmoji, dataset)]
    }

    /**
     * Returns recently used emojis in MRU order (most recent first).
     */
    fun getRecentEmojis(): List<String> = _recentEmojisFlow.value

    /**
     * Returns recently used emojis resolved as [EmojiEntry] objects (when dataset is loaded).
     */
    suspend fun getRecentEntries(): List<EmojiEntry> {
        val dataset = loadDataset()
        return _recentEmojisFlow.value.mapNotNull { raw ->
            val canonical = canonicalize(raw, dataset)
            dataset.entryByEmoji[canonical]
        }
    }

    /**
     * Records an emoji as recently used, moving it to index 0 and trimming to [MAX_RECENT_EMOJIS].
     */
    fun recordRecentEmoji(rawEmoji: String) {
        val trimmed = rawEmoji.trim()
        if (trimmed.isEmpty()) return
        val canonical = canonicalize(trimmed)
        val updated = buildList {
            add(canonical)
            _recentEmojisFlow.value.forEach { existing ->
                if (existing != canonical && size < MAX_RECENT_EMOJIS) {
                    add(existing)
                }
            }
        }
        _recentEmojisFlow.value = updated
        prefs.edit()
            .putString(KEY_RECENT_EMOJIS, updated.joinToString(RECENT_SEPARATOR))
            .apply()
    }

    fun clearRecentEmojis() {
        _recentEmojisFlow.value = emptyList()
        prefs.edit().remove(KEY_RECENT_EMOJIS).apply()
    }

    private fun loadRecentEmojisFromPrefs(): List<String> {
        val raw = prefs.getString(KEY_RECENT_EMOJIS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(RECENT_SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_RECENT_EMOJIS)
    }

    companion object {
        const val DEFAULT_ASSET_PATH = "emoji-test.txt"
        const val PREFS_NAME = "openchat_emoji_prefs"
        private const val KEY_RECENT_EMOJIS = "recent_emojis_v1"
        private const val RECENT_SEPARATOR = "\u001F"
        const val MAX_RECENT_EMOJIS = 42
        const val DEFAULT_MAX_SEARCH_RESULTS = 400
        private val QUERY_SPLIT_REGEX = Regex("""\s+""")
    }
}
