package com.msi.openchat.feature.ai.media

import com.msi.openchat.core.ai.provider.AIHttpClient
import java.net.URI
import java.util.Locale

/**
 * Safely extracts and validates public HTTPS media & web link items from AI chat responses
 * for rich in-app previews and inline playback. Rejects unsafe schemes and private/local IPs.
 */
object AiMediaExtractor {

    const val MAX_CARDS_PER_MESSAGE = 4

    sealed class AiMediaItem {
        abstract val url: String
        abstract val title: String

        data class YouTubeVideo(
            val videoId: String,
            override val url: String,
            override val title: String
        ) : AiMediaItem() {
            val thumbnailUrl: String get() = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            val embedUrl: String get() = "https://www.youtube-nocookie.com/embed/$videoId?autoplay=1&rel=0&modestbranding=1"
        }

        data class DirectVideo(
            override val url: String,
            override val title: String
        ) : AiMediaItem()

        data class DirectAudio(
            override val url: String,
            override val title: String
        ) : AiMediaItem()

        data class DirectImage(
            override val url: String,
            override val title: String
        ) : AiMediaItem()

        data class WebLink(
            override val url: String,
            val domain: String,
            override val title: String
        ) : AiMediaItem()
    }

    private val MARKDOWN_LINK_REGEX = Regex("""!?\[([^\]]{0,120})\]\((https://[^\s)]+)\)""")
    private val BARE_URL_REGEX = Regex("""https://[^\s)\]>,"']+""")
    private val YOUTUBE_ID_REGEX = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val YOUTUBE_WATCH_REGEX = Regex("""(?:youtube\.com/watch\?(?:[^#]*&)?v=|youtu\.be/|youtube\.com/shorts/|youtube\.com/embed/)([A-Za-z0-9_-]{11})""")

    private val IMAGE_EXTS = setOf(".jpg", ".jpeg", ".png", ".webp", ".gif")
    private val VIDEO_EXTS = setOf(".mp4", ".webm", ".mov", ".mkv", ".m3u8")
    private val AUDIO_EXTS = setOf(".mp3", ".wav", ".m4a", ".ogg", ".aac", ".flac")

    @JvmStatic
    fun extract(markdown: String?): List<AiMediaItem> {
        if (markdown.isNullOrBlank()) {
            return emptyList()
        }
        val items = mutableListOf<AiMediaItem>()
        val seenUrls = mutableSetOf<String>()

        // 1. Prefer Markdown links (preserve human-readable titles)
        if (markdown.contains("https://", ignoreCase = true)) {
            for (match in MARKDOWN_LINK_REGEX.findAll(markdown)) {
                if (items.size >= MAX_CARDS_PER_MESSAGE) break
                val rawTitle = match.groupValues[1].trim()
                val cleanUrl = trimTrailingPunctuation(match.groupValues[2].trim())
                if (cleanUrl.isEmpty() || !seenUrls.add(cleanUrl)) continue
                classify(cleanUrl, rawTitle)?.let { items.add(it) }
            }
        }

        // 2. Pick up remaining HTTPS & bare domain URLs (e.g. example.com, github.com/android)
        if (items.size < MAX_CARDS_PER_MESSAGE) {
            for (rawUrl in com.msi.openchat.core.web.LinkPreviewEngine.extractUrls(markdown)) {
                if (items.size >= MAX_CARDS_PER_MESSAGE) break
                val cleanUrl = trimTrailingPunctuation(rawUrl.trim())
                if (cleanUrl.isEmpty() || !seenUrls.add(cleanUrl)) continue
                classify(cleanUrl, "")?.let { items.add(it) }
            }
        }
        return items
    }

    @JvmStatic
    fun isSafePublicHttpsUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        return try {
            val uri = URI.create(rawUrl.trim())
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
            if (scheme != "https") return false
            if (!uri.rawUserInfo.isNullOrEmpty()) return false
            val host = uri.host?.lowercase(Locale.US)?.trim() ?: return false
            if (host.isEmpty()) return false
            if (AIHttpClient.isDisallowedHost(host)) return false
            // Block literal private IPv4 ranges directly even in offline/test environments
            if (isPrivateIpv4Literal(host)) return false
            true
        } catch (_: Exception) {
            false
        }
    }

    @JvmStatic
    fun extractYouTubeVideoId(url: String): String? {
        val m = YOUTUBE_WATCH_REGEX.find(url) ?: return null
        val id = m.groupValues[1]
        return if (YOUTUBE_ID_REGEX.matches(id)) id else null
    }

    private fun classify(url: String, preferredTitle: String): AiMediaItem? {
        if (!isSafePublicHttpsUrl(url)) return null
        val uri = try {
            URI.create(url)
        } catch (_: Exception) {
            return null
        }
        val host = uri.host?.removePrefix("www.")?.lowercase(Locale.US).orEmpty()
        val pathLower = uri.path?.lowercase(Locale.US).orEmpty()

        val ytId = extractYouTubeVideoId(url)
        if (ytId != null) {
            val title = preferredTitle.ifBlank { "YouTube Video" }
            return AiMediaItem.YouTubeVideo(ytId, url, title)
        }

        val lastSegment = uri.path?.substringAfterLast('/')?.ifBlank { host } ?: host
        if (VIDEO_EXTS.any { pathLower.endsWith(it) }) {
            return AiMediaItem.DirectVideo(url, preferredTitle.ifBlank { lastSegment })
        }
        if (AUDIO_EXTS.any { pathLower.endsWith(it) }) {
            return AiMediaItem.DirectAudio(url, preferredTitle.ifBlank { lastSegment })
        }
        if (IMAGE_EXTS.any { pathLower.endsWith(it) }) {
            return AiMediaItem.DirectImage(url, preferredTitle.ifBlank { lastSegment })
        }
        val cleanTitle = preferredTitle.ifBlank { host.ifBlank { "Link" } }
        return AiMediaItem.WebLink(url, host.ifBlank { "web" }, cleanTitle)
    }

    private fun trimTrailingPunctuation(url: String): String {
        var result = url
        while (result.isNotEmpty() && result.last() in charArrayOf('.', ',', ';', ':', '!', '?', ')')) {
            result = result.dropLast(1)
        }
        return result
    }

    private fun isPrivateIpv4Literal(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        val nums = parts.map { it.toIntOrNull() ?: return false }
        if (nums.any { it !in 0..255 }) return false
        val b0 = nums[0]
        val b1 = nums[1]
        return b0 == 10 ||
            b0 == 127 ||
            b0 == 0 ||
            (b0 == 172 && b1 in 16..31) ||
            (b0 == 192 && b1 == 168) ||
            (b0 == 169 && b1 == 254) ||
            (b0 == 100 && b1 in 64..127)
    }
}
