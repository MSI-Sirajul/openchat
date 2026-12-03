package com.msi.openchat.core.ui.adapter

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

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CallHistoryViewHolder {
        val binding = ItemContactActivityBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return CallHistoryViewHolder(binding, onCallback)
    }

    override fun onBindViewHolder(holder: CallHistoryViewHolder, position: Int) {
        holder.bind(getItem(position), resolvedTheme)
    }

    class CallHistoryViewHolder(
        private val binding: ItemContactActivityBinding,
        private val onCallback: (contactId: String, contactName: String, callType: String) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(call: CallSession, resolvedTheme: ResolvedTheme? = null) {
            try {
                val context = binding.root.context
                val other = call.callerProfile ?: call.receiverProfile
                val defaultContact = context.getString(R.string.common_contact)
                val contactName = other?.getResolvedName()?.ifBlank { defaultContact } ?: defaultContact
                val contactId = other?.id?.takeIf { it.isNotBlank() }
                    ?: if (call.callerProfile != null) call.callerId else call.receiverId
                val status = call.status.ifBlank { "ended" }
                val callType = if (call.callType == "video" || call.id.startsWith("vid_")) "video" else "audio"
                val isMissed = status in listOf("missed", "declined", "failed")

                val listComp = resolvedTheme?.component(ThemeConfig.COMPONENT_LIST_ITEM)
                val nameColor = listComp?.textColor
                    ?: resolvedTheme?.global?.primaryText
                    ?: ContextCompat.getColor(context, R.color.oc_text_primary)
                val subColor = listComp?.secondaryTextColor
                    ?: resolvedTheme?.global?.secondaryText
                    ?: ContextCompat.getColor(context, R.color.oc_text_secondary)
                val actionColor = listComp?.iconColor
                    ?: resolvedTheme?.global?.primary
                    ?: ContextCompat.getColor(context, R.color.oc_blue_dark)
                val avatarTextColor = resolvedTheme?.global?.avatarText
                    ?: ContextCompat.getColor(context, R.color.oc_blue_dark)
                val errorColor = resolvedTheme?.global?.error
                    ?: ContextCompat.getColor(context, R.color.color_error)
                val onlineColor = resolvedTheme?.global?.online
                    ?: ContextCompat.getColor(context, R.color.oc_online)

                if (listComp != null && listComp.backgroundColor != Color.TRANSPARENT) {
                    binding.root.setBackgroundColor(listComp.backgroundColor)
                } else {
                    val outValue = TypedValue()
                    if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
                        binding.root.setBackgroundResource(outValue.resourceId)
                    }
                }

                binding.activityTitle.setTextColor(nameColor)
                binding.activitySubtitle.setTextColor(subColor)
                binding.activityAvatarLetter.setTextColor(avatarTextColor)
                resolvedTheme?.global?.avatarBg?.let { avatarBg ->
                    binding.activityAvatarLetter.backgroundTintList = ColorStateList.valueOf(avatarBg)
                    binding.activityAvatar.backgroundTintList = ColorStateList.valueOf(avatarBg)
                    binding.activityAction.backgroundTintList = ColorStateList.valueOf(avatarBg)
                }
                binding.activityOnlineIndicator.backgroundTintList = ColorStateList.valueOf(onlineColor)

                AvatarHelper.loadAvatar(
                    imageView = binding.activityAvatar,
                    letterTextView = binding.activityAvatarLetter,
                    avatarUrl = AvatarHelper.resolveAvatarUrl(other),
                    displayName = contactName
                )

                val isDeleted = other?.isDeleted == true
                val isOnline = !isDeleted && other?.onlineStatus == "online"
                binding.activityOnlineIndicator.visibility = if (isOnline) View.VISIBLE else View.GONE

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

                if (isMissed) {
                    binding.activityStatusIcon.setImageResource(R.drawable.ic_call_missed_24)
                    ImageViewCompat.setImageTintList(
                        binding.activityStatusIcon,
                        ColorStateList.valueOf(errorColor)
                    )
                } else {
                    binding.activityStatusIcon.setImageResource(R.drawable.ic_call_received_24)
                    ImageViewCompat.setImageTintList(
                        binding.activityStatusIcon,
                        ColorStateList.valueOf(onlineColor)
                    )
                }

                binding.activityAction.setImageResource(
                    if (callType == "video") R.drawable.baseline_videocam_24 else R.drawable.outline_call_24
                )
                ImageViewCompat.setImageTintList(
                    binding.activityAction,
                    ColorStateList.valueOf(actionColor)
                )
                binding.activityAction.contentDescription = context.getString(
                    if (callType == "video") R.string.call_start_video_cd else R.string.call_start_audio_cd
                )

                if (isDeleted) {
                    binding.activityAction.visibility = View.GONE
                    binding.activityAction.setOnClickListener(null)
                    binding.root.setOnClickListener {
                        android.widget.Toast.makeText(
                            context,
                            context.getString(R.string.call_deleted_user_unavailable),
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                } else {
                    binding.activityAction.visibility = View.VISIBLE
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
