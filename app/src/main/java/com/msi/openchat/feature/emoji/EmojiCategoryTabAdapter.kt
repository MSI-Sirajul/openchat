package com.msi.openchat.feature.emoji

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.msi.openchat.core.emoji.EmojiCategoryId

/**
 * Horizontal category icon tab strip adapter inspired by minimal emoji keyboards.
 * Displays an active bottom underline indicator tinted with OpenChat's theme primary accent color.
 */
class EmojiCategoryTabAdapter(
    private val tabs: List<TabItem>,
    private var accentColor: Int,
    private var inactiveColor: Int,
    private val onTabClick: (EmojiCategoryId, Int) -> Unit
) : RecyclerView.Adapter<EmojiCategoryTabAdapter.TabViewHolder>() {

    data class TabItem(
        val id: EmojiCategoryId,
        val contentDescription: String,
        @DrawableRes val iconRes: Int
    )

    private var selectedCategoryId: EmojiCategoryId = tabs.firstOrNull()?.id ?: EmojiCategoryId.SMILEYS_EMOTION

    fun getSelectedCategoryId(): EmojiCategoryId = selectedCategoryId

    fun setSelectedCategory(categoryId: EmojiCategoryId) {
        if (selectedCategoryId == categoryId) return
        val oldIdx = tabs.indexOfFirst { it.id == selectedCategoryId }
        val newIdx = tabs.indexOfFirst { it.id == categoryId }
        selectedCategoryId = categoryId
        if (oldIdx >= 0) notifyItemChanged(oldIdx)
        if (newIdx >= 0) notifyItemChanged(newIdx)
    }

    fun getSelectedPosition(): Int = tabs.indexOfFirst { it.id == selectedCategoryId }.coerceAtLeast(0)

    fun updatePalette(accent: Int, inactive: Int) {
        accentColor = accent
        inactiveColor = inactive
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TabViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_emoji_category_tab, parent, false)
        return TabViewHolder(view)
    }

    override fun onBindViewHolder(holder: TabViewHolder, position: Int) {
        val tab = tabs[position]
        val isSelected = tab.id == selectedCategoryId
        holder.bind(tab, isSelected, accentColor, inactiveColor) {
            setSelectedCategory(tab.id)
            onTabClick(tab.id, position)
        }
    }

    override fun getItemCount(): Int = tabs.size

    class TabViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val iconView: ImageView = itemView.findViewById(R.id.imgEmojiCategoryIcon)
        private val indicatorView: View = itemView.findViewById(R.id.viewEmojiCategoryIndicator)

        fun bind(
            tab: TabItem,
            isSelected: Boolean,
            accentColor: Int,
            inactiveColor: Int,
            onClick: () -> Unit
        ) {
            itemView.contentDescription = tab.contentDescription
            itemView.isSelected = isSelected
            iconView.setImageResource(tab.iconRes)
            iconView.imageTintList = ColorStateList.valueOf(if (isSelected) accentColor else inactiveColor)
            indicatorView.setBackgroundColor(accentColor)
            indicatorView.visibility = if (isSelected) View.VISIBLE else View.INVISIBLE
            itemView.setOnClickListener { onClick() }
        }
    }

    companion object {
        @DrawableRes
        fun iconFor(categoryId: EmojiCategoryId): Int = when (categoryId) {
            EmojiCategoryId.RECENT -> R.drawable.ic_emoji_tab_recent
            EmojiCategoryId.SMILEYS_EMOTION -> R.drawable.ic_emoji_tab_smileys
            EmojiCategoryId.PEOPLE_BODY -> R.drawable.ic_emoji_tab_people
            EmojiCategoryId.ANIMALS_NATURE -> R.drawable.ic_emoji_tab_animals
            EmojiCategoryId.FOOD_DRINK -> R.drawable.ic_emoji_tab_food
            EmojiCategoryId.TRAVEL_PLACES -> R.drawable.ic_emoji_tab_travel
            EmojiCategoryId.ACTIVITIES -> R.drawable.ic_emoji_tab_activities
            EmojiCategoryId.OBJECTS -> R.drawable.ic_emoji_tab_objects
            EmojiCategoryId.SYMBOLS -> R.drawable.ic_emoji_tab_symbols
            EmojiCategoryId.FLAGS -> R.drawable.ic_emoji_tab_flags
            EmojiCategoryId.COMPONENT -> R.drawable.ic_emoji_tab_component
        }
    }
}
