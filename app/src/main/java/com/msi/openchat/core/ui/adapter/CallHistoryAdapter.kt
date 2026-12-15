package com.msi.openchat.core.ui.adapter

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemContactActivityBinding
import com.msi.openchat.core.common.DateTimeUtils
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.ui.AvatarHelper
import com.msi.openchat.data.model.CallSession

class CallHistoryAdapter(
    private val isDark: Boolean = false,
    private val onCallback: (contactId: String, contactName: String, callType: String) -> Unit
) : ListAdapter<CallSession, CallHistoryAdapter.CallHistoryViewHolder>(DiffCallback) {

    private var resolvedTheme: ResolvedTheme? = null
    private var paintCache: ThemePaintCache? = null
    private var cachedSelectableBgResId: Int = UNRESOLVED_BG

    internal class ThemePaintCache(
        val configKey: Int,
        val nameColor: Int,
        val subColor: Int,
        val avatarTextColor: Int,
        val avatarBgTint: ColorStateList?,
        val onlineTint: ColorStateList,
        val errorTint: ColorStateList,
        val actionTint: ColorStateList,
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

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CallHistoryViewHolder {
        val binding = ItemContactActivityBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        val selectableBgRes = obtainSelectableBgResId(parent.context)
        return CallHistoryViewHolder(binding, selectableBgRes, onCallback)
    }

    override fun onBindViewHolder(holder: CallHistoryViewHolder, position: Int) {
        val paints = obtainPaintCache(holder.itemView.context, resolvedTheme)
        holder.bind(getItem(position), paints)
    }

    class CallHistoryViewHolder(
        private val binding: ItemContactActivityBinding,
        private val selectableBgResId: Int = 0,
        private val onCallback: (contactId: String, contactName: String, callType: String) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        private var lastAppliedThemeKey: Int = Int.MIN_VALUE
        private var lastBgMode: Int = BG_MODE_NONE
        private var lastIsMissed: Boolean? = null
        private var lastCallType: String? = null
        private var resolvedSelectableBgResId: Int = selectableBgResId

        fun bind(call: CallSession, resolvedTheme: ResolvedTheme? = null) {
            val paints = createPaintCache(binding.root.context, resolvedTheme, computeThemeKey(resolvedTheme))
            bind(call, paints)
        }

        internal fun bind(call: CallSession, paints: ThemePaintCache) {
            try {
                val context = binding.root.context
                val other = call.callerProfile ?: call.receiverProfile
                val defaultContact = context.getString(R.string.common_contact)
                val contactName = other?.getResolvedName()?.ifBlank { defaultContact } ?: defaultContact
                val contactId = other?.id?.takeIf { it.isNotBlank() }
                    ?: if (call.callerProfile != null) call.callerId else call.receiverId
                val status = call.status.ifBlank { "ended" }
                val callType = if (call.callType == "video" || call.id.startsWith("vid_")) "video" else "audio"
                val isMissed = status == "missed" || status == "declined" || status == "failed"

                if (lastAppliedThemeKey != paints.configKey) {
                    lastAppliedThemeKey = paints.configKey
                    binding.activityTitle.setTextColor(paints.nameColor)
                    binding.activitySubtitle.setTextColor(paints.subColor)
                    binding.activityAvatarLetter.setTextColor(paints.avatarTextColor)
                    paints.avatarBgTint?.let { avatarBgTint ->
                        binding.activityAvatarLetter.backgroundTintList = avatarBgTint
                        binding.activityAvatar.backgroundTintList = avatarBgTint
                        binding.activityAction.backgroundTintList = avatarBgTint
                    }
                    binding.activityOnlineIndicator.backgroundTintList = paints.onlineTint
                    ImageViewCompat.setImageTintList(binding.activityAction, paints.actionTint)
                    lastBgMode = BG_MODE_NONE
                    lastIsMissed = null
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
                    imageView = binding.activityAvatar,
                    letterTextView = binding.activityAvatarLetter,
                    avatarUrl = AvatarHelper.resolveAvatarUrl(other),
                    displayName = contactName
                )

                val isDeleted = other?.isDeleted == true
                val isOnline = !isDeleted && other?.onlineStatus == "online"
                val onlineVis = if (isOnline) View.VISIBLE else View.GONE
                if (binding.activityOnlineIndicator.visibility != onlineVis) {
                    binding.activityOnlineIndicator.visibility = onlineVis
                }

                binding.activityTitle.text = contactName

                val formattedTime = DateTimeUtils.formatConversationTime(context, call.startedAt)
                val durationText = if (call.durationSeconds > 0) {
                    context.getString(R.string.call_history_duration_suffix, call.durationSeconds)
                } else {
                    ""
                }
                val timeText = if (formattedTime.isNotBlank()) {
                    context.getString(R.string.call_history_time_suffix, formattedTime)
                } else {
                    ""
                }
                val statusDisplay = status.replaceFirstChar { it.uppercase() }
                val typeLabel = context.getString(
                    if (callType == "video") R.string.call_video_label else R.string.call_audio_label
                )

                binding.activitySubtitle.text = context.getString(
                    R.string.call_history_details_format,
                    typeLabel,
                    statusDisplay,
                    durationText,
                    timeText
                )

                if (lastIsMissed != isMissed) {
                    lastIsMissed = isMissed
                    if (isMissed) {
                        binding.activityStatusIcon.setImageResource(R.drawable.ic_call_missed_24)
                        ImageViewCompat.setImageTintList(binding.activityStatusIcon, paints.errorTint)
                    } else {
                        binding.activityStatusIcon.setImageResource(R.drawable.ic_call_received_24)
                        ImageViewCompat.setImageTintList(binding.activityStatusIcon, paints.onlineTint)
                    }
                }

                if (lastCallType != callType) {
                    lastCallType = callType
                    binding.activityAction.setImageResource(
                        if (callType == "video") R.drawable.baseline_videocam_24 else R.drawable.outline_call_24
                    )
                    binding.activityAction.contentDescription = context.getString(
                        if (callType == "video") R.string.call_start_video_cd else R.string.call_start_audio_cd
                    )
                }

                if (isDeleted) {
                    if (binding.activityAction.visibility != View.GONE) {
                        binding.activityAction.visibility = View.GONE
                    }
                    binding.activityAction.setOnClickListener(null)
                    binding.root.setOnClickListener {
                        android.widget.Toast.makeText(
                            context,
                            context.getString(R.string.call_deleted_user_unavailable),
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                } else {
                    if (binding.activityAction.visibility != View.VISIBLE) {
                        binding.activityAction.visibility = View.VISIBLE
                    }
                    binding.activityAction.setOnClickListener {
                        onCallback(contactId, contactName, callType)
                    }
                    binding.root.setOnClickListener {
                        onCallback(contactId, contactName, callType)
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("CallHistoryAdapter", "Error binding call item: ${e.message}")
            }
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<CallSession>() {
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
            val nameColor = listComp?.textColor
                ?: theme?.global?.primaryText
                ?: ContextCompat.getColor(context, R.color.oc_text_primary)
            val subColor = listComp?.secondaryTextColor
                ?: theme?.global?.secondaryText
                ?: ContextCompat.getColor(context, R.color.oc_text_secondary)
            val actionColor = listComp?.iconColor
                ?: theme?.global?.primary
                ?: ContextCompat.getColor(context, R.color.oc_blue_dark)
            val avatarTextColor = theme?.global?.avatarText
                ?: ContextCompat.getColor(context, R.color.oc_blue_dark)
            val errorColor = theme?.global?.error
                ?: ContextCompat.getColor(context, R.color.color_error)
            val onlineColor = theme?.global?.online
                ?: ContextCompat.getColor(context, R.color.oc_online)
            val customListBg = if (listComp != null && listComp.backgroundColor != Color.TRANSPARENT) {
                listComp.backgroundColor
            } else {
                Color.TRANSPARENT
            }
            return ThemePaintCache(
                configKey = key,
                nameColor = nameColor,
                subColor = subColor,
                avatarTextColor = avatarTextColor,
                avatarBgTint = theme?.global?.avatarBg?.let { ColorStateList.valueOf(it) },
                onlineTint = ColorStateList.valueOf(onlineColor),
                errorTint = ColorStateList.valueOf(errorColor),
                actionTint = ColorStateList.valueOf(actionColor),
                customListBgColor = customListBg
            )
        }

        override fun areItemsTheSame(oldItem: CallSession, newItem: CallSession): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: CallSession, newItem: CallSession): Boolean {
            val oldOther = oldItem.callerProfile ?: oldItem.receiverProfile
            val newOther = newItem.callerProfile ?: newItem.receiverProfile
            return oldItem.status == newItem.status &&
                oldItem.durationSeconds == newItem.durationSeconds &&
                oldItem.startedAt == newItem.startedAt &&
                oldItem.callType == newItem.callType &&
                oldOther?.isDeleted == newOther?.isDeleted &&
                oldOther?.displayName == newOther?.displayName &&
                oldOther?.onlineStatus == newOther?.onlineStatus &&
                oldOther?.avatarUrl == newOther?.avatarUrl
        }
    }
}
