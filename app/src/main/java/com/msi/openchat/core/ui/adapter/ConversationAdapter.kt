package com.msi.openchat.core.ui.adapter

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemChatConversationBinding
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.core.notification.ConversationMuteManager
import com.msi.openchat.core.privacy.ChatPrivacyManager
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.ui.AvatarHelper
import com.msi.openchat.data.model.Conversation

class ConversationAdapter(
    private val isDark: Boolean = false,
    private val onConversationLongClick: (Conversation) -> Unit = {},
    private val onConversationClick: (Conversation) -> Unit
) : ListAdapter<Conversation, ConversationAdapter.ConversationViewHolder>(DiffCallback) {

    private var selectedIds: Set<String> = emptySet()
    private var typingIds: Set<String> = emptySet()
    private var pinnedIds: Set<String> = emptySet()
    private var markedUnreadIds: Set<String> = emptySet()
    private var resolvedTheme: ResolvedTheme? = null
    private var paintCache: ThemePaintCache? = null
    private var cachedSelectableBgResId: Int = UNRESOLVED_BG
    private var lastMetadataSignature: Long = Long.MIN_VALUE

    internal class ThemePaintCache(
        val configKey: Int,
        val nameColor: Int,
        val subColor: Int,
        val subColorTint: ColorStateList,
        val typingColor: Int,
        val avatarTextColor: Int,
        val avatarBgTint: ColorStateList?,
        val lockTint: ColorStateList,
        val badgeBgTint: ColorStateList?,
        val badgeFgColor: Int?,
        val selectedBgColor: Int,
        val customListBgColor: Int,
        val primaryTint: ColorStateList?,
        val onlineTint: ColorStateList?
    )

    private fun obtainPaintCache(context: Context): ThemePaintCache {
        val theme = resolvedTheme
        val key = if (theme == null) 0 else {
            var h = theme.configHash
            h = 31 * h + if (theme.isDark) 1 else 0
            h = 31 * h + if (theme.isAmoled) 1 else 0
            h
        }
        val existing = paintCache
        if (existing != null && existing.configKey == key) {
            return existing
        }
        val built = buildPaintCache(context, theme, key)
        paintCache = built
        return built
    }

    private fun buildPaintCache(context: Context, theme: ResolvedTheme?, key: Int): ThemePaintCache {
        return createPaintCache(context, theme, key)
    }

    private fun obtainSelectableBgResId(context: Context): Int {
        if (cachedSelectableBgResId != UNRESOLVED_BG) return cachedSelectableBgResId
        val outValue = TypedValue()
        cachedSelectableBgResId = if (context.theme.resolveAttribute(
                android.R.attr.selectableItemBackground,
                outValue,
                true
            )
        ) {
            outValue.resourceId
        } else {
            0
        }
        return cachedSelectableBgResId
    }

    fun updateTheme(theme: ResolvedTheme) {
        val current = resolvedTheme
        if (current != null &&
            current.configHash == theme.configHash &&
            current.isDark == theme.isDark &&
            current.isAmoled == theme.isAmoled
        ) {
            return
        }
        resolvedTheme = theme
        paintCache = null
        notifyDataSetChanged()
    }

    /**
     * Rebinds only when lock, redaction, or mute flags for any currently displayed conversation
     * actually changed (avoids unconditional full-list rebinds on every `onResume()`).
     */
    fun refreshMetadataIfChanged(context: Context) {
        val list = currentList
        if (list.isEmpty()) return
        val nowMs = System.currentTimeMillis()
        var sig = 17L
        for (i in 0 until list.size) {
            val id = list[i].id
            val flags = (if (ChatPrivacyManager.isLocked(context, id)) 1 else 0) or
                (if (ChatPrivacyManager.shouldRedactPreview(context, id)) 2 else 0) or
                (if (ConversationMuteManager.isMutedAt(context, id, nowMs)) 4 else 0) or
                (if (pinnedIds.contains(id)) 8 else 0) or
                (if (markedUnreadIds.contains(id)) 16 else 0)
            sig = sig * 31L + id.hashCode() * 7L + flags
        }
        if (sig != lastMetadataSignature) {
            val hadPrevious = lastMetadataSignature != Long.MIN_VALUE
            lastMetadataSignature = sig
            if (hadPrevious) {
                notifyItemRangeChanged(0, list.size)
            }
        }
    }

    fun submitLocalFlags(pinned: Set<String>, manualUnread: Set<String>) {
        if (pinnedIds == pinned && markedUnreadIds == manualUnread) return
        val prevPinned = pinnedIds
        val prevUnread = markedUnreadIds
        pinnedIds = pinned
        markedUnreadIds = manualUnread
        for (i in 0 until currentList.size) {
            val id = currentList[i].id
            if (prevPinned.contains(id) != pinned.contains(id) ||
                prevUnread.contains(id) != manualUnread.contains(id)
            ) {
                notifyItemChanged(i)
            }
        }
    }

    fun submitSelection(ids: Set<String>) {
        if (selectedIds == ids) return
        val previous = selectedIds
        selectedIds = ids
        for (i in 0 until currentList.size) {
            val id = currentList[i].id
            if (previous.contains(id) != ids.contains(id)) {
                notifyItemChanged(i)
            }
        }
    }

    fun submitTypingIds(ids: Set<String>) {
        if (typingIds == ids) return
        val previous = typingIds
        typingIds = ids
        for (i in 0 until currentList.size) {
            val id = currentList[i].id
            if (previous.contains(id) != ids.contains(id)) {
                notifyItemChanged(i)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ConversationViewHolder {
        val binding = ItemChatConversationBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        val selectableBgRes = obtainSelectableBgResId(parent.context)
        return ConversationViewHolder(binding, selectableBgRes, onConversationLongClick, onConversationClick)
    }

    override fun onBindViewHolder(holder: ConversationViewHolder, position: Int) {
        val item = getItem(position)
        val paints = obtainPaintCache(holder.itemView.context)
        val isTyping = item.isPeerTyping || typingIds.contains(item.id)
        val isPinned = pinnedIds.contains(item.id)
        val isManuallyUnread = markedUnreadIds.contains(item.id)
        holder.bind(item, selectedIds.contains(item.id), paints, isTyping, isPinned, isManuallyUnread)
    }

    class ConversationViewHolder(
        private val binding: ItemChatConversationBinding,
        private val selectableBgResId: Int,
        onConversationLongClick: (Conversation) -> Unit,
        onConversationClick: (Conversation) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        private var boundConversation: Conversation? = null
        private var lastAppliedThemeKey: Int = Int.MIN_VALUE
        private var lastBgMode: Int = BG_MODE_NONE

        init {
            binding.rootConversationItem.setOnClickListener {
                boundConversation?.let(onConversationClick)
            }
            binding.rootConversationItem.setOnLongClickListener {
                val conv = boundConversation
                if (conv != null) {
                    onConversationLongClick(conv)
                    true
                } else {
                    false
                }
            }
        }

        fun bind(
            conversation: Conversation,
            isSelected: Boolean = false
        ) {
            bind(conversation, isSelected, createPaintCache(binding.root.context, null, 0), conversation.isPeerTyping)
        }

        internal fun bind(
            conversation: Conversation,
            isSelected: Boolean,
            paints: ThemePaintCache,
            isPeerTyping: Boolean = conversation.isPeerTyping,
            isPinned: Boolean = false,
            isManuallyUnread: Boolean = false
        ) {
            boundConversation = conversation
            val context = binding.root.context
            val other = conversation.otherUser
            val displayName = other?.getResolvedName() ?: context.getString(R.string.common_user)

            if (lastAppliedThemeKey != paints.configKey) {
                lastAppliedThemeKey = paints.configKey
                binding.chatTitle.setTextColor(paints.nameColor)
                binding.chatLastMessage.setTextColor(paints.subColor)
                binding.chatTimestamp.setTextColor(paints.subColor)
                binding.chatAvatarLetter.setTextColor(paints.avatarTextColor)
                paints.avatarBgTint?.let { tint ->
                    binding.chatAvatarLetter.backgroundTintList = tint
                    binding.chatAvatar.backgroundTintList = tint
                }
                binding.imgChatPinnedIcon.imageTintList = paints.primaryTint ?: paints.subColorTint
                binding.imgChatLockedIcon.imageTintList = paints.lockTint
                binding.imgChatMutedIcon.imageTintList = paints.subColorTint
                paints.badgeBgTint?.let { binding.chatUnreadBadge.backgroundTintList = it }
                paints.badgeFgColor?.let { binding.chatUnreadBadge.setTextColor(it) }
                paints.primaryTint?.let { binding.imgSelectedCheck.backgroundTintList = it }
                paints.onlineTint?.let { binding.chatOnlineIndicator.backgroundTintList = it }
                lastBgMode = BG_MODE_NONE
            }

            AvatarHelper.loadAvatar(
                imageView = binding.chatAvatar,
                letterTextView = binding.chatAvatarLetter,
                avatarUrl = AvatarHelper.resolveAvatarUrl(other),
                displayName = displayName
            )

            val isChatLocked = ChatPrivacyManager.isLocked(context, conversation.id)
            val shouldRedact = ChatPrivacyManager.shouldRedactPreview(context, conversation.id)
            val isMuted = ConversationMuteManager.isMuted(context, conversation.id)

            binding.chatTitle.text = displayName
            val showTyping = isPeerTyping && other?.isDeleted != true && !shouldRedact
            if (showTyping) {
                binding.chatLastMessage.text = context.getString(R.string.home_typing_indicator)
                binding.chatLastMessage.setTextColor(paints.typingColor)
                binding.chatLastMessage.setTypeface(null, android.graphics.Typeface.BOLD)
            } else {
                binding.chatLastMessage.setTextColor(paints.subColor)
                binding.chatLastMessage.setTypeface(null, android.graphics.Typeface.NORMAL)
                binding.chatLastMessage.text = if (shouldRedact) {
                    context.getString(R.string.privacy_chat_preview_redacted)
                } else {
                    resolvePreviewText(context, conversation)
                }
            }
            binding.chatTimestamp.text = DateTimeUtils.formatConversationTime(
                context,
                conversation.lastMessageAt
            )

            binding.imgChatPinnedIcon.visibility = if (isPinned) View.VISIBLE else View.GONE
            binding.imgChatLockedIcon.visibility = if (isChatLocked) View.VISIBLE else View.GONE
            binding.imgChatMutedIcon.visibility = if (isMuted) View.VISIBLE else View.GONE

            if (!isSelected && (conversation.unreadCount > 0 || isManuallyUnread)) {
                binding.chatUnreadBadge.visibility = View.VISIBLE
                if (conversation.unreadCount > 0) {
                    binding.chatUnreadBadge.text = if (conversation.unreadCount > 99) {
                        "99+"
                    } else {
                        conversation.unreadCount.toString()
                    }
                    binding.chatUnreadBadge.contentDescription = null
                } else {
                    binding.chatUnreadBadge.text = "•"
                    binding.chatUnreadBadge.contentDescription = context.getString(R.string.home_unread_dot_cd)
                }
            } else {
                binding.chatUnreadBadge.visibility = View.GONE
            }

            val desiredBgMode = when {
                isSelected -> BG_MODE_SELECTED
                paints.customListBgColor != Color.TRANSPARENT -> BG_MODE_CUSTOM
                else -> BG_MODE_RIPPLE
            }
            if (lastBgMode != desiredBgMode) {
                lastBgMode = desiredBgMode
                when (desiredBgMode) {
                    BG_MODE_SELECTED -> binding.rootConversationItem.setBackgroundColor(paints.selectedBgColor)
                    BG_MODE_CUSTOM -> binding.rootConversationItem.setBackgroundColor(paints.customListBgColor)
                    else -> binding.rootConversationItem.setBackgroundResource(selectableBgResId)
                }
            }

            val isOnline = other?.isDeleted != true && other?.onlineStatus == "online"
            if (isSelected) {
                binding.chatOnlineIndicator.visibility = View.GONE
                binding.imgSelectedCheck.visibility = View.VISIBLE
            } else {
                binding.imgSelectedCheck.visibility = View.GONE
                binding.chatOnlineIndicator.visibility = if (isOnline) View.VISIBLE else View.GONE
            }
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<Conversation>() {
        private const val UNRESOLVED_BG = -1
        private const val BG_MODE_NONE = 0
        private const val BG_MODE_SELECTED = 1
        private const val BG_MODE_CUSTOM = 2
        private const val BG_MODE_RIPPLE = 3

        private fun createPaintCache(
            context: Context,
            theme: ResolvedTheme?,
            key: Int
        ): ThemePaintCache {
            val listComp = theme?.component(ThemeConfig.COMPONENT_LIST_ITEM)
            val badgeComp = theme?.component(ThemeConfig.COMPONENT_BADGE)
            val nameColor = listComp?.textColor
                ?: theme?.global?.primaryText
                ?: ContextCompat.getColor(context, R.color.oc_text_primary)
            val subColor = listComp?.secondaryTextColor
                ?: theme?.global?.secondaryText
                ?: ContextCompat.getColor(context, R.color.oc_text_secondary)
            val avatarTextColor = theme?.global?.avatarText
                ?: ContextCompat.getColor(context, R.color.oc_blue_dark)
            val badgeBg = badgeComp?.backgroundColor ?: theme?.home?.badgeBg
            val badgeFg = badgeComp?.textColor ?: theme?.home?.badgeText
            val selBg = theme?.home?.listSelectedBg
                ?: ContextCompat.getColor(context, R.color.color_item_selected_bg)
            val customListBg = if (listComp != null && listComp.backgroundColor != Color.TRANSPARENT) {
                listComp.backgroundColor
            } else {
                Color.TRANSPARENT
            }
            val primaryColor = theme?.global?.primary
            val typingColor = primaryColor ?: ContextCompat.getColor(context, R.color.oc_blue)
            return ThemePaintCache(
                configKey = key,
                nameColor = nameColor,
                subColor = subColor,
                subColorTint = ColorStateList.valueOf(subColor),
                typingColor = typingColor,
                avatarTextColor = avatarTextColor,
                avatarBgTint = theme?.global?.avatarBg?.let { ColorStateList.valueOf(it) },
                lockTint = ColorStateList.valueOf(primaryColor ?: subColor),
                badgeBgTint = badgeBg?.let { ColorStateList.valueOf(it) },
                badgeFgColor = badgeFg,
                selectedBgColor = selBg,
                customListBgColor = customListBg,
                primaryTint = primaryColor?.let { ColorStateList.valueOf(it) },
                onlineTint = theme?.global?.online?.let { ColorStateList.valueOf(it) }
            )
        }

        internal fun resolvePreviewText(context: Context, conversation: Conversation): String {
            val rawText = conversation.lastMessageText?.trim()
            if (!rawText.isNullOrEmpty() &&
                !rawText.equals("Started conversation", ignoreCase = true)
            ) {
                return conversation.lastMessageText.orEmpty()
            }
            val clearedFlag = conversation.isClearedConversation || runCatching {
                com.msi.openchat.core.di.ServiceLocator.database.userEnvironmentStore()
                    .getClearedAtMs(conversation.id) > 0L
            }.getOrDefault(false)
            return if (clearedFlag) {
                context.getString(R.string.home_start_new_conversation)
            } else {
                context.getString(R.string.home_say_hi_friend)
            }
        }

        override fun areItemsTheSame(oldItem: Conversation, newItem: Conversation): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: Conversation, newItem: Conversation): Boolean {
            return oldItem.lastMessageAt == newItem.lastMessageAt &&
                oldItem.lastMessageText == newItem.lastMessageText &&
                oldItem.unreadCount == newItem.unreadCount &&
                oldItem.isPeerTyping == newItem.isPeerTyping &&
                oldItem.isClearedConversation == newItem.isClearedConversation &&
                oldItem.otherUser?.isDeleted == newItem.otherUser?.isDeleted &&
                oldItem.otherUser?.displayName == newItem.otherUser?.displayName &&
                oldItem.otherUser?.name == newItem.otherUser?.name &&
                oldItem.otherUser?.onlineStatus == newItem.otherUser?.onlineStatus &&
                oldItem.otherUser?.lastSeen == newItem.otherUser?.lastSeen &&
                oldItem.otherUser?.avatarUrl == newItem.otherUser?.avatarUrl
        }
    }
}
