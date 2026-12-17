package com.msi.openchat.feature.ai

import android.content.res.ColorStateList
import android.graphics.Color
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.databinding.ItemOpenchatAiHistoryBinding
import com.msi.openchat.core.ai.AiChatSessionSummary
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ResolvedTheme

internal class AiChatHistoryAdapter(
    private val onSessionClick: (AiChatSessionSummary) -> Unit,
    private val onDeleteClick: (AiChatSessionSummary) -> Unit
) : ListAdapter<AiChatSessionSummary, AiChatHistoryAdapter.HistoryVH>(DIFF_CALLBACK) {

    private var activeSessionId: String? = null
    private var resolvedTheme: ResolvedTheme? = null

    fun submitSessions(sessions: List<AiChatSessionSummary>, currentSessionId: String?) {
        val activeChanged = activeSessionId != currentSessionId
        activeSessionId = currentSessionId
        submitList(sessions)
        if (activeChanged && sessions.isNotEmpty()) {
            notifyDataSetChanged()
        }
    }

    fun updateTheme(resolved: ResolvedTheme) {
        if (resolvedTheme == resolved) return
        resolvedTheme = resolved
        if (itemCount > 0) {
            notifyDataSetChanged()
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HistoryVH {
        val b = ItemOpenchatAiHistoryBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return HistoryVH(b)
    }

    override fun onBindViewHolder(holder: HistoryVH, position: Int) {
        holder.bind(getItem(position))
    }

    inner class HistoryVH(
        private val b: ItemOpenchatAiHistoryBinding
    ) : RecyclerView.ViewHolder(b.root) {

        fun bind(item: AiChatSessionSummary) {
            val isActive = item.id == activeSessionId
            b.textAiHistoryTitle.text = item.title
            val relTime = DateUtils.getRelativeTimeSpanString(
                item.updatedAtMs,
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_RELATIVE
            )
            b.textAiHistoryMeta.text = if (item.preview.isNotBlank()) {
                "$relTime • ${item.preview}"
            } else {
                relTime.toString()
            }

            resolvedTheme?.let { resolved ->
                val g = resolved.global
                if (isActive) {
                    GlassEffectStyler.styleSurface(
                        view = b.rowAiHistoryItem,
                        resolved = resolved,
                        customBg = ColorUtils.setAlphaComponent(g.primary, if (resolved.isDark) 42 else 22),
                        customBorder = ColorUtils.setAlphaComponent(g.primary, 110),
                        cornerRadiusDp = 12f,
                        strokeWidthDp = 1f,
                        preserveExactBg = true
                    )
                    b.iconAiHistoryItem.imageTintList = ColorStateList.valueOf(g.primary)
                    b.textAiHistoryTitle.setTextColor(g.primary)
                } else {
                    b.rowAiHistoryItem.setBackgroundColor(Color.TRANSPARENT)
                    b.rowAiHistoryItem.clipToOutline = false
                    b.iconAiHistoryItem.imageTintList = ColorStateList.valueOf(g.secondaryText)
                    b.textAiHistoryTitle.setTextColor(g.primaryText)
                }
                b.textAiHistoryMeta.setTextColor(g.secondaryText)
                b.btnDeleteAiHistoryItem.imageTintList = ColorStateList.valueOf(g.secondaryText)
            }

            b.rowAiHistoryItem.setOnClickListener {
                onSessionClick(item)
            }
            b.btnDeleteAiHistoryItem.setOnClickListener {
                onDeleteClick(item)
            }
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<AiChatSessionSummary>() {
            override fun areItemsTheSame(oldItem: AiChatSessionSummary, newItem: AiChatSessionSummary): Boolean {
                return oldItem.id == newItem.id
            }

            override fun areContentsTheSame(oldItem: AiChatSessionSummary, newItem: AiChatSessionSummary): Boolean {
                return oldItem == newItem
            }
        }
    }
}
