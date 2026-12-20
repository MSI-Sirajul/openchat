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
import com.example.databinding.ItemFriendBinding
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.ui.AvatarHelper
import com.msi.openchat.data.model.Friendship
import com.msi.openchat.data.model.Profile

class FriendAdapter(
    private val isDark: Boolean = false,
    private val onAvatarClick: ((Profile) -> Unit)? = null,
    private val onAudioCallClick: ((Friendship) -> Unit)? = null,
    private val onVideoCallClick: ((Friendship) -> Unit)? = null,
    private val onFriendClick: (Friendship) -> Unit
) : ListAdapter<Friendship, FriendAdapter.FriendViewHolder>(DiffCallback) {

    private var resolvedTheme: ResolvedTheme? = null
    private var paintCache: ThemePaintCache? = null
    private var cachedSelectableBgResId: Int = UNRESOLVED_BG

    internal class ThemePaintCache(
        val configKey: Int,
        val nameColor: Int,
        val subColor: Int,
        val onlineColor: Int,
        val onlineTint: ColorStateList,
        val avatarTextColor: Int,
        val avatarBgTint: ColorStateList?,
        val tonalBgTint: ColorStateList?,
        val tonalTextColor: Int?,
        val actionIconTint: ColorStateList,
        val customListBgColor: Int
    )

    private fun obtainPaintCache(context: Context, theme: ResolvedTheme?): ThemePaintCache {
        val key = computeThemeKey(theme)
        val existing = paintCache
        if (existing != null && existing.configKey == key) {
            return existing
        }
        val built = createPaintCache(context, theme, key)
        paintCache = built
        return built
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

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FriendViewHolder {
        val binding = ItemFriendBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        val selectableBgRes = obtainSelectableBgResId(parent.context)
        return FriendViewHolder(
            binding = binding,
            selectableBgResId = selectableBgRes,
            onFriendClick = onFriendClick,
            onAvatarClick = onAvatarClick,
            onAudioCallClick = onAudioCallClick,
            onVideoCallClick = onVideoCallClick
        )
    }

    override fun onBindViewHolder(holder: FriendViewHolder, position: Int) {
        val paints = obtainPaintCache(holder.itemView.context, resolvedTheme)
        holder.bind(getItem(position), paints)
    }

    class FriendViewHolder(
        private val binding: ItemFriendBinding,
        private val selectableBgResId: Int = 0,
        private val onFriendClick: (Friendship) -> Unit,
        private val onAvatarClick: ((Profile) -> Unit)?,
        private val onAudioCallClick: ((Friendship) -> Unit)? = null,
        private val onVideoCallClick: ((Friendship) -> Unit)? = null
    ) : RecyclerView.ViewHolder(binding.root) {

        private var lastAppliedThemeKey: Int = Int.MIN_VALUE
        private var lastBgMode: Int = BG_MODE_NONE
        private var lastPresenceIsOnline: Boolean? = null
        private var resolvedSelectableBgResId: Int = selectableBgResId

        fun bind(friendship: Friendship, resolvedTheme: ResolvedTheme? = null) {
            val paints = createPaintCache(binding.root.context, resolvedTheme, computeThemeKey(resolvedTheme))
            bind(friendship, paints)
        }

        internal fun bind(friendship: Friendship, paints: ThemePaintCache) {
            try {
                val context = binding.root.context
                val friend = friendship.friendProfile
                val isDeleted = friend?.isDeleted == true
                val defaultFriend = context.getString(R.string.common_friend)
                val displayName = friend?.getResolvedName()?.ifBlank { defaultFriend } ?: defaultFriend
                val defaultHandle = context.getString(R.string.common_user).lowercase()
                val username = friend?.username?.ifBlank { defaultHandle } ?: defaultHandle

                if (lastAppliedThemeKey != paints.configKey) {
                    lastAppliedThemeKey = paints.configKey
                    binding.friendName.setTextColor(paints.nameColor)
                    binding.friendAvatarLetter.setTextColor(paints.avatarTextColor)
                    paints.avatarBgTint?.let { avatarBgTint ->
                        binding.friendAvatarLetter.backgroundTintList = avatarBgTint
                        binding.friendAvatar.backgroundTintList = avatarBgTint
                    }
                    binding.friendOnlineIndicator.backgroundTintList = paints.onlineTint
                    paints.tonalBgTint?.let { binding.friendChatButton.backgroundTintList = it }
                    paints.tonalTextColor?.let { binding.friendChatButton.setTextColor(it) }
                    binding.btnFriendAudioCall.imageTintList = paints.actionIconTint
                    binding.btnFriendVideoCall.imageTintList = paints.actionIconTint
                    lastBgMode = BG_MODE_NONE
                    lastPresenceIsOnline = null
                }

                val desiredBgMode = if (paints.customListBgColor != Color.TRANSPARENT) {
                    BG_MODE_CUSTOM
                } else {
                    BG_MODE_RIPPLE
                }
                if (lastBgMode != desiredBgMode) {
                    lastBgMode = desiredBgMode
                    if (desiredBgMode == BG_MODE_CUSTOM) {
                        binding.root.setBackgroundColor(paints.customListBgColor)
                    } else {
                        if (resolvedSelectableBgResId == 0) {
                            val outValue = TypedValue()
                            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
                                resolvedSelectableBgResId = outValue.resourceId
                            }
                        }
                        if (resolvedSelectableBgResId != 0) {
                            binding.root.setBackgroundResource(resolvedSelectableBgResId)
                        }
                    }
                }

                AvatarHelper.loadAvatar(
                    imageView = binding.friendAvatar,
                    letterTextView = binding.friendAvatarLetter,
                    avatarUrl = AvatarHelper.resolveAvatarUrl(friend),
                    displayName = displayName
                )

                binding.friendName.text = displayName

                val isOnline = !isDeleted && friend?.onlineStatus == "online"
                val onlineVis = if (isOnline) View.VISIBLE else View.GONE
                if (binding.friendOnlineIndicator.visibility != onlineVis) {
                    binding.friendOnlineIndicator.visibility = onlineVis
                }
                if (isDeleted) {
                    binding.friendPresence.text = context.getString(R.string.common_unavailable)
                    if (lastPresenceIsOnline != false) {
                        lastPresenceIsOnline = false
                        binding.friendPresence.setTextColor(paints.subColor)
                    }
                } else if (isOnline) {
                    binding.friendPresence.text = context.getString(R.string.chat_status_online)
                    if (lastPresenceIsOnline != true) {
                        lastPresenceIsOnline = true
                        binding.friendPresence.setTextColor(paints.onlineColor)
                    }
                } else {
                    binding.friendPresence.text = context.getString(R.string.common_handle_format, username)
                    if (lastPresenceIsOnline != false) {
                        lastPresenceIsOnline = false
                        binding.friendPresence.setTextColor(paints.subColor)
                    }
                }

                if (onAvatarClick != null) {
                    if (!binding.avatarContainer.isClickable) {
                        binding.avatarContainer.isClickable = true
                        binding.avatarContainer.isFocusable = true
                    }
                    binding.avatarContainer.setOnClickListener {
                        friend?.let { onAvatarClick.invoke(it) }
                    }
                } else if (binding.avatarContainer.isClickable) {
                    binding.avatarContainer.isClickable = false
                    binding.avatarContainer.isFocusable = false
                    binding.avatarContainer.setOnClickListener(null)
                }

                val showCallActions = !isDeleted && (onAudioCallClick != null || onVideoCallClick != null)
                val audioVis = if (!isDeleted && onAudioCallClick != null) View.VISIBLE else View.GONE
                val videoVis = if (!isDeleted && onVideoCallClick != null) View.VISIBLE else View.GONE
                if (binding.btnFriendAudioCall.visibility != audioVis) {
                    binding.btnFriendAudioCall.visibility = audioVis
                }
                if (binding.btnFriendVideoCall.visibility != videoVis) {
                    binding.btnFriendVideoCall.visibility = videoVis
                }
                val chatBtnVis = if (showCallActions) View.GONE else View.VISIBLE
                if (binding.friendChatButton.visibility != chatBtnVis) {
                    binding.friendChatButton.visibility = chatBtnVis
                }

                if (onAudioCallClick != null && !isDeleted) {
                    binding.btnFriendAudioCall.contentDescription =
                        context.getString(R.string.friend_audio_call_cd, displayName)
                    binding.btnFriendAudioCall.setOnClickListener {
                        onAudioCallClick.invoke(friendship)
                    }
                } else {
                    binding.btnFriendAudioCall.setOnClickListener(null)
                }

                if (onVideoCallClick != null && !isDeleted) {
                    binding.btnFriendVideoCall.contentDescription =
                        context.getString(R.string.friend_video_call_cd, displayName)
                    binding.btnFriendVideoCall.setOnClickListener {
                        onVideoCallClick.invoke(friendship)
                    }
                } else {
                    binding.btnFriendVideoCall.setOnClickListener(null)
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
        private const val UNRESOLVED_BG = -1
        private const val BG_MODE_NONE = 0
        private const val BG_MODE_CUSTOM = 1
        private const val BG_MODE_RIPPLE = 2

        private fun computeThemeKey(theme: ResolvedTheme?): Int {
            if (theme == null) return 0
            var h = theme.configHash
            h = 31 * h + if (theme.isDark) 1 else 0
            h = 31 * h + if (theme.isAmoled) 1 else 0
            return h
        }

        private fun createPaintCache(
            context: Context,
            theme: ResolvedTheme?,
            key: Int
        ): ThemePaintCache {
            val listComp = theme?.component(ThemeConfig.COMPONENT_LIST_ITEM)
            val tonalComp = theme?.component(ThemeConfig.COMPONENT_BUTTON_TONAL)

            val nameColor = listComp?.textColor
                ?: theme?.global?.primaryText
                ?: ContextCompat.getColor(context, R.color.oc_text_primary)
            val subColor = listComp?.secondaryTextColor
                ?: theme?.global?.secondaryText
                ?: ContextCompat.getColor(context, R.color.oc_text_secondary)
            val onlineColor = theme?.global?.online
                ?: ContextCompat.getColor(context, R.color.oc_online)
            val avatarTextColor = theme?.global?.avatarText
                ?: ContextCompat.getColor(context, R.color.oc_blue_dark)
            val customListBg = if (listComp != null && listComp.backgroundColor != Color.TRANSPARENT) {
                listComp.backgroundColor
            } else {
                Color.TRANSPARENT
            }
            val actionTintColor = theme?.global?.primary
                ?: ContextCompat.getColor(context, R.color.oc_blue_dark)
            return ThemePaintCache(
                configKey = key,
                nameColor = nameColor,
                subColor = subColor,
                onlineColor = onlineColor,
                onlineTint = ColorStateList.valueOf(onlineColor),
                avatarTextColor = avatarTextColor,
                avatarBgTint = theme?.global?.avatarBg?.let { ColorStateList.valueOf(it) },
                tonalBgTint = tonalComp?.let { ColorStateList.valueOf(it.backgroundColor) },
                tonalTextColor = if (tonalComp != null) theme.global.primary else null,
                actionIconTint = ColorStateList.valueOf(actionTintColor),
                customListBgColor = customListBg
            )
        }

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
