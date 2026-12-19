package com.msi.openchat.core.ai.tools

import java.util.Locale

/**
 * Natural-language multilingual (English, Bengali, Banglish) search intent detector and
 * query distiller. Converts conversational requests into clean, worldwide, recency-aware
 * search plans without forcing users to type rigid search keywords.
 */
object AISearchIntentResolver {

    enum class SearchIntentType {
        NONE,
        VIDEO,
        AUDIO,
        IMAGE,
        NEWS,
        WEB_LATEST,
        MULTI
    }

    data class SearchPlan(
        val intentType: SearchIntentType,
        val originalQuery: String,
        val distilledQuery: String,
        val wantsLatest: Boolean,
        val wantsVideo: Boolean,
        val wantsAudio: Boolean,
        val wantsImage: Boolean,
        val wantsNews: Boolean,
        val wantsWeb: Boolean,
        val preferredLang: String,
        val preferredRegion: String,
        val isBengali: Boolean
    ) {
        val isSearchIntent: Boolean
            get() = intentType != SearchIntentType.NONE
    }

    private val BENGALI_CHAR_REGEX = Regex("[\\u0980-\\u09FF]")
    private val YEAR_REGEX = Regex("\\b20(2[4-9]|3\\d)\\b")
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val PUNCT_EDGE_REGEX = Regex("^[\"'`.,!?;:()\\[\\]{}।]+|[\"'`.,!?;:()\\[\\]{}।]+$")

    private val VIDEO_TERMS = listOf(
        "video", "videos", "youtube", "yt", "clip", "clips", "trailer", "teaser",
        "vlog", "tutorial", "short film", "full movie", "movie scene", "music video",
        "mv", "reel", "reels", "shorts", "documentary", "highlight", "highlights",
        "ভিডিও", "ইউটিউব", "টিউটোরিয়াল", "টিউটোরিয়াল", "ট্রেলার", "ক্লিপ", "নাটক", "সিনেমা",
        "মুভি", "ব্লগ", "ভ্লগ", "রিভিউ", "হাইলাইট"
    )

    private val AUDIO_TERMS = listOf(
        "song", "songs", "music", "audio", "mp3", "track", "album", "playlist",
        "podcast", "soundtrack", "ost", "singer", "lyrics", "remix", "cover song",
        "gan", "gaan", "gojol", "gajal", "waz", "audio clip",
        "গান", "মিউজিক", "অডিও", "সঙ্গীত", "সংগীত", "গজল", "পডকাস্ট", "ট্র্যাক",
        "অ্যালবাম", "রিমিক্স", "কভার", "নাশীদ", "নাত", "ওয়াজ", "ওয়াজ"
    )

    private val SONG_VISUAL_TERMS = listOf(
        "song", "songs", "music", "gan", "gaan", "mv", "remix", "cover song",
        "গান", "মিউজিক", "গজল", "সঙ্গীত", "সংগীত"
    )

    private val IMAGE_TERMS = listOf(
        "image", "images", "photo", "photos", "picture", "pictures", "pic", "pics",
        "wallpaper", "wallpapers", "poster", "logo", "illustration", "drawing", "sketch",
        "ছবি", "ইমেজ", "ফটো", "পিক", "পিকচার", "ওয়ালপেপার", "ওয়ালপেপার", "পোস্টার"
    )

    private val NEWS_TERMS = listOf(
        "news", "headline", "headlines", "breaking", "update", "updates", "current event",
        "current events", "score", "live score", "match result", "election", "weather",
        "forecast", "stock", "price", "exchange rate", "dollar rate", "gold price",
        "khobor", "khabar", "shongbad", "songbad", "ajker",
        "খবর", "নিউজ", "সংবাদ", "ব্রেকিং", "আপডেট", "সর্বশেষ", "আজকের", "স্কোর",
        "লাইভ", "দাম", "বাজারদর", "আবহাওয়া", "আবহাওয়া", "নির্বাচন", "রেজাল্ট", "ফলাফল"
    )

    private val LATEST_TERMS = listOf(
        "latest", "new", "newest", "recent", "recently", "today", "today's", "tonight",
        "this week", "this month", "trending", "viral", "current", "currently", "live",
        "right now", "now", "breaking", "fresh", "upcoming", "released", "release",
        "just dropped", "top", "best", "notun", "ekhon", "samprotik", "sorbosesh",
        "নতুন", "সর্বশেষ", "আজকে", "আজকের", "আজ", "সাম্প্রতিক", "এখন", "এখনকার",
        "চলমান", "ট্রেন্ডিং", "ভাইরাল", "রিলিজ", "বের হয়েছে", "বের হয়েছে", "লেটেস্ট",
        "আপডেট", "আসছে", "আগামী"
    )

