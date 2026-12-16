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

    private var resolvedTheme: com.msi.openchat.core.theme.ResolvedTheme? = null

    fun updateTheme(resolved: com.msi.openchat.core.theme.ResolvedTheme) {
        if (resolvedTheme == resolved) return
        resolvedTheme = resolved
        if (itemCount > 0) {
            notifyItemRangeChanged(0, itemCount)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): UserSearchViewHolder {
        val binding = ItemUserSearchBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return UserSearchViewHolder(binding, onAddFriend)
    }

    override fun onBindViewHolder(holder: UserSearchViewHolder, position: Int) {
        val theme = resolvedTheme ?: com.msi.openchat.core.theme.ThemeRuntime.current(holder.itemView.context)
        holder.bind(getItem(position), theme)
    }

    class UserSearchViewHolder(
        private val binding: ItemUserSearchBinding,
        private val onAddFriend: (Profile) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        private var boundProfile: Profile? = null
        private var lastThemeKey: Int = Int.MIN_VALUE
        private var disabledBgTint: android.content.res.ColorStateList? = null
        private var enabledBgTint: android.content.res.ColorStateList? = null
        private var disabledTextColor: Int = 0
        private var enabledTextColor: Int = 0

        init {
            binding.btnActionFriend.setOnClickListener {
                boundProfile?.let(onAddFriend)
            }
        }

        fun bind(
            item: UserSearchItem,
            resolved: com.msi.openchat.core.theme.ResolvedTheme =
                com.msi.openchat.core.theme.ThemeRuntime.current(binding.root.context)
        ) {
            val context = binding.root.context
            val g = resolved.global
            val themeKey = resolved.configHash * 31 + (if (resolved.isDark) 1 else 0) * 2 + (if (resolved.isAmoled) 1 else 0)
            if (lastThemeKey != themeKey) {
                lastThemeKey = themeKey
                com.msi.openchat.core.theme.GlassEffectStyler.styleSurface(
                    view = binding.root,
                    resolved = resolved,
                    cornerRadiusDp = 0f,
                    strokeWidthDp = 0f
                )
                binding.textUserName.setTextColor(g.primaryText)
                binding.textUserHandle.setTextColor(g.secondaryText)
                disabledBgTint = android.content.res.ColorStateList.valueOf(g.surfaceVariant)
                enabledBgTint = android.content.res.ColorStateList.valueOf(g.primary)
                disabledTextColor = g.secondaryText
                enabledTextColor = g.onPrimary
            }

            val profile = item.profile
            boundProfile = if (item.status == RelationshipStatus.NONE) profile else null

            binding.textUserName.text = profile.displayName.ifBlank {
                profile.username ?: context.getString(R.string.common_user)
            }
            val handle = profile.username?.trim()?.takeIf { it.isNotBlank() }
            if (handle != null) {
                if (binding.textUserHandle.visibility != android.view.View.VISIBLE) {
                    binding.textUserHandle.visibility = android.view.View.VISIBLE
                }
                binding.textUserHandle.text = context.getString(R.string.common_handle_format, handle)
            } else if (binding.textUserHandle.visibility != android.view.View.GONE) {
                binding.textUserHandle.visibility = android.view.View.GONE
            }

            com.msi.openchat.core.ui.AvatarHelper.loadAvatar(
                imageView = binding.imgUserAvatar,
                letterTextView = binding.textUserAvatar,
                avatarUrl = com.msi.openchat.core.ui.AvatarHelper.resolveAvatarUrl(profile),
                displayName = profile.displayName
            )

            when (item.status) {
                RelationshipStatus.FRIENDS -> {
                    binding.btnActionFriend.isEnabled = false
                    binding.btnActionFriend.text = context.getString(R.string.nav_friends)
                    binding.btnActionFriend.backgroundTintList = disabledBgTint
                    binding.btnActionFriend.setTextColor(disabledTextColor)
                }
                RelationshipStatus.REQUESTED -> {
                    binding.btnActionFriend.isEnabled = false
                    binding.btnActionFriend.text = context.getString(R.string.friends_status_requested)
                    binding.btnActionFriend.backgroundTintList = disabledBgTint
                    binding.btnActionFriend.setTextColor(disabledTextColor)
                }
                RelationshipStatus.NONE -> {
                    binding.btnActionFriend.isEnabled = true
                    binding.btnActionFriend.text = context.getString(R.string.friends_status_add)
                    binding.btnActionFriend.backgroundTintList = enabledBgTint
                    binding.btnActionFriend.setTextColor(enabledTextColor)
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
