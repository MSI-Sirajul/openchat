package com.msi.openchat.core.ui.adapter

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
    private var resolvedTheme: ResolvedTheme? = null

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
        notifyDataSetChanged()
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

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ConversationViewHolder {
        val binding = ItemChatConversationBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ConversationViewHolder(binding, onConversationLongClick, onConversationClick)
    }

    override fun onBindViewHolder(holder: ConversationViewHolder, position: Int) {
        val item = getItem(position)
        holder.bind(item, selectedIds.contains(item.id), resolvedTheme)
    }

    class ConversationViewHolder(
        private val binding: ItemChatConversationBinding,
        private val onConversationLongClick: (Conversation) -> Unit,
        private val onConversationClick: (Conversation) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(
            conversation: Conversation,
            isSelected: Boolean,
            resolvedTheme: ResolvedTheme? = null
        ) {
            val context = binding.root.context
            val other = conversation.otherUser
            val displayName = other?.getResolvedName() ?: context.getString(R.string.common_user)

            val listComp = resolvedTheme?.component(ThemeConfig.COMPONENT_LIST_ITEM)
            val badgeComp = resolvedTheme?.component(ThemeConfig.COMPONENT_BADGE)

            val nameColor = listComp?.textColor
                ?: resolvedTheme?.global?.primaryText
                ?: ContextCompat.getColor(context, R.color.oc_text_primary)
            val subColor = listComp?.secondaryTextColor
                ?: resolvedTheme?.global?.secondaryText
                ?: ContextCompat.getColor(context, R.color.oc_text_secondary)
            val avatarTextColor = resolvedTheme?.global?.avatarText
                ?: ContextCompat.getColor(context, R.color.oc_blue_dark)

            binding.chatTitle.setTextColor(nameColor)
            binding.chatLastMessage.setTextColor(subColor)
            binding.chatTimestamp.setTextColor(subColor)
            binding.chatAvatarLetter.setTextColor(avatarTextColor)
            resolvedTheme?.global?.avatarBg?.let { avatarBg ->
                binding.chatAvatarLetter.backgroundTintList = ColorStateList.valueOf(avatarBg)
                binding.chatAvatar.backgroundTintList = ColorStateList.valueOf(avatarBg)
            }

            AvatarHelper.loadAvatar(
                imageView = binding.chatAvatar,
                letterTextView = binding.chatAvatarLetter,
                avatarUrl = AvatarHelper.resolveAvatarUrl(other),
                displayName = displayName
            )

            val isChatLocked = com.msi.openchat.core.privacy.ChatPrivacyManager.isLocked(context, conversation.id)
            val shouldRedact = com.msi.openchat.core.privacy.ChatPrivacyManager.shouldRedactPreview(context, conversation.id)

            binding.chatTitle.text = displayName
            binding.chatLastMessage.text = if (shouldRedact) {
                context.getString(R.string.privacy_chat_preview_redacted)
            } else {
                conversation.lastMessageText ?: context.getString(R.string.home_started_conversation)
            }
            binding.chatTimestamp.text = DateTimeUtils.formatConversationTime(
                context,
                conversation.lastMessageAt
            )

            if (isChatLocked) {
                binding.imgChatLockedIcon.visibility = View.VISIBLE
                binding.imgChatLockedIcon.imageTintList = ColorStateList.valueOf(
                    resolvedTheme?.global?.primary ?: subColor
                )
            } else {
                binding.imgChatLockedIcon.visibility = View.GONE
            }

            if (com.msi.openchat.core.notification.ConversationMuteManager.isMuted(context, conversation.id)) {
                binding.imgChatMutedIcon.visibility = View.VISIBLE
                binding.imgChatMutedIcon.imageTintList = ColorStateList.valueOf(subColor)
            } else {
                binding.imgChatMutedIcon.visibility = View.GONE
            }

            if (conversation.unreadCount > 0 && !isSelected) {
                binding.chatUnreadBadge.visibility = View.VISIBLE
                binding.chatUnreadBadge.text = if (conversation.unreadCount > 99) {
                    "99+"
                } else {
                    conversation.unreadCount.toString()
                }
                val badgeBg = badgeComp?.backgroundColor ?: resolvedTheme?.home?.badgeBg
                val badgeFg = badgeComp?.textColor ?: resolvedTheme?.home?.badgeText
                if (badgeBg != null) {
                    binding.chatUnreadBadge.backgroundTintList = ColorStateList.valueOf(badgeBg)
                }
                if (badgeFg != null) {
                    binding.chatUnreadBadge.setTextColor(badgeFg)
                }
            } else {
                binding.chatUnreadBadge.visibility = View.GONE
            }

            if (isSelected) {
                val selBg = resolvedTheme?.home?.listSelectedBg
                    ?: ContextCompat.getColor(context, R.color.color_item_selected_bg)
                binding.rootConversationItem.setBackgroundColor(selBg)
            } else if (listComp != null && listComp.backgroundColor != Color.TRANSPARENT) {
                binding.rootConversationItem.setBackgroundColor(listComp.backgroundColor)
            } else {
                val outValue = TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
                    binding.rootConversationItem.setBackgroundResource(outValue.resourceId)
                } else {
                    binding.rootConversationItem.setBackgroundResource(0)
                }
            }

            resolvedTheme?.global?.primary?.let { primaryColor ->
                binding.imgSelectedCheck.backgroundTintList = ColorStateList.valueOf(primaryColor)
            }
            resolvedTheme?.global?.online?.let { onlineColor ->
                binding.chatOnlineIndicator.backgroundTintList = ColorStateList.valueOf(onlineColor)
            }

            val isOnline = other?.isDeleted != true && other?.onlineStatus == "online"
            if (isSelected) {
                binding.chatOnlineIndicator.visibility = View.GONE
                binding.imgSelectedCheck.visibility = View.VISIBLE
            } else {
                binding.imgSelectedCheck.visibility = View.GONE
                binding.chatOnlineIndicator.visibility = if (isOnline) View.VISIBLE else View.GONE
            }

            binding.rootConversationItem.setOnClickListener {
                onConversationClick(conversation)
            }
            binding.rootConversationItem.setOnLongClickListener {
                onConversationLongClick(conversation)
                true
            }
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<Conversation>() {
        override fun areItemsTheSame(oldItem: Conversation, newItem: Conversation): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: Conversation, newItem: Conversation): Boolean {
            return oldItem.lastMessageAt == newItem.lastMessageAt &&
                oldItem.lastMessageText == newItem.lastMessageText &&
                oldItem.unreadCount == newItem.unreadCount &&
                oldItem.otherUser?.isDeleted == newItem.otherUser?.isDeleted &&
                oldItem.otherUser?.displayName == newItem.otherUser?.displayName &&
                oldItem.otherUser?.name == newItem.otherUser?.name &&
                oldItem.otherUser?.onlineStatus == newItem.otherUser?.onlineStatus &&
                oldItem.otherUser?.lastSeen == newItem.otherUser?.lastSeen &&
                oldItem.otherUser?.avatarUrl == newItem.otherUser?.avatarUrl
        }
    }
}