    private val EXPLICIT_SEARCH_TERMS = listOf(
        "search", "find", "look up", "lookup", "browse", "google", "online", "web",
        "internet", "worldwide", "fetch", "show me", "give me", "get me", "recommend",
        "suggest", "khuje", "khujo", "khuja", "search koro", "dekhao", "dao",
        "সার্চ", "খুঁজে", "খুজে", "খোঁজ", "খোজ", "অনলাইন", "অনলাইনে", "ইন্টারনেট",
        "ওয়েব", "ওয়েব", "গুগল", "দেখাও", "দেখান", "বের করো", "বের করুন", "লিংক দাও",
        "লিঙ্ক দাও", "পাওয়া যাবে", "পাওয়া যাবে"
    )

    private val NON_SEARCH_GUARD_TERMS = listOf(
        "summarize this chat", "summarize the chat", "summarize this message",
        "summarize our conversation", "polish this", "rewrite this", "translate this",
        "fix grammar", "write a python", "write python", "write kotlin", "write java",
        "write a function", "debug this code", "explain this code", "who am i",
        "send a message to", "call my friend", "change theme", "apply theme",
        "এই মেসেজ", "এই চ্যাট", "অনুবাদ করো", "কোড লেখো", "থিম পরিবর্তন", "মেসেজ পাঠাও"
    )

    private val ENGLISH_FILLER_PHRASES = listOf(
        "can you please", "could you please", "would you please", "will you please",
        "can you", "could you", "would you", "will you", "please", "kindly",
        "search the web for", "search on google for", "search online for",
        "search for me", "search for", "look up for me", "look up", "lookup",
        "find me", "find for me", "find out about", "find out", "find",
        "show me", "get me", "give me", "bring me", "fetch me", "fetch",
        "for me", "on the internet", "on google", "on youtube", "worldwide",
        "tell me about", "tell me", "what is the", "what are the", "do you know"
    )

    private val BANGLISH_FILLER_PHRASES = listOf(
        "amar jonno", "amake", "ektu", "ekta", "ekti", "kono",
        "khuje dao", "khuje din", "khuje ber koro", "khuje ber korun", "khuje dibe",
        "search kore dao", "search kore din", "search koro", "search korun",
        "dekhao", "dekhan", "ber kore dao", "ber koro", "janao", "janan",
        "link dao", "link din", "please", "pls", "somporke", "bepare", "niye",
        "dao", "din", "dibe", "parbe", "parben", "hobe", "koro", "korun"
    )

    private val BENGALI_FILLER_PHRASES = listOf(
        "আমার জন্য", "আমাকে", "একটা", "একটি", "কোনো", "কোন", "একটু", "দয়া করে", "দয়া করে",
        "খুঁজে বের করে দাও", "খুঁজে বের করো", "খুঁজে বের করুন", "খুঁজে দাও", "খুঁজে দিন", "খুঁজে দেবে", "খুঁজে দিবে",
        "খুজে বের করো", "খুজে দাও", "খুজে দিন",
        "সার্চ করে দাও", "সার্চ করে দিন", "সার্চ করো", "সার্চ করুন", "সার্চ",
        "দেখাও", "দেখান", "বলো", "বলুন", "জানাও", "জানান",
        "বের করে দাও", "বের করো", "বের করুন", "লিংক দাও", "লিঙ্ক দাও",
        "সম্পর্কে", "ব্যাপারে", "নিয়ে", "নিয়ে", "দাও", "দিন", "দিতে পারবে", "পারবে", "পারবেন",
        "অনলাইনে", "ইন্টারনেটে", "ওয়েবে", "ওয়েবে", "গুগলে", "প্লিজ", "একটা ভালো", "একটি ভালো"
    )

    private val LEADING_ENGLISH_ARTICLES = Regex("^(?:a|an|the|some|any|good|best)\\s+", RegexOption.IGNORE_CASE)
    private val GENERIC_MEDIA_ONLY_WORDS = setOf(
        "video", "videos", "song", "songs", "music", "audio", "image", "images", "photo", "photos",
        "pic", "pics", "news", "update", "updates", "gan", "gaan", "khobor", "new", "latest", "recent",
        "today", "trending", "best", "top", "good", "nice", "fresh", "please", "me", "for", "a", "an", "the",
        "ভিডিও", "গান", "মিউজিক", "অডিও", "ছবি", "ইমেজ", "ফটো", "খবর", "নিউজ", "সংবাদ",
        "নতুন", "সর্বশেষ", "আজকের", "আজকে", "ভালো", "ভাল", "সেরা", "ট্রেন্ডিং", "লেটেস্ট"
    )

