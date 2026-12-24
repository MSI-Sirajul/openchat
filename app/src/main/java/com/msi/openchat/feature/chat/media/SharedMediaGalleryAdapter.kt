package com.msi.openchat.feature.chat.media

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.Base64
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.example.R
import com.example.databinding.ItemGalleryFileBinding
import com.example.databinding.ItemGalleryLinkBinding
import com.example.databinding.ItemGalleryMediaBinding
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.core.media.MediaDownloadManager
import com.msi.openchat.core.media.PersistableUriManager
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.data.model.Message
import com.msi.openchat.feature.chat.interaction.MessageLinkPreviewEngine
import java.io.File

class GalleryMediaAdapter(
    private val onMediaClick: (Message) -> Unit
) : ListAdapter<Message, GalleryMediaAdapter.MediaViewHolder>(MessageDiff) {

    private var resolvedTheme: ResolvedTheme? = null

    fun updateTheme(theme: ResolvedTheme) {
        resolvedTheme = theme
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MediaViewHolder {
        val binding = ItemGalleryMediaBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return MediaViewHolder(binding, onMediaClick)
    }

    override fun onBindViewHolder(holder: MediaViewHolder, position: Int) {
        holder.bind(getItem(position), resolvedTheme)
    }

    class MediaViewHolder(
        private val binding: ItemGalleryMediaBinding,
        private val onMediaClick: (Message) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        private var boundMessage: Message? = null

        init {
            binding.cardMediaTile.setOnClickListener {
                boundMessage?.let(onMediaClick)
            }
        }

        fun bind(message: Message, theme: ResolvedTheme?) {
            boundMessage = message
            val context = binding.root.context
            val isVideo = message.type == "video"
            val placeholderBg = theme?.let {
                ColorUtils.blendARGB(it.global.surface, it.global.primaryText, if (it.isDark) 0.12f else 0.06f)
            } ?: ColorUtils.setAlphaComponent(0x888888, 45)
            binding.cardMediaTile.backgroundTintList = ColorStateList.valueOf(placeholderBg)
            binding.cardMediaTile.clipToOutline = true
            binding.imgGalleryThumb.clearColorFilter()

            if (isVideo) {
                binding.layoutVideoBadge.visibility = View.VISIBLE
                val duration = SharedMediaExtractor.formatDuration(message.mediaDurationSeconds)
                if (duration.isNotBlank()) {
                    binding.textVideoDuration.visibility = View.VISIBLE
                    binding.textVideoDuration.text = duration
                } else {
                    binding.textVideoDuration.visibility = View.GONE
                }
            } else {
                binding.layoutVideoBadge.visibility = View.GONE
            }

            val fallbackIcon = if (isVideo) R.drawable.baseline_videocam_24 else R.drawable.ic_image_24
            val localPath = message.localFilePath

            if (!localPath.isNullOrBlank() && localPath.startsWith("content://")) {
                val uri = Uri.parse(localPath)
                if (PersistableUriManager.isUriAccessible(context, uri)) {
                    binding.imgGalleryThumb.load(uri) {
                        crossfade(true)
                        placeholder(fallbackIcon)
                        error(fallbackIcon)
                    }
                    return
                }
            }

            val localFile: File? = when {
                !localPath.isNullOrBlank() -> File(localPath.removePrefix("file://")).takeIf { it.exists() && it.length() > 0 }
                else -> MediaDownloadManager.getCachedFile(
                    context = context,
                    messageId = message.id,
                    remoteUrl = message.mediaUrl,
                    type = message.type,
                    originalName = message.content
                )?.takeIf { it.exists() && it.length() > 0 }
            }

            if (localFile != null) {
                binding.imgGalleryThumb.load(localFile) {
                    crossfade(true)
                    placeholder(fallbackIcon)
                    error(fallbackIcon)
                }
                return
            }

            val remoteUrl = message.mediaUrl
            when {
                remoteUrl.isNullOrBlank() -> {
                    binding.imgGalleryThumb.setImageResource(fallbackIcon)
                    theme?.global?.secondaryText?.let { binding.imgGalleryThumb.setColorFilter(it) }
                }
                remoteUrl.startsWith("data:") -> {
                    val commaIdx = remoteUrl.indexOf(',')
                    val bytes = if (commaIdx >= 0) {
                        runCatching { Base64.decode(remoteUrl.substring(commaIdx + 1), Base64.DEFAULT) }.getOrNull()
                    } else {
                        null
                    }
                    if (bytes != null) {
                        binding.imgGalleryThumb.load(bytes) {
                            crossfade(true)
                            placeholder(fallbackIcon)
                            error(fallbackIcon)
                        }
                    } else {
                        binding.imgGalleryThumb.setImageResource(fallbackIcon)
                    }
                }
                else -> {
                    binding.imgGalleryThumb.load(remoteUrl) {
                        crossfade(true)
                        placeholder(fallbackIcon)
                        error(fallbackIcon)
                    }
                }
            }
        }
    }

    private object MessageDiff : DiffUtil.ItemCallback<Message>() {
        override fun areItemsTheSame(oldItem: Message, newItem: Message): Boolean = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: Message, newItem: Message): Boolean =
            oldItem.mediaUrl == newItem.mediaUrl &&
                oldItem.localFilePath == newItem.localFilePath &&
                oldItem.mediaDurationSeconds == newItem.mediaDurationSeconds &&
                oldItem.content == newItem.content &&
                oldItem.type == newItem.type
    }
}

