package com.msi.openchat.feature.chat.interaction

import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.regex.Pattern

/**
 * Lightweight, safe URL extraction and OpenGraph/HTML metadata preview engine.
 * - Rejects non-HTTP/HTTPS schemes and private/localhost IP ranges (SSRF guard).
 * - Caps HTML read size (64 KB) and enforces tight connect/read timeouts.
 * - Caches results in memory with an LRU cache.
 */
object MessageLinkPreviewEngine {

    data class LinkPreviewData(
        val url: String,
        val domain: String,
        val title: String,
        val description: String?,
        val imageUrl: String?
    )

    private val urlPattern: Pattern = Pattern.compile(
        "(https?://[\\w\\-]+(\\.[\\w\\-]+)+([\\w\\-.,@?^=%&:/~+#]*[\\w\\-@?^=%&/~+#])?)",
        Pattern.CASE_INSENSITIVE
    )

    private val metaOgTitle = Pattern.compile(
        "<meta[^>]+property=[\"']og:title[\"'][^>]+content=[\"']([^\"']+)[\"']",
        Pattern.CASE_INSENSITIVE
    )
    private val metaOgTitleAlt = Pattern.compile(
        "<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+property=[\"']og:title[\"']",
        Pattern.CASE_INSENSITIVE
    )
    private val metaOgDesc = Pattern.compile(
        "<meta[^>]+(?:property=[\"']og:description[\"']|name=[\"']description[\"'])[^>]+content=[\"']([^\"']+)[\"']",
        Pattern.CASE_INSENSITIVE
    )
    private val metaOgDescAlt = Pattern.compile(
        "<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+(?:property=[\"']og:description[\"']|name=[\"']description[\"'])",
        Pattern.CASE_INSENSITIVE
    )
    private val metaOgImage = Pattern.compile(
        "<meta[^>]+property=[\"']og:image[\"'][^>]+content=[\"']([^\"']+)[\"']",
        Pattern.CASE_INSENSITIVE
    )
    private val metaOgImageAlt = Pattern.compile(
        "<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+property=[\"']og:image[\"']",
        Pattern.CASE_INSENSITIVE
    )
    private val htmlTitle = Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE or Pattern.DOTALL)

    private val cache = LruCache<String, LinkPreviewData>(80)
    private val failedUrls = LinkedHashSet<String>()

    fun extractUrls(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val matcher = urlPattern.matcher(text)
        val urls = linkedSetOf<String>()
        while (matcher.find()) {
            val candidate = matcher.group(1)?.trim() ?: continue
            if (isSafePublicHttpUrl(candidate)) {
                urls.add(candidate)
            }
        }
        return urls.toList()
    }

    fun firstSafeUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return extractUrls(text).firstOrNull()
    }

    fun extractDomain(url: String): String {
        return try {
            URI(url).host?.removePrefix("www.").orEmpty().ifBlank { url }
        } catch (_: Exception) {
            url
        }
    }

    fun getCached(url: String): LinkPreviewData? = synchronized(cache) { cache.get(url) }

    fun isSafePublicHttpUrl(rawUrl: String): Boolean {
        return com.msi.openchat.core.web.WebSecurityManager.isSafePublicHttpUrl(rawUrl)
    }

    suspend fun fetchPreview(rawUrl: String, context: android.content.Context? = null): LinkPreviewData? = withContext(Dispatchers.IO) {
        if (!isSafePublicHttpUrl(rawUrl)) return@withContext null
        synchronized(cache) {
            cache.get(rawUrl)?.let { return@withContext it }
            if (failedUrls.contains(rawUrl)) return@withContext null
        }

        val engine = if (context != null) {
            com.msi.openchat.core.web.WebEngineManager.getInstance(context).linkPreviewEngine
        } else {
            com.msi.openchat.core.web.LinkPreviewEngine(com.msi.openchat.core.web.WebCacheManager(null))
        }
        val result = engine.fetchPreviewBlocking(rawUrl)
        if (result.status == com.msi.openchat.core.web.LinkPreviewEngine.PreviewStatus.READY) {
            val data = LinkPreviewData(
                url = result.url,
                domain = result.domain,
                title = result.title.take(120),
                description = result.description?.take(200),
                imageUrl = result.imageUrl
            )
            synchronized(cache) { cache.put(rawUrl, data) }
            data
        } else {
            synchronized(cache) {
                if (failedUrls.size > 120) failedUrls.clear()
                failedUrls.add(rawUrl)
            }
            null
        }
    }

    private fun matchFirst(text: String, vararg patterns: Pattern): String? {
        for (p in patterns) {
            val m = p.matcher(text)
            if (m.find()) {
                val g = m.group(1)
                if (!g.isNullOrBlank()) return g
            }
        }
        return null
    }

    private fun decodeHtmlEntities(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace("\\s+".toRegex(), " ")
    }
}
