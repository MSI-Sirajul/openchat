package com.msi.openchat.core.emoji

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.Locale

/**
 * Parses the official Unicode Emoji 18.0 `emoji-test.txt` (UTS #51 format).
 *
 * Extracts:
 * - All 10 Unicode groups & every subgroup in CLDR order
 * - Fully-qualified emojis and Emoji_Component entries (skin tones, hair styles)
 * - Skin-tone variations linked back to their base emoji (supports multi-person ZWJ sequences)
 * - Gender variations, family combinations, professions, flags & ZWJ sequences
 * - Normalization map from minimally-qualified / unqualified sequences to their fully-qualified form
 */
object EmojiDatasetParser {

    private const val VARIATION_SELECTOR_16 = 0xFE0F
    private const val ZWJ = 0x200D
    private const val SKIN_TONE_START = 0x1F3FB
    private const val SKIN_TONE_END = 0x1F3FF
    private const val REGIONAL_INDICATOR_START = 0x1F1E6
    private const val REGIONAL_INDICATOR_END = 0x1F1FF

    private val VERSION_HEADER_REGEX = Regex("""^#\s*Version:\s*([0-9]+(?:\.[0-9]+)*)""")
    private val COMMENT_PAYLOAD_REGEX = Regex("""^(\S+)\s+(E[0-9]+(?:\.[0-9]+)?)\s+(.+)$""")
    private val TOKEN_SPLIT_REGEX = Regex("""[^a-z0-9]+""")

    private val SKIN_TONE_NAME_PATTERNS = listOf(
        "medium-light skin tone",
        "medium-dark skin tone",
        "light skin tone",
        "medium skin tone",
        "dark skin tone"
    )

    private val GENDER_WORDS = setOf("woman", "women", "man", "men", "female", "male")

    private val SUBGROUP_TITLE_OVERRIDES = mapOf(
        "face-smiling" to "Smiling Faces",
        "face-affection" to "Affection",
        "face-tongue" to "Tongue & Playful",
        "face-hand" to "Hands & Faces",
        "face-neutral-skeptical" to "Neutral & Skeptical",
        "face-sleepy" to "Sleepy",
        "face-unwell" to "Unwell",
        "face-hat" to "Hats",
        "face-glasses" to "Glasses",
        "face-concerned" to "Concerned",
        "face-negative" to "Negative",
        "face-costume" to "Costumes & Creatures",
        "cat-face" to "Cat Faces",
        "monkey-face" to "Monkey Faces",
        "heart" to "Hearts",
        "emotion" to "Emotions",
        "hand-fingers-open" to "Open Hands",
        "hand-fingers-partial" to "Hand Signs",
        "hand-single-finger" to "Pointing",
        "hand-fingers-closed" to "Closed Hands & Fists",
        "hands" to "Hands Together",
        "hand-prop" to "Hand Props",
        "body-parts" to "Body Parts",
        "person" to "People",
        "person-gesture" to "Gestures",
        "person-role" to "Professions & Roles",
        "person-fantasy" to "Fantasy",
        "person-activity" to "Activities",
        "person-sport" to "Sports",
        "person-resting" to "Resting",
        "family" to "Family & Couples",
        "person-symbol" to "People Symbols",
        "skin-tone" to "Skin Tones",
        "hair-style" to "Hair Styles",
        "animal-mammal" to "Mammals",
        "animal-bird" to "Birds",
        "animal-amphibian" to "Amphibians",
        "animal-reptile" to "Reptiles",
        "animal-marine" to "Marine Animals",
        "animal-bug" to "Bugs & Insects",
        "plant-flower" to "Flowers",
        "plant-other" to "Plants & Trees",
        "food-fruit" to "Fruits",
        "food-vegetable" to "Vegetables",
        "food-prepared" to "Prepared Food",
        "food-asian" to "Asian Food",
        "food-sweet" to "Sweets & Desserts",
        "drink" to "Drinks",
        "dishware" to "Dishware",
        "place-map" to "Maps & Globes",
        "place-geographic" to "Geography",
        "place-building" to "Buildings",
        "place-religious" to "Religious Places",
        "place-other" to "Places",
        "transport-ground" to "Ground Transport",
        "transport-water" to "Water Transport",
        "transport-air" to "Air & Space",
        "hotel" to "Hotel",
        "time" to "Time",
        "sky-weather" to "Sky & Weather",
        "event" to "Events & Holidays",
        "award-medal" to "Awards & Medals",
        "sport" to "Sports",
        "game" to "Games",
        "arts-crafts" to "Arts & Crafts",
        "clothing" to "Clothing",
        "sound" to "Sound",
        "music" to "Music",
        "musical-instrument" to "Instruments",
        "phone" to "Phone",
        "computer" to "Computer",
        "light-video" to "Light & Video",
        "book-paper" to "Books & Paper",
        "money" to "Money",
        "mail" to "Mail",
        "writing" to "Writing",
        "office" to "Office",
        "lock" to "Lock & Security",
        "tool" to "Tools",
        "science" to "Science",
        "medical" to "Medical",
        "household" to "Household",
        "other-object" to "Other Objects",
        "transport-sign" to "Transport Signs",
        "warning" to "Warnings",
        "arrow" to "Arrows",
        "religion" to "Religion",
        "zodiac" to "Zodiac",
        "av-symbol" to "Audio & Video",
        "gender" to "Gender",
        "math" to "Math",
        "punctuation" to "Punctuation",
        "currency" to "Currency",
        "other-symbol" to "Other Symbols",
        "keycap" to "Keycaps",
        "alphanum" to "Alphanumeric",
        "geometric" to "Shapes & Colors",
        "flag" to "Flags",
        "country-flag" to "Country Flags",
        "subdivision-flag" to "Regional Flags"
    )

