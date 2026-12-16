package com.msi.openchat.core.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemFriendRequestBinding
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.data.model.FriendRequest

class FriendRequestAdapter(
    private val isReceivedTab: Boolean,
    private val onAccept: (FriendRequest) -> Unit,
    private val onDecline: (FriendRequest) -> Unit,
    private val onCancel: (FriendRequest) -> Unit
) : ListAdapter<FriendRequest, FriendRequestAdapter.FriendRequestViewHolder>(DiffCallback) {

    private var resolvedTheme: com.msi.openchat.core.theme.ResolvedTheme? = null

    fun updateTheme(resolved: com.msi.openchat.core.theme.ResolvedTheme) {
        if (resolvedTheme == resolved) return
        resolvedTheme = resolved
        if (itemCount > 0) {
            notifyItemRangeChanged(0, itemCount)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FriendRequestViewHolder {
        val binding = ItemFriendRequestBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return FriendRequestViewHolder(binding, isReceivedTab, onAccept, onDecline, onCancel)
    }

    override fun onBindViewHolder(holder: FriendRequestViewHolder, position: Int) {
        val theme = resolvedTheme ?: com.msi.openchat.core.theme.ThemeRuntime.current(holder.itemView.context)
        holder.bind(getItem(position), theme)
    }

    class FriendRequestViewHolder(
        private val binding: ItemFriendRequestBinding,
        private val isReceivedTab: Boolean,
        private val onAccept: (FriendRequest) -> Unit,
        private val onDecline: (FriendRequest) -> Unit,
        private val onCancel: (FriendRequest) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        private var boundRequest: FriendRequest? = null
        private var lastThemeKey: Int = Int.MIN_VALUE

        init {
            if (isReceivedTab) {
                binding.layoutReceivedActions.visibility = View.VISIBLE
                binding.btnCancelRequest.visibility = View.GONE
                binding.btnAcceptRequest.setOnClickListener { boundRequest?.let(onAccept) }
                binding.btnDeclineRequest.setOnClickListener { boundRequest?.let(onDecline) }
            } else {
                binding.layoutReceivedActions.visibility = View.GONE
                binding.btnCancelRequest.visibility = View.VISIBLE
                binding.btnCancelRequest.setOnClickListener { boundRequest?.let(onCancel) }
            }
        }

        fun bind(
            request: FriendRequest,
            resolved: com.msi.openchat.core.theme.ResolvedTheme =
                com.msi.openchat.core.theme.ThemeRuntime.current(binding.root.context)
        ) {
            boundRequest = request
            val context = binding.root.context
            val themeKey = resolved.configHash * 31 + (if (resolved.isDark) 1 else 0) * 2 + (if (resolved.isAmoled) 1 else 0)
            if (lastThemeKey != themeKey) {
                lastThemeKey = themeKey
                com.msi.openchat.core.theme.GlassEffectStyler.styleSurface(
                    view = binding.root,
                    resolved = resolved,
                    cornerRadiusDp = 0f,
                    strokeWidthDp = 0f
                )
                binding.textRequestName.setTextColor(resolved.global.primaryText)
                binding.textRequestTime.setTextColor(resolved.global.secondaryText)
            }
            val user = if (isReceivedTab) request.sender else request.receiver
            val defaultUser = context.getString(R.string.common_user)
            val displayName = user?.displayName?.ifBlank { user.username ?: defaultUser } ?: defaultUser
            binding.textRequestName.text = displayName
            com.msi.openchat.core.ui.AvatarHelper.loadAvatar(
                imageView = binding.imgRequestAvatar,
                letterTextView = binding.textRequestAvatar,
                avatarUrl = com.msi.openchat.core.ui.AvatarHelper.resolveAvatarUrl(user),
                displayName = displayName
            )
            binding.textRequestTime.text = DateTimeUtils.formatRelativeTime(request.createdAt)
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<FriendRequest>() {
        override fun areItemsTheSame(oldItem: FriendRequest, newItem: FriendRequest): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: FriendRequest, newItem: FriendRequest): Boolean {
            return oldItem == newItem
        }
    }
}
