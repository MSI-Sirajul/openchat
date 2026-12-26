package com.msi.openchat.core.ui.adapter

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.example.R
import com.example.databinding.ItemChatMessageBinding
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.core.motion.OpenChatMotionEngine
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
    private val onAttachmentClick: (message: Message) -> Unit = { _ -> },
    private val onMessageLongPress: (message: Message, bubbleView: View, isOutgoing: Boolean) -> Unit = { _, _, _ -> },
    private val onMessageDoubleTap: (message: Message) -> Unit = { _ -> },
    private val onReactionChipClick: (message: Message, emoji: String) -> Unit = { _, _ -> },
    private val onReactionChipLongClick: (message: Message) -> Unit = { _ -> },
    private val onReactionPillInspect: (anchorView: View, message: Message, emoji: String) -> Unit = { _, _, _ -> },
    private val onReplyQuoteClick: (replyToMessageId: String) -> Unit = { _ -> },
    private val onLinkPreviewClick: (url: String) -> Unit = { _ -> },
    private val onHideTranslationClick: (messageId: String) -> Unit = { _ -> },
    private val onSelectionToggle: (message: Message) -> Unit = { _ -> },
    private val onRequestLinkPreview: (url: String, callback: (com.msi.openchat.feature.chat.interaction.MessageLinkPreviewEngine.LinkPreviewData?) -> Unit) -> Unit = { _, _ -> },
    private val onQuickEmojiClick: (message: Message, bubbleView: View, isOutgoing: Boolean) -> Unit = { _, _, _ -> },
    private val onQuickMoreClick: (message: Message, bubbleView: View, isOutgoing: Boolean) -> Unit = { _, _, _ -> },
    private val onRetryMessage: (Message) -> Unit = { _ -> },
    private val onSeekVoice: (message: Message, fraction: Float) -> Unit = { _, _ -> },
    private val onToggleVoiceSpeed: () -> Unit = {},
    private val onCallEventClick: (message: Message, bubbleView: View, isOutgoing: Boolean) -> Unit = { _, _, _ -> }
) : ListAdapter<Message, ChatMessageAdapter.ChatMessageViewHolder>(DiffCallback) {

    private var currentlyPlayingId: String? = null
    private var playbackProgress: Float = 0f
    private var playbackSpeed: Float = 1.0f
    private var firstUnreadMessageId: String? = null
    private var unreadDividerCount: Int = 0
    private var bubbleCornerRadiusDp: Float = initialBubbleCornerRadiusDp
    private var bubbleSizeScale: Float = initialBubbleSizeScale
    private var bubbleTransparencyPercent: Float = initialBubbleTransparencyPercent
    private var resolvedBubbleTheme: ResolvedBubbleTheme? = null
    private var resolvedFullTheme: ResolvedTheme? = null

    private var isSelectionMode: Boolean = false
    private var selectedIds: Set<String> = emptySet()
    private var starredIds: Set<String> = emptySet()
    private var translationsMap: Map<String, Pair<String, String>> = emptyMap()
    private var highlightedMessageId: String? = null
    private var highlightToken: Long = 0L
    private var pendingSentMessageId: String? = null
    private val animatedSentMessageIds = mutableSetOf<String>()
    private val expandedMessageIds = mutableSetOf<String>()
    private val collapsibleOverflowCache = mutableMapOf<String, Boolean>()
    private var quickActionsMessageId: String? = null
    private var quickActionsAnimateToken: Long = 0L
    private val quickActionsHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val quickActionsHideRunnable = Runnable { hideQuickActions() }

    fun isMessageExpanded(messageId: String): Boolean = expandedMessageIds.contains(messageId)

    fun toggleMessageExpanded(messageId: String) {
        hideQuickActions()
        val nowExpanded = !expandedMessageIds.contains(messageId)
        if (nowExpanded) {
            expandedMessageIds.add(messageId)
        } else {
            expandedMessageIds.remove(messageId)
        }
        val idx = currentList.indexOfFirst { it.id == messageId }
        if (idx != -1) {
            notifyItemChanged(idx)
        } else {
            notifyDataSetChanged()
        }
    }

    fun setMessageExpanded(messageId: String, expanded: Boolean) {
        val changed = if (expanded) expandedMessageIds.add(messageId) else expandedMessageIds.remove(messageId)
        if (!changed) return
        val idx = currentList.indexOfFirst { it.id == messageId }
        if (idx != -1) notifyItemChanged(idx)
    }

    fun clearExpandedMessages() {
        if (expandedMessageIds.isEmpty()) return
        expandedMessageIds.clear()
        notifyDataSetChanged()
    }

    fun markNewlySentMessage(messageId: String) {
        if (messageId.isBlank() || animatedSentMessageIds.contains(messageId)) return
        pendingSentMessageId = messageId
        val idx = currentList.indexOfFirst { it.id == messageId }
        if (idx != -1) notifyItemChanged(idx)
    }

    fun getQuickActionsMessageId(): String? = quickActionsMessageId

    fun toggleQuickActions(messageId: String) {
        if (isSelectionMode) {
            hideQuickActions()
            return
        }
        val prevId = quickActionsMessageId
        quickActionsHandler.removeCallbacks(quickActionsHideRunnable)
        if (prevId == messageId) {
            quickActionsMessageId = null
            val prevIdx = currentList.indexOfFirst { it.id == prevId }
            if (prevIdx != -1) notifyItemChanged(prevIdx)
            return
        }
        quickActionsMessageId = messageId
        quickActionsAnimateToken = System.currentTimeMillis()
        if (prevId != null) {
            val prevIdx = currentList.indexOfFirst { it.id == prevId }
            if (prevIdx != -1) notifyItemChanged(prevIdx)
        }
        val currIdx = currentList.indexOfFirst { it.id == messageId }
        if (currIdx != -1) notifyItemChanged(currIdx)
        quickActionsHandler.postDelayed(quickActionsHideRunnable, QUICK_ACTIONS_AUTO_HIDE_MS)
    }

    fun hideQuickActions() {
        quickActionsHandler.removeCallbacks(quickActionsHideRunnable)
        val prevId = quickActionsMessageId ?: return
        quickActionsMessageId = null
        val prevIdx = currentList.indexOfFirst { it.id == prevId }
        if (prevIdx != -1) notifyItemChanged(prevIdx)
    }

    fun updateSelectionState(active: Boolean, ids: Set<String>) {
        if (active && quickActionsMessageId != null) {
            hideQuickActions()
        }
        if (isSelectionMode == active && selectedIds == ids) return
        val changedMode = isSelectionMode != active
        val diffIds = (selectedIds - ids) + (ids - selectedIds)
        isSelectionMode = active
        selectedIds = ids
        if (changedMode) {
            notifyDataSetChanged()
        } else {
            diffIds.forEach { id ->
                val idx = currentList.indexOfFirst { it.id == id }
                if (idx != -1) notifyItemChanged(idx)
            }
        }
    }

    fun updateStarredIds(ids: Set<String>) {
        if (starredIds == ids) return
        val diffIds = (starredIds - ids) + (ids - starredIds)
        starredIds = ids
        diffIds.forEach { id ->
            val idx = currentList.indexOfFirst { it.id == id }
            if (idx != -1) notifyItemChanged(idx)
        }
    }

    fun setMessageTranslation(messageId: String, language: String, translatedText: String) {
        translationsMap = translationsMap + (messageId to (language to translatedText))
        val idx = currentList.indexOfFirst { it.id == messageId }
        if (idx != -1) notifyItemChanged(idx)
    }

    fun clearMessageTranslation(messageId: String) {
        if (!translationsMap.containsKey(messageId)) return
        translationsMap = translationsMap - messageId
        val idx = currentList.indexOfFirst { it.id == messageId }
        if (idx != -1) notifyItemChanged(idx)
    }

    fun updateTranslations(map: Map<String, Pair<String, String>>) {
        translationsMap = map
        notifyDataSetChanged()
    }

    fun triggerHighlight(messageId: String) {
        highlightedMessageId = messageId
        highlightToken = System.currentTimeMillis()
        val idx = currentList.indexOfFirst { it.id == messageId }
        if (idx != -1) notifyItemChanged(idx)
    }

    fun getMessageAt(position: Int): Message? {
        return if (position in 0 until itemCount) getItem(position) else null
    }

    fun findPositionById(messageId: String): Int {
        return currentList.indexOfFirst { it.id == messageId }
    }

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

    fun updateUnreadDivider(firstUnreadId: String?, count: Int) {
        val normalizedId = if (count > 0) firstUnreadId else null
        val normalizedCount = if (normalizedId != null) count.coerceAtLeast(1) else 0
        if (firstUnreadMessageId == normalizedId && unreadDividerCount == normalizedCount) return
        val oldId = firstUnreadMessageId
        firstUnreadMessageId = normalizedId
        unreadDividerCount = normalizedCount
        if (oldId != null) {
            val oldPos = currentList.indexOfFirst { it.id == oldId }
            if (oldPos != -1) notifyItemChanged(oldPos)
        }
        if (normalizedId != null && normalizedId != oldId) {
            val newPos = currentList.indexOfFirst { it.id == normalizedId }
            if (newPos != -1) notifyItemChanged(newPos)
        }
    }

    fun updatePlaybackState(playingId: String?, progress: Float, speed: Float = playbackSpeed) {
        val previousId = currentlyPlayingId
        val speedChanged = kotlin.math.abs(playbackSpeed - speed) > 0.01f
        if (previousId == playingId && playbackProgress == progress && !speedChanged) return
        currentlyPlayingId = playingId
        playbackProgress = progress
        playbackSpeed = speed

        if (speedChanged) {
            currentList.forEachIndexed { index, msg ->
                if (msg.type == "audio" || msg.type == "voice") {
                    notifyItemChanged(index)
                }
            }
            return
        }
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
        return ChatMessageViewHolder(
            binding = binding,
            currentUserId = currentUserId,
            isDark = isDark,
            onPlayVoice = onPlayVoice,
            onResolveUrl = onResolveUrl,
            onMediaClick = onMediaClick,
            onAttachmentClick = onAttachmentClick,
            onMessageLongPress = onMessageLongPress,
            onMessageDoubleTap = onMessageDoubleTap,
            onReactionChipClick = onReactionChipClick,
            onReactionChipLongClick = onReactionChipLongClick,
            onReactionPillInspect = onReactionPillInspect,
            onReplyQuoteClick = onReplyQuoteClick,
            onLinkPreviewClick = onLinkPreviewClick,
            onHideTranslationClick = onHideTranslationClick,
            onSelectionToggle = onSelectionToggle,
            onRequestLinkPreview = onRequestLinkPreview,
            onToggleQuickActions = ::toggleQuickActions,
            onHideQuickActions = ::hideQuickActions,
            onQuickEmojiClick = onQuickEmojiClick,
            onQuickMoreClick = onQuickMoreClick,
            onRetryMessage = onRetryMessage,
            onSeekVoice = onSeekVoice,
            onToggleVoiceSpeed = onToggleVoiceSpeed,
            onCallEventClick = onCallEventClick,
            onToggleMessageExpanded = ::toggleMessageExpanded,
            collapsibleOverflowCache = collapsibleOverflowCache
        )
    }

    override fun onBindViewHolder(holder: ChatMessageViewHolder, position: Int) {
        val message = getItem(position)
        val showDateSeparator = position == 0 ||
                DateTimeUtils.isDifferentDay(getItem(position - 1).createdAt, message.createdAt)
        val showUnreadDivider = firstUnreadMessageId != null && message.id == firstUnreadMessageId && unreadDividerCount > 0
        val isPlaying = currentlyPlayingId == message.id
        val shouldHighlight = highlightedMessageId == message.id &&
            (System.currentTimeMillis() - highlightToken) < 2200L
        val showQuickActions = quickActionsMessageId == message.id &&
            !isSelectionMode &&
            !message.isDeletedForEveryone
        val animateQuickActions = showQuickActions &&
            (System.currentTimeMillis() - quickActionsAnimateToken) < 350L
        val animateAsNewSend = pendingSentMessageId == message.id &&
            message.senderId == currentUserId &&
            animatedSentMessageIds.add(message.id)
        if (animateAsNewSend) {
            pendingSentMessageId = null
        }
        holder.bind(
            message = message,
            showDateSeparator = showDateSeparator,
            showUnreadDivider = showUnreadDivider,
            unreadDividerCount = unreadDividerCount,
            isPlaying = isPlaying,
            progress = if (isPlaying) playbackProgress else 0f,
            playbackSpeed = playbackSpeed,
            cornerRadiusDp = bubbleCornerRadiusDp,
            sizeScale = bubbleSizeScale,
            transparencyPercent = bubbleTransparencyPercent,
            resolvedBubbleTheme = resolvedBubbleTheme,
            resolvedTheme = resolvedFullTheme,
            isSelectionMode = isSelectionMode,
            isSelected = selectedIds.contains(message.id),
            isStarred = starredIds.contains(message.id),
            translation = translationsMap[message.id],
            shouldHighlight = shouldHighlight,
            showQuickActions = showQuickActions,
            animateQuickActions = animateQuickActions,
            animateAsNewSend = animateAsNewSend,
            isExpanded = expandedMessageIds.contains(message.id)
        )
        if (shouldHighlight) {
            highlightedMessageId = null
        }
    }

    class ChatMessageViewHolder(
        private val binding: ItemChatMessageBinding,
        private val currentUserId: String?,
        private val isDark: Boolean,
        private val onPlayVoice: (Message) -> Unit,
        private val onResolveUrl: (ref: String, callback: (String?) -> Unit) -> Unit,
        private val onMediaClick: (message: Message, resolvedUrl: String) -> Unit,
        private val onAttachmentClick: (message: Message) -> Unit,
        private val onMessageLongPress: (message: Message, bubbleView: View, isOutgoing: Boolean) -> Unit,
        private val onMessageDoubleTap: (message: Message) -> Unit,
        private val onReactionChipClick: (message: Message, emoji: String) -> Unit,
        private val onReactionChipLongClick: (message: Message) -> Unit,
        private val onReactionPillInspect: (anchorView: View, message: Message, emoji: String) -> Unit,
        private val onReplyQuoteClick: (replyToMessageId: String) -> Unit,
        private val onLinkPreviewClick: (url: String) -> Unit,
        private val onHideTranslationClick: (messageId: String) -> Unit,
        private val onSelectionToggle: (message: Message) -> Unit,
        private val onRequestLinkPreview: (url: String, callback: (com.msi.openchat.feature.chat.interaction.MessageLinkPreviewEngine.LinkPreviewData?) -> Unit) -> Unit,
        private val onToggleQuickActions: (messageId: String) -> Unit,
        private val onHideQuickActions: () -> Unit,
        private val onQuickEmojiClick: (message: Message, bubbleView: View, isOutgoing: Boolean) -> Unit,
        private val onQuickMoreClick: (message: Message, bubbleView: View, isOutgoing: Boolean) -> Unit,
        private val onRetryMessage: (Message) -> Unit,
        private val onSeekVoice: (message: Message, fraction: Float) -> Unit,
        private val onToggleVoiceSpeed: () -> Unit,
        private val onCallEventClick: (message: Message, bubbleView: View, isOutgoing: Boolean) -> Unit,
        private val onToggleMessageExpanded: (messageId: String) -> Unit = {},
        private val collapsibleOverflowCache: MutableMap<String, Boolean> = mutableMapOf()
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

        private var boundMessage: Message? = null
        private var boundIsOutgoing: Boolean = false
        private var boundSelectionMode: Boolean = false
        private var boundLinkUrl: String? = null

        private val gestureDetector = android.view.GestureDetector(
            binding.root.context,
            object : android.view.GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: android.view.MotionEvent): Boolean = true

                override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                    val msg = boundMessage ?: return false
                    if (boundSelectionMode) {
                        onSelectionToggle(msg)
                        return true
                    }
                    if (!msg.isDeletedForEveryone) {
                        if (msg.type == com.msi.openchat.feature.calls.CallEventFormatter.MESSAGE_TYPE_CALL_EVENT) {
                            onCallEventClick(msg, binding.layoutBubbleContainer, boundIsOutgoing)
                        } else {
                            onToggleQuickActions(msg.id)
                        }
                        return true
                    }
                    return false
                }

                override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                    val msg = boundMessage ?: return false
                    if (boundSelectionMode) {
                        onSelectionToggle(msg)
                        return true
                    }
                    if (!msg.isDeletedForEveryone &&
                        msg.type != com.msi.openchat.feature.calls.CallEventFormatter.MESSAGE_TYPE_CALL_EVENT
                    ) {
                        onHideQuickActions()
                        binding.layoutBubbleContainer.animate()
                            .scaleX(1.06f).scaleY(1.06f).setDuration(90L)
                            .withEndAction {
                                binding.layoutBubbleContainer.animate()
                                    .scaleX(1f).scaleY(1f).setDuration(140L).start()
                            }.start()
                        onMessageDoubleTap(msg)
                        return true
                    }
                    return false
                }

                override fun onLongPress(e: android.view.MotionEvent) {
                    val msg = boundMessage ?: return
                    binding.root.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    onHideQuickActions()
                    if (boundSelectionMode) {
                        onSelectionToggle(msg)
                    } else {
                        onMessageLongPress(msg, binding.layoutBubbleContainer, boundIsOutgoing)
                    }
                }
            }
        )

        fun bind(
            message: Message,
            showDateSeparator: Boolean,
            showUnreadDivider: Boolean = false,
            unreadDividerCount: Int = 0,
            isPlaying: Boolean,
            progress: Float,
            playbackSpeed: Float = 1.0f,
            cornerRadiusDp: Float = com.msi.openchat.core.security.SessionManager.DEFAULT_BUBBLE_CORNER_RADIUS_DP,
            sizeScale: Float = com.msi.openchat.core.security.SessionManager.DEFAULT_BUBBLE_SIZE_SCALE,
            transparencyPercent: Float = com.msi.openchat.core.security.SessionManager.DEFAULT_BUBBLE_TRANSPARENCY_PERCENT,
            resolvedBubbleTheme: ResolvedBubbleTheme? = null,
            resolvedTheme: ResolvedTheme? = null,
            isSelectionMode: Boolean = false,
            isSelected: Boolean = false,
            isStarred: Boolean = false,
            translation: Pair<String, String>? = null,
            shouldHighlight: Boolean = false,
            showQuickActions: Boolean = false,
            animateQuickActions: Boolean = false,
            animateAsNewSend: Boolean = false,
            isExpanded: Boolean = false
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

            // Unread Messages Divider Pill
            val dividerAccent = resolvedTheme?.global?.primary
                ?: ContextCompat.getColor(context, R.color.color_primary)
            if (showUnreadDivider && unreadDividerCount > 0) {
                binding.textUnreadDivider.visibility = View.VISIBLE
                binding.textUnreadDivider.text = if (unreadDividerCount == 1) {
                    context.getString(R.string.chat_unread_divider_one)
                } else {
                    context.getString(R.string.chat_unread_divider_many, unreadDividerCount)
                }
                binding.textUnreadDivider.setTextColor(dividerAccent)
                binding.textUnreadDivider.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 14f * density
                    setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(dividerAccent, 30))
                    setStroke(
                        (1f * density).toInt().coerceAtLeast(1),
                        androidx.core.graphics.ColorUtils.setAlphaComponent(dividerAccent, 72)
                    )
                }
            } else if (binding.textUnreadDivider.visibility != View.GONE) {
                binding.textUnreadDivider.visibility = View.GONE
            }

            val isOutgoing = message.senderId == currentUserId
            boundMessage = message
            boundIsOutgoing = isOutgoing
            boundSelectionMode = isSelectionMode
            val params = binding.layoutBubbleContainer.layoutParams as android.widget.FrameLayout.LayoutParams

            // Selection Mode checkbox & subtle row highlight
            val accentColor = resolvedTheme?.global?.primary
                ?: ContextCompat.getColor(context, R.color.color_primary)
            if (isSelectionMode) {
                binding.imageSelectCheckbox.visibility = View.VISIBLE
                binding.imageSelectCheckbox.setImageResource(
                    if (isSelected) R.drawable.ic_check_circle_24 else R.drawable.ic_unchecked_circle_24
                )
                binding.imageSelectCheckbox.imageTintList = ColorStateList.valueOf(
                    if (isSelected) accentColor else ContextCompat.getColor(context, R.color.color_secondary_text)
                )
                binding.layoutMessageRowHost.setBackgroundColor(
                    if (isSelected) androidx.core.graphics.ColorUtils.setAlphaComponent(accentColor, 36)
                    else android.graphics.Color.TRANSPARENT
                )
                binding.layoutMessageRowHost.setOnClickListener { onSelectionToggle(message) }
            } else {
                binding.imageSelectCheckbox.visibility = View.GONE
                binding.layoutMessageRowHost.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                binding.layoutMessageRowHost.setOnClickListener(null)
            }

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
            val tabletMaxBubblePx = (420f * density * effectiveScale.coerceAtLeast(1f)).toInt()
            val maxBubblePx = (screenW * (activeBubbleTheme.maxWidthPercent / 100f)).toInt()
                .coerceAtMost(tabletMaxBubblePx)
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

            // Bind floating single-tap quick actions (Emoji + Three-Dot menu) right beside the bubble
            val quickActionsContainer = binding.layoutBubbleQuickActions
            if (showQuickActions) {
                val surfaceClr = resolvedTheme?.global?.surface
                    ?: ContextCompat.getColor(context, R.color.color_surface)
                val dividerClr = resolvedTheme?.global?.divider
                    ?: ContextCompat.getColor(context, R.color.color_divider)
                val iconClr = resolvedTheme?.global?.secondaryText
                    ?: ContextCompat.getColor(context, R.color.color_secondary_text)
                val badgeInsetPx = (8f * density).toInt()
                val strokePx = (1f * density).toInt().coerceAtLeast(1)
                fun createCompactCircleBg(): android.graphics.drawable.Drawable {
                    val circle = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(surfaceClr, 232))
                        setStroke(strokePx, dividerClr)
                    }
                    return android.graphics.drawable.LayerDrawable(arrayOf(circle)).apply {
                        setLayerInset(0, badgeInsetPx, badgeInsetPx, badgeInsetPx, badgeInsetPx)
                    }
                }
                binding.btnQuickTapEmoji.background = createCompactCircleBg()
                binding.btnQuickTapMore.background = createCompactCircleBg()
                binding.btnQuickTapEmoji.imageTintList = ColorStateList.valueOf(iconClr)
                binding.btnQuickTapMore.imageTintList = ColorStateList.valueOf(iconClr)
                binding.btnQuickTapEmoji.setOnClickListener {
                    onHideQuickActions()
                    onQuickEmojiClick(message, binding.layoutBubbleContainer, isOutgoing)
                }
                binding.btnQuickTapMore.setOnClickListener {
                    onHideQuickActions()
                    onQuickMoreClick(message, binding.layoutBubbleContainer, isOutgoing)
                }
                quickActionsContainer.visibility = View.VISIBLE
                val positionBesideBubble = {
                    val rowW = binding.layoutBubbleRow.width
                    val bubbleView = binding.layoutBubbleContainer
                    val qaW = quickActionsContainer.width.takeIf { it > 0 } ?: (96f * density).toInt()
                    val gapPx = (2f * density).toInt()
                    if (rowW > 0) {
                        val targetX = if (isOutgoing) {
                            (bubbleView.left - qaW - gapPx).coerceAtLeast(0)
                        } else {
                            (bubbleView.right + gapPx).coerceAtMost((rowW - qaW).coerceAtLeast(0))
                        }
                        quickActionsContainer.translationX = targetX.toFloat()
                    }
                }
                if (binding.layoutBubbleRow.width > 0 && binding.layoutBubbleContainer.width > 0) {
                    positionBesideBubble()
                } else {
                    binding.layoutBubbleRow.post(positionBesideBubble)
                }
                if (animateQuickActions) {
                    OpenChatMotionEngine.fadeZoomIn(
                        view = quickActionsContainer,
                        durationMs = OpenChatMotionEngine.DURATION_FAST + 20L,
                        startScale = 0.78f,
                        overshoot = true
                    )
                } else {
                    quickActionsContainer.alpha = 1f
                    quickActionsContainer.scaleX = 1f
                    quickActionsContainer.scaleY = 1f
                }
            } else if (quickActionsContainer.visibility != View.GONE) {
                binding.btnQuickTapEmoji.setOnClickListener(null)
                binding.btnQuickTapMore.setOnClickListener(null)
                OpenChatMotionEngine.fadeZoomOut(
                    view = quickActionsContainer,
                    durationMs = 120L,
                    endScale = 0.80f,
                    hideAfter = true
                )
            }

            // Align reactions bar & external timestamp + tick row cleanly below the bubble
            val reactionsParams = binding.layoutReactionsRow.layoutParams as LinearLayout.LayoutParams
            val rMarginStart = if (isOutgoing) maxBubbleMargin else metaEdgeMargin
            val rMarginEnd = if (isOutgoing) metaEdgeMargin else maxBubbleMargin
            if (reactionsParams.gravity != targetGravity ||
                reactionsParams.marginStart != rMarginStart ||
                reactionsParams.marginEnd != rMarginEnd
            ) {
                reactionsParams.gravity = targetGravity
                reactionsParams.marginStart = rMarginStart
                reactionsParams.marginEnd = rMarginEnd
                binding.layoutReactionsRow.layoutParams = reactionsParams
            }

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
                binding.textReadMoreToggle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f * (0.95f + 0.05f * effectiveScale))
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
                binding.waveformVoice.setColors(
                    activeColor = activeBubbleTheme.voiceAccent,
                    inactiveColor = androidx.core.graphics.ColorUtils.setAlphaComponent(activeBubbleTheme.voiceAccent, 78)
                )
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
                            binding.imageMessageStatus.contentDescription = context.getString(R.string.chat_message_retry_cd)
                        }
                        else -> {
                            binding.imageMessageStatus.setImageResource(R.drawable.ic_check_single_16)
                            binding.imageMessageStatus.setColorFilter(statusColor)
                            binding.imageMessageStatus.contentDescription = context.getString(R.string.chat_status_sent)
                        }
                    }
                }
                if (effectiveStatus == "failed" && !message.isDeletedForEveryone) {
                    binding.btnRetryFailedMessage.visibility = View.VISIBLE
                    binding.btnRetryFailedMessage.setTextColor(activeBubbleTheme.failedIndicator)
                    binding.btnRetryFailedMessage.setOnClickListener { onRetryMessage(message) }
                } else {
                    binding.btnRetryFailedMessage.visibility = View.GONE
                    binding.btnRetryFailedMessage.setOnClickListener(null)
                }
            } else {
                if (binding.imageMessageStatus.visibility != View.GONE) {
                    binding.imageMessageStatus.visibility = View.GONE
                }
                if (binding.btnRetryFailedMessage.visibility != View.GONE) {
                    binding.btnRetryFailedMessage.visibility = View.GONE
                    binding.btnRetryFailedMessage.setOnClickListener(null)
                }
            }

            // Bind Disappearing, Pin, Star & Edited indicators in meta row (always keeping imageMessageStatus BEFORE textMessageTime)
            binding.iconMessageDisappearing.visibility = if (message.expiresAtMs > 0L && !message.isDeletedForEveryone) View.VISIBLE else View.GONE
            binding.iconMessageDisappearing.imageTintList = ColorStateList.valueOf(bubbleTimeColor)
            binding.iconMessagePinned.visibility = if (message.isPinned && !message.isDeletedForEveryone) View.VISIBLE else View.GONE
            binding.iconMessagePinned.imageTintList = ColorStateList.valueOf(bubbleTimeColor)
            binding.iconMessageStarred.visibility = if (isStarred && !message.isDeletedForEveryone) View.VISIBLE else View.GONE
            binding.textEditedLabel.visibility = if (message.isEdited && !message.isDeletedForEveryone) View.VISIBLE else View.GONE
            binding.textEditedLabel.setTextColor(bubbleTimeColor)

            // Forwarded Badge
            if (message.isForwarded && !message.isDeletedForEveryone) {
                binding.layoutForwardedBadge.visibility = View.VISIBLE
                binding.iconForwarded.imageTintList = ColorStateList.valueOf(bubbleTextColor)
                binding.textForwardedLabel.setTextColor(bubbleTextColor)
                binding.textForwardedLabel.alpha = 0.78f
                binding.textForwardedLabel.text = if (!message.forwardedFromName.isNullOrBlank()) {
                    context.getString(R.string.msg_action_forwarded_from, message.forwardedFromName)
                } else {
                    context.getString(R.string.msg_action_forwarded_label)
                }
            } else {
                binding.layoutForwardedBadge.visibility = View.GONE
            }

            // Quoted Reply Preview inside bubble
            if (message.hasReply() && !message.isDeletedForEveryone) {
                binding.layoutReplyQuote.visibility = View.VISIBLE
                binding.viewReplyAccentBar.setBackgroundColor(accentColor)
                binding.textReplySender.setTextColor(if (isOutgoing) bubbleTextColor else accentColor)
                binding.textReplySender.text = message.replyToSenderName
                    ?.takeIf { it.isNotBlank() }
                    ?: if (message.replyToSenderId == currentUserId) {
                        context.getString(R.string.msg_action_you)
                    } else {
                        context.getString(R.string.common_contact)
                    }
                val snippet = message.replyToText?.takeIf { it.isNotBlank() } ?: when (message.replyToType) {
                    "image", "photo" -> "Photo"
                    "video" -> "Video"
                    "audio", "voice" -> "Voice message"
                    else -> context.getString(R.string.msg_action_deleted_placeholder)
                }
                binding.textReplySnippet.setTextColor(bubbleTextColor)
                binding.textReplySnippet.alpha = 0.82f
                binding.textReplySnippet.text = snippet
                val replyBg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * density
                    setColor(
                        androidx.core.graphics.ColorUtils.setAlphaComponent(
                            if (androidx.core.graphics.ColorUtils.calculateLuminance(bubbleBgColor) < 0.5) {
                                android.graphics.Color.WHITE
                            } else {
                                android.graphics.Color.BLACK
                            },
                            24
                        )
                    )
                }
                binding.layoutReplyQuote.background = replyBg
                binding.layoutReplyQuote.setOnClickListener {
                    message.replyToId?.let { id -> onReplyQuoteClick(id) }
                }
            } else {
                binding.layoutReplyQuote.visibility = View.GONE
                binding.layoutReplyQuote.setOnClickListener(null)
            }

            // Unified bubble gesture handling (SingleTap = select mode, DoubleTap = quick 👍, LongPress = overlay menu)
            @android.annotation.SuppressLint("ClickableViewAccessibility")
            val touchListener = View.OnTouchListener { _, event ->
                gestureDetector.onTouchEvent(event)
                true
            }
            binding.layoutBubbleContainer.setOnTouchListener(touchListener)
            binding.textMessageBody.setOnTouchListener { v, event ->
                // Preserve clickable URL spans on single tap while forwarding double-tap & long-press
                val handled = gestureDetector.onTouchEvent(event)
                if (event.action == android.view.MotionEvent.ACTION_UP && !boundSelectionMode) {
                    v.performClick()
                }
                handled
            }

            // Reset call event row & content description for non-call items
            binding.layoutCallEvent.visibility = View.GONE
            binding.viewCallEventLiveDot.animate().cancel()
            binding.viewCallEventLiveDot.alpha = 1f
            binding.layoutBubbleContainer.contentDescription = null

            // Deleted-for-everyone tombstone styling
            if (message.isDeletedForEveryone) {
                binding.layoutVoiceNote.visibility = View.GONE
                binding.layoutMediaContainer.visibility = View.GONE
                binding.layoutFileAttachment.visibility = View.GONE
                binding.layoutLinkPreview.visibility = View.GONE
                binding.layoutTranslationBox.visibility = View.GONE
                binding.layoutReactionsRow.visibility = View.GONE
                clearMarkdownSegmentsHost()
                hideReadMoreToggle()
                binding.textMessageBody.visibility = View.VISIBLE
                binding.textMessageBody.maxLines = Int.MAX_VALUE
                binding.textMessageBody.ellipsize = null
                binding.textMessageBody.text = context.getString(R.string.msg_action_deleted_placeholder)
                binding.textMessageBody.setTypeface(null, android.graphics.Typeface.ITALIC)
                binding.textMessageBody.alpha = 0.72f
                return
            } else {
                binding.textMessageBody.setTypeface(null, android.graphics.Typeface.NORMAL)
                binding.textMessageBody.alpha = 1.0f
            }

            // In-chat audio/video call history item
            if (message.type == com.msi.openchat.feature.calls.CallEventFormatter.MESSAGE_TYPE_CALL_EVENT) {
                binding.layoutVoiceNote.visibility = View.GONE
                binding.layoutMediaContainer.visibility = View.GONE
                binding.layoutFileAttachment.visibility = View.GONE
                binding.textMessageBody.visibility = View.GONE
                binding.layoutLinkPreview.visibility = View.GONE
                binding.layoutTranslationBox.visibility = View.GONE
                binding.layoutReactionsRow.visibility = View.GONE
                binding.layoutBubbleQuickActions.visibility = View.GONE
                binding.imageMessageStatus.visibility = View.GONE
                binding.btnRetryFailedMessage.visibility = View.GONE
                binding.iconMessagePinned.visibility = View.GONE
                binding.iconMessageStarred.visibility = View.GONE
                binding.textEditedLabel.visibility = View.GONE
                clearMarkdownSegmentsHost()
                hideReadMoreToggle()

                val call = message.callSession ?: com.msi.openchat.data.model.CallSession(
                    id = message.id.removePrefix(com.msi.openchat.feature.calls.CallEventFormatter.MESSAGE_ID_PREFIX),
                    callerId = message.senderId,
                    receiverId = "",
                    callType = "audio",
                    status = message.status,
                    durationSeconds = message.mediaDurationSeconds,
                    endReason = message.content,
                    createdAt = message.createdAt
                )
                val formatter = com.msi.openchat.feature.calls.CallEventFormatter
                val callState = formatter.classifyState(call, currentUserId)
                val isVideo = formatter.isVideo(call)
                val isActive = formatter.isActive(call, currentUserId)
                val isError = formatter.isErrorState(callState)

                val title = formatter.buildTitle(context, call, currentUserId)
                val subtitle = formatter.buildSubtitle(context, call, currentUserId)

                binding.layoutCallEvent.visibility = View.VISIBLE
                binding.textCallEventTitle.text = title
                binding.textCallEventSubtitle.text = subtitle
                binding.layoutBubbleContainer.contentDescription = "$title, $subtitle"

                val iconRes = when (callState) {
                    com.msi.openchat.feature.calls.CallEventFormatter.CallEventState.MISSED ->
                        R.drawable.ic_call_missed_24
                    com.msi.openchat.feature.calls.CallEventFormatter.CallEventState.DECLINED,
                    com.msi.openchat.feature.calls.CallEventFormatter.CallEventState.BUSY,
                    com.msi.openchat.feature.calls.CallEventFormatter.CallEventState.FAILED,
                    com.msi.openchat.feature.calls.CallEventFormatter.CallEventState.CANCELLED ->
                        R.drawable.ic_call_end_24
                    else -> if (isVideo) {
                        R.drawable.baseline_videocam_24
                    } else if (callState == com.msi.openchat.feature.calls.CallEventFormatter.CallEventState.ACTIVE_INCOMING ||
                        !isOutgoing
                    ) {
                        R.drawable.ic_call_received_24
                    } else {
                        R.drawable.outline_call_24
                    }
                }
                binding.imageCallEventIcon.setImageResource(iconRes)

                val isBubbleDark = androidx.core.graphics.ColorUtils.calculateLuminance(bubbleBgColor) < 0.5
                val errorAccent = resolvedTheme?.global?.error ?: activeBubbleTheme.failedIndicator
                val activeGreen = android.graphics.Color.parseColor("#2E9B5B")
                val badgeAccent = when {
                    callState == com.msi.openchat.feature.calls.CallEventFormatter.CallEventState.ONGOING -> activeGreen
                    isActive -> accentColor
                    isError -> errorAccent
                    else -> bubbleTextColor
                }
                val badgeBgColor = androidx.core.graphics.ColorUtils.setAlphaComponent(
                    if (isBubbleDark && !isError && !isActive) android.graphics.Color.WHITE else badgeAccent,
                    if (isError || isActive) 40 else 28
                )
                binding.layoutCallEventIconBadge.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(badgeBgColor)
                }
                val iconTint = if (isError && isBubbleDark) {
                    androidx.core.graphics.ColorUtils.blendARGB(errorAccent, android.graphics.Color.WHITE, 0.25f)
                } else {
                    badgeAccent
                }
                binding.imageCallEventIcon.imageTintList = ColorStateList.valueOf(iconTint)

                val titleColor = when {
                    isError && !isBubbleDark -> errorAccent
                    isError && isBubbleDark -> androidx.core.graphics.ColorUtils.blendARGB(
                        errorAccent,
                        android.graphics.Color.WHITE,
                        0.32f
                    )
                    else -> bubbleTextColor
                }
                binding.textCallEventTitle.setTextColor(titleColor)
                binding.textCallEventSubtitle.setTextColor(bubbleTextColor)
                binding.textCallEventSubtitle.alpha = if (isActive) 0.92f else 0.72f

                binding.viewCallEventLiveDot.visibility = if (isActive) View.VISIBLE else View.GONE
                binding.imageCallEventActionHint.visibility = if (isActive) View.VISIBLE else View.GONE
                binding.imageCallEventActionHint.imageTintList = ColorStateList.valueOf(bubbleTextColor)
                binding.imageCallEventActionHint.alpha = 0.75f
                if (isActive) {
                    binding.viewCallEventLiveDot.animate()
                        .alpha(0.35f)
                        .setDuration(700L)
                        .withEndAction {
                            if (binding.viewCallEventLiveDot.visibility == View.VISIBLE) {
                                binding.viewCallEventLiveDot.animate().alpha(1f).setDuration(700L).start()
                            }
                        }.start()
                }
                return
            }

            // Types: "text", "audio" (voice), "image", "video", "file"
            when (message.type) {
                "audio", "voice" -> {
                    binding.layoutVoiceNote.visibility = View.VISIBLE
                    binding.textMessageBody.visibility = View.GONE
                    clearMarkdownSegmentsHost()
                    hideReadMoreToggle()
                    binding.layoutMediaContainer.visibility = View.GONE
                    binding.layoutFileAttachment.visibility = View.GONE

                    binding.btnPlayVoice.setImageResource(
                        if (isPlaying) R.drawable.ic_pause_24 else R.drawable.ic_play_24
                    )
                    binding.waveformVoice.setWaveformSeed(message.id)
                    binding.waveformVoice.setColors(
                        activeColor = activeBubbleTheme.voiceAccent,
                        inactiveColor = androidx.core.graphics.ColorUtils.setAlphaComponent(activeBubbleTheme.voiceAccent, 78)
                    )
                    binding.waveformVoice.progress = if (isPlaying) progress else 0f
                    binding.waveformVoice.onSeekFinished = { fraction ->
                        if (isPlaying) {
                            onSeekVoice(message, fraction)
                        } else {
                            onPlayVoice(message)
                            onSeekVoice(message, fraction)
                        }
                    }

                    val speedFormatted = when {
                        kotlin.math.abs(playbackSpeed - 1.5f) < 0.05f -> "1.5"
                        kotlin.math.abs(playbackSpeed - 2.0f) < 0.05f -> "2"
                        else -> "1"
                    }
                    binding.textVoiceSpeed.text = context.getString(R.string.chat_voice_speed_label, speedFormatted)
                    binding.textVoiceSpeed.setTextColor(bubbleTextColor)
                    binding.textVoiceSpeed.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 12f * density
                        setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(activeBubbleTheme.voiceAccent, 38))
                    }
                    binding.btnVoiceSpeed.contentDescription = context.getString(R.string.chat_voice_speed_cd, speedFormatted)
                    binding.btnVoiceSpeed.setOnClickListener {
                        onToggleVoiceSpeed()
                    }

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
                            message = message,
                            markdown = contentText,
                            baseTheme = resolvedTheme,
                            bubbleTheme = activeBubbleTheme,
                            bubbleBgColor = bubbleBgColor,
                            bubbleTextColor = bubbleTextColor,
                            accentColor = accentColor,
                            maxBodyWidth = maxBodyWidth,
                            effectiveScale = effectiveScale,
                            isExpanded = isExpanded
                        )
                    } else {
                        binding.textMessageBody.visibility = View.GONE
                        clearMarkdownSegmentsHost()
                        hideReadMoreToggle()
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
                    hideReadMoreToggle()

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
                        hideReadMoreToggle()
                        binding.textMessageBody.visibility = View.VISIBLE
                        binding.textMessageBody.maxLines = Int.MAX_VALUE
                        binding.textMessageBody.ellipsize = null
                        binding.textMessageBody.text = ""
                    } else {
                        renderMarkdownMessageText(
                            message = message,
                            markdown = rawText,
                            baseTheme = resolvedTheme,
                            bubbleTheme = activeBubbleTheme,
                            bubbleBgColor = bubbleBgColor,
                            bubbleTextColor = bubbleTextColor,
                            accentColor = accentColor,
                            maxBodyWidth = maxBodyWidth,
                            effectiveScale = effectiveScale,
                            isExpanded = isExpanded
                        )
                    }
                }
            }

            // Rich Link Preview Card (text messages containing safe public HTTP/HTTPS URL)
            val linkUrl = if (message.type == "text") {
                com.msi.openchat.feature.chat.interaction.MessageLinkPreviewEngine.firstSafeUrl(message.content)
            } else {
                null
            }
            boundLinkUrl = linkUrl
            if (linkUrl != null) {
                val cached = com.msi.openchat.feature.chat.interaction.MessageLinkPreviewEngine.getCached(linkUrl)
                fun bindPreview(data: com.msi.openchat.feature.chat.interaction.MessageLinkPreviewEngine.LinkPreviewData) {
                    if (boundLinkUrl != linkUrl) return
                    binding.layoutLinkPreview.visibility = View.VISIBLE
                    binding.textLinkDomain.text = data.domain
                    binding.textLinkDomain.setTextColor(if (isOutgoing) bubbleTextColor else accentColor)
                    binding.textLinkTitle.text = data.title
                    binding.textLinkTitle.setTextColor(bubbleTextColor)
                    if (!data.description.isNullOrBlank()) {
                        binding.textLinkDesc.visibility = View.VISIBLE
                        binding.textLinkDesc.text = data.description
                        binding.textLinkDesc.setTextColor(bubbleTextColor)
                        binding.textLinkDesc.alpha = 0.78f
                    } else {
                        binding.textLinkDesc.visibility = View.GONE
                    }
                    if (!data.imageUrl.isNullOrBlank()) {
                        binding.imageLinkPreviewThumb.visibility = View.VISIBLE
                        binding.imageLinkPreviewThumb.load(data.imageUrl) { crossfade(true) }
                    } else {
                        binding.imageLinkPreviewThumb.visibility = View.GONE
                    }
                    binding.layoutLinkPreview.setOnClickListener {
                        if (boundSelectionMode) onSelectionToggle(message) else onLinkPreviewClick(linkUrl)
                    }
                }
                if (cached != null) {
                    bindPreview(cached)
                } else {
                    binding.layoutLinkPreview.visibility = View.GONE
                    onRequestLinkPreview(linkUrl) { fetched ->
                        if (fetched != null) {
                            binding.layoutLinkPreview.post { bindPreview(fetched) }
                        }
                    }
                }
            } else {
                binding.layoutLinkPreview.visibility = View.GONE
                binding.layoutLinkPreview.setOnClickListener(null)
            }

            // Inline Translation Panel
            if (translation != null && translation.second.isNotBlank()) {
                binding.layoutTranslationBox.visibility = View.VISIBLE
                binding.textTranslationHeader.text =
                    context.getString(R.string.msg_action_translated_label, translation.first.ifBlank { "AI" })
                binding.textTranslationHeader.setTextColor(if (isOutgoing) bubbleTextColor else accentColor)
                binding.textTranslatedBody.text = translation.second
                binding.textTranslatedBody.setTextColor(bubbleTextColor)
                binding.btnHideTranslation.setTextColor(bubbleTextColor)
                binding.btnHideTranslation.alpha = 0.72f
                binding.btnHideTranslation.setOnClickListener { onHideTranslationClick(message.id) }
            } else {
                binding.layoutTranslationBox.visibility = View.GONE
            }

            // Unified Minimal Reactions Pill (outside bubble) — ONE compact rounded pill containing
            // all distinct emojis side-by-side (count shown when > 1).
            // Tap rule:
            // - Emoji the current user reacted with -> remove user's reaction
            // - Emoji only other user(s) reacted with -> show compact who-reacted popup below pill
            val reactionChips = com.msi.openchat.feature.chat.interaction.ReactionManager.buildReactionChips(
                message.reactions,
                currentUserId
            )
            if (reactionChips.isNotEmpty()) {
                binding.layoutReactionsRow.visibility = View.VISIBLE
                binding.layoutReactionsRow.removeAllViews()
                val surfaceColor = resolvedTheme?.global?.surface
                    ?: ContextCompat.getColor(context, R.color.color_surface)
                val primaryText = resolvedTheme?.global?.primaryText
                    ?: ContextCompat.getColor(context, R.color.color_primary_text)
                val dividerColor = resolvedTheme?.global?.divider
                    ?: ContextCompat.getColor(context, R.color.color_divider)
                val strokePx = (1f * density).toInt().coerceAtLeast(1)
                binding.layoutReactionsRow.setPadding(
                    (6f * density).toInt(),
                    (2f * density).toInt(),
                    (6f * density).toInt(),
                    (2f * density).toInt()
                )
                binding.layoutReactionsRow.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f * density
                    setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(surfaceColor, 242))
                    setStroke(strokePx, dividerColor)
                }
                val inflater = LayoutInflater.from(context)
                reactionChips.take(6).forEach { chipUi ->
                    val chip = inflater.inflate(R.layout.item_reaction_chip, binding.layoutReactionsRow, false) as android.widget.TextView
                    chip.text = if (chipUi.count > 1) "${chipUi.emoji} ${chipUi.count}" else chipUi.emoji
                    chip.setTextColor(if (chipUi.reactedByCurrentUser) accentColor else primaryText)
                    chip.isSelected = chipUi.reactedByCurrentUser
                    chip.background = if (chipUi.reactedByCurrentUser) {
                        GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 999f * density
                            setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(accentColor, 34))
                        }
                    } else {
                        null
                    }
                    chip.setOnClickListener {
                        if (chipUi.reactedByCurrentUser) {
                            onReactionChipClick(message, chipUi.emoji)
                        } else {
                            onReactionPillInspect(binding.layoutReactionsRow, message, chipUi.emoji)
                        }
                    }
                    chip.setOnLongClickListener {
                        onReactionChipLongClick(message)
                        true
                    }
                    binding.layoutReactionsRow.addView(chip)
                }
            } else {
                binding.layoutReactionsRow.visibility = View.GONE
                binding.layoutReactionsRow.removeAllViews()
                binding.layoutReactionsRow.background = null
            }

            if (animateAsNewSend) {
                OpenChatMotionEngine.animateMessageSend(binding.layoutBubbleContainer)
            }

            // Jump-to-message Highlight Pulse
            if (shouldHighlight) {
                binding.layoutMessageRowHost.post {
                    val pulseColor = androidx.core.graphics.ColorUtils.setAlphaComponent(accentColor, 90)
                    val anim = android.animation.ValueAnimator.ofObject(
                        android.animation.ArgbEvaluator(),
                        pulseColor,
                        android.graphics.Color.TRANSPARENT
                    ).apply {
                        duration = 1200L
                        addUpdateListener { va ->
                            binding.layoutMessageRowHost.setBackgroundColor(va.animatedValue as Int)
                        }
                    }
                    anim.start()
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

        private fun hideReadMoreToggle() {
            if (binding.textReadMoreToggle.visibility != View.GONE) {
                binding.textReadMoreToggle.visibility = View.GONE
            }
            binding.textReadMoreToggle.setOnClickListener(null)
            binding.textMessageBody.maxLines = Int.MAX_VALUE
            binding.textMessageBody.ellipsize = null
        }

        private fun bindReadMoreToggle(
            message: Message,
            isExpanded: Boolean,
            bubbleBgColor: Int,
            bubbleTextColor: Int,
            accentColor: Int
        ) {
            val ctx = binding.root.context
            val toggle = binding.textReadMoreToggle
            val toggleColor = resolveReadMoreColor(bubbleBgColor, bubbleTextColor, accentColor)
            toggle.setTextColor(toggleColor)
            toggle.text = ctx.getString(if (isExpanded) R.string.chat_msg_show_less else R.string.chat_msg_see_more)
            toggle.contentDescription = ctx.getString(
                if (isExpanded) R.string.chat_msg_show_less_cd else R.string.chat_msg_see_more_cd
            )
            toggle.visibility = View.VISIBLE
            toggle.setOnClickListener {
                if (boundSelectionMode) {
                    onSelectionToggle(message)
                    return@setOnClickListener
                }
                onToggleMessageExpanded(message.id)
            }
        }

        private fun applyMarkdownSegmentCollapse(
            host: ViewGroup,
            isExpanded: Boolean
        ): Boolean {
            var linesUsed = 0
            var truncated = false
            for (i in 0 until host.childCount) {
                val child = host.getChildAt(i)
                if (isExpanded) {
                    child.visibility = View.VISIBLE
                    if (child is TextView) {
                        child.maxLines = Int.MAX_VALUE
                        child.ellipsize = null
                    }
                    continue
                }
                if (truncated) {
                    child.visibility = View.GONE
                    continue
                }
                val remaining = MAX_COLLAPSED_LINES - linesUsed
                if (remaining <= 0) {
                    child.visibility = View.GONE
                    truncated = true
                    continue
                }
                child.visibility = View.VISIBLE
                if (child is TextView) {
                    val estLines = (child.text?.toString().orEmpty().trimEnd('\n', '\r').count { it == '\n' } + 1).coerceAtLeast(1)
                    if (estLines > remaining) {
                        child.maxLines = remaining
                        child.ellipsize = TextUtils.TruncateAt.END
                        linesUsed = MAX_COLLAPSED_LINES
                        truncated = true
                    } else {
                        child.maxLines = Int.MAX_VALUE
                        child.ellipsize = null
                        linesUsed += estLines
                    }
                } else {
                    // Code block container counts as at least 3 visual lines when collapsed
                    linesUsed += 3
                    if (linesUsed >= MAX_COLLAPSED_LINES) {
                        truncated = true
                    }
                }
            }
            return truncated
        }

        private fun renderMarkdownMessageText(
            message: Message,
            markdown: String,
            baseTheme: ResolvedTheme?,
            bubbleTheme: ResolvedBubbleTheme,
            bubbleBgColor: Int,
            bubbleTextColor: Int,
            accentColor: Int,
            maxBodyWidth: Int,
            effectiveScale: Float,
            isExpanded: Boolean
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
                    val exceedsLines = exceedsLineLimit(markdown, MAX_COLLAPSED_LINES)
                    val wasTruncated = applyMarkdownSegmentCollapse(host, isExpanded || !exceedsLines)
                    if (exceedsLines || wasTruncated || isExpanded) {
                        bindReadMoreToggle(message, isExpanded, bubbleBgColor, bubbleTextColor, accentColor)
                    } else {
                        hideReadMoreToggle()
                    }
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

            val renderedText = binding.textMessageBody.text ?: markdown
            val cacheKey = "${message.id}:${renderedText.hashCode()}:$maxBodyWidth:$effectiveScale"
            val isCollapsible = collapsibleOverflowCache.getOrPut(cacheKey) {
                if (exceedsLineLimit(renderedText, MAX_COLLAPSED_LINES)) {
                    true
                } else if (renderedText.length <= 40 && !renderedText.contains('\n')) {
                    false
                } else {
                    val availableWidth = (
                        maxBodyWidth -
                            binding.textMessageBody.compoundPaddingLeft -
                            binding.textMessageBody.compoundPaddingRight
                        ).coerceAtLeast(1)
                    measureLineCount(
                        text = renderedText,
                        paint = binding.textMessageBody.paint,
                        availableWidthPx = availableWidth,
                        lineSpacingExtraPx = binding.textMessageBody.lineSpacingExtra,
                        lineSpacingMultiplier = binding.textMessageBody.lineSpacingMultiplier,
                        includeFontPadding = binding.textMessageBody.includeFontPadding
                    ) > MAX_COLLAPSED_LINES
                }
            }

            if (isCollapsible) {
                if (isExpanded) {
                    binding.textMessageBody.maxLines = Int.MAX_VALUE
                    binding.textMessageBody.ellipsize = null
                } else {
                    binding.textMessageBody.maxLines = MAX_COLLAPSED_LINES
                    binding.textMessageBody.ellipsize = TextUtils.TruncateAt.END
                }
                bindReadMoreToggle(message, isExpanded, bubbleBgColor, bubbleTextColor, accentColor)
            } else {
                hideReadMoreToggle()
            }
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
        const val QUICK_ACTIONS_AUTO_HIDE_MS = 4000L
        const val MAX_COLLAPSED_LINES = 5

        /**
         * Fast pre-check that returns true whenever explicit line breaks alone exceed [maxLines].
         */
        fun exceedsLineLimit(
            text: CharSequence,
            maxLines: Int = MAX_COLLAPSED_LINES
        ): Boolean {
            if (maxLines <= 0) return text.isNotEmpty()
            var end = text.length
            while (end > 0 && (text[end - 1] == '\n' || text[end - 1] == '\r')) {
                end--
            }
            var newlineCount = 0
            for (i in 0 until end) {
                if (text[i] == '\n') {
                    newlineCount++
                    if (newlineCount >= maxLines) return true
                }
            }
            return false
        }

        /**
         * Measures wrapped line count synchronously using [StaticLayout] so long messages collapse
         * on first bind with zero scroll flicker.
         */
        fun measureLineCount(
            text: CharSequence,
            paint: android.text.TextPaint,
            availableWidthPx: Int,
            lineSpacingExtraPx: Float,
            lineSpacingMultiplier: Float,
            includeFontPadding: Boolean
        ): Int {
            if (text.isEmpty()) return 0
            val safeWidth = availableWidthPx.coerceAtLeast(1)
            return try {
                StaticLayout.Builder
                    .obtain(text, 0, text.length, paint, safeWidth)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(lineSpacingExtraPx, lineSpacingMultiplier)
                    .setIncludePad(includeFontPadding)
                    .build()
                    .lineCount
            } catch (_: Throwable) {
                text.toString().trimEnd('\n', '\r').count { it == '\n' } + 1
            }
        }

        /**
         * Picks a crisp, readable "See more" / "Show less" color against the active bubble fill.
         */
        fun resolveReadMoreColor(
            bubbleBgColor: Int,
            bubbleTextColor: Int,
            accentColor: Int
        ): Int {
            val bgOpaque = androidx.core.graphics.ColorUtils.setAlphaComponent(bubbleBgColor, 255)
            val accentOpaque = androidx.core.graphics.ColorUtils.setAlphaComponent(accentColor, 255)
            if (androidx.core.graphics.ColorUtils.calculateContrast(accentOpaque, bgOpaque) >= 3.2) {
                return accentOpaque
            }
            val isBgDark = androidx.core.graphics.ColorUtils.calculateLuminance(bgOpaque) < 0.5
            val lightenedAccent = androidx.core.graphics.ColorUtils.blendARGB(
                accentOpaque,
                if (isBgDark) android.graphics.Color.WHITE else android.graphics.Color.BLACK,
                0.45f
            )
            if (androidx.core.graphics.ColorUtils.calculateContrast(lightenedAccent, bgOpaque) >= 3.2) {
                return lightenedAccent
            }
            return bubbleTextColor
        }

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
                oldItem.mediaDurationSeconds == newItem.mediaDurationSeconds &&
                areReactionsEqual(oldItem.reactions, newItem.reactions) &&
                oldItem.isEdited == newItem.isEdited &&
                oldItem.editedAtMs == newItem.editedAtMs &&
                oldItem.isForwarded == newItem.isForwarded &&
                oldItem.forwardedFromName == newItem.forwardedFromName &&
                oldItem.isDeletedForEveryone == newItem.isDeletedForEveryone &&
                oldItem.isPinned == newItem.isPinned &&
                oldItem.replyToId == newItem.replyToId &&
                oldItem.replyToText == newItem.replyToText &&
                oldItem.replyToSenderName == newItem.replyToSenderName &&
                oldItem.expiresAtMs == newItem.expiresAtMs &&
                oldItem.disappearingTimerSeconds == newItem.disappearingTimerSeconds &&
                oldItem.callSession == newItem.callSession
        }

        private fun areReactionsEqual(
            oldReactions: Map<String, Map<String, Boolean>>,
            newReactions: Map<String, Map<String, Boolean>>
        ): Boolean {
            if (oldReactions.size != newReactions.size) return false
            for ((emoji, oldUsers) in oldReactions) {
                val newUsers = newReactions[emoji] ?: return false
                if (oldUsers.size != newUsers.size) return false
                for ((uid, flag) in oldUsers) {
                    if (newUsers[uid] != flag) return false
                }
            }
            return true
        }
    }
}