    @JvmStatic
    fun analyze(rawPrompt: String?): SearchPlan {
        val original = rawPrompt?.trim().orEmpty()
        val isBengali = BENGALI_CHAR_REGEX.containsMatchIn(original)
        val lang = if (isBengali) "bn" else "en"
        val region = if (isBengali) "BD" else "US"

        if (original.length < 3) {
            return SearchPlan(
                intentType = SearchIntentType.NONE,
                originalQuery = original,
                distilledQuery = original,
                wantsLatest = false,
                wantsVideo = false,
                wantsAudio = false,
                wantsImage = false,
                wantsNews = false,
                wantsWeb = false,
                preferredLang = lang,
                preferredRegion = region,
                isBengali = isBengali
            )
        }

        val lower = original.lowercase(Locale.ROOT)
        // Guard against purely in-app tasks or simple greetings
        if (isNonSearchRequest(lower)) {
            return SearchPlan(
                intentType = SearchIntentType.NONE,
                originalQuery = original,
                distilledQuery = original,
                wantsLatest = false,
                wantsVideo = false,
                wantsAudio = false,
                wantsImage = false,
                wantsNews = false,
                wantsWeb = false,
                preferredLang = lang,
                preferredRegion = region,
                isBengali = isBengali
            )
        }

        val hasVideo = matchesAnyTerm(lower, VIDEO_TERMS)
        val hasAudio = matchesAnyTerm(lower, AUDIO_TERMS)
        val hasSongVisual = matchesAnyTerm(lower, SONG_VISUAL_TERMS)
        val hasImage = matchesAnyTerm(lower, IMAGE_TERMS)
        val hasNews = matchesAnyTerm(lower, NEWS_TERMS)
        val hasLatest = matchesAnyTerm(lower, LATEST_TERMS) || YEAR_REGEX.containsMatchIn(lower)
        val hasExplicitSearch = matchesAnyTerm(lower, EXPLICIT_SEARCH_TERMS)

        // Question-like live web trigger (e.g., "who won yesterday's match", "today's weather in Dhaka")
        val looksLikeLiveQuestion = (hasLatest && (lower.contains("?") || lower.contains("কী") || lower.contains("কে")
                || lower.contains("কোথায়") || lower.contains("কোথায়") || lower.contains("কখন") || lower.contains("কত")
                || lower.startsWith("who ") || lower.startsWith("what ") || lower.startsWith("when ")
                || lower.startsWith("where ") || lower.startsWith("how much ") || lower.startsWith("which ")))

        val wantsVideo = hasVideo || hasSongVisual
        val wantsAudio = hasAudio
        val wantsImage = hasImage
        val wantsNews = hasNews
        val wantsWeb = hasExplicitSearch || hasNews || looksLikeLiveQuestion ||
                (hasLatest && !wantsVideo && !wantsAudio && !wantsImage)

        val anySignal = wantsVideo || wantsAudio || wantsImage || wantsNews || wantsWeb
        if (!anySignal) {
            return SearchPlan(
                intentType = SearchIntentType.NONE,
                originalQuery = original,
                distilledQuery = original,
                wantsLatest = false,
                wantsVideo = false,
                wantsAudio = false,
                wantsImage = false,
                wantsNews = false,
                wantsWeb = false,
                preferredLang = lang,
                preferredRegion = region,
                isBengali = isBengali
            )
        }

        // Pure "find me a video" or "new song" counts as media intent; don't spam irrelevant web results
        // unless explicit news/web/search signal without media or multi-signal was asked.
        val effectiveWeb = when {
            wantsNews -> true
            hasExplicitSearch && !wantsVideo && !wantsAudio && !wantsImage -> true
            looksLikeLiveQuestion -> true
            !wantsVideo && !wantsAudio && !wantsImage -> true
            else -> false
        }

        val activeKinds = listOf(wantsVideo, wantsAudio, wantsImage, wantsNews, effectiveWeb && !wantsNews).count { it }
        val intentType = when {
            activeKinds >= 2 && !(wantsNews && effectiveWeb && !wantsVideo && !wantsAudio && !wantsImage) ->
                SearchIntentType.MULTI
            wantsNews -> SearchIntentType.NEWS
            wantsVideo -> SearchIntentType.VIDEO
            wantsAudio -> SearchIntentType.AUDIO
            wantsImage -> SearchIntentType.IMAGE
            else -> SearchIntentType.WEB_LATEST
        }

        val distilled = distillQuery(
            original = original,
            wantsVideo = wantsVideo,
            wantsAudio = wantsAudio,
            wantsImage = wantsImage,
            wantsNews = wantsNews,
            wantsLatest = hasLatest,
            isBengali = isBengali
        )

        return SearchPlan(
            intentType = intentType,
            originalQuery = original,
            distilledQuery = distilled,
            wantsLatest = hasLatest || wantsNews,
            wantsVideo = wantsVideo,
            wantsAudio = wantsAudio,
            wantsImage = wantsImage,
            wantsNews = wantsNews,
            wantsWeb = effectiveWeb,
            preferredLang = lang,
            preferredRegion = region,
            isBengali = isBengali
        )
    }

