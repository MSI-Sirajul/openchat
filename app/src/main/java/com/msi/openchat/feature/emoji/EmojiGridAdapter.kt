package com.msi.openchat.feature.emoji

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.msi.openchat.core.emoji.EmojiEntry
import com.msi.openchat.core.emoji.EmojiPickerItem

/**
 * High-performance RecyclerView adapter rendering category headers, subcategory headers,
 * and 48dp accessible Unicode Emoji 18.0 cells with active reaction highlighting and
 * skin-tone variant dot indicators.
 */
class EmojiGridAdapter(
    private var primaryTextColor: Int,
    private var secondaryTextColor: Int,
    private var accentColor: Int,
    private val onEmojiClick: (EmojiEntry) -> Unit,
    private val onEmojiLongClick: (anchor: View, entry: EmojiEntry) -> Boolean
) : ListAdapter<EmojiPickerItem, RecyclerView.ViewHolder>(DIFF_CALLBACK) {

    init {
        setHasStableIds(false)
    }

    fun updatePalette(primaryText: Int, secondaryText: Int, accent: Int) {
        primaryTextColor = primaryText
        secondaryTextColor = secondaryText
        accentColor = accent
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is EmojiPickerItem.CategoryHeader -> VIEW_TYPE_CATEGORY_HEADER
        is EmojiPickerItem.SubcategoryHeader -> VIEW_TYPE_SUBCATEGORY_HEADER
        is EmojiPickerItem.EmojiCell -> VIEW_TYPE_EMOJI
        is EmojiPickerItem.EmptyState -> VIEW_TYPE_EMPTY
    }

    fun isFullSpan(position: Int): Boolean {
        if (position !in 0 until itemCount) return true
        return getItemViewType(position) != VIEW_TYPE_EMOJI
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_CATEGORY_HEADER, VIEW_TYPE_SUBCATEGORY_HEADER -> {
                HeaderViewHolder(inflater.inflate(R.layout.item_emoji_header, parent, false))
            }
            VIEW_TYPE_EMOJI -> {
                EmojiViewHolder(inflater.inflate(R.layout.item_emoji_cell, parent, false))
            }
            else -> {
                EmptyViewHolder(inflater.inflate(R.layout.item_emoji_header, parent, false))
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is EmojiPickerItem.CategoryHeader -> {
                (holder as HeaderViewHolder).bind(
                    title = item.title,
                    isCategoryTitle = true,
                    color = primaryTextColor
                )
            }
            is EmojiPickerItem.SubcategoryHeader -> {
                (holder as HeaderViewHolder).bind(
                    title = item.title,
                    isCategoryTitle = false,
                    color = secondaryTextColor
                )
            }
            is EmojiPickerItem.EmojiCell -> {
                (holder as EmojiViewHolder).bind(
                    item = item,
                    accentColor = accentColor,
                    secondaryColor = secondaryTextColor,
                    onClick = onEmojiClick,
                    onLongClick = onEmojiLongClick
                )
            }
            is EmojiPickerItem.EmptyState -> {
                (holder as EmptyViewHolder).bind(item.message, secondaryTextColor)
            }
        }
    }

    class HeaderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val titleView: TextView = itemView.findViewById(R.id.textEmojiHeaderTitle)

        fun bind(title: String, isCategoryTitle: Boolean, color: Int) {
            titleView.text = title
            titleView.setTextColor(color)
            titleView.textSize = if (isCategoryTitle) 13.5f else 11.5f
            val density = itemView.resources.displayMetrics.density
            val topPad = ((if (isCategoryTitle) 14 else 8) * density).toInt()
            val bottomPad = ((if (isCategoryTitle) 4 else 2) * density).toInt()
            itemView.setPadding(
                (8 * density).toInt(),
                topPad,
                (8 * density).toInt(),
                bottomPad
            )
        }
    }

    class EmojiViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val glyphView: TextView = itemView.findViewById(R.id.textEmojiGlyph)
        private val selectedBg: View = itemView.findViewById(R.id.viewEmojiSelectedBg)
        private val skinToneDot: View = itemView.findViewById(R.id.viewSkinToneIndicator)

        fun bind(
            item: EmojiPickerItem.EmojiCell,
            accentColor: Int,
            secondaryColor: Int,
            onClick: (EmojiEntry) -> Unit,
            onLongClick: (View, EmojiEntry) -> Boolean
        ) {
            val entry = item.entry
            glyphView.text = entry.emoji
            itemView.contentDescription = entry.name

            if (item.isSelectedReaction) {
                selectedBg.visibility = View.VISIBLE
                selectedBg.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ColorUtils.setAlphaComponent(accentColor, 48))
                    setStroke(
                        (1.5f * itemView.resources.displayMetrics.density).toInt().coerceAtLeast(1),
                        accentColor
                    )
                }
            } else {
                selectedBg.visibility = View.GONE
            }

            if (item.hasSkinToneVariants) {
                skinToneDot.visibility = View.VISIBLE
                skinToneDot.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ColorUtils.setAlphaComponent(secondaryColor, 140))
                }
            } else {
                skinToneDot.visibility = View.GONE
            }

            itemView.setOnClickListener { onClick(entry) }
            itemView.setOnLongClickListener { onLongClick(itemView, entry) }
        }
    }

    class EmptyViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val titleView: TextView = itemView.findViewById(R.id.textEmojiHeaderTitle)
        fun bind(message: String, color: Int) {
            titleView.text = message
            titleView.setTextColor(color)
            titleView.gravity = android.view.Gravity.CENTER
        }
    }

    companion object {
        const val VIEW_TYPE_CATEGORY_HEADER = 0
        const val VIEW_TYPE_SUBCATEGORY_HEADER = 1
        const val VIEW_TYPE_EMOJI = 2
        const val VIEW_TYPE_EMPTY = 3

        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<EmojiPickerItem>() {
            override fun areItemsTheSame(oldItem: EmojiPickerItem, newItem: EmojiPickerItem): Boolean =
                oldItem.stableId == newItem.stableId

            override fun areContentsTheSame(oldItem: EmojiPickerItem, newItem: EmojiPickerItem): Boolean =
                oldItem == newItem
        }
    }
}
