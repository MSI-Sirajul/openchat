package com.msi.openchat.core.ui.adapter

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.example.R
import com.example.databinding.ItemChatMessageBinding
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.core.theme.BubbleCornerStyle
import com.msi.openchat.core.theme.BubbleThemeAdapter
import com.msi.openchat.core.theme.BubbleThemeTokens
import com.msi.openchat.core.theme.ResolvedBubbleTheme
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeRuntime
import com.msi.openchat.data.model.Message
import com.msi.openchat.feature.ai.OpenChatMarkdownRenderer

class ChatMessageAdapter(
    private val currentUserId: String?,
    private val isDark: Boolean = false,
    initialBubbleCornerRadiusDp: Float = com.msi.openchat.core.security.SessionManager.DEFAULT_BUBBLE_CORNER_RADIUS_DP,
    initialBubbleSizeScale: Float = com.msi.openchat.core.security.SessionManager.DEFAULT_BUBBLE_SIZE_SCALE,
    initialBubbleTransparencyPercent: Float = com.msi.openchat.core.security.SessionManager.DEFAULT_BUBBLE_TRANSPARENCY_PERCENT,
    private val onPlayVoice: (Message) -> Unit,
    private val onResolveUrl: (ref: String, callback: (String?) -> Unit) -> Unit,
    private val onMediaClick: (message: Message, resolvedUrl: String) -> Unit = { _, _ -> },
    private val onAttachmentClick: (message: Message) -> Unit = { _ -> }
) : ListAdapter<Message, ChatMessageAdapter.ChatMessageViewHolder>(DiffCallback) {

    private var currentlyPlayingId: String? = null
    private var playbackProgress: Float = 0f
    private var bubbleCornerRadiusDp: Float = initialBubbleCornerRadiusDp
    private var bubbleSizeScale: Float = initialBubbleSizeScale
    private var bubbleTransparencyPercent: Float = initialBubbleTransparencyPercent
    private var resolvedBubbleTheme: ResolvedBubbleTheme? = null
    private var resolvedFullTheme: ResolvedTheme? = null

    fun updateResolvedTheme(theme: ResolvedTheme) {
        resolvedFullTheme = theme
        updateResolvedBubbleTheme(theme.bubbles)
    }

    fun updateResolvedBubbleTheme(bubbleTheme: ResolvedBubbleTheme) {
        val current = resolvedBubbleTheme
        if (current != null && current.styleFingerprint == bubbleTheme.styleFingerprint) {
            return
        }
        resolvedBubbleTheme = bubbleTheme
        bubbleCornerRadiusDp = bubbleTheme.cornerRadiusDp
        bubbleSizeScale = bubbleTheme.sizeScale
        bubbleTransparencyPercent = bubbleTheme.transparencyPercent
        notifyDataSetChanged()
    }

    fun updateBubbleStyle(
        cornerRadiusDp: Float,
        sizeScale: Float,
        transparencyPercent: Float = bubbleTransparencyPercent
    ) {
        if (bubbleCornerRadiusDp != cornerRadiusDp ||
            bubbleSizeScale != sizeScale ||
            bubbleTransparencyPercent != transparencyPercent
        ) {
            bubbleCornerRadiusDp = cornerRadiusDp
            bubbleSizeScale = sizeScale
            bubbleTransparencyPercent = transparencyPercent
            resolvedBubbleTheme = resolvedBubbleTheme?.copy(
                cornerRadiusDp = cornerRadiusDp,
                sizeScale = sizeScale,
                transparencyPercent = transparencyPercent
            )
            notifyDataSetChanged()
        }
    }

    fun getBubbleCornerRadiusDp(): Float = bubbleCornerRadiusDp
    fun getBubbleSizeScale(): Float = bubbleSizeScale
    fun getBubbleTransparencyPercent(): Float = bubbleTransparencyPercent

    fun updatePlaybackState(playingId: String?, progress: Float) {
        val previousId = currentlyPlayingId
        if (previousId == playingId && playbackProgress == progress) return
        currentlyPlayingId = playingId
        playbackProgress = progress

        if (previousId != null) {
            val prevPos = currentList.indexOfFirst { it.id == previousId }
            if (prevPos != -1) notifyItemChanged(prevPos)
        }
        if (playingId != null) {
            val currPos = currentList.indexOfFirst { it.id == playingId }
            if (currPos != -1) notifyItemChanged(currPos)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChatMessageViewHolder {
        val baseCtx = parent.context
        val tv = android.util.TypedValue()
        val hasAppCompatTheme = baseCtx.theme?.resolveAttribute(
            androidx.appcompat.R.attr.colorPrimary,
            tv,
            true
        ) == true
        val inflateCtx = if (hasAppCompatTheme) {
            baseCtx
        } else {
            androidx.appcompat.view.ContextThemeWrapper(baseCtx, R.style.Theme_MyApplication)
        }
        val binding = ItemChatMessageBinding.inflate(
            LayoutInflater.from(inflateCtx),
            parent,
            false
        )
        return ChatMessageViewHolder(binding, currentUserId, isDark, onPlayVoice, onResolveUrl, onMediaClick, onAttachmentClick)
    }

    override fun onBindViewHolder(holder: ChatMessageViewHolder, position: Int) {
        val message = getItem(position)
        val showDateSeparator = position == 0 ||
                DateTimeUtils.isDifferentDay(getItem(position - 1).createdAt, message.createdAt)
        val isPlaying = currentlyPlayingId == message.id
        holder.bind(
            message = message,
            showDateSeparator = showDateSeparator,
            isPlaying = isPlaying,
            progress = if (isPlaying) playbackProgress else 0f,
            cornerRadiusDp = bubbleCornerRadiusDp,
            sizeScale = bubbleSizeScale,
            transparencyPercent = bubbleTransparencyPercent,
            resolvedBubbleTheme = resolvedBubbleTheme,
            resolvedTheme = resolvedFullTheme
        )
    }

    class ChatMessageViewHolder(
        private val binding: ItemChatMessageBinding,
        private val currentUserId: String?,
        private val isDark: Boolean,
        private val onPlayVoice: (Message) -> Unit,
        private val onResolveUrl: (ref: String, callback: (String?) -> Unit) -> Unit,
        private val onMediaClick: (message: Message, resolvedUrl: String) -> Unit,
        private val onAttachmentClick: (message: Message) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        private var lastScale: Float = Float.NaN
        private var lastMaxBubblePx: Int = -1
        private var lastBubbleTextColor: Int = 0
        private var lastBubbleTimeColor: Int = 0
        private var lastVoiceAccent: Int = 0
        private var lastFileIconColor: Int = 0
        private var lastDateBgColor: Int = 0
        private var lastDateTextColor: Int = 0
        private var dateCapsuleDrawable: GradientDrawable? = null
        private var lastMediaBgColor: Int = 0
        private var lastMediaCornerPx: Float = -1f
        private var lastStatusVisualKey: Int = 0

        fun bind(
            message: Message,
            showDateSeparator: Boolean,
            isPlaying: Boolean,
            progress: Float,
            cornerRadiusDp: Float = com.msi.openchat.core.security.SessionManager.DEFAULT_BUBBLE_CORNER_RADIUS_DP,
            sizeScale: Float = com.msi.openchat.core.security.SessionManager.DEFAULT_BUBBLE_SIZE_SCALE,
            transparencyPercent: Float = com.msi.openchat.core.security.SessionManager.DEFAULT_BUBBLE_TRANSPARENCY_PERCENT,
            resolvedBubbleTheme: ResolvedBubbleTheme? = null,
            resolvedTheme: ResolvedTheme? = null
        ) {
            val context = binding.root.context
            val density = context.resources.displayMetrics.density

            val activeBubbleTheme = resolvedBubbleTheme ?: ResolvedBubbleTheme(
                incomingBg = ContextCompat.getColor(context, R.color.color_bubble_incoming),
                incomingText = ContextCompat.getColor(context, R.color.color_bubble_incoming_text),
                outgoingBg = ContextCompat.getColor(context, R.color.color_bubble_outgoing),
                outgoingText = ContextCompat.getColor(context, R.color.color_bubble_outgoing_text),
                timestampIncoming = ContextCompat.getColor(context, R.color.color_timestamp_incoming),
                timestampOutgoing = ContextCompat.getColor(context, R.color.color_timestamp_outgoing),
                sentTick = ContextCompat.getColor(context, R.color.color_delivered_tick),
                deliveredTick = ContextCompat.getColor(context, R.color.color_delivered_tick),
                readReceipt = ContextCompat.getColor(context, R.color.color_read_tick),
                failedIndicator = ContextCompat.getColor(context, R.color.color_error),
                voiceAccent = ContextCompat.getColor(context, R.color.color_primary),
                fileIcon = ContextCompat.getColor(context, R.color.color_primary),
                dateCapsuleBg = ContextCompat.getColor(context, R.color.color_date_capsule_bg),
                dateCapsuleText = ContextCompat.getColor(context, R.color.color_date_capsule_text),
                senderName = ContextCompat.getColor(context, R.color.color_sender_name),
                mediaContainerBg = ContextCompat.getColor(context, R.color.color_media_container_bg),
                cornerRadiusDp = cornerRadiusDp,
                sizeScale = sizeScale,
                transparencyPercent = transparencyPercent,
                horizontalPaddingDp = BubbleThemeTokens.DEFAULT_HORIZONTAL_PADDING_DP,
                verticalPaddingDp = BubbleThemeTokens.DEFAULT_VERTICAL_PADDING_DP,
                itemSpacingDp = BubbleThemeTokens.DEFAULT_ITEM_SPACING_DP,
                maxWidthPercent = BubbleThemeTokens.DEFAULT_MAX_WIDTH_PERCENT,
                cornerStyle = BubbleCornerStyle.ROUNDED_TAIL
            )

            // Item vertical spacing & side padding
            val rootPadH = (8f * density).toInt()
            val itemSpacePx = ((activeBubbleTheme.itemSpacingDp * 0.5f) * density).toInt().coerceAtLeast(0)
            if (binding.root.paddingTop != itemSpacePx || binding.root.paddingBottom != itemSpacePx) {
                binding.root.setPadding(rootPadH, itemSpacePx, rootPadH, itemSpacePx)
            }

            // Date separator capsule (reuses cached GradientDrawable)
            if (showDateSeparator) {
                if (binding.textDateSeparator.visibility != View.VISIBLE) {
                    binding.textDateSeparator.visibility = View.VISIBLE
                }
                if (dateCapsuleDrawable == null || lastDateBgColor != activeBubbleTheme.dateCapsuleBg) {
                    lastDateBgColor = activeBubbleTheme.dateCapsuleBg
                    val capsuleBg = (dateCapsuleDrawable ?: GradientDrawable()).apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 14f * density
                        setColor(activeBubbleTheme.dateCapsuleBg)
                    }
                    dateCapsuleDrawable = capsuleBg
                    if (binding.textDateSeparator.background !== capsuleBg) {
                        binding.textDateSeparator.background = capsuleBg
                    }
                }
                if (lastDateTextColor != activeBubbleTheme.dateCapsuleText) {
                    lastDateTextColor = activeBubbleTheme.dateCapsuleText
                    binding.textDateSeparator.setTextColor(activeBubbleTheme.dateCapsuleText)
                }
                binding.textDateSeparator.text = DateTimeUtils.formatDateSeparator(message.createdAt)
            } else if (binding.textDateSeparator.visibility != View.GONE) {
                binding.textDateSeparator.visibility = View.GONE
            }

            val isOutgoing = message.senderId == currentUserId
            val params = binding.layoutBubbleContainer.layoutParams as LinearLayout.LayoutParams

            // Sender name in groups
            if (!isOutgoing && !message.senderName.isNullOrBlank()) {
                if (binding.textSenderName.visibility != View.VISIBLE) {
                    binding.textSenderName.visibility = View.VISIBLE
                }
                binding.textSenderName.text = message.senderName
                binding.textSenderName.setTextColor(activeBubbleTheme.senderName)
            } else if (binding.textSenderName.visibility != View.GONE) {
                binding.textSenderName.visibility = View.GONE
            }

            val bubbleTextColor = if (isOutgoing) activeBubbleTheme.outgoingText else activeBubbleTheme.incomingText
            val bubbleTimeColor = if (isOutgoing) activeBubbleTheme.timestampOutgoing else activeBubbleTheme.timestampIncoming
            val bubbleBgColor = if (isOutgoing) activeBubbleTheme.outgoingBg else activeBubbleTheme.incomingBg

            val effectiveScale = activeBubbleTheme.sizeScale
            val effectiveRadius = activeBubbleTheme.cornerRadiusDp
            val screenW = context.resources.displayMetrics.widthPixels
            val maxBubblePx = (screenW * (activeBubbleTheme.maxWidthPercent / 100f)).toInt()
                .coerceAtLeast((160f * density).toInt())
            val maxBubbleMargin = (screenW - maxBubblePx).coerceAtLeast((24f * density).toInt())
            val metaEdgeMargin = (4f * density).toInt()
            val targetGravity = if (isOutgoing) Gravity.END else Gravity.START
            val targetMarginStart = if (isOutgoing) maxBubbleMargin else 0
            val targetMarginEnd = if (isOutgoing) 0 else maxBubbleMargin
            if (params.gravity != targetGravity ||
                params.marginStart != targetMarginStart ||
                params.marginEnd != targetMarginEnd
            ) {
                params.gravity = targetGravity
                params.marginStart = targetMarginStart
                params.marginEnd = targetMarginEnd
                binding.layoutBubbleContainer.layoutParams = params
            }

            // Align external timestamp + tick row cleanly directly below the bubble
            val metaParams = binding.layoutMessageMeta.layoutParams as LinearLayout.LayoutParams
            val metaMarginStart = if (isOutgoing) maxBubbleMargin else metaEdgeMargin
            val metaMarginEnd = if (isOutgoing) metaEdgeMargin else maxBubbleMargin
            if (metaParams.gravity != targetGravity ||
                metaParams.marginStart != metaMarginStart ||
                metaParams.marginEnd != metaMarginEnd
            ) {
                metaParams.gravity = targetGravity
                metaParams.marginStart = metaMarginStart
                metaParams.marginEnd = metaMarginEnd
                binding.layoutMessageMeta.layoutParams = metaParams
            }

            // Dynamic corner style, radius & transparency
            BubbleThemeAdapter.applyBubbleDrawable(
                target = binding.layoutBubbleContainer,
                baseColor = bubbleBgColor,
                bubbleTheme = activeBubbleTheme,
                isOutgoing = isOutgoing
            )

            // Dynamic bubble padding & scaling
            val padH = (activeBubbleTheme.horizontalPaddingDp * effectiveScale * density).toInt()
            val padV = (activeBubbleTheme.verticalPaddingDp * effectiveScale * density).toInt()
            if (binding.layoutBubbleContainer.paddingStart != padH ||
                binding.layoutBubbleContainer.paddingTop != padV ||
                binding.layoutBubbleContainer.paddingEnd != padH ||
                binding.layoutBubbleContainer.paddingBottom != padV
            ) {
                binding.layoutBubbleContainer.setPaddingRelative(padH, padV, padH, padV)
            }

            val maxBodyWidth = (maxBubblePx - (padH * 2)).coerceAtLeast((100f * density).toInt())
            if (binding.textMessageBody.maxWidth != maxBodyWidth) {
                binding.textMessageBody.maxWidth = maxBodyWidth
            }
            if (lastScale != effectiveScale || lastMaxBubblePx != maxBubblePx) {
                lastScale = effectiveScale
                lastMaxBubblePx = maxBubblePx
                binding.textMessageBody.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15.5f * effectiveScale)
                binding.textMessageTime.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11f * (0.9f + 0.1f * effectiveScale))
                binding.textVoiceDuration.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f * effectiveScale)
                binding.textFileName.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f * effectiveScale)
                binding.textSenderName.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f * effectiveScale)

                val mediaW = (240f * effectiveScale * density).toInt().coerceAtMost((maxBubblePx - padH * 2).coerceAtLeast(120))
                val mediaH = (mediaW * 0.75f).toInt()
                val mediaLp = binding.layoutMediaContainer.layoutParams
                if (mediaLp.width != mediaW || mediaLp.height != mediaH) {
                    mediaLp.width = mediaW
                    mediaLp.height = mediaH
                    binding.layoutMediaContainer.layoutParams = mediaLp
                }
                val attachW = (220f * effectiveScale * density).toInt().coerceAtMost((maxBubblePx - padH * 2).coerceAtLeast(120))
                val voiceLp = binding.layoutVoiceNote.layoutParams
                if (voiceLp.width != attachW) {
                    voiceLp.width = attachW
                    binding.layoutVoiceNote.layoutParams = voiceLp
                }
                val fileLp = binding.layoutFileAttachment.layoutParams
                if (fileLp.width != attachW) {
                    fileLp.width = attachW
                    binding.layoutFileAttachment.layoutParams = fileLp
                }
            }

            val mediaCornerPx = (effectiveRadius * 0.75f).coerceIn(4f, 20f) * density
            if (lastMediaBgColor != activeBubbleTheme.mediaContainerBg || lastMediaCornerPx != mediaCornerPx) {
                lastMediaBgColor = activeBubbleTheme.mediaContainerBg
                lastMediaCornerPx = mediaCornerPx
                val mediaBg = (binding.layoutMediaContainer.background?.mutate() as? GradientDrawable) ?: GradientDrawable()
                mediaBg.shape = GradientDrawable.RECTANGLE
                mediaBg.setColor(activeBubbleTheme.mediaContainerBg)
                mediaBg.cornerRadius = mediaCornerPx
                if (binding.layoutMediaContainer.background !== mediaBg) {
                    binding.layoutMediaContainer.background = mediaBg
                }
            }

            if (lastBubbleTextColor != bubbleTextColor) {
                lastBubbleTextColor = bubbleTextColor
                binding.textMessageBody.setTextColor(bubbleTextColor)
                binding.textVoiceDuration.setTextColor(bubbleTextColor)
                binding.textFileName.setTextColor(bubbleTextColor)
            }
            if (lastBubbleTimeColor != bubbleTimeColor) {
                lastBubbleTimeColor = bubbleTimeColor
                binding.textMessageTime.setTextColor(bubbleTimeColor)
            }
            if (lastVoiceAccent != activeBubbleTheme.voiceAccent) {
                lastVoiceAccent = activeBubbleTheme.voiceAccent
                binding.btnPlayVoice.setColorFilter(activeBubbleTheme.voiceAccent)
                binding.progressVoice.progressTintList = ColorStateList.valueOf(activeBubbleTheme.voiceAccent)
            }
            if (lastFileIconColor != activeBubbleTheme.fileIcon) {
                lastFileIconColor = activeBubbleTheme.fileIcon
                binding.imageFileIcon.imageTintList = ColorStateList.valueOf(activeBubbleTheme.fileIcon)
            }

            binding.textMessageTime.text = DateTimeUtils.formatMessageTime(context, message.createdAt)

            // Message Status & Read Receipts (shown before external timestamp on outgoing messages)
            if (binding.textSeenStatus.visibility != View.GONE) {
                binding.textSeenStatus.visibility = View.GONE
            }
            if (isOutgoing) {
                if (binding.imageMessageStatus.visibility != View.VISIBLE) {
                    binding.imageMessageStatus.visibility = View.VISIBLE
                }
                val effectiveStatus = when {
                    message.status == "read" -> "read"
                    message.status == "delivered" -> "delivered"
                    message.status == "sent" || message.outboxStatus == "sent" -> "sent"
                    message.status == "failed" || message.outboxStatus == "failed" -> "failed"
                    else -> "sending"
                }
                val statusColor = when (effectiveStatus) {
                    "read" -> activeBubbleTheme.readReceipt
                    "delivered" -> activeBubbleTheme.deliveredTick
                    "sending" -> activeBubbleTheme.sentTick
                    "failed" -> activeBubbleTheme.failedIndicator
                    else -> activeBubbleTheme.sentTick
                }
                val statusKey = effectiveStatus.hashCode() * 31 + statusColor
                if (lastStatusVisualKey != statusKey) {
                    lastStatusVisualKey = statusKey
                    when (effectiveStatus) {
                        "read" -> {
                            binding.imageMessageStatus.setImageResource(R.drawable.ic_check_double_16)
                            binding.imageMessageStatus.setColorFilter(statusColor)
                            binding.imageMessageStatus.contentDescription = context.getString(R.string.chat_status_read)
                        }
                        "delivered" -> {
                            binding.imageMessageStatus.setImageResource(R.drawable.ic_check_double_16)
                            binding.imageMessageStatus.setColorFilter(statusColor)
                            binding.imageMessageStatus.contentDescription = context.getString(R.string.chat_status_delivered)
                        }
                        "sending" -> {
                            binding.imageMessageStatus.setImageResource(R.drawable.ic_clock_16)
                            binding.imageMessageStatus.setColorFilter(statusColor)
                            binding.imageMessageStatus.contentDescription = context.getString(R.string.chat_status_sending)
                        }
                        "failed" -> {
                            binding.imageMessageStatus.setImageResource(R.drawable.ic_clock_16)
                            binding.imageMessageStatus.setColorFilter(statusColor)
                            binding.imageMessageStatus.contentDescription = context.getString(R.string.chat_status_sending)
                        }
                        else -> {
                            binding.imageMessageStatus.setImageResource(R.drawable.ic_check_single_16)
                            binding.imageMessageStatus.setColorFilter(statusColor)
                            binding.imageMessageStatus.contentDescription = context.getString(R.string.chat_status_sent)
                        }
                    }
                }
            } else if (binding.imageMessageStatus.visibility != View.GONE) {
                binding.imageMessageStatus.visibility = View.GONE
            }

            // Types: "text", "audio" (voice), "image", "video", "file"
            when (message.type) {
                "audio", "voice" -> {
                    binding.layoutVoiceNote.visibility = View.VISIBLE
                    binding.textMessageBody.visibility = View.GONE
                    clearMarkdownSegmentsHost()
                    binding.layoutMediaContainer.visibility = View.GONE
                    binding.layoutFileAttachment.visibility = View.GONE

                    binding.btnPlayVoice.setImageResource(
                        if (isPlaying) R.drawable.ic_pause_24 else R.drawable.ic_play_24
                    )
                    binding.progressVoice.progress = (progress * 100).toInt()

                    val durationSec = message.mediaDurationSeconds
                    binding.textVoiceDuration.text = if (durationSec > 0) {
                        context.getString(R.string.common_seconds_short, durationSec)
                    } else {
                        context.getString(R.string.chat_voice_label)
                    }

                    binding.btnPlayVoice.setOnClickListener {
                        onPlayVoice(message)
                    }
                }
                "image", "video" -> {
                    binding.layoutVoiceNote.visibility = View.GONE
                    binding.layoutMediaContainer.visibility = View.VISIBLE
                    binding.layoutFileAttachment.visibility = View.GONE

                    val isVideo = message.type == "video"
                    binding.layoutVideoOverlay.visibility = if (isVideo) View.VISIBLE else View.GONE

                    val contentText = message.content.orEmpty().trim()
                    val isPlaceholder = contentText.isBlank() ||
                        contentText.equals("Photo", ignoreCase = true) ||
                        contentText.contains("Photo", ignoreCase = true) ||
                        contentText.equals("Video", ignoreCase = true) ||
                        contentText.contains("Video", ignoreCase = true) ||
                        contentText.equals("Voice message", ignoreCase = true) ||
                        contentText.contains("Voice", ignoreCase = true) ||
                        contentText.equals("Attachment", ignoreCase = true) ||
                        contentText.contains("Document", ignoreCase = true) ||
                        contentText.startsWith("📷") ||
                        contentText.startsWith("📹") ||
                        contentText.startsWith("🎤") ||
                        contentText.startsWith("📎")

                    if (contentText.isNotBlank() && !isPlaceholder) {
                        renderMarkdownMessageText(
                            markdown = contentText,
                            baseTheme = resolvedTheme,
                            bubbleTheme = activeBubbleTheme,
                            bubbleBgColor = bubbleBgColor,
                            bubbleTextColor = bubbleTextColor,
                            maxBodyWidth = maxBodyWidth,
                            effectiveScale = effectiveScale
                        )
                    } else {
                        binding.textMessageBody.visibility = View.GONE
                        clearMarkdownSegmentsHost()
                    }

                    binding.imageAttachment.clearColorFilter()
                    binding.layoutMediaContainer.clipToOutline = true

                    var currentLoadedUrl: String? = message.localFilePath ?: message.mediaUrl
                    var isLoaded = false

                    // 1. Direct content:// URI check (zero-copy, direct rendering)
                    if (!message.localFilePath.isNullOrBlank() && message.localFilePath.startsWith("content://")) {
                        val uri = android.net.Uri.parse(message.localFilePath)
                        if (com.msi.openchat.core.media.PersistableUriManager.isUriAccessible(context, uri)) {
                            currentLoadedUrl = message.localFilePath
                            loadUriMedia(binding.imageAttachment, context, uri, isVideo)
                            isLoaded = true
                        } else {
                            binding.imageAttachment.setImageResource(if (isVideo) R.drawable.baseline_videocam_24 else R.drawable.ic_image_24)
                            binding.imageAttachment.setColorFilter(bubbleTimeColor)
                            isLoaded = true
                        }
                    }

                    // 2. Direct local file path or receiver cache check
                    var localFile: java.io.File? = null
                    if (!isLoaded && !message.localFilePath.isNullOrBlank()) {
                        val f = java.io.File(message.localFilePath.removePrefix("file://"))
                        if (f.exists() && f.length() > 0) {
                            localFile = f
                        }
                    }
                    if (!isLoaded && localFile == null) {
                        val cached = com.msi.openchat.core.media.MediaDownloadManager.getCachedFile(
                            context = context,
                            messageId = message.id,
                            remoteUrl = message.mediaUrl,
                            type = message.type,
                            originalName = message.content
                        )
                        if (cached != null && cached.exists() && cached.length() > 0) {
                            localFile = cached
                        }
                    }

                    if (!isLoaded) {
                        if (localFile != null && localFile.exists() && localFile.length() > 0) {
                            currentLoadedUrl = "file://${localFile.absolutePath}"
                            loadImageFile(binding.imageAttachment, localFile, isVideo)
                        } else {
                            val mediaUrl = message.mediaUrl
                            if (!mediaUrl.isNullOrBlank()) {
                                if (mediaUrl.startsWith("data:")) {
                                    try {
                                        val rawBase64 = if (mediaUrl.contains(",")) mediaUrl.substringAfter(",") else mediaUrl
                                        val bytes = android.util.Base64.decode(rawBase64, android.util.Base64.DEFAULT)
                                        val opts = android.graphics.BitmapFactory.Options().apply {
                                            inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                                        }
                                        val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                                        if (bitmap != null) {
                                            binding.imageAttachment.setImageBitmap(bitmap)
                                            currentLoadedUrl = mediaUrl
                                        }
                                    } catch (t: Throwable) {
                                        android.util.Log.e("ChatMessageAdapter", "Error decoding base64 image: ${t.message}")
                                    }
                                } else if (mediaUrl.startsWith("http://") || mediaUrl.startsWith("https://")) {
                                    currentLoadedUrl = mediaUrl
                                    binding.imageAttachment.load(mediaUrl) {
                                        crossfade(true)
                                    }
                                } else {
                                    onResolveUrl(mediaUrl) { resolved ->
                                        if (resolved != null) {
                                            currentLoadedUrl = resolved
                                            if (resolved.startsWith("data:")) {
                                                try {
                                                    val raw = if (resolved.contains(",")) resolved.substringAfter(",") else resolved
                                                    val b = android.util.Base64.decode(raw, android.util.Base64.DEFAULT)
                                                    val opts = android.graphics.BitmapFactory.Options().apply {
                                                        inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                                                    }
                                                    val bmp = android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, opts)
                                                    if (bmp != null) {
                                                        binding.imageAttachment.post { binding.imageAttachment.setImageBitmap(bmp) }
                                                    }
                                                } catch (_: Throwable) {}
                                            } else {
                                                binding.imageAttachment.post {
                                                    binding.imageAttachment.load(resolved) {
                                                        crossfade(true)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    binding.layoutMediaContainer.setOnClickListener {
                        val finalUrl = currentLoadedUrl ?: message.mediaUrl ?: localFile?.let { "file://${it.absolutePath}" }
                        if (!finalUrl.isNullOrBlank()) {
                            onMediaClick(message, finalUrl)
                        }
                    }
                }
                "file" -> {
                    binding.layoutVoiceNote.visibility = View.GONE
                    binding.layoutMediaContainer.visibility = View.GONE
                    binding.layoutFileAttachment.visibility = View.VISIBLE

                    val rawContent = message.content.orEmpty().trim()
                    val localPath = message.localFilePath
                    val isRevokedOrDeleted = !localPath.isNullOrBlank() && localPath.startsWith("content://") &&
                            !com.msi.openchat.core.media.PersistableUriManager.isUriAccessible(context, android.net.Uri.parse(localPath))

                    val displayFileName = if (isRevokedOrDeleted) {
                        context.getString(
                            R.string.common_name_unavailable,
                            rawContent,
                            context.getString(R.string.common_unavailable)
                        )
                    } else if (rawContent.isNotBlank() && rawContent != "Attachment" && rawContent != "📎 Document") {
                        rawContent
                    } else {
                        context.getString(R.string.chat_document_fallback, message.id.take(6))
                    }
                    binding.textFileName.text = displayFileName
                    binding.textMessageBody.visibility = View.GONE
                    clearMarkdownSegmentsHost()

                    binding.layoutFileAttachment.setOnClickListener {
                        onAttachmentClick(message)
                    }
                }
                else -> {
                    binding.layoutVoiceNote.visibility = View.GONE
                    binding.layoutMediaContainer.visibility = View.GONE
                    binding.layoutFileAttachment.visibility = View.GONE
                    val rawText = message.content.orEmpty()
                    if (rawText.isEmpty()) {
                        clearMarkdownSegmentsHost()
                        binding.textMessageBody.visibility = View.VISIBLE
                        binding.textMessageBody.text = ""
                    } else {
                        renderMarkdownMessageText(
                            markdown = rawText,
                            baseTheme = resolvedTheme,
                            bubbleTheme = activeBubbleTheme,
                            bubbleBgColor = bubbleBgColor,
                            bubbleTextColor = bubbleTextColor,
                            maxBodyWidth = maxBodyWidth,
                            effectiveScale = effectiveScale
                        )
                    }
                }
            }
        }

        private fun clearMarkdownSegmentsHost() {
            val host = binding.layoutMarkdownSegments
            if (host.childCount > 0) {
                host.removeAllViews()
            }
            if (host.visibility != View.GONE) {
                host.visibility = View.GONE
            }
        }

        private fun renderMarkdownMessageText(
            markdown: String,
            baseTheme: ResolvedTheme?,
            bubbleTheme: ResolvedBubbleTheme,
            bubbleBgColor: Int,
            bubbleTextColor: Int,
            maxBodyWidth: Int,
            effectiveScale: Float
        ) {
            val ctx = binding.root.context
            val density = ctx.resources.displayMetrics.density
            val effectiveTheme = (baseTheme ?: ThemeRuntime.current(ctx)).copy(bubbles = bubbleTheme)
            binding.textMessageBody.highlightColor = OpenChatMarkdownRenderer.BLUE_SELECTION_HIGHLIGHT

            if (OpenChatMarkdownRenderer.containsFencedCodeBlock(markdown)) {
                val segments = OpenChatMarkdownRenderer.splitCodeBlockSegments(markdown)
                if (segments.any { it is OpenChatMarkdownRenderer.MarkdownSegment.CodeBlock }) {
                    binding.textMessageBody.visibility = View.GONE
                    val host = binding.layoutMarkdownSegments
                    host.visibility = View.VISIBLE
                    OpenChatMarkdownRenderer.renderBubbleSegments(
                        segmentHost = host,
                        dynamicStartIndex = 0,
                        primaryTextView = binding.textMessageBody,
                        markdown = markdown,
                        resolved = effectiveTheme,
                        surfaceBg = bubbleBgColor,
                        baseTextColor = bubbleTextColor,
                        textSizeSp = 15.5f * effectiveScale,
                        maxTextWidthPx = maxBodyWidth,
                        lineSpacingExtraPx = 2.5f * density,
                        enableLinks = true
                    )
                    return
                }
            }

            clearMarkdownSegmentsHost()
            binding.textMessageBody.visibility = View.VISIBLE
            OpenChatMarkdownRenderer.render(
                textView = binding.textMessageBody,
                markdown = markdown,
                resolved = effectiveTheme,
                surfaceBg = bubbleBgColor,
                baseTextColor = bubbleTextColor,
                enableLinks = true
            )
        }

        private fun loadUriMedia(imageView: android.widget.ImageView, context: android.content.Context, uri: android.net.Uri, isVideo: Boolean) {
            imageView.clearColorFilter()
            if (isVideo) {
                var retriever: android.media.MediaMetadataRetriever? = null
                try {
                    retriever = android.media.MediaMetadataRetriever()
                    retriever.setDataSource(context, uri)
                    val frame = retriever.getFrameAtTime(1000000)
                    if (frame != null) {
                        imageView.setImageBitmap(frame)
                        return
                    }
                } catch (_: Throwable) {
                } finally {
                    try { retriever?.release() } catch (_: Throwable) {}
                }
            }
            imageView.load(uri) {
                crossfade(true)
            }
        }

        private fun loadImageFile(imageView: android.widget.ImageView, file: java.io.File, isVideo: Boolean) {
            if (isVideo) {
                var retriever: android.media.MediaMetadataRetriever? = null
                try {
                    retriever = android.media.MediaMetadataRetriever()
                    retriever.setDataSource(file.absolutePath)
                    val frame = retriever.getFrameAtTime(1000000)
                    if (frame != null) {
                        imageView.setImageBitmap(frame)
                        return
                    }
                } catch (_: Throwable) {
                } finally {
                    try { retriever?.release() } catch (_: Throwable) {}
                }
            }
            try {
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 1200 || bounds.outHeight / sample > 1200) {
                    sample *= 2
                }
                val opts = android.graphics.BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                }
                val bmp = android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
                if (bmp != null) {
                    imageView.setImageBitmap(bmp)
                    return
                }
            } catch (_: Throwable) {}
            imageView.load(file) {
                crossfade(true)
            }
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<Message>() {
        override fun areItemsTheSame(oldItem: Message, newItem: Message): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: Message, newItem: Message): Boolean {
            return oldItem.status == newItem.status &&
                oldItem.outboxStatus == newItem.outboxStatus &&
                oldItem.content == newItem.content &&
                oldItem.mediaUrl == newItem.mediaUrl &&
                oldItem.createdAt == newItem.createdAt &&
                oldItem.serverTimestampMs == newItem.serverTimestampMs &&
                oldItem.localFilePath == newItem.localFilePath &&
                oldItem.mediaDurationSeconds == newItem.mediaDurationSeconds
        }
    }
}