    private fun isNonSearchRequest(lower: String): Boolean {
        val trimmed = lower.trim().replace(PUNCT_EDGE_REGEX, "")
        if (trimmed in setOf(
                "hi", "hello", "hey", "assalamu alaikum", "salam", "good morning", "good evening",
                "good night", "how are you", "thanks", "thank you", "ok", "okay", "bye",
                "হাই", "হ্যালো", "হেলো", "সালাম", "কেমন আছো", "কেমন আছেন", "ধন্যবাদ", "ঠিক আছে"
            )
        ) {
            return true
        }
        return NON_SEARCH_GUARD_TERMS.any { lower.contains(it) }
    }

    private fun matchesAnyTerm(lower: String, terms: List<String>): Boolean {
        for (term in terms) {
            if (isAsciiWord(term)) {
                if (term.contains(' ')) {
                    if (lower.contains(term)) return true
                } else {
                    val pattern = Regex("(?<![a-z0-9])${Regex.escape(term)}(?![a-z0-9])")
                    if (pattern.containsMatchIn(lower)) return true
                }
            } else {
                if (lower.contains(term)) return true
            }
        }
        return false
    }

    private fun isAsciiWord(s: String): Boolean {
        return s.all { it.code < 128 }
    }

    internal fun distillQuery(
        original: String,
        wantsVideo: Boolean,
        wantsAudio: Boolean,
        wantsImage: Boolean,
        wantsNews: Boolean,
        wantsLatest: Boolean,
        isBengali: Boolean
    ): String {
        var working = " $original "

        // Strip Bengali conversational wrappers (longest first)
        for (phrase in BENGALI_FILLER_PHRASES.sortedByDescending { it.length }) {
            working = working.replace(phrase, " ")
        }
        // Strip Banglish wrappers (longest first)
        for (phrase in BANGLISH_FILLER_PHRASES.sortedByDescending { it.length }) {
            val regex = Regex("(?i)(?<![a-z0-9])${Regex.escape(phrase)}(?![a-z0-9])")
            working = working.replace(regex, " ")
        }
        // Strip English conversational wrappers (longest first)
        for (phrase in ENGLISH_FILLER_PHRASES.sortedByDescending { it.length }) {
            val regex = Regex("(?i)(?<![a-z0-9])${Regex.escape(phrase)}(?![a-z0-9])")
            working = working.replace(regex, " ")
        }

        working = working
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
            .replace(PUNCT_EDGE_REGEX, "")
            .trim()

        // Trim leftover leading articles only if substantive words follow
        var stripAttempt = working.replace(LEADING_ENGLISH_ARTICLES, "").trim()
        if (stripAttempt.isNotEmpty()) {
            working = stripAttempt
        }

        val tokens = working.split(" ").filter { it.isNotBlank() }
        val substantiveTokens = tokens.filterNot { tok ->
            tok.lowercase(Locale.ROOT).replace(PUNCT_EDGE_REGEX, "") in GENERIC_MEDIA_ONLY_WORDS
        }

        // If user only said "new song" / "নতুন গান" / "latest news" with no artist or topic,
        // synthesize a smart worldwide recency query rather than leaving an empty or too-generic string.
        val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR).coerceAtLeast(2025)
        if (substantiveTokens.isEmpty()) {
            return when {
                wantsAudio && wantsVideo -> if (isBengali) "new bangla song $currentYear" else "latest new songs $currentYear"
                wantsNews -> if (isBengali) "বাংলাদেশ সর্বশেষ খবর" else "latest world news today"
                wantsVideo -> if (isBengali) "new trending bangla video $currentYear" else "latest trending videos $currentYear"
                wantsImage -> if (isBengali) "high resolution photography" else "latest featured photography"
                else -> original.replace(MULTI_SPACE_REGEX, " ").trim()
            }
        }

        // Keep cleaned query concise and natural for search engines
        var result = working.replace(MULTI_SPACE_REGEX, " ").trim()
        if (wantsLatest && !YEAR_REGEX.containsMatchIn(result) && (wantsVideo || wantsAudio)) {
            val lowerResult = result.lowercase(Locale.ROOT)
            if (!lowerResult.contains("latest") && !lowerResult.contains("new") && !result.contains("নতুন") && !result.contains("সর্বশেষ")) {
                result = "$result $currentYear"
            } else if (!isBengali) {
                result = "$result $currentYear"
            }
        }
        return result.ifBlank { original }
    }
}
