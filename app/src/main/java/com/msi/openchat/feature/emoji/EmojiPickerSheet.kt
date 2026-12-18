package com.msi.openchat.feature.emoji

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.emoji.EmojiCategory
import com.msi.openchat.core.emoji.EmojiCategoryId
import com.msi.openchat.core.emoji.EmojiDataset
import com.msi.openchat.core.emoji.EmojiEntry
import com.msi.openchat.core.emoji.EmojiPickerItem
import com.msi.openchat.core.emoji.EmojiRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Completely native Android XML-based Unicode Emoji 18.0 picker sheet powered by RecyclerView.
 *
 * Features:
 * - Zero Jetpack Compose and zero WebView
 * - All 10 official Unicode 18.0 categories + Recent tab with underline icon navigation
 * - Every subcategory heading, flag, family combination, profession, gender variation, ZWJ sequence, and component
 * - Long-press skin-tone variation selector popup + "Tones" toggle to browse all variations inline
 * - Live multi-token search across names, subgroups, categories, and keywords
 * - Persistent recently-used emojis section
 * - Responsive column calculation adapting cleanly to phones, foldables, and tablets
 * - Two modes: [Mode.REACTION] (highlights current user's active reaction & dismisses on tap)
 *   and [Mode.COMPOSER] (shows backspace button & keeps sheet open for continuous typing)
 */
class EmojiPickerSheet(
    private val context: Context,
    private val scope: CoroutineScope,
    private val repository: EmojiRepository,
    private val mode: Mode = Mode.REACTION,
    private val selectedReactionEmoji: String? = null,
    private val onEmojiSelected: (emoji: String) -> Unit,
    private val onBackspace: (() -> Unit)? = null
) {
    enum class Mode {
        REACTION,
        COMPOSER
    }

    private var dialog: BottomSheetDialog? = null
    private var skinTonePopup: PopupWindow? = null
    private var searchJob: Job? = null
    private var loadJob: Job? = null
    private var showAllSkinTones = false
    private var isProgrammaticScroll = false
    private var activeDataset: EmojiDataset? = null

    private val categoryAnchorPositions = LinkedHashMap<EmojiCategoryId, Int>()

    private data class PickerPalette(
        val surface: Int,
        val surfaceVariant: Int,
        val primaryText: Int,
        val secondaryText: Int,
        val divider: Int,
        val accent: Int,
        val accentSoft: Int
    )

    fun show() {
        dismiss()

        val sheetDialog = BottomSheetDialog(context)
        val root = LayoutInflater.from(context).inflate(R.layout.sheet_emoji_picker, null)
        sheetDialog.setContentView(root)
        dialog = sheetDialog

        val palette = resolvePalette()

        // Bind views
        val dragHandle = root.findViewById<View>(R.id.viewEmojiDragHandle)
        val searchBox = root.findViewById<LinearLayout>(R.id.layoutEmojiSearchBox)
        val searchIcon = root.findViewById<ImageView>(R.id.imgEmojiSearchIcon)
        val searchInput = root.findViewById<EditText>(R.id.editEmojiSearch)
        val btnClearSearch = root.findViewById<ImageButton>(R.id.btnEmojiSearchClear)
        val btnAllTones = root.findViewById<TextView>(R.id.btnToggleAllTones)
        val recyclerTabs = root.findViewById<RecyclerView>(R.id.recyclerEmojiCategoryTabs)
        val dividerTabs = root.findViewById<View>(R.id.dividerEmojiTabStrip)
        val recyclerGrid = root.findViewById<RecyclerView>(R.id.recyclerEmojiGrid)
        val progressLoading = root.findViewById<ProgressBar>(R.id.progressEmojiLoading)
        val layoutEmpty = root.findViewById<LinearLayout>(R.id.layoutEmojiEmpty)
        val textEmptyMessage = root.findViewById<TextView>(R.id.textEmojiEmptyMessage)
        val dividerBottom = root.findViewById<View>(R.id.dividerEmojiBottomBar)
        val btnBottomSearch = root.findViewById<ImageButton>(R.id.btnEmojiBottomSearch)
        val footerStatus = root.findViewById<TextView>(R.id.textEmojiFooterStatus)
        val btnBackspace = root.findViewById<ImageButton>(R.id.btnEmojiBackspace)
        val btnClose = root.findViewById<ImageButton>(R.id.btnEmojiClose)

        // Apply OpenChat dynamic theme colors
        val density = context.resources.displayMetrics.density
        root.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = floatArrayOf(
                22f * density, 22f * density,
                22f * density, 22f * density,
                0f, 0f, 0f, 0f
            )
            setColor(palette.surface)
        }
        dragHandle.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 99f * density
            setColor(ColorUtils.setAlphaComponent(palette.secondaryText, 95))
        }
        searchBox.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f * density
            setColor(palette.surfaceVariant)
        }
        searchIcon.imageTintList = ColorStateList.valueOf(palette.secondaryText)
        searchInput.setTextColor(palette.primaryText)
        searchInput.setHintTextColor(palette.secondaryText)
        btnClearSearch.imageTintList = ColorStateList.valueOf(palette.secondaryText)
        dividerTabs.setBackgroundColor(palette.divider)
        dividerBottom.setBackgroundColor(palette.divider)
        btnBottomSearch.imageTintList = ColorStateList.valueOf(palette.secondaryText)
        footerStatus.setTextColor(palette.secondaryText)
        textEmptyMessage.setTextColor(palette.secondaryText)
        btnBackspace.imageTintList = ColorStateList.valueOf(palette.secondaryText)
        btnClose.imageTintList = ColorStateList.valueOf(palette.secondaryText)
        btnBackspace.visibility = if (mode == Mode.COMPOSER) View.VISIBLE else View.GONE

        fun styleTonesButton() {
            btnAllTones.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * density
                setColor(if (showAllSkinTones) palette.accentSoft else palette.surfaceVariant)
                if (showAllSkinTones) {
                    setStroke((1f * density).toInt().coerceAtLeast(1), palette.accent)
                }
            }
            btnAllTones.setTextColor(if (showAllSkinTones) palette.accent else palette.secondaryText)
            btnAllTones.isSelected = showAllSkinTones
        }
        styleTonesButton()

        // Responsive column count for phones, foldables, and tablets
        val availableWidthDp = context.resources.displayMetrics.widthPixels / density
        val spanCount = ((availableWidthDp - 12f) / 48f).toInt().coerceIn(6, 12)
        val gridLayoutManager = GridLayoutManager(context, spanCount)

        val gridAdapter = EmojiGridAdapter(
            primaryTextColor = palette.primaryText,
            secondaryTextColor = palette.secondaryText,
            accentColor = palette.accent,
            onEmojiClick = { entry ->
                handleEmojiPicked(entry.emoji)
            },
            onEmojiLongClick = { anchor, entry ->
                val options = repository.getSkinToneOptions(entry.emoji)
                if (options.size > 1) {
                    showSkinTonePopup(anchor, options, palette)
                    true
                } else {
                    false
                }
            }
        )

        gridLayoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                return if (gridAdapter.isFullSpan(position)) spanCount else 1
            }
        }

        recyclerGrid.apply {
            layoutManager = gridLayoutManager
            adapter = gridAdapter
            itemAnimator = null
            setItemViewCacheSize(48)
        }

        // Category Tabs (Recent + all 10 Unicode 18.0 groups)
        val tabItems = buildTabItems()
        val tabAdapter = EmojiCategoryTabAdapter(
            tabs = tabItems,
            accentColor = palette.accent,
            inactiveColor = palette.secondaryText,
            onTabClick = { catId, tabPos ->
                // Clear search if user jumps directly to a category tab
                if (!searchInput.text.isNullOrEmpty()) {
                    searchInput.setText("")
                }
                val targetPos = categoryAnchorPositions[catId]
                if (targetPos != null) {
                    isProgrammaticScroll = true
                    gridLayoutManager.scrollToPositionWithOffset(targetPos, 0)
                    recyclerTabs.smoothScrollToPosition(tabPos)
                    recyclerGrid.post { isProgrammaticScroll = false }
                }
            }
        )
        recyclerTabs.apply {
            layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
            adapter = tabAdapter
        }

        // Sync active category tab indicator as user scrolls
        recyclerGrid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (isProgrammaticScroll) return
                if (!searchInput.text.isNullOrBlank()) return
                val firstVisible = gridLayoutManager.findFirstVisibleItemPosition()
                if (firstVisible == RecyclerView.NO_POSITION) return
                val currentCategory = resolveCategoryForPosition(firstVisible) ?: return
                tabAdapter.setSelectedCategory(currentCategory)
            }
        })

        // Helper to rebuild full categorized list or filtered search results
        fun renderDataset(dataset: EmojiDataset, query: String) {
            val trimmed = query.trim()
            if (trimmed.isNotEmpty()) {
                val results = repository.searchInDataset(
                    dataset = dataset,
                    query = trimmed,
                    includeSkinToneVariants = showAllSkinTones
                )
                categoryAnchorPositions.clear()
                if (results.isEmpty()) {
                    gridAdapter.submitList(emptyList())
                    layoutEmpty.visibility = View.VISIBLE
                    textEmptyMessage.text = context.getString(R.string.emoji_picker_empty_search)
                } else {
                    layoutEmpty.visibility = View.GONE
                    val items = ArrayList<EmojiPickerItem>(results.size + 1)
                    items.add(
                        EmojiPickerItem.CategoryHeader(
                            EmojiCategoryId.SMILEYS_EMOTION,
                            context.getString(R.string.emoji_picker_search_results, results.size)
                        )
                    )
                    val canonicalSelected = selectedReactionEmoji?.let { repository.canonicalize(it, dataset) }
                    results.forEach { entry ->
                        items.add(
                            EmojiPickerItem.EmojiCell(
                                entry = entry,
                                sectionKey = "search",
                                hasSkinToneVariants = !dataset.skinToneVariantsByBase[entry.baseEmoji].isNullOrEmpty(),
                                isSelectedReaction = canonicalSelected != null && entry.emoji == canonicalSelected
                            )
                        )
                    }
                    gridAdapter.submitList(items) {
                        gridLayoutManager.scrollToPositionWithOffset(0, 0)
                    }
                }
                footerStatus.text = context.getString(R.string.emoji_picker_search_results, results.size)
                return
            }

            layoutEmpty.visibility = View.GONE
            val (items, anchors) = buildFullCatalogItems(dataset, showAllSkinTones)
            categoryAnchorPositions.clear()
            categoryAnchorPositions.putAll(anchors)
            gridAdapter.submitList(items)

            val initialCategory = when {
                repository.getRecentEmojis().isNotEmpty() -> EmojiCategoryId.RECENT
                else -> EmojiCategoryId.SMILEYS_EMOTION
            }
            tabAdapter.setSelectedCategory(initialCategory)

            val totalCount = if (showAllSkinTones) dataset.allEntries.size else dataset.baseEntries.size
            footerStatus.text = context.getString(
                R.string.emoji_picker_footer_count,
                dataset.unicodeVersion,
                totalCount
            )
        }

        // Toggle between clean base view and showing every skin-tone variation inline
        btnAllTones.setOnClickListener {
            showAllSkinTones = !showAllSkinTones
            styleTonesButton()
            activeDataset?.let { renderDataset(it, searchInput.text?.toString().orEmpty()) }
        }

        // Live search with light debounce for buttery typing
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString().orEmpty()
                btnClearSearch.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
                searchJob?.cancel()
                searchJob = scope.launch {
                    if (query.isNotBlank()) delay(80L)
                    activeDataset?.let { renderDataset(it, query) }
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        btnClearSearch.setOnClickListener {
            searchInput.setText("")
        }
        btnBottomSearch.setOnClickListener {
            searchInput.requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
        }
        btnBackspace.setOnClickListener { onBackspace?.invoke() }
        btnClose.setOnClickListener { dismiss() }

        sheetDialog.setOnDismissListener {
            dismissSkinTonePopup()
            searchJob?.cancel()
            loadJob?.cancel()
            dialog = null
        }

        sheetDialog.setOnShowListener {
            val bottomSheet = sheetDialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            bottomSheet?.let { sheet ->
                sheet.setBackgroundColor(Color.TRANSPARENT)
                BottomSheetBehavior.from(sheet).apply {
                    state = BottomSheetBehavior.STATE_EXPANDED
                    skipCollapsed = true
                }
            }
        }

        sheetDialog.show()

        // Load official Unicode Emoji 18.0 dataset asynchronously (or instant if already cached)
        val cached = repository.getDatasetOrNull()
        if (cached != null) {
            activeDataset = cached
            progressLoading.visibility = View.GONE
            renderDataset(cached, "")
        } else {
            progressLoading.visibility = View.VISIBLE
            loadJob = scope.launch {
                val dataset = try {
                    repository.loadDataset()
                } catch (_: Exception) {
                    null
                }
                withContext(Dispatchers.Main) {
                    progressLoading.visibility = View.GONE
                    if (dataset != null && dialog?.isShowing == true) {
                        activeDataset = dataset
                        renderDataset(dataset, searchInput.text?.toString().orEmpty())
                    } else if (dataset == null) {
                        layoutEmpty.visibility = View.VISIBLE
                        textEmptyMessage.text = context.getString(R.string.emoji_picker_load_error)
                    }
                }
            }
        }
    }

    /**
     * Builds the ordered list of RecyclerView items for Recent + all 10 Unicode 18.0 categories.
     * Exposed internally for unit testing.
     */
    internal fun buildFullCatalogItems(
        dataset: EmojiDataset,
        includeSkinToneVariants: Boolean
    ): Pair<List<EmojiPickerItem>, LinkedHashMap<EmojiCategoryId, Int>> {
        val items = ArrayList<EmojiPickerItem>(if (includeSkinToneVariants) 4200 else 2200)
        val anchors = LinkedHashMap<EmojiCategoryId, Int>()
        val canonicalSelected = selectedReactionEmoji?.let { repository.canonicalize(it, dataset) }

        // Recent section
        val recentEmojis = repository.getRecentEmojis()
            .mapNotNull { dataset.entryByEmoji[repository.canonicalize(it, dataset)] }
        if (recentEmojis.isNotEmpty()) {
            anchors[EmojiCategoryId.RECENT] = items.size
            items.add(EmojiPickerItem.CategoryHeader(EmojiCategoryId.RECENT, context.getString(R.string.emoji_cat_recent)))
            recentEmojis.forEach { entry ->
                items.add(
                    EmojiPickerItem.EmojiCell(
                        entry = entry,
                        sectionKey = "recent",
                        hasSkinToneVariants = !dataset.skinToneVariantsByBase[entry.baseEmoji].isNullOrEmpty(),
                        isSelectedReaction = canonicalSelected != null && entry.emoji == canonicalSelected
                    )
                )
            }
        }

        // All 10 official Unicode 18.0 categories & every subgroup
        dataset.categories.forEach { category: EmojiCategory ->
            anchors[category.id] = items.size
            items.add(EmojiPickerItem.CategoryHeader(category.id, category.displayTitle))
            category.subcategories.forEach { sub ->
                val list = if (includeSkinToneVariants) sub.entries else sub.baseEntries
                if (list.isEmpty()) return@forEach
                if (category.subcategories.size > 1) {
                    items.add(EmojiPickerItem.SubcategoryHeader(category.id, sub.id, sub.displayTitle))
                }
                list.forEach { entry ->
                    items.add(
                        EmojiPickerItem.EmojiCell(
                            entry = entry,
                            sectionKey = "${category.id.id}_${sub.id}",
                            hasSkinToneVariants = !dataset.skinToneVariantsByBase[entry.baseEmoji].isNullOrEmpty(),
                            isSelectedReaction = canonicalSelected != null && entry.emoji == canonicalSelected
                        )
                    )
                }
            }
        }
        return items to anchors
    }

    private fun resolveCategoryForPosition(position: Int): EmojiCategoryId? {
        var best: EmojiCategoryId? = null
        var bestPos = -1
        for ((catId, anchorPos) in categoryAnchorPositions) {
            if (anchorPos <= position && anchorPos >= bestPos) {
                best = catId
                bestPos = anchorPos
            }
        }
        return best
    }

    private fun handleEmojiPicked(emoji: String) {
        repository.recordRecentEmoji(emoji)
        if (mode == Mode.REACTION) {
            dismiss()
        }
        onEmojiSelected(emoji)
    }

    @SuppressLint("InflateParams")
    private fun showSkinTonePopup(anchor: View, variants: List<EmojiEntry>, palette: PickerPalette) {
        dismissSkinTonePopup()
        val popupView = LayoutInflater.from(context).inflate(R.layout.popup_emoji_skin_tones, null)
        val row = popupView.findViewById<LinearLayout>(R.id.layoutSkinToneRow)
        val density = context.resources.displayMetrics.density

        popupView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f * density
            setColor(palette.surface)
            setStroke((1f * density).toInt().coerceAtLeast(1), palette.divider)
        }

        variants.forEach { variant ->
            val btn = TextView(context).apply {
                text = variant.emoji
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams((48 * density).toInt(), (48 * density).toInt())
                contentDescription = variant.name
                val outValue = TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
                setBackgroundResource(outValue.resourceId)
                setOnClickListener {
                    dismissSkinTonePopup()
                    handleEmojiPicked(variant.emoji)
                }
            }
            row.addView(btn)
        }

        val popup = PopupWindow(
            popupView,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = 12f * density
        }
        skinTonePopup = popup
        popupView.measure(
            View.MeasureSpec.makeMeasureSpec(context.resources.displayMetrics.widthPixels - (24 * density).toInt(), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val yOffset = -(anchor.height + popupView.measuredHeight + (6 * density).toInt())
        popup.showAsDropDown(anchor, 0, yOffset)
    }

    private fun dismissSkinTonePopup() {
        try {
            skinTonePopup?.dismiss()
        } catch (_: Exception) {}
        skinTonePopup = null
    }

    fun dismiss() {
        dismissSkinTonePopup()
        try {
            dialog?.dismiss()
        } catch (_: Exception) {}
        dialog = null
    }

    private fun buildTabItems(): List<EmojiCategoryTabAdapter.TabItem> = listOf(
        EmojiCategoryTabAdapter.TabItem(EmojiCategoryId.RECENT, context.getString(R.string.emoji_cat_recent), EmojiCategoryTabAdapter.iconFor(EmojiCategoryId.RECENT)),
        EmojiCategoryTabAdapter.TabItem(EmojiCategoryId.SMILEYS_EMOTION, context.getString(R.string.emoji_cat_smileys), EmojiCategoryTabAdapter.iconFor(EmojiCategoryId.SMILEYS_EMOTION)),
        EmojiCategoryTabAdapter.TabItem(EmojiCategoryId.PEOPLE_BODY, context.getString(R.string.emoji_cat_people), EmojiCategoryTabAdapter.iconFor(EmojiCategoryId.PEOPLE_BODY)),
        EmojiCategoryTabAdapter.TabItem(EmojiCategoryId.ANIMALS_NATURE, context.getString(R.string.emoji_cat_animals), EmojiCategoryTabAdapter.iconFor(EmojiCategoryId.ANIMALS_NATURE)),
        EmojiCategoryTabAdapter.TabItem(EmojiCategoryId.FOOD_DRINK, context.getString(R.string.emoji_cat_food), EmojiCategoryTabAdapter.iconFor(EmojiCategoryId.FOOD_DRINK)),
        EmojiCategoryTabAdapter.TabItem(EmojiCategoryId.TRAVEL_PLACES, context.getString(R.string.emoji_cat_travel), EmojiCategoryTabAdapter.iconFor(EmojiCategoryId.TRAVEL_PLACES)),
        EmojiCategoryTabAdapter.TabItem(EmojiCategoryId.ACTIVITIES, context.getString(R.string.emoji_cat_activities), EmojiCategoryTabAdapter.iconFor(EmojiCategoryId.ACTIVITIES)),
        EmojiCategoryTabAdapter.TabItem(EmojiCategoryId.OBJECTS, context.getString(R.string.emoji_cat_objects), EmojiCategoryTabAdapter.iconFor(EmojiCategoryId.OBJECTS)),
        EmojiCategoryTabAdapter.TabItem(EmojiCategoryId.SYMBOLS, context.getString(R.string.emoji_cat_symbols), EmojiCategoryTabAdapter.iconFor(EmojiCategoryId.SYMBOLS)),
        EmojiCategoryTabAdapter.TabItem(EmojiCategoryId.FLAGS, context.getString(R.string.emoji_cat_flags), EmojiCategoryTabAdapter.iconFor(EmojiCategoryId.FLAGS)),
        EmojiCategoryTabAdapter.TabItem(EmojiCategoryId.COMPONENT, context.getString(R.string.emoji_cat_component), EmojiCategoryTabAdapter.iconFor(EmojiCategoryId.COMPONENT))
    )

    private fun resolvePalette(): PickerPalette {
        val resolved = runCatching { ServiceLocator.themeRuntime.resolvedTheme.value }.getOrNull()
        val surface = resolved?.global?.surface ?: ContextCompat.getColor(context, R.color.color_surface)
        val surfaceVariant = resolved?.global?.surfaceVariant ?: ContextCompat.getColor(context, R.color.color_surface_variant)
        val primaryText = resolved?.global?.primaryText ?: ContextCompat.getColor(context, R.color.color_primary_text)
        val secondaryText = resolved?.global?.secondaryText ?: ContextCompat.getColor(context, R.color.color_secondary_text)
        val divider = resolved?.global?.divider ?: ContextCompat.getColor(context, R.color.color_divider)
        val accent = resolved?.global?.primary ?: ContextCompat.getColor(context, R.color.color_primary)
        return PickerPalette(
            surface = surface,
            surfaceVariant = surfaceVariant,
            primaryText = primaryText,
            secondaryText = secondaryText,
            divider = divider,
            accent = accent,
            accentSoft = ColorUtils.setAlphaComponent(accent, 38)
        )
    }
}
