package com.msi.openchat.feature.settings

import android.content.DialogInterface
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.widget.TooltipCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.ActivityCustomizeThemeBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.SystemBarsThemeAdapter
import com.msi.openchat.core.theme.ThemeCategory
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.theme.ThemeDomain
import com.msi.openchat.core.theme.ThemedActivity
import com.msi.openchat.core.ui.AppBackgroundConfig
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.core.ui.AppBlurHelper
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Full-screen edge-to-edge Dynamic Theme & Appearance Customization Studio.
 * Provides live Home and Chat+Bubble previews, per-token HEX/RGB color picking with contrast
 * checks, wallpaper pickers, bubble shape/spacing sliders, component overrides, and Reset/Apply flows.
 */
class CustomizeThemeActivity : ThemedActivity() {

    private lateinit var binding: ActivityCustomizeThemeBinding
    private val viewModel: CustomizeThemeViewModel by viewModels()
    private lateinit var sectionBuilder: ThemeSectionBuilder

    private var lastStructureKey: SectionStructureKey? = null
    private var sectionEpoch: Int = 0
    private var pendingWallpaperTargetIsGlobal: Boolean = true

    override val themeDomains: Set<ThemeDomain> = ThemeDomain.values().toSet()

    private val editWallpaperLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val data = result.data
        val savedPath = data?.getStringExtra(WallpaperEditorActivity.EXTRA_SAVED_IMAGE_PATH)
        val isGlobal = data?.getBooleanExtra(
            WallpaperEditorActivity.EXTRA_IS_GLOBAL,
            pendingWallpaperTargetIsGlobal
        ) ?: pendingWallpaperTargetIsGlobal
        if (!savedPath.isNullOrBlank()) {
            if (isGlobal) {
                viewModel.setGlobalWallpaperOption(AppBackgroundConfig.TYPE_IMAGE, savedPath)
            } else {
                viewModel.setChatWallpaperOption(AppBackgroundConfig.TYPE_IMAGE, savedPath)
            }
            sectionBuilder.updateSection(viewModel.draftConfig.value, viewModel.draftResolved.value)
        }
    }

    private val pickWallpaperLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        editWallpaperLauncher.launch(
            WallpaperEditorActivity.createIntent(
                context = this,
                imageUri = uri,
                isGlobal = pendingWallpaperTargetIsGlobal
            )
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        binding = ActivityCustomizeThemeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        sectionBuilder = ThemeSectionBuilder(
            context = this,
            viewModel = viewModel,
            onPickWallpaperImage = { isGlobal ->
                pendingWallpaperTargetIsGlobal = isGlobal
                pickWallpaperLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onRequestRebuild = {
                sectionEpoch++
                renderSectionIfNeeded(
                    viewModel.selectedCategory.value,
                    viewModel.draftConfig.value,
                    viewModel.draftResolved.value,
                    viewModel.selectedComponentId.value
                )
            }
        )

        binding.includePinnedBubblesPreview.root.tag = "inline_bubbles_live_preview"

        viewModel.refreshPreviewResolution(this)
        setupEdgeToEdgeInsets()
        setupToolbarAndActions()
        setupTabs()
        setupBackNavigation()
        observeViewModel()
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPreviewResolution(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        viewModel.refreshPreviewResolution(this)
    }

    private fun setupEdgeToEdgeInsets() {
        val basePagePadH = resources.getDimensionPixelSize(R.dimen.oc_page_padding_h)
        val basePinnedTop = binding.layoutPinnedBubblesPreviewContainer.paddingTop
        val basePinnedBottom = binding.layoutPinnedBubblesPreviewContainer.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.customizeThemeRoot) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars()
                    or WindowInsetsCompat.Type.displayCutout()
                    or WindowInsetsCompat.Type.ime()
            )
            binding.layoutCustomizeHeader.setPadding(bars.left, bars.top, bars.right, 0)
            binding.layoutPinnedBubblesPreviewContainer.setPadding(
                basePagePadH + bars.left,
                basePinnedTop,
                basePagePadH + bars.right,
                basePinnedBottom
            )
            binding.scrollThemeSections.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.customizeThemeRoot)
    }

    private fun setupToolbarAndActions() {
        binding.toolbarCustomizeTheme.setNavigationOnClickListener {
            handleCloseRequest()
        }

        TooltipCompat.setTooltipText(binding.btnResetAllTheme, getString(R.string.theme_reset_all))
        TooltipCompat.setTooltipText(binding.btnApplyTheme, getString(R.string.theme_apply_button))

        binding.btnResetSectionTheme.setOnClickListener {
            val category = viewModel.selectedCategory.value
            showCompactConfirmDialog(
                title = getString(R.string.theme_reset_section_title, getString(category.titleRes)),
                message = getString(R.string.theme_reset_section_message),
                positiveLabel = getString(R.string.settings_bubble_reset),
                positiveIsDestructive = true,
                onPositive = {
                    viewModel.resetCurrentSection()
                }
            )
        }

        binding.btnResetAllTheme.setOnClickListener {
            showCompactConfirmDialog(
                title = getString(R.string.theme_reset_all_title),
                message = getString(R.string.theme_reset_all_message),
                positiveLabel = getString(R.string.theme_reset_all),
                positiveIsDestructive = true,
                onPositive = {
                    viewModel.resetAll()
                    com.msi.openchat.core.motion.AppMotion.animateThemeCrossfade(this)
                    Toast.makeText(this, getString(R.string.settings_app_background_reset_toast), Toast.LENGTH_SHORT).show()
                }
            )
        }

        binding.btnApplyTheme.setOnClickListener {
            viewModel.applyTheme()
            com.msi.openchat.core.motion.AppMotion.animateThemeCrossfade(this)
            Toast.makeText(this, getString(R.string.theme_applied_toast), Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupTabs() {
        binding.tabLayoutThemeCategories.isInlineLabel = true
        binding.tabLayoutThemeCategories.setSelectedTabIndicator(null as android.graphics.drawable.Drawable?)
        ThemeCategory.values().forEach { cat ->
            val label = getString(cat.titleRes)
            val tab = binding.tabLayoutThemeCategories.newTab()
                .setIcon(cat.iconRes)
                .setText(label)
                .setContentDescription(label)
                .setTag(cat)
            binding.tabLayoutThemeCategories.addTab(tab)
            TooltipCompat.setTooltipText(tab.view, label)
        }
        styleCategoryTabs(viewModel.draftResolved.value)
        binding.tabLayoutThemeCategories.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                val category = tab.tag as? ThemeCategory ?: return
                viewModel.selectCategory(category)
                styleCategoryTabs(viewModel.draftResolved.value)
                binding.scrollThemeSections.smoothScrollTo(0, 0)
            }
            override fun onTabUnselected(tab: TabLayout.Tab) {
                styleCategoryTabs(viewModel.draftResolved.value)
            }
            override fun onTabReselected(tab: TabLayout.Tab) {
                styleCategoryTabs(viewModel.draftResolved.value)
            }
        })
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleCloseRequest()
            }
        })
    }

    private fun handleCloseRequest() {
        if (!viewModel.hasUnsavedChanges.value) {
            finish()
            return
        }
        showCompactConfirmDialog(
            title = getString(R.string.theme_unsaved_title),
            message = getString(R.string.theme_unsaved_message),
            positiveLabel = getString(R.string.theme_unsaved_apply),
            positiveIsDestructive = false,
            onPositive = {
                viewModel.applyTheme()
                Toast.makeText(this, getString(R.string.theme_applied_toast), Toast.LENGTH_SHORT).show()
                finish()
            },
            neutralLabel = getString(R.string.theme_unsaved_discard),
            onNeutral = {
                viewModel.discardChanges()
                finish()
            }
        )
    }

    private fun showCompactConfirmDialog(
        title: String,
        message: String,
        positiveLabel: String,
        positiveIsDestructive: Boolean,
        onPositive: () -> Unit,
        neutralLabel: String? = null,
        onNeutral: (() -> Unit)? = null
    ) {
        val resolved = viewModel.draftResolved.value
        val g = resolved.global
        val dialogTheme = resolved.component(ThemeConfig.COMPONENT_DIALOG)
        val density = resources.displayMetrics.density

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton(getString(R.string.common_cancel), null)
            .setPositiveButton(positiveLabel) { _, _ -> onPositive() }
        if (neutralLabel != null && onNeutral != null) {
            builder.setNeutralButton(neutralLabel) { _, _ -> onNeutral() }
        }
        val dialog = builder.create()
        dialog.window?.attributes?.windowAnimations = R.style.Style_OpenChat_DialogAnimations
        dialog.show()
        val glassDialogFill = GlassEffectStyler.computeGlassSurfaceColor(dialogTheme.backgroundColor, resolved, isDialog = true)
        val glassDialogBorder = GlassEffectStyler.computeGlassBorderColor(dialogTheme.borderColor, resolved)
        dialog.window?.let { w ->
            w.setBackgroundDrawable(GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dialogTheme.cornerRadiusDp.coerceIn(18f, 28f) * density
                setColor(glassDialogFill)
                setStroke((1f * density).toInt().coerceAtLeast(1), glassDialogBorder)
            })
            AppBlurHelper.applyDialogWindowBlur(w, resolved.glass.dialogBlurPx)
            w.setDimAmount(if (resolved.isDark) 0.56f else 0.36f)
        }
        dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(dialogTheme.textColor)
        }
        dialog.findViewById<TextView>(android.R.id.message)?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(dialogTheme.secondaryTextColor)
        }
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(if (positiveIsDestructive) g.error else g.primary)
        }
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(dialogTheme.secondaryTextColor)
        }
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(g.error)
        }
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(
                        viewModel.draftConfig,
                        viewModel.draftResolved,
                        viewModel.selectedCategory,
                        viewModel.previewMode,
                        viewModel.selectedComponentId
                    ) { cfg, res, cat, preview, compId ->
                        StudioRenderSnapshot(cfg, res, cat, preview, compId)
                    }.collect { snap ->
                        applyStudioChrome(snap.resolved)
                        binding.textThemeSectionHeading.text = getString(snap.category.titleRes)
                        renderSectionIfNeeded(snap.category, snap.config, snap.resolved, snap.componentId)
                        renderPinnedBubblesPreview(snap.category, snap.config, snap.resolved)
                        renderToolbarStatus(snap.config, snap.resolved, viewModel.hasUnsavedChanges.value)
                    }
                }
                launch {
                    viewModel.hasUnsavedChanges.collect { hasUnsaved ->
                        renderToolbarStatus(viewModel.draftConfig.value, viewModel.draftResolved.value, hasUnsaved)
                    }
                }
            }
        }
    }

    override fun onThemeChanged(resolvedTheme: ResolvedTheme, changedDomains: Set<ThemeDomain>) {
        viewModel.refreshPreviewResolution(this)
    }

    private fun applyStudioChrome(resolved: ResolvedTheme) {
        val g = resolved.global
        val density = resources.displayMetrics.density
        val strokePx = (1f * density).toInt().coerceAtLeast(1)
        val wpCfg = g.wallpaper.toAppBackgroundConfig()
        val hasWallpaper = wpCfg.isCustom
        val barAlpha = AppBackgroundManager.computeBarAlpha(wpCfg)
        val barBg = when {
            hasWallpaper && resolved.glass.enabled -> GlassEffectStyler.computeGlassPanelColor(
                ColorUtils.setAlphaComponent(g.surface, barAlpha),
                resolved
            )
            hasWallpaper -> ColorUtils.setAlphaComponent(g.surface, barAlpha)
            else -> g.surface
        }

        SystemBarsThemeAdapter.apply(
            activity = this,
            rootView = binding.customizeThemeRoot,
            statusBarColor = barBg,
            navigationBarColor = if (hasWallpaper) barBg else g.background,
            transparentSystemBars = hasWallpaper
        )
        if (hasWallpaper) {
            window.decorView.setBackgroundColor(g.background)
        } else {
            binding.customizeThemeRoot.setBackgroundColor(g.background)
        }
        AppBackgroundManager.applyBackground(
            imageView = binding.imgCustomizeThemeBackground,
            scrimView = binding.viewCustomizeThemeBackgroundScrim,
            config = wpCfg,
            isDark = resolved.isDark,
            forHome = false,
            blurRadiusDp = resolved.glass.wallpaperBlurDp
        )
        binding.scrollThemeSections.setBackgroundColor(
            if (hasWallpaper) android.graphics.Color.TRANSPARENT else g.background
        )
        binding.layoutPinnedBubblesPreviewContainer.setBackgroundColor(
            if (hasWallpaper) android.graphics.Color.TRANSPARENT else g.background
        )
        binding.textPinnedBubblesPreviewTitle.setTextColor(g.secondaryText)
        AppBlurHelper.applyChromeBarBlur(
            barView = binding.layoutCustomizeHeader,
            hostWindow = window,
            resolved = resolved,
            baseColor = g.surface,
            isBottomBar = false,
            backgroundImageView = binding.imgCustomizeThemeBackground,
            backgroundScrimView = binding.viewCustomizeThemeBackgroundScrim
        )
        binding.toolbarCustomizeTheme.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        binding.toolbarCustomizeTheme.setNavigationIconTint(g.primaryText)
        binding.viewCustomizeToolbarDivider.setBackgroundColor(g.divider)
        binding.textCustomizeToolbarTitle.setTextColor(g.primaryText)

        // Adaptive Reset All button tint & border across Light / Dark / System / AMOLED
        val resetBgAlpha = when {
            resolved.isAmoled -> 40
            resolved.isDark -> 34
            else -> 20
        }
        val resetStrokeAlpha = when {
            resolved.isAmoled -> 115
            resolved.isDark -> 76
            else -> 52
        }
        binding.btnResetAllTheme.backgroundTintList = ColorStateList.valueOf(
            ColorUtils.setAlphaComponent(g.error, resetBgAlpha)
        )
        binding.btnResetAllTheme.strokeColor = ColorStateList.valueOf(
            ColorUtils.setAlphaComponent(g.error, resetStrokeAlpha)
        )
        binding.btnResetAllTheme.strokeWidth = strokePx
        binding.btnResetAllTheme.setTextColor(g.error)
        binding.btnResetAllTheme.iconTint = ColorStateList.valueOf(g.error)
        binding.btnResetAllTheme.rippleColor = ColorStateList.valueOf(
            ColorUtils.setAlphaComponent(g.error, 48)
        )

        styleCategoryTabs(resolved)
        binding.viewCustomizeTabDivider.setBackgroundColor(g.divider)

        binding.textThemeSectionHeading.setTextColor(g.primaryText)
        binding.btnResetSectionTheme.setTextColor(g.primary)
    }

    private fun renderPinnedBubblesPreview(
        category: ThemeCategory,
        config: ThemeConfig,
        resolved: ResolvedTheme
    ) {
        if (category != ThemeCategory.BUBBLES) {
            binding.layoutPinnedBubblesPreviewContainer.visibility = View.GONE
            return
        }
        binding.layoutPinnedBubblesPreviewContainer.visibility = View.VISIBLE
        val comp = resolved.component(ThemeConfig.COMPONENT_CARD)
        val hasCustomCardRadius = config.componentOverrides[ThemeConfig.COMPONENT_CARD]?.cornerRadiusDp != null
        val stageRadiusDp = if (hasCustomCardRadius) comp.cornerRadiusDp.coerceIn(8f, 28f) else 18f
        ThemePreviewRenderer.render(
            binding = binding.includePinnedBubblesPreview,
            resolved = resolved,
            previewMode = PreviewMode.CHAT_BUBBLES
        )
        ThemePreviewRenderer.applyStageOutline(
            stageView = binding.includePinnedBubblesPreview.cardPreviewStage,
            resolved = resolved,
            stageRadiusDp = stageRadiusDp
        )
    }

    private fun styleCategoryTabs(resolved: ResolvedTheme) {
        val g = resolved.global
        val wpCfg = g.wallpaper.toAppBackgroundConfig()
        val barBg = if (wpCfg.isCustom) {
            ColorUtils.setAlphaComponent(g.surface, AppBackgroundManager.computeBarAlpha(wpCfg))
        } else {
            g.surface
        }
        val tabLayout = binding.tabLayoutThemeCategories
        val density = resources.displayMetrics.density
        val pillRadius = 999f * density
        val strokePx = (1f * density).toInt().coerceAtLeast(1)
        val padH = (11f * density).toInt()
        val padV = (4f * density).toInt()
        val gapEnd = (6f * density).toInt()
        val minPillHeight = (30f * density).toInt()
        val iconPx = (14.5f * density).toInt()
        val iconGapPx = (5f * density).toInt()

        AppBlurHelper.applyChromeBarBlur(
            barView = tabLayout,
            hostWindow = window,
            resolved = resolved,
            baseColor = g.surface,
            isBottomBar = false,
            backgroundImageView = binding.imgCustomizeThemeBackground,
            backgroundScrimView = binding.viewCustomizeThemeBackgroundScrim
        )
        tabLayout.setSelectedTabIndicator(null as android.graphics.drawable.Drawable?)
        tabLayout.setTabTextColors(g.secondaryText, g.onPrimary)
        tabLayout.tabIconTint = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(g.onPrimary, g.secondaryText)
        )

        val selectedIndex = tabLayout.selectedTabPosition
        for (i in 0 until tabLayout.tabCount) {
            val tab = tabLayout.getTabAt(i) ?: continue
            val tabView = tab.view
            val isSelected = i == selectedIndex || tab.isSelected
            tabView.minimumWidth = 0
            tabView.minimumHeight = minPillHeight
            tabView.setPadding(padH, padV, padH, padV)
            compactTabViewChildren(tabView, iconPx, iconGapPx)

            val lp = tabView.layoutParams as? ViewGroup.MarginLayoutParams
            if (lp != null) {
                val targetEnd = if (i < tabLayout.tabCount - 1) gapEnd else 0
                if (lp.marginEnd != targetEnd) {
                    lp.marginEnd = targetEnd
                    tabView.layoutParams = lp
                }
            }

            val pillDrawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = pillRadius
                if (isSelected) {
                    setColor(g.primary)
                } else {
                    setColor(ColorUtils.setAlphaComponent(g.surfaceVariant, 200))
                    setStroke(strokePx, ColorUtils.setAlphaComponent(g.divider, 145))
                }
            }
            val maskDrawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = pillRadius
                setColor(android.graphics.Color.WHITE)
            }
            val rippleColor = ColorStateList.valueOf(
                ColorUtils.setAlphaComponent(if (isSelected) g.onPrimary else g.primary, 38)
            )
            tabView.background = RippleDrawable(rippleColor, pillDrawable, maskDrawable)
        }
    }

    private fun compactTabViewChildren(tabView: ViewGroup, iconPx: Int, iconGapPx: Int) {
        for (i in 0 until tabView.childCount) {
            val child = tabView.getChildAt(i)
            when (child) {
                is android.widget.ImageView -> {
                    val lp = child.layoutParams as? ViewGroup.MarginLayoutParams
                    if (lp != null && (lp.width != iconPx || lp.height != iconPx || lp.marginEnd != iconGapPx)) {
                        lp.width = iconPx
                        lp.height = iconPx
                        lp.topMargin = 0
                        lp.bottomMargin = 0
                        lp.marginEnd = iconGapPx
                        child.layoutParams = lp
                    }
                    child.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                }
                is TextView -> {
                    child.includeFontPadding = false
                    child.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    child.compoundDrawablePadding = iconGapPx
                }
                is ViewGroup -> compactTabViewChildren(child, iconPx, iconGapPx)
            }
        }
    }

    private fun renderSectionIfNeeded(
        category: ThemeCategory,
        config: ThemeConfig,
        resolved: ResolvedTheme,
        componentId: String
    ) {
        val key = SectionStructureKey(
            category = category,
            componentId = if (category == ThemeCategory.COMPONENTS) componentId else "",
            showIndependentChatWallpaper = category == ThemeCategory.CHAT_BAR && !config.chat.inheritGlobalBackground,
            epoch = sectionEpoch
        )
        if (lastStructureKey == key) {
            sectionBuilder.updateSection(config, resolved)
            return
        }
        lastStructureKey = key
        sectionBuilder.buildSection(
            container = binding.layoutThemeSectionContent,
            category = category,
            config = config,
            resolved = resolved,
            selectedComponentId = componentId
        )
    }

    private fun renderToolbarStatus(config: ThemeConfig, resolved: ResolvedTheme, hasUnsaved: Boolean) {
        val g = resolved.global
        val primaryBtn = resolved.component(ThemeConfig.COMPONENT_BUTTON_PRIMARY)
        val count = config.countCustomOverrides()
        val density = resources.displayMetrics.density
        val strokePx = (1f * density).toInt().coerceAtLeast(1)

        binding.textCustomizeStatus.text = when {
            hasUnsaved -> getString(R.string.theme_status_unsaved, count)
            count > 0 -> getString(R.string.theme_status_custom_count, count)
            else -> getString(R.string.theme_status_saved)
        }
        binding.textCustomizeStatus.setTextColor(if (hasUnsaved) g.primary else g.secondaryText)

        // Adaptive Save / Apply button styling for Light, Dark, System Default, and AMOLED
        if (hasUnsaved) {
            binding.btnApplyTheme.backgroundTintList = ColorStateList.valueOf(primaryBtn.backgroundColor)
            binding.btnApplyTheme.iconTint = ColorStateList.valueOf(primaryBtn.iconColor)
            binding.btnApplyTheme.setTextColor(primaryBtn.textColor)
            binding.btnApplyTheme.strokeWidth = 0
            binding.btnApplyTheme.strokeColor = ColorStateList.valueOf(primaryBtn.backgroundColor)
            binding.btnApplyTheme.rippleColor = ColorStateList.valueOf(
                ColorUtils.setAlphaComponent(primaryBtn.iconColor, 48)
            )
        } else {
            val savedBg = if (resolved.isAmoled) {
                g.surfaceVariant
            } else {
                ColorUtils.setAlphaComponent(g.primary, if (resolved.isDark) 36 else 22)
            }
            val savedStroke = if (resolved.isAmoled) {
                g.divider
            } else {
                ColorUtils.setAlphaComponent(g.primary, if (resolved.isDark) 84 else 58)
            }
            binding.btnApplyTheme.backgroundTintList = ColorStateList.valueOf(savedBg)
            binding.btnApplyTheme.iconTint = ColorStateList.valueOf(g.primary)
            binding.btnApplyTheme.setTextColor(g.primary)
            binding.btnApplyTheme.strokeWidth = strokePx
            binding.btnApplyTheme.strokeColor = ColorStateList.valueOf(savedStroke)
            binding.btnApplyTheme.rippleColor = ColorStateList.valueOf(
                ColorUtils.setAlphaComponent(g.primary, 48)
            )
        }
        binding.btnApplyTheme.isEnabled = true
    }

    private data class SectionStructureKey(
        val category: ThemeCategory,
        val componentId: String,
        val showIndependentChatWallpaper: Boolean,
        val epoch: Int
    )

    private data class StudioRenderSnapshot(
        val config: ThemeConfig,
        val resolved: ResolvedTheme,
        val category: ThemeCategory,
        val previewMode: PreviewMode,
        val componentId: String
    )
}
