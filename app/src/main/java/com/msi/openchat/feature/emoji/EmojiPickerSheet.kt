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
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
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
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.ui.AppBlurHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Completely native Android XML-based Unicode Emoji 18.0 picker powered by RecyclerView.
 *
 * Supports two presentation modes sharing one flat, minimal layout (`sheet_emoji_picker.xml`):
 * - [show] for reaction "More +" selection as a compact themed/blurred BottomSheetDialog.
 * - [attachInline] for embedding directly below the chat composer so all composer elements
 *   and messages smoothly track the emoji panel height.
 */
class EmojiPickerSheet(
    private val context: Context,
    private val scope: CoroutineScope,
    private val repository: EmojiRepository,
    private val mode: Mode = Mode.REACTION,
    private val selectedReactionEmoji: String? = null,
    private val onEmojiSelected: (emoji: String) -> Unit,
    private val onBackspace: (() -> Unit)? = null,
    private val onSwitchToKeyboard: (() -> Unit)? = null,
    private val onCloseRequested: (() -> Unit)? = null
) {
    enum class Mode {
        REACTION,
        COMPOSER
    }

    private var dialog: BottomSheetDialog? = null
    private var inlineRoot: View? = null
    private var inlineContainer: ViewGroup? = null
    private var skinTonePopup: PopupWindow? = null
    private var searchJob: Job? = null
    private var loadJob: Job? = null
    private var renderJob: Job? = null
    private var pendingTabScrollCategory: EmojiCategoryId? = null
    private var showAllSkinTones = false
    private var isProgrammaticScroll = false
    private var activeDataset: EmojiDataset? = null

    private var tabAdapter: EmojiCategoryTabAdapter? = null
    private var gridAdapter: EmojiGridAdapter? = null
    private var gridLayoutManager: GridLayoutManager? = null
    private var searchRowRef: LinearLayout? = null
    private var searchBoxRef: LinearLayout? = null
    private var searchIconRef: ImageView? = null
    private var searchInputRef: EditText? = null
    private var btnClearSearchRef: ImageButton? = null
    private var btnAllTonesRef: TextView? = null
    private var dividerTabsRef: View? = null
    private var dividerBottomRef: View? = null
    private var btnBottomSearchRef: ImageButton? = null
    private var btnCloseDownRef: ImageButton? = null
    private var btnKeyboardRef: ImageButton? = null
    private var textEmptyMessageRef: TextView? = null
    private var btnBackspaceRef: ImageButton? = null
    private var btnCloseRef: ImageButton? = null
    private var dragHandleRef: View? = null
    private var currentPalette: PickerPalette? = null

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

    val isShowing: Boolean
        get() = dialog?.isShowing == true || inlineRoot != null

    /** Shows as a compact themed & blurred BottomSheetDialog (used for message reactions). */
    fun show() {
        dismiss()

        val sheetDialog = BottomSheetDialog(context)
        val root = LayoutInflater.from(context).inflate(R.layout.sheet_emoji_picker, null)
        sheetDialog.setContentView(root)
        dialog = sheetDialog

        val resolved = runCatching { ServiceLocator.themeRuntime.resolvedTheme.value }.getOrNull()
        bindView(root, isInline = false, resolved = resolved)

        sheetDialog.setOnDismissListener {
            cleanupBindings()
            dialog = null
        }

        sheetDialog.setOnShowListener {
            val bottomSheet = sheetDialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            bottomSheet?.let { sheet ->
                sheet.setBackgroundColor(Color.TRANSPARENT)
                BottomSheetBehavior.from(sheet).apply {
                    state = BottomSheetBehavior.STATE_EXPANDED
                    skipCollapsed = true
                    isDraggable = false
                }
            }
            val blurPx = resolved?.glass?.dialogBlurPx ?: 0
            if (resolved?.glass?.enabled == true && blurPx > 0) {
                AppBlurHelper.applyDialogWindowBlur(sheetDialog.window, blurPx)
            }
        }

        sheetDialog.show()
    }

    /** Attaches the flat minimal emoji panel directly inside an inline host container below the composer. */
    fun attachInline(container: ViewGroup): View {
        dismiss()
        val root = LayoutInflater.from(context).inflate(R.layout.sheet_emoji_picker, container, false)
        container.removeAllViews()
        container.addView(
            root,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        inlineContainer = container
        inlineRoot = root
        val resolved = runCatching { ServiceLocator.themeRuntime.resolvedTheme.value }.getOrNull()
        bindView(root, isInline = true, resolved = resolved)
        return root
    }

    /** Live-syncs colors when OpenChat's theme changes while the inline panel is open. */
    fun applyTheme(resolved: ResolvedTheme) {
        val root = inlineRoot ?: dialog?.findViewById<View>(R.id.rootEmojiPickerSheet) ?: return
        val palette = resolvePalette(resolved)
        currentPalette = palette
        applyPaletteToViews(root, palette, isInline = inlineRoot != null)
        tabAdapter?.updatePalette(palette.accent, palette.secondaryText)
        gridAdapter?.updatePalette(palette.primaryText, palette.secondaryText, palette.accent)
    }

    private fun bindView(root: View, isInline: Boolean, resolved: ResolvedTheme?) {
        val palette = resolvePalette(resolved)
        currentPalette = palette

        val dragHandle = root.findViewById<View>(R.id.viewEmojiDragHandle)
        val searchRow = root.findViewById<LinearLayout>(R.id.layoutEmojiSearchRow)
        val searchBox = root.findViewById<LinearLayout>(R.id.layoutEmojiSearchBox)
        val searchIcon = root.findViewById<ImageView>(R.id.imgEmojiSearchIcon)
        val searchInput = root.findViewById<EditText>(R.id.editEmojiSearch)
        val btnClearSearch = root.findViewById<ImageButton>(R.id.btnEmojiSearchClear)
        val btnAllTones = root.findViewById<TextView>(R.id.btnToggleAllTones)
        val recyclerTabs = root.findViewById<RecyclerView>(R.id.recyclerEmojiCategoryTabs)
        val dividerTabs = root.findViewById<View>(R.id.dividerEmojiTabStrip)
        val containerGrid = root.findViewById<FrameLayout>(R.id.containerEmojiGrid)
        val recyclerGrid = root.findViewById<RecyclerView>(R.id.recyclerEmojiGrid)
        val progressLoading = root.findViewById<ProgressBar>(R.id.progressEmojiLoading)
        val layoutEmpty = root.findViewById<LinearLayout>(R.id.layoutEmojiEmpty)
        val textEmptyMessage = root.findViewById<TextView>(R.id.textEmojiEmptyMessage)
        val dividerBottom = root.findViewById<View>(R.id.dividerEmojiBottomBar)
        val btnBottomSearch = root.findViewById<ImageButton>(R.id.btnEmojiBottomSearch)
        val btnCloseDown = root.findViewById<ImageButton>(R.id.btnEmojiCloseDown)
        val btnKeyboard = root.findViewById<ImageButton>(R.id.btnEmojiKeyboard)
        val btnBackspace = root.findViewById<ImageButton>(R.id.btnEmojiBackspace)
        val btnClose = root.findViewById<ImageButton>(R.id.btnEmojiClose)

        dragHandleRef = dragHandle
        searchRowRef = searchRow
        searchBoxRef = searchBox
        searchIconRef = searchIcon
        searchInputRef = searchInput
        btnClearSearchRef = btnClearSearch
        btnAllTonesRef = btnAllTones
        dividerTabsRef = dividerTabs
        dividerBottomRef = dividerBottom
        btnBottomSearchRef = btnBottomSearch
        btnCloseDownRef = btnCloseDown
        btnKeyboardRef = btnKeyboard
        textEmptyMessageRef = textEmptyMessage
        btnBackspaceRef = btnBackspace
        btnCloseRef = btnClose

        dragHandle.visibility = if (isInline) View.GONE else View.VISIBLE
        searchRow.visibility = View.GONE
        btnCloseDown.visibility = View.VISIBLE
        btnKeyboard.visibility = if (isInline && mode == Mode.COMPOSER) View.VISIBLE else View.GONE
        btnBackspace.visibility = if (mode == Mode.COMPOSER) View.VISIBLE else View.GONE
        btnClose.visibility = View.GONE

        // Compact flat keyboard height for inline mode; slightly roomier for reaction sheet
        val density = context.resources.displayMetrics.density
        val gridHeightDp = if (isInline) 208 else 260
        containerGrid.layoutParams = containerGrid.layoutParams.apply {
            height = (gridHeightDp * density).toInt()
        }

        applyPaletteToViews(root, palette, isInline)

        // Responsive column count
        val availableWidthDp = context.resources.displayMetrics.widthPixels / density
        val spanCount = ((availableWidthDp - 8f) / 48f).toInt().coerceIn(6, 12)
        val glm = GridLayoutManager(context, spanCount)
        gridLayoutManager = glm

        val gAdapter = EmojiGridAdapter(
            primaryTextColor = palette.primaryText,
            secondaryTextColor = palette.secondaryText,
            accentColor = palette.accent,
            onEmojiClick = { entry ->
                handleEmojiPicked(entry.emoji)
            },
            onEmojiLongClick = { anchor, entry ->
                val options = repository.getSkinToneOptions(entry.emoji)
                if (options.size > 1) {
                    showSkinTonePopup(anchor, options, currentPalette ?: palette)
                    true
                } else {
                    false
                }
            }
        )
        gridAdapter = gAdapter

        glm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                return if (gAdapter.isFullSpan(position)) spanCount else 1
            }
        }

        recyclerGrid.apply {
            layoutManager = glm
            adapter = gAdapter
            itemAnimator = null
            isNestedScrollingEnabled = true
            setHasFixedSize(true)
            setItemViewCacheSize(16)
            recycledViewPool.setMaxRecycledViews(EmojiGridAdapter.VIEW_TYPE_EMOJI, 36)
            addOnItemTouchListener(object : RecyclerView.OnItemTouchListener {
                override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                            rv.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            rv.parent?.requestDisallowInterceptTouchEvent(false)
                        }
                    }
                    return false
                }
                override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {}
                override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {}
            })
        }

        val tabItems = buildTabItems()
        val resetProgrammaticScroll = Runnable { isProgrammaticScroll = false }
        val tAdapter = EmojiCategoryTabAdapter(
            tabs = tabItems,
            accentColor = palette.accent,
            inactiveColor = palette.secondaryText,
            onTabClick = { catId, tabPos ->
                recyclerGrid.stopScroll()
                val hadSearch = !searchInput.text.isNullOrEmpty()
                if (hadSearch) {
                    pendingTabScrollCategory = catId
                    searchInput.setText("")
                }
                val targetPos = categoryAnchorPositions[catId]
                    ?: if (catId == EmojiCategoryId.RECENT) 0 else null
                if (targetPos != null) {
                    isProgrammaticScroll = true
                    recyclerGrid.removeCallbacks(resetProgrammaticScroll)
                    tAdapterSafeSet(catId)
                    recyclerTabs.smoothScrollToPosition(tabPos)
                    glm.scrollToPositionWithOffset(targetPos, 0)
                    recyclerGrid.postDelayed(resetProgrammaticScroll, 260L)
                } else if (!hadSearch) {
                    tAdapterSafeSet(catId)
                    recyclerTabs.smoothScrollToPosition(tabPos)
                }
            }
        )
        tabAdapter = tAdapter

        recyclerTabs.apply {
            layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
            adapter = tAdapter
            itemAnimator = null
            addOnItemTouchListener(object : RecyclerView.OnItemTouchListener {
                override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                            rv.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            rv.parent?.requestDisallowInterceptTouchEvent(false)
                        }
                    }
                    return false
                }
                override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {}
                override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {}
            })
        }

        recyclerGrid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    isProgrammaticScroll = false
                } else if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    isProgrammaticScroll = false
                }
            }

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (isProgrammaticScroll) return
                if (!searchInput.text.isNullOrBlank()) return
                val firstVisible = glm.findFirstVisibleItemPosition()
                if (firstVisible == RecyclerView.NO_POSITION) return
                val currentCategory = resolveCategoryForPosition(firstVisible) ?: return
                if (tAdapter.getSelectedCategoryId() != currentCategory) {
                    tAdapter.setSelectedCategory(currentCategory)
                    val selectedPos = tAdapter.getSelectedPosition()
                    recyclerTabs.smoothScrollToPosition(selectedPos)
                }
            }
        })

        fun renderDataset(dataset: EmojiDataset, query: String) {
            renderJob?.cancel()
            val trimmed = query.trim()
            if (trimmed.isNotEmpty()) {
                val includeVariants = showAllSkinTones
                renderJob = scope.launch {
                    val (results, items) = withContext(Dispatchers.Default) {
                        val found = repository.searchInDataset(
                            dataset = dataset,
                            query = trimmed,
                            includeSkinToneVariants = includeVariants
                        )
                        val canonicalSelected = selectedReactionEmoji?.let { repository.canonicalize(it, dataset) }
                        val mapped = found.map { entry ->
                            EmojiPickerItem.EmojiCell(
                                entry = entry,
                                sectionKey = "search",
                                hasSkinToneVariants = !dataset.skinToneVariantsByBase[entry.baseEmoji].isNullOrEmpty(),
                                isSelectedReaction = canonicalSelected != null && entry.emoji == canonicalSelected
                            )
                        }
                        found to mapped
                    }
                    if (dialog?.isShowing != true && inlineRoot == null) return@launch
                    categoryAnchorPositions.clear()
                    if (results.isEmpty()) {
                        gAdapter.submitList(emptyList())
                        layoutEmpty.visibility = View.VISIBLE
                        textEmptyMessage.text = context.getString(R.string.emoji_picker_empty_search)
                    } else {
                        layoutEmpty.visibility = View.GONE
                        gAdapter.submitList(items) {
                            glm.scrollToPositionWithOffset(0, 0)
                        }
                    }
                }
                return
            }

            layoutEmpty.visibility = View.GONE
            val includeVariants = showAllSkinTones
            renderJob = scope.launch {
                val (items, anchors) = withContext(Dispatchers.Default) {
                    buildFullCatalogItems(
                        dataset = dataset,
                        includeSkinToneVariants = includeVariants,
                        includeHeaders = false
                    )
                }
                if (dialog?.isShowing != true && inlineRoot == null) return@launch
                categoryAnchorPositions.clear()
                categoryAnchorPositions.putAll(anchors)
                val requestedCat = pendingTabScrollCategory
                pendingTabScrollCategory = null
                gAdapter.submitList(items) {
                    if (requestedCat != null) {
                        val pos = categoryAnchorPositions[requestedCat]
                            ?: if (requestedCat == EmojiCategoryId.RECENT) 0 else null
                        if (pos != null) {
                            isProgrammaticScroll = true
                            tAdapter.setSelectedCategory(requestedCat)
                            glm.scrollToPositionWithOffset(pos, 0)
                            recyclerGrid.postDelayed(resetProgrammaticScroll, 260L)
                        }
                    }
                }

                if (requestedCat == null) {
                    val initialCategory = when {
                        repository.getRecentEmojis().isNotEmpty() -> EmojiCategoryId.RECENT
                        else -> EmojiCategoryId.SMILEYS_EMOTION
                    }
                    tAdapter.setSelectedCategory(initialCategory)
                }
            }
        }

        btnAllTones.setOnClickListener {
            showAllSkinTones = !showAllSkinTones
            styleTonesButton(btnAllTones, currentPalette ?: palette, density)
            activeDataset?.let { renderDataset(it, searchInput.text?.toString().orEmpty()) }
        }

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
            val showing = searchRow.visibility == View.VISIBLE
            if (showing) {
                searchInput.setText("")
                searchRow.visibility = View.GONE
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
            } else {
                searchRow.visibility = View.VISIBLE
                searchInput.requestFocus()
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
            }
        }
        btnBackspace.setOnClickListener { onBackspace?.invoke() }
        btnKeyboard.setOnClickListener {
            onSwitchToKeyboard?.invoke()
        }
        val closeAction = {
            if (isInline) {
                onCloseRequested?.invoke()
            } else {
                dismiss()
                onCloseRequested?.invoke()
            }
            Unit
        }
        btnCloseDown.setOnClickListener { closeAction() }
        btnClose.setOnClickListener { closeAction() }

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
                    val alive = dialog?.isShowing == true || inlineRoot != null
                    if (dataset != null && alive) {
                        activeDataset = dataset
                        renderDataset(dataset, searchInput.text?.toString().orEmpty())
                    } else if (dataset == null && alive) {
                        layoutEmpty.visibility = View.VISIBLE
                        textEmptyMessage.text = context.getString(R.string.emoji_picker_load_error)
                    }
                }
            }
        }
    }

    private fun tAdapterSafeSet(catId: EmojiCategoryId) {
        tabAdapter?.setSelectedCategory(catId)
    }

    private fun applyPaletteToViews(root: View, palette: PickerPalette, isInline: Boolean) {
        val density = context.resources.displayMetrics.density
        if (isInline) {
            root.setBackgroundColor(palette.surface)
        } else {
            root.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(
                    22f * density, 22f * density,
                    22f * density, 22f * density,
                    0f, 0f, 0f, 0f
                )
                setColor(palette.surface)
            }
        }
        dragHandleRef?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 99f * density
            setColor(ColorUtils.setAlphaComponent(palette.secondaryText, 95))
        }
        searchBoxRef?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f * density
            setColor(palette.surfaceVariant)
        }
        searchIconRef?.imageTintList = ColorStateList.valueOf(palette.secondaryText)
        searchInputRef?.setTextColor(palette.primaryText)
        searchInputRef?.setHintTextColor(palette.secondaryText)
        btnClearSearchRef?.imageTintList = ColorStateList.valueOf(palette.secondaryText)
        dividerTabsRef?.setBackgroundColor(palette.divider)
        dividerBottomRef?.setBackgroundColor(palette.divider)
        btnBottomSearchRef?.imageTintList = ColorStateList.valueOf(palette.secondaryText)
        btnCloseDownRef?.imageTintList = ColorStateList.valueOf(palette.secondaryText)
        btnKeyboardRef?.imageTintList = ColorStateList.valueOf(palette.secondaryText)
        textEmptyMessageRef?.setTextColor(palette.secondaryText)
        btnBackspaceRef?.imageTintList = ColorStateList.valueOf(palette.secondaryText)
        btnCloseRef?.imageTintList = ColorStateList.valueOf(palette.secondaryText)
        btnAllTonesRef?.let { styleTonesButton(it, palette, density) }
    }

    private fun styleTonesButton(btn: TextView, palette: PickerPalette, density: Float) {
        btn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f * density
            setColor(if (showAllSkinTones) palette.accentSoft else palette.surfaceVariant)
            if (showAllSkinTones) {
                setStroke((1f * density).toInt().coerceAtLeast(1), palette.accent)
            }
        }
        btn.setTextColor(if (showAllSkinTones) palette.accent else palette.secondaryText)
        btn.isSelected = showAllSkinTones
    }

    /**
     * Builds the ordered list of RecyclerView items for Recent + all 10 Unicode 18.0 categories.
     * Passing [includeHeaders] = false produces the flat, minimal emoji grid without text headers.
     */
    internal fun buildFullCatalogItems(
        dataset: EmojiDataset,
        includeSkinToneVariants: Boolean,
        includeHeaders: Boolean = true
    ): Pair<List<EmojiPickerItem>, LinkedHashMap<EmojiCategoryId, Int>> {
        val items = ArrayList<EmojiPickerItem>(if (includeSkinToneVariants) 4200 else 2200)
        val anchors = LinkedHashMap<EmojiCategoryId, Int>()
        val canonicalSelected = selectedReactionEmoji?.let { repository.canonicalize(it, dataset) }

        val recentEmojis = repository.getRecentEmojis()
            .mapNotNull { dataset.entryByEmoji[repository.canonicalize(it, dataset)] }
        if (recentEmojis.isNotEmpty()) {
            anchors[EmojiCategoryId.RECENT] = items.size
            if (includeHeaders) {
                items.add(EmojiPickerItem.CategoryHeader(EmojiCategoryId.RECENT, context.getString(R.string.emoji_cat_recent)))
            }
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

        dataset.categories.forEach { category: EmojiCategory ->
            anchors[category.id] = items.size
            if (includeHeaders) {
                items.add(EmojiPickerItem.CategoryHeader(category.id, category.displayTitle))
            }
            category.subcategories.forEach { sub ->
                val list = if (includeSkinToneVariants) sub.entries else sub.baseEntries
                if (list.isEmpty()) return@forEach
                if (includeHeaders && category.subcategories.size > 1) {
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
                if (outValue.resourceId != 0) setBackgroundResource(outValue.resourceId)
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

    private fun cleanupBindings() {
        dismissSkinTonePopup()
        searchJob?.cancel()
        loadJob?.cancel()
        renderJob?.cancel()
        pendingTabScrollCategory = null
        tabAdapter = null
        gridAdapter = null
        gridLayoutManager = null
        dragHandleRef = null
        searchRowRef = null
        searchBoxRef = null
        searchIconRef = null
        searchInputRef = null
        btnClearSearchRef = null
        btnAllTonesRef = null
        dividerTabsRef = null
        dividerBottomRef = null
        btnBottomSearchRef = null
        btnCloseDownRef = null
        btnKeyboardRef = null
        textEmptyMessageRef = null
        btnBackspaceRef = null
        btnCloseRef = null
        currentPalette = null
    }

    fun dismiss() {
        cleanupBindings()
        inlineContainer?.removeAllViews()
        inlineContainer = null
        inlineRoot = null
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

    private fun resolvePalette(resolved: ResolvedTheme?): PickerPalette {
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
