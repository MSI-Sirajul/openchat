package com.msi.openchat.core.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemUserSearchBinding
import com.msi.openchat.data.model.Profile

enum class RelationshipStatus {
    NONE,
    REQUESTED,
    FRIENDS
}

data class UserSearchItem(
    val profile: Profile,
    val status: RelationshipStatus = RelationshipStatus.NONE,
    val isAlreadyFriend: Boolean = (status == RelationshipStatus.FRIENDS),
    val isPendingRequest: Boolean = (status == RelationshipStatus.REQUESTED)
)

class UserSearchAdapter(
    private val onAddFriend: (Profile) -> Unit
) : ListAdapter<UserSearchItem, UserSearchAdapter.UserSearchViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): UserSearchViewHolder {
        val binding = ItemUserSearchBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return UserSearchViewHolder(binding, onAddFriend)
    }

    override fun onBindViewHolder(holder: UserSearchViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class UserSearchViewHolder(
        private val binding: ItemUserSearchBinding,
        private val onAddFriend: (Profile) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: UserSearchItem) {
            val context = binding.root.context
            val resolved = com.msi.openchat.core.theme.ThemeRuntime.current(context)
            com.msi.openchat.core.theme.GlassEffectStyler.styleCard(
                card = binding.root,
                resolved = resolved
            )
            val profile = item.profile
            binding.textUserName.setTextColor(resolved.global.primaryText)
            binding.textUserHandle.setTextColor(resolved.global.secondaryText)
            binding.textUserName.text = profile.displayName.ifBlank {
                profile.username ?: context.getString(R.string.common_user)
            }
            com.msi.openchat.core.ui.AvatarHelper.loadAvatar(
                imageView = binding.imgUserAvatar,
                letterTextView = binding.textUserAvatar,
                avatarUrl = profile.avatarUrl ?: profile.avatar,
                displayName = profile.displayName
            )

            when (item.status) {
                RelationshipStatus.FRIENDS -> {
                    binding.btnActionFriend.isEnabled = false
                    binding.btnActionFriend.text = context.getString(R.string.nav_friends)
                    binding.btnActionFriend.setBackgroundColor(context.getColor(R.color.color_surface_variant))
                    binding.btnActionFriend.setTextColor(context.getColor(R.color.color_secondary_text))
                }
                RelationshipStatus.REQUESTED -> {
                    binding.btnActionFriend.isEnabled = false
                    binding.btnActionFriend.text = context.getString(R.string.friends_status_requested)
                    binding.btnActionFriend.setBackgroundColor(context.getColor(R.color.color_surface_variant))
                    binding.btnActionFriend.setTextColor(context.getColor(R.color.color_secondary_text))
                }
                RelationshipStatus.NONE -> {
                    binding.btnActionFriend.isEnabled = true
                    binding.btnActionFriend.text = context.getString(R.string.friends_status_add)
                    binding.btnActionFriend.setBackgroundColor(context.getColor(R.color.color_primary))
                    binding.btnActionFriend.setTextColor(0xFFFFFFFF.toInt())
                    binding.btnActionFriend.setOnClickListener {
                        onAddFriend(profile)
                    }
                }
            }
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<UserSearchItem>() {
        override fun areItemsTheSame(oldItem: UserSearchItem, newItem: UserSearchItem): Boolean {
            return oldItem.profile.id == newItem.profile.id
        }

        override fun areContentsTheSame(oldItem: UserSearchItem, newItem: UserSearchItem): Boolean {
            return oldItem == newItem
        }
    }
}
