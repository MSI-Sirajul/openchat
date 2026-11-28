package com.msi.openchat.core.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemFriendBinding
import com.msi.openchat.core.ui.AvatarHelper
import com.msi.openchat.data.model.Friendship
import com.msi.openchat.data.model.Profile

class FriendAdapter(
    private val isDark: Boolean = false,
    private val onAvatarClick: ((Profile) -> Unit)? = null,
    private val onFriendClick: (Friendship) -> Unit
) : ListAdapter<Friendship, FriendAdapter.FriendViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FriendViewHolder {
        val binding = ItemFriendBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return FriendViewHolder(binding, onFriendClick, onAvatarClick)
    }

    override fun onBindViewHolder(holder: FriendViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class FriendViewHolder(
        private val binding: ItemFriendBinding,
        private val onFriendClick: (Friendship) -> Unit,
        private val onAvatarClick: ((Profile) -> Unit)?
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(friendship: Friendship) {
            try {
                val context = binding.root.context
                val friend = friendship.friendProfile
                val isDeleted = friend?.isDeleted == true
                val defaultFriend = context.getString(R.string.common_friend)
                val displayName = friend?.getResolvedName()?.ifBlank { defaultFriend } ?: defaultFriend
                val defaultHandle = context.getString(R.string.common_user).lowercase()
                val username = friend?.username?.ifBlank { defaultHandle } ?: defaultHandle

                binding.friendName.setTextColor(ContextCompat.getColor(context, R.color.oc_text_primary))
                binding.friendAvatarLetter.setTextColor(ContextCompat.getColor(context, R.color.oc_blue_dark))

                AvatarHelper.loadAvatar(
                    imageView = binding.friendAvatar,
                    letterTextView = binding.friendAvatarLetter,
                    avatarUrl = AvatarHelper.resolveAvatarUrl(friend),
                    displayName = displayName
                )

                binding.friendName.text = displayName

                val isOnline = !isDeleted && friend?.onlineStatus == "online"
                binding.friendOnlineIndicator.visibility = if (isOnline) View.VISIBLE else View.GONE
                if (isDeleted) {
                    binding.friendPresence.text = context.getString(R.string.common_unavailable)
                    binding.friendPresence.setTextColor(ContextCompat.getColor(context, R.color.oc_text_secondary))
                } else if (isOnline) {
                    binding.friendPresence.text = context.getString(R.string.chat_status_online)
                    binding.friendPresence.setTextColor(ContextCompat.getColor(context, R.color.oc_online))
                } else {
                    binding.friendPresence.text = context.getString(R.string.common_handle_format, username)
                    binding.friendPresence.setTextColor(ContextCompat.getColor(context, R.color.oc_text_secondary))
                }

                if (onAvatarClick != null) {
                    binding.avatarContainer.isClickable = true
                    binding.avatarContainer.isFocusable = true
                    binding.avatarContainer.setOnClickListener {
                        friend?.let { onAvatarClick.invoke(it) }
                    }
                } else {
                    binding.avatarContainer.isClickable = false
                    binding.avatarContainer.isFocusable = false
                    binding.avatarContainer.setOnClickListener(null)
                }

                binding.friendChatButton.setOnClickListener {
                    onFriendClick(friendship)
                }
                binding.root.setOnClickListener {
                    onFriendClick(friendship)
                }
            } catch (e: Exception) {
                android.util.Log.e("FriendAdapter", "Error binding friend item: ${e.message}")
            }
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<Friendship>() {
        override fun areItemsTheSame(oldItem: Friendship, newItem: Friendship): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: Friendship, newItem: Friendship): Boolean {
            return oldItem.friendProfile?.isDeleted == newItem.friendProfile?.isDeleted &&
                oldItem.friendProfile?.displayName == newItem.friendProfile?.displayName &&
                oldItem.friendProfile?.name == newItem.friendProfile?.name &&
                oldItem.friendProfile?.username == newItem.friendProfile?.username &&
                oldItem.friendProfile?.avatarUrl == newItem.friendProfile?.avatarUrl &&
                oldItem.friendProfile?.onlineStatus == newItem.friendProfile?.onlineStatus
        }
    }
}
