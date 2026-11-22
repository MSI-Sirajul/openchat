package com.msi.openchat.core.ui.adapter

import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemConversationBinding
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.data.model.Conversation

class ConversationAdapter(
    private val isDark: Boolean = false,
    private val onConversationLongClick: (Conversation) -> Unit = {},
    private val onConversationClick: (Conversation) -> Unit
) : ListAdapter<Conversation, ConversationAdapter.ConversationViewHolder>(DiffCallback) {

    private var selectedIds: Set<String> = emptySet()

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
        val binding = ItemConversationBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ConversationViewHolder(binding, onConversationLongClick, onConversationClick)
    }

    override fun onBindViewHolder(holder: ConversationViewHolder, position: Int) {
        val item = getItem(position)
        holder.bind(item, selectedIds.contains(item.id))
    }

    class ConversationViewHolder(
        private val binding: ItemConversationBinding,
        private val onConversationLongClick: (Conversation) -> Unit,
        private val onConversationClick: (Conversation) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(conversation: Conversation, isSelected: Boolean) {
            val context = binding.root.context
            val other = conversation.otherUser
            val displayName = other?.getResolvedName() ?: context.getString(R.string.common_user)

            val nameColor = ContextCompat.getColor(context, R.color.color_primary_text)
            val subColor = ContextCompat.getColor(context, R.color.color_secondary_text)
            val avatarBgColor = ContextCompat.getColor(context, R.color.color_avatar_bg)
            val avatarTextColor = ContextCompat.getColor(context, R.color.color_avatar_text)

            binding.textName.setTextColor(nameColor)
            binding.textLastMessage.setTextColor(subColor)
            binding.textTime.setTextColor(subColor)
            binding.textAvatar.setTextColor(avatarTextColor)

            val bg = (binding.avatarContainer.background?.mutate() as? GradientDrawable)
            bg?.setColor(avatarBgColor)

            com.msi.openchat.core.ui.AvatarHelper.loadAvatar(
                imageView = binding.imgAvatar,
                letterTextView = binding.textAvatar,
                avatarUrl = other?.avatarUrl ?: other?.avatar,
                displayName = displayName
            )
            binding.textName.text = displayName
            binding.textLastMessage.text = conversation.lastMessageText ?: context.getString(R.string.home_started_conversation)
            binding.textTime.text = DateTimeUtils.formatConversationTime(
                context,
                conversation.lastMessageAt
            )

            // Selection background highlight
            if (isSelected) {
                binding.root.setBackgroundColor(ContextCompat.getColor(context, R.color.color_item_selected_bg))
            } else {
                val outValue = TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
                    binding.root.setBackgroundResource(outValue.resourceId)
                } else {
                    binding.root.setBackgroundResource(0)
                }
            }

            // Selection checkmark vs online indicator
            val isOnline = other?.onlineStatus == "online"
            if (isSelected) {
                binding.viewOnlineStatus.visibility = View.GONE
                binding.imgSelectedCheck.visibility = View.VISIBLE
            } else {
                binding.imgSelectedCheck.visibility = View.GONE
                binding.viewOnlineStatus.visibility = if (isOnline) View.VISIBLE else View.GONE
            }

            binding.root.setOnClickListener {
                onConversationClick(conversation)
            }
            binding.root.setOnLongClickListener {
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
                oldItem.otherUser?.displayName == newItem.otherUser?.displayName &&
                oldItem.otherUser?.name == newItem.otherUser?.name &&
                oldItem.otherUser?.onlineStatus == newItem.otherUser?.onlineStatus &&
                oldItem.otherUser?.lastSeen == newItem.otherUser?.lastSeen &&
                oldItem.otherUser?.avatarUrl == newItem.otherUser?.avatarUrl
        }
    }
}
