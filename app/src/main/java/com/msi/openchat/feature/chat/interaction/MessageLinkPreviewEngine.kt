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
        return try {
            val uri = URI(rawUrl.trim())
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            val host = uri.host?.lowercase() ?: return false
            if (host.isBlank() || host == "localhost" || host.endsWith(".local") || host.endsWith(".internal")) {
                return false
            }
            // Reject raw numeric private/loopback IP literals
            if (host.matches(Regex("^\\d+\\.\\d+\\.\\d+\\.\\d+$")) || host.contains(":")) {
                val addr = InetAddress.getByName(host)
                if (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress) {
                    return false
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveSafeHost(url: String): Boolean {
        return try {
            val host = URI(url).host ?: return false
            val addr = InetAddress.getByName(host)
            !(addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress)
        } catch (_: Exception) {
            false
        }
    }

    suspend fun fetchPreview(rawUrl: String): LinkPreviewData? = withContext(Dispatchers.IO) {
        if (!isSafePublicHttpUrl(rawUrl)) return@withContext null
        synchronized(cache) {
            cache.get(rawUrl)?.let { return@withContext it }
            if (failedUrls.contains(rawUrl)) return@withContext null
        }

        val domain = extractDomain(rawUrl)
        var connection: HttpURLConnection? = null
        try {
            if (!resolveSafeHost(rawUrl)) {
                synchronized(cache) { failedUrls.add(rawUrl) }
                return@withContext null
            }

            connection = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 4000
                readTimeout = 4000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "OpenChatLinkPreview/1.0")
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
            }
            val code = connection.responseCode
            val contentType = connection.contentType?.lowercase().orEmpty()
            if (code !in 200..299 || (!contentType.contains("text/html") && !contentType.contains("xhtml"))) {
                val fallback = LinkPreviewData(
                    url = rawUrl,
                    domain = domain,
                    title = domain,
                    description = rawUrl,
                    imageUrl = null
                )
                synchronized(cache) { cache.put(rawUrl, fallback) }
                return@withContext fallback
            }

            val html = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buf = CharArray(65536)
                val read = reader.read(buf)
                if (read > 0) String(buf, 0, read) else ""
            }

            val parsedTitle = matchFirst(html, metaOgTitle, metaOgTitleAlt, htmlTitle)
                ?.let { decodeHtmlEntities(it).trim() }
                ?.takeIf { it.isNotBlank() }
                ?: domain
            val parsedDesc = matchFirst(html, metaOgDesc, metaOgDescAlt)
                ?.let { decodeHtmlEntities(it).trim() }
                ?.takeIf { it.isNotBlank() }
            val rawImage = matchFirst(html, metaOgImage, metaOgImageAlt)
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            val safeImage = rawImage?.let { img ->
                try {
                    val resolved = URI(rawUrl).resolve(img).toString()
                    if (isSafePublicHttpUrl(resolved)) resolved else null
                } catch (_: Exception) {
                    null
                }
            }

            val data = LinkPreviewData(
                url = rawUrl,
                domain = domain,
                title = parsedTitle.take(120),
                description = parsedDesc?.take(200),
                imageUrl = safeImage
            )
            synchronized(cache) { cache.put(rawUrl, data) }
            data
        } catch (_: Exception) {
            synchronized(cache) {
                if (failedUrls.size > 120) failedUrls.clear()
                failedUrls.add(rawUrl)
            }
            null
        } finally {
            try { connection?.disconnect() } catch (_: Exception) {}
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