    fun parse(inputStream: InputStream): EmojiDataset {
        BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8)).use { reader ->
            return parseLines(reader.lineSequence())
        }
    }

    fun parseText(text: String): EmojiDataset {
        return parseLines(text.lineSequence())
    }

    fun parseLines(lines: Sequence<String>): EmojiDataset {
        var unicodeVersion = "18.0"
        var currentGroupRaw = ""
        var currentCategoryId: EmojiCategoryId? = null
        var currentSubgroupRaw = ""

        val categoryOrder = linkedMapOf<EmojiCategoryId, LinkedHashMap<String, MutableList<EmojiEntry>>>()
        val allEntries = ArrayList<EmojiEntry>(4000)
        val baseEntries = ArrayList<EmojiEntry>(2000)
        val entryByEmoji = LinkedHashMap<String, EmojiEntry>(4000)
        val canonicalByNormalizedKey = HashMap<String, String>(6000)
        val baseByStrippedCodePoints = HashMap<String, EmojiEntry>(2000)
        val baseByNormalizedName = HashMap<String, EmojiEntry>(2000)
        val skinToneVariantsByBase = LinkedHashMap<String, MutableList<EmojiEntry>>()
        var lastBaseEntryInSubgroup: EmojiEntry? = null

        val pendingNonQualified = ArrayList<Pair<String, String>>() // stripped/raw -> name

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            if (line.startsWith("#")) {
                when {
                    line.startsWith("# group:") -> {
                        currentGroupRaw = line.removePrefix("# group:").trim()
                        currentCategoryId = EmojiCategoryId.fromRawGroup(currentGroupRaw)
                        lastBaseEntryInSubgroup = null
                    }
                    line.startsWith("# subgroup:") -> {
                        currentSubgroupRaw = line.removePrefix("# subgroup:").trim()
                        lastBaseEntryInSubgroup = null
                    }
                    else -> {
                        val match = VERSION_HEADER_REGEX.find(line)
                        if (match != null) {
                            unicodeVersion = match.groupValues[1]
                        }
                    }
                }
                continue
            }

            val semicolonIdx = line.indexOf(';')
            val hashIdx = line.indexOf('#', startIndex = semicolonIdx.coerceAtLeast(0))
            if (semicolonIdx <= 0 || hashIdx <= semicolonIdx) continue

            val codePointsHex = line.substring(0, semicolonIdx).trim()
            val statusRaw = line.substring(semicolonIdx + 1, hashIdx).trim()
            val status = EmojiStatus.fromRaw(statusRaw) ?: continue
            val payload = line.substring(hashIdx + 1).trim()
            val payloadMatch = COMMENT_PAYLOAD_REGEX.find(payload) ?: continue

            val emoji = payloadMatch.groupValues[1]
            val version = payloadMatch.groupValues[2]
            val name = payloadMatch.groupValues[3].trim()

            // Collect minimally-qualified / unqualified only for canonical normalization lookups
            if (status == EmojiStatus.MINIMALLY_QUALIFIED || status == EmojiStatus.UNQUALIFIED) {
                pendingNonQualified.add(emoji to name)
                continue
            }

            val categoryId = currentCategoryId ?: continue
            val subgroup = currentSubgroupRaw.ifBlank { "other" }
            val codePoints = parseCodePoints(codePointsHex)

            val hasSkinToneModifier = categoryId != EmojiCategoryId.COMPONENT &&
                codePoints.any { it in SKIN_TONE_START..SKIN_TONE_END }
            val isZwj = codePoints.any { it == ZWJ }
            val isFlag = categoryId == EmojiCategoryId.FLAGS ||
                codePoints.count { it in REGIONAL_INDICATOR_START..REGIONAL_INDICATOR_END } >= 2
            val lowerName = name.lowercase(Locale.ROOT)
            val isGenderVariant = hasGenderToken(lowerName)

            val strippedKey = stripSkinToneAndVs16(codePoints)
            val normalizedBaseName = stripSkinToneFromName(lowerName)

            val baseEmoji: String = if (hasSkinToneModifier) {
                val byCodePoints = baseByStrippedCodePoints[strippedKey]?.emoji
                val byName = baseByNormalizedName[normalizedBaseName]?.emoji
                byCodePoints ?: byName ?: lastBaseEntryInSubgroup?.emoji ?: emoji
            } else {
                emoji
            }

            val subgroupTitle = formatSubgroupTitle(subgroup)
            val searchText = buildString {
                append(lowerName)
                append(' ')
                append(subgroup.replace('-', ' '))
                append(' ')
                append(subgroupTitle.lowercase(Locale.ROOT))
                append(' ')
                append(currentGroupRaw.lowercase(Locale.ROOT))
                if (isFlag) append(" flag")
                if (isZwj) append(" zwj")
                if (subgroup == "family") append(" family")
                if (subgroup == "person-role") append(" profession job")
            }
            val searchTokens = searchText
                .split(TOKEN_SPLIT_REGEX)
                .filter { it.isNotBlank() }
                .distinct()

            val entry = EmojiEntry(
                emoji = emoji,
                codePointsHex = codePointsHex,
                status = status,
                version = version,
                name = name,
                group = currentGroupRaw,
                subgroup = subgroup,
                categoryId = categoryId,
                isSkinToneVariant = hasSkinToneModifier,
                isZwjSequence = isZwj,
                isFlag = isFlag,
                isGenderVariant = isGenderVariant,
                baseEmoji = baseEmoji,
                searchText = searchText,
                searchTokens = searchTokens
            )

            // Guard against any duplicate emoji key while preserving CLDR order
            if (entryByEmoji.containsKey(emoji)) continue
            entryByEmoji[emoji] = entry
            canonicalByNormalizedKey[normalizeEmojiKey(emoji)] = emoji

            val subgroupMap = categoryOrder.getOrPut(categoryId) { LinkedHashMap() }
            subgroupMap.getOrPut(subgroup) { ArrayList() }.add(entry)
            allEntries.add(entry)

            if (!hasSkinToneModifier) {
                baseEntries.add(entry)
                baseByStrippedCodePoints.putIfAbsent(strippedKey, entry)
                baseByNormalizedName.putIfAbsent(lowerName, entry)
                lastBaseEntryInSubgroup = entry
            } else if (baseEmoji != emoji) {
                val list = skinToneVariantsByBase.getOrPut(baseEmoji) { ArrayList() }
                if (list.none { it.emoji == emoji }) {
                    list.add(entry)
                }
            }
        }

        // Map minimally-qualified / unqualified forms to their fully-qualified canonical emoji
        for ((altEmoji, altName) in pendingNonQualified) {
            val normalizedAlt = normalizeEmojiKey(altEmoji)
            if (canonicalByNormalizedKey.containsKey(normalizedAlt)) continue
            val matchByName = allEntries.firstOrNull { it.name.equals(altName, ignoreCase = true) }
            if (matchByName != null) {
                canonicalByNormalizedKey[normalizedAlt] = matchByName.emoji
            }
        }

        // Assemble categories in canonical Unicode order
        val categories = ArrayList<EmojiCategory>(EmojiCategoryId.unicodeOrder.size)
        for (catId in EmojiCategoryId.unicodeOrder) {
            val subgroupMap = categoryOrder[catId] ?: continue
            val subcategories = subgroupMap.map { (subId, entries) ->
                EmojiSubcategory(
                    id = subId,
                    displayTitle = formatSubgroupTitle(subId),
                    categoryId = catId,
                    entries = entries.toList(),
                    baseEntries = entries.filterNot { it.isSkinToneVariant }
                )
            }
            if (subcategories.isNotEmpty()) {
                categories.add(
                    EmojiCategory(
                        id = catId,
                        displayTitle = catId.displayTitle,
                        rawGroupName = catId.rawGroupName,
                        subcategories = subcategories
                    )
                )
            }
        }

        return EmojiDataset(
            unicodeVersion = unicodeVersion,
            categories = categories,
            allEntries = allEntries,
            baseEntries = baseEntries,
            entryByEmoji = entryByEmoji,
            canonicalByNormalizedKey = canonicalByNormalizedKey,
            skinToneVariantsByBase = skinToneVariantsByBase.mapValues { it.value.toList() }
        )
    }

    /** Formats a subgroup slug (e.g. `face-smiling`) to a readable section heading. */
    fun formatSubgroupTitle(subgroup: String): String {
        SUBGROUP_TITLE_OVERRIDES[subgroup]?.let { return it }
        return subgroup
            .split('-', '_')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part ->
                part.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
                }
            }
    }

    /** Strips Variation Selector 16 (`FE0F`) for canonical lookup across keyboard variants. */
    fun normalizeEmojiKey(emoji: String): String {
        val sb = StringBuilder(emoji.length)
        var i = 0
        while (i < emoji.length) {
            val cp = emoji.codePointAt(i)
            if (cp != VARIATION_SELECTOR_16) {
                sb.appendCodePoint(cp)
            }
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    private fun parseCodePoints(hexList: String): IntArray {
        val parts = hexList.split(' ').filter { it.isNotBlank() }
        return IntArray(parts.size) { idx -> parts[idx].toInt(16) }
    }

    private fun stripSkinToneAndVs16(codePoints: IntArray): String {
        val sb = StringBuilder(codePoints.size)
        for (cp in codePoints) {
            if (cp == VARIATION_SELECTOR_16) continue
            if (cp in SKIN_TONE_START..SKIN_TONE_END) continue
            sb.appendCodePoint(cp)
        }
        return sb.toString()
    }

    private fun stripSkinToneFromName(lowerName: String): String {
        var result = lowerName
        for (pattern in SKIN_TONE_NAME_PATTERNS) {
            result = result
                .replace(": $pattern,", ":")
                .replace(": $pattern", "")
                .replace(", $pattern", "")
                .replace(pattern, "")
        }
        return result
            .replace(Regex("""\s+"""), " ")
            .replace(Regex(""":\s*$"""), "")
            .trim()
    }

    private fun hasGenderToken(lowerName: String): Boolean {
        val tokens = lowerName.split(TOKEN_SPLIT_REGEX)
        return tokens.any { it in GENDER_WORDS }
    }
}