class GalleryLinkAdapter(
    private val onOpenLink: (SharedLinkItem) -> Unit,
    private val onCopyLink: (SharedLinkItem) -> Unit,
    private val onRequestPreview: (String, (MessageLinkPreviewEngine.LinkPreviewData?) -> Unit) -> Unit
) : ListAdapter<SharedLinkItem, GalleryLinkAdapter.LinkViewHolder>(LinkDiff) {

    private var resolvedTheme: ResolvedTheme? = null

    fun updateTheme(theme: ResolvedTheme) {
        resolvedTheme = theme
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LinkViewHolder {
        val binding = ItemGalleryLinkBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return LinkViewHolder(binding, onOpenLink, onCopyLink, onRequestPreview)
    }

    override fun onBindViewHolder(holder: LinkViewHolder, position: Int) {
        holder.bind(getItem(position), resolvedTheme)
    }

    class LinkViewHolder(
        private val binding: ItemGalleryLinkBinding,
        private val onOpenLink: (SharedLinkItem) -> Unit,
        private val onCopyLink: (SharedLinkItem) -> Unit,
        private val onRequestPreview: (String, (MessageLinkPreviewEngine.LinkPreviewData?) -> Unit) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        private var boundItem: SharedLinkItem? = null
        private var boundUrl: String? = null

        init {
            binding.rootGalleryLink.setOnClickListener {
                boundItem?.let(onOpenLink)
            }
            binding.btnCopyLink.setOnClickListener {
                boundItem?.let(onCopyLink)
            }
        }

        fun bind(item: SharedLinkItem, theme: ResolvedTheme?) {
            boundItem = item
            boundUrl = item.url
            val context = binding.root.context
            val density = context.resources.displayMetrics.density

            if (theme != null) {
                val cardTheme = theme.component(ThemeConfig.COMPONENT_CARD)
                binding.rootGalleryLink.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 14f * density
                    setColor(cardTheme.backgroundColor)
                    setStroke((0.75f * density).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(theme.global.divider, 140))
                }
                val iconBg = ColorUtils.setAlphaComponent(theme.global.primary, if (theme.isDark) 42 else 24)
                binding.containerLinkIcon.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * density
                    setColor(iconBg)
                }
                binding.imgLinkIcon.imageTintList = ColorStateList.valueOf(theme.global.primary)
                binding.textLinkTitle.setTextColor(theme.global.primaryText)
                binding.textLinkUrl.setTextColor(theme.global.primary)
                binding.textLinkMeta.setTextColor(theme.global.secondaryText)
                binding.btnCopyLink.imageTintList = ColorStateList.valueOf(theme.global.secondaryText)
            }

            binding.containerLinkIcon.clipToOutline = true
            binding.textLinkUrl.text = item.url
            val dateText = DateTimeUtils.formatConversationTime(context, item.createdAtIso)
            binding.textLinkMeta.text = if (dateText.isNotBlank()) "${item.domain} • $dateText" else item.domain

            val cached = MessageLinkPreviewEngine.getCached(item.url)
            if (cached != null) {
                applyPreview(cached)
            } else {
                binding.textLinkTitle.text = item.domain.ifBlank { item.url }
                binding.imgLinkThumb.visibility = View.GONE
                binding.imgLinkIcon.visibility = View.VISIBLE
                onRequestPreview(item.url) { data ->
                    if (boundUrl == item.url && data != null) {
                        applyPreview(data)
                    }
                }
            }
        }

        private fun applyPreview(data: MessageLinkPreviewEngine.LinkPreviewData) {
            binding.textLinkTitle.text = data.title.ifBlank { data.domain }
            if (!data.imageUrl.isNullOrBlank()) {
                binding.imgLinkIcon.visibility = View.GONE
                binding.imgLinkThumb.visibility = View.VISIBLE
                binding.imgLinkThumb.load(data.imageUrl) {
                    crossfade(true)
                    error(R.drawable.ic_link_24)
                }
            } else {
                binding.imgLinkThumb.visibility = View.GONE
                binding.imgLinkIcon.visibility = View.VISIBLE
            }
        }
    }

    private object LinkDiff : DiffUtil.ItemCallback<SharedLinkItem>() {
        override fun areItemsTheSame(oldItem: SharedLinkItem, newItem: SharedLinkItem): Boolean =
            oldItem.messageId == newItem.messageId && oldItem.url == newItem.url

        override fun areContentsTheSame(oldItem: SharedLinkItem, newItem: SharedLinkItem): Boolean =
            oldItem == newItem
    }
}

