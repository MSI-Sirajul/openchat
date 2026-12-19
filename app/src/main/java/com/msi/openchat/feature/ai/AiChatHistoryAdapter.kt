package com.msi.openchat.feature.ai

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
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
    private val onDeleteClick: (AiChatSessionSummary) -> Unit,
    private val onSessionLongClick: ((AiChatSessionSummary) -> Unit)? = null
) : ListAdapter<AiChatSessionSummary, AiChatHistoryAdapter.HistoryVH>(DIFF_CALLBACK) {

    private var activeSessionId: String? = null
    private var selectedSessionIds: Set<String> = emptySet()
    private var resolvedTheme: ResolvedTheme? = null

    fun submitSessions(
        sessions: List<AiChatSessionSummary>,
        currentSessionId: String?,
        selectedIds: Set<String> = emptySet()
    ) {
        val metaChanged = activeSessionId != currentSessionId || selectedSessionIds != selectedIds
        activeSessionId = currentSessionId
        selectedSessionIds = selectedIds
        submitList(sessions)
        if (metaChanged && sessions.isNotEmpty()) {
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
            val isSelectionMode = selectedSessionIds.isNotEmpty()
            val isSelected = item.id in selectedSessionIds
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

            if (isSelectionMode) {
                b.iconAiHistoryItem.visibility = View.GONE
                b.badgeAiHistorySelected.visibility = View.VISIBLE
                b.iconAiHistorySelectedCheck.visibility = if (isSelected) View.VISIBLE else View.GONE
                b.btnDeleteAiHistoryItem.visibility = View.GONE
            } else {
                b.iconAiHistoryItem.visibility = View.VISIBLE
                b.badgeAiHistorySelected.visibility = View.GONE
                b.btnDeleteAiHistoryItem.visibility = View.VISIBLE
            }

            resolvedTheme?.let { resolved ->
                val g = resolved.global
                val accent = resolved.aiStudio.accent
                val onAccent = com.msi.openchat.core.theme.ThemeResolver.suggestReadableOnColor(accent)
                val density = b.root.resources.displayMetrics.density
                val badgeStrokePx = (1.5f * density).toInt().coerceAtLeast(1)

                if (isSelectionMode) {
                    b.badgeAiHistorySelected.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        if (isSelected) {
                            setColor(accent)
                            setStroke(badgeStrokePx, accent)
                        } else {
                            setColor(Color.TRANSPARENT)
                            setStroke(badgeStrokePx, ColorUtils.setAlphaComponent(g.secondaryText, 160))
                        }
                    }
                    b.iconAiHistorySelectedCheck.imageTintList = ColorStateList.valueOf(onAccent)
                }

                when {
                    isSelected -> {
                        GlassEffectStyler.styleSurface(
                            view = b.rowAiHistoryItem,
                            resolved = resolved,
                            customBg = ColorUtils.setAlphaComponent(accent, if (resolved.isDark) 58 else 32),
                            customBorder = ColorUtils.setAlphaComponent(accent, 175),
                            cornerRadiusDp = 12f,
                            strokeWidthDp = 1.25f,
                            preserveExactBg = true
                        )
                        b.textAiHistoryTitle.setTextColor(accent)
                    }
                    isActive -> {
                        GlassEffectStyler.styleSurface(
                            view = b.rowAiHistoryItem,
                            resolved = resolved,
                            customBg = ColorUtils.setAlphaComponent(accent, if (resolved.isDark) 38 else 20),
                            customBorder = ColorUtils.setAlphaComponent(accent, 95),
                            cornerRadiusDp = 12f,
                            strokeWidthDp = 1f,
                            preserveExactBg = true
                        )
                        b.iconAiHistoryItem.imageTintList = ColorStateList.valueOf(accent)
                        b.textAiHistoryTitle.setTextColor(accent)
                    }
                    else -> {
                        b.rowAiHistoryItem.setBackgroundColor(Color.TRANSPARENT)
                        b.rowAiHistoryItem.clipToOutline = false
                        b.iconAiHistoryItem.imageTintList = ColorStateList.valueOf(g.secondaryText)
                        b.textAiHistoryTitle.setTextColor(g.primaryText)
                    }
                }
                b.textAiHistoryMeta.setTextColor(g.secondaryText)
                b.btnDeleteAiHistoryItem.imageTintList = ColorStateList.valueOf(g.secondaryText)
            }

            b.rowAiHistoryItem.isLongClickable = true
            b.rowAiHistoryItem.setOnClickListener {
                onSessionClick(item)
            }
            b.rowAiHistoryItem.setOnLongClickListener {
                onSessionLongClick?.invoke(item)
                true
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
