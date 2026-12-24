package com.msi.openchat.feature.chat.media

import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.data.model.Message
import com.msi.openchat.feature.chat.interaction.MessageLinkPreviewEngine
import java.util.Locale

/**
 * Categorized snapshot of everything shared inside a single conversation.
 */
data class SharedGalleryContent(
    val mediaItems: List<Message>,
    val linkItems: List<SharedLinkItem>,
    val fileItems: List<Message>
) {
    val totalCount: Int get() = mediaItems.size + linkItems.size + fileItems.size
}

/**
 * Safe public HTTP/HTTPS link extracted from a chat message.
 */
data class SharedLinkItem(
    val messageId: String,
    val url: String,
    val domain: String,
    val snippet: String,
    val timestampMs: Long,
    val createdAtIso: String?,
    val senderName: String?
)

/**
 * Pure extractor for the Shared Media, Links, and Files gallery screen.
 * Excludes deleted-for-everyone messages and locally hidden message IDs.
 */
object SharedMediaExtractor {

    fun extract(
        messages: List<Message>,
        hiddenMessageIds: Set<String> = emptySet()
    ): SharedGalleryContent {
        val visibleNewestFirst = messages
            .asSequence()
            .filterNot { it.isDeletedForEveryone }
            .filterNot { hiddenMessageIds.contains(it.id) }
            .sortedByDescending { effectiveTimestampMs(it) }
            .toList()

        val media = ArrayList<Message>()
        val links = ArrayList<SharedLinkItem>()
        val files = ArrayList<Message>()
        val seenLinks = HashSet<String>()

        for (msg in visibleNewestFirst) {
            when (msg.type) {
                "image", "video" -> {
                    val hasRef = !msg.localFilePath.isNullOrBlank() || !msg.mediaUrl.isNullOrBlank()
                    if (hasRef) media.add(msg)
                }
                "file" -> {
                    val hasRef = !msg.localFilePath.isNullOrBlank() ||
                        !msg.mediaUrl.isNullOrBlank() ||
                        !msg.content.isNullOrBlank()
                    if (hasRef) files.add(msg)
                }
                "text" -> {
                    val text = msg.content.orEmpty()
                    if (text.contains("http", ignoreCase = true)) {
                        val urls = MessageLinkPreviewEngine.extractUrls(text)
                        val ts = effectiveTimestampMs(msg)
                        for (url in urls) {
                            if (url.isBlank() || !MessageLinkPreviewEngine.isSafePublicHttpUrl(url)) continue
                            val dedupeKey = "${msg.id}|$url"
                            if (!seenLinks.add(dedupeKey)) continue
                            links.add(
                                SharedLinkItem(
                                    messageId = msg.id,
                                    url = url,
                                    domain = MessageLinkPreviewEngine.extractDomain(url),
                                    snippet = text.trim().take(160),
                                    timestampMs = ts,
                                    createdAtIso = msg.createdAt,
                                    senderName = msg.senderName
                                )
                            )
                        }
                    }
                }
            }
        }

        return SharedGalleryContent(
            mediaItems = media,
            linkItems = links,
            fileItems = files
        )
    }

    fun effectiveTimestampMs(message: Message): Long {
        if (message.serverTimestampMs > 0L) return message.serverTimestampMs
        return DateTimeUtils.parseTimestampOrNull(message.createdAt)?.time ?: 0L
    }

    fun formatFileExtension(fileName: String?): String {
        val raw = fileName.orEmpty().trim()
        val dot = raw.lastIndexOf('.')
        if (dot <= 0 || dot >= raw.lastIndex) return "FILE"
        val ext = raw.substring(dot + 1).uppercase(Locale.US)
        return if (ext.length in 1..5 && ext.all { it.isLetterOrDigit() }) ext else "FILE"
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.1f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun formatDuration(seconds: Int): String {
        if (seconds <= 0) return ""
        val mins = seconds / 60
        val secs = seconds % 60
        return String.format(Locale.US, "%d:%02d", mins, secs)
    }
}