class GalleryFileAdapter(
    private val onOpenFile: (Message) -> Unit,
    private val onShareFile: (Message) -> Unit
) : ListAdapter<Message, GalleryFileAdapter.FileViewHolder>(FileDiff) {

    private var resolvedTheme: ResolvedTheme? = null

    fun updateTheme(theme: ResolvedTheme) {
        resolvedTheme = theme
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FileViewHolder {
        val binding = ItemGalleryFileBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return FileViewHolder(binding, onOpenFile, onShareFile)
    }

    override fun onBindViewHolder(holder: FileViewHolder, position: Int) {
        holder.bind(getItem(position), resolvedTheme)
    }

    class FileViewHolder(
        private val binding: ItemGalleryFileBinding,
        private val onOpenFile: (Message) -> Unit,
        private val onShareFile: (Message) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        private var boundMessage: Message? = null

        init {
            binding.rootGalleryFile.setOnClickListener {
                boundMessage?.let(onOpenFile)
            }
            binding.btnShareFile.setOnClickListener {
                boundMessage?.let(onShareFile)
            }
        }

        fun bind(message: Message, theme: ResolvedTheme?) {
            boundMessage = message
            val context = binding.root.context
            val density = context.resources.displayMetrics.density

            if (theme != null) {
                val cardTheme = theme.component(ThemeConfig.COMPONENT_CARD)
                binding.rootGalleryFile.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 14f * density
                    setColor(cardTheme.backgroundColor)
                    setStroke((0.75f * density).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(theme.global.divider, 140))
                }
                val badgeBg = ColorUtils.setAlphaComponent(theme.global.primary, if (theme.isDark) 42 else 24)
                binding.badgeFileType.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * density
                    setColor(badgeBg)
                }
                binding.imgFileIcon.imageTintList = ColorStateList.valueOf(theme.global.primary)
                binding.textFileExt.setTextColor(theme.global.primary)
                binding.textFileName.setTextColor(theme.global.primaryText)
                binding.textFileMeta.setTextColor(theme.global.secondaryText)
                binding.btnShareFile.imageTintList = ColorStateList.valueOf(theme.global.secondaryText)
            }

            val fileName = message.content?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.gallery_file_fallback)
            binding.textFileName.text = fileName
            binding.textFileExt.text = SharedMediaExtractor.formatFileExtension(fileName)

            val sizeText = SharedMediaExtractor.formatFileSize(message.mediaFileSize)
            val dateText = DateTimeUtils.formatConversationTime(context, message.createdAt)
            binding.textFileMeta.text = listOf(sizeText, dateText)
                .filter { it.isNotBlank() }
                .joinToString(" • ")
        }
    }

    private object FileDiff : DiffUtil.ItemCallback<Message>() {
        override fun areItemsTheSame(oldItem: Message, newItem: Message): Boolean = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: Message, newItem: Message): Boolean =
            oldItem.content == newItem.content &&
                oldItem.mediaFileSize == newItem.mediaFileSize &&
                oldItem.mediaUrl == newItem.mediaUrl &&
                oldItem.localFilePath == newItem.localFilePath &&
                oldItem.createdAt == newItem.createdAt
    }
}
