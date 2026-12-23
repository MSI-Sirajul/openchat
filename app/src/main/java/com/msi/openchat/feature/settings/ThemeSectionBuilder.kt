package com.msi.openchat.feature.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.transition.AutoTransition
import android.transition.TransitionManager
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.appcompat.widget.TooltipCompat
import androidx.core.graphics.ColorUtils
import coil.load
import com.example.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.msi.openchat.core.security.SessionManager
import android.content.Intent
import com.msi.openchat.core.theme.AiStudioThemeTokens
import com.msi.openchat.core.theme.AppThemeMode
import com.msi.openchat.core.theme.BubbleCornerStyle
import com.msi.openchat.core.theme.BubbleThemeTokens
import com.msi.openchat.core.theme.ComponentThemeOverride
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.GlobalThemeTokens
import com.msi.openchat.core.theme.ProfileThemeTokens
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeCategory
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.theme.ThemeRegistry
import com.msi.openchat.core.theme.ThemeResolver
import com.msi.openchat.core.theme.ThemeTokenDescriptor
import com.msi.openchat.core.theme.WallpaperConfig
import com.msi.openchat.core.ui.AppBackgroundConfig
import com.msi.openchat.core.ui.AppBackgroundManager
import kotlin.math.abs
import kotlin.math.round

class ThemeSectionBuilder(
    private val context: Context,
    private val viewModel: CustomizeThemeViewModel,
    private val onPickWallpaperImage: (isGlobal: Boolean) -> Unit,
    private val onRequestRebuild: () -> Unit
) {
    private val density = context.resources.displayMetrics.density
    private val updaters = mutableListOf<(ThemeConfig, ResolvedTheme) -> Unit>()

    fun buildSection(
        container: LinearLayout,
        category: ThemeCategory,
        config: ThemeConfig,
        resolved: ResolvedTheme,
        selectedComponentId: String
    ) {
        updaters.clear()
        container.removeAllViews()
        when (category) {
            ThemeCategory.HOME -> buildHomeTabSection(container, config, resolved)
            ThemeCategory.TITLE_BAR -> buildTitleBarSection(container, config, resolved)
            ThemeCategory.BOTTOM_NAV -> buildBottomNavSection(container, config, resolved)
            ThemeCategory.CHAT_BAR -> buildChatBarSection(container, config, resolved)
            ThemeCategory.BUBBLES -> buildBubblesSection(container, config, resolved)
            ThemeCategory.COMPOSER -> buildComposerSection(container, config, resolved)
            ThemeCategory.PROFILE -> buildProfileSection(container, config, resolved)
            ThemeCategory.AI_STUDIO -> buildAiStudioSection(container, config, resolved)
            ThemeCategory.COMPONENTS -> buildComponentsSection(container, config, resolved, selectedComponentId)
        }
        updateSection(config, resolved)
    }

    fun updateSection(config: ThemeConfig, resolved: ResolvedTheme) {
        updaters.forEach { updater -> updater(config, resolved) }
    }

    private fun buildHomeTabSection(container: LinearLayout, config: ThemeConfig, resolved: ResolvedTheme) {
        // Inline heading row with subtle active-mode badge
        val modeHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(3), dp(5), dp(3), dp(3))
        }
        val modeHeadingTv = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = context.getString(R.string.theme_section_mode_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.03f
        }
        val activeModeBadge = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(7), dp(2), dp(7), dp(2))
        }
        modeHeaderRow.addView(modeHeadingTv)
        modeHeaderRow.addView(activeModeBadge)
        container.addView(modeHeaderRow)

        val modeCard = styledCard()
        val inner = verticalColumn()

        // Compact Material 3 Pill-Shaped Segmented Control (System / Light / Dark)
        val modes = AppThemeMode.values()
        val trackPaddingPx = dp(4)
        val pillTrack = FrameLayout(context).apply {
            tag = "container_theme_mode_pill"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(2)
            }
            setPadding(trackPaddingPx, trackPaddingPx, trackPaddingPx, trackPaddingPx)
            clipChildren = true
            clipToPadding = true
        }
        val activeIndicatorBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(999f)
        }
        val activeIndicator = View(context).apply {
            tag = "indicator_theme_mode_pill"
            layoutParams = FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT)
            background = activeIndicatorBg
            elevation = 0f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            elevation = dpF(2.5f)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val modeCards = mutableListOf<ModeTileHolder>()
        modes.forEachIndexed { index, mode ->
            val iconRes = when (mode) {
                AppThemeMode.SYSTEM -> R.drawable.ic_theme_system_24
                AppThemeMode.LIGHT -> R.drawable.ic_theme_light_24
                AppThemeMode.DARK -> R.drawable.ic_theme_dark_24
            }
            val tileLabel = when (mode) {
                AppThemeMode.SYSTEM -> context.getString(R.string.theme_mode_system_short)
                AppThemeMode.LIGHT -> context.getString(R.string.theme_mode_light_short)
                AppThemeMode.DARK -> context.getString(R.string.theme_mode_dark_short)
            }
            val a11yLabel = context.getString(mode.displayNameRes)
            val card = MaterialCardView(context).apply {
                tag = "btn_theme_mode_${mode.storageKey}"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                radius = dpF(999f)
                cardElevation = 0f
                strokeWidth = 0
                setCardBackgroundColor(Color.TRANSPARENT)
                isClickable = true
                isFocusable = true
                contentDescription = a11yLabel
                setOnClickListener {
                    viewModel.setThemeMode(mode)
                    com.msi.openchat.core.motion.AppMotion.animateThemeCrossfade(context as? android.app.Activity)
                }
            }
            val tileBody = LinearLayout(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(8), 0, dp(8), 0)
            }
            val iconIv = ImageView(context).apply {
                tag = "icon_theme_mode_${mode.storageKey}"
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                    marginEnd = dp(5)
                }
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val labelTv = TextView(context).apply {
                tag = "label_theme_mode_${mode.storageKey}"
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                text = tileLabel
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                includeFontPadding = false
            }
            tileBody.addView(iconIv)
            tileBody.addView(labelTv)
            card.addView(tileBody)
            TooltipCompat.setTooltipText(card, a11yLabel)
            modeCards.add(ModeTileHolder(mode, card, iconIv, labelTv))
            modeRow.addView(card)
        }
        pillTrack.addView(activeIndicator)
        pillTrack.addView(modeRow)
        inner.addView(pillTrack)

        var lastSelectedIndex = -1
        fun positionModeIndicator(selectedIndex: Int, animate: Boolean) {
            val innerW = (pillTrack.width - pillTrack.paddingStart - pillTrack.paddingEnd)
            if (innerW <= 0 || modes.isEmpty()) return
            val segW = innerW / modes.size
            val lp = activeIndicator.layoutParams
            if (lp.width != segW) {
                lp.width = segW
                activeIndicator.layoutParams = lp
            }
            val targetX = (selectedIndex * segW).toFloat()
            activeIndicator.animate().cancel()
            if (animate && pillTrack.isLaidOut) {
                activeIndicator.animate()
                    .translationX(targetX)
                    .setDuration(220L)
                    .setInterpolator(androidx.interpolator.view.animation.FastOutSlowInInterpolator())
                    .start()
            } else {
                activeIndicator.translationX = targetX
            }
        }
        pillTrack.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val currentIdx = lastSelectedIndex.takeIf { it in modes.indices } ?: 0
            positionModeIndicator(currentIdx, animate = false)
        }

        // Conditional Pure Black (AMOLED) Dropdown Checkbox Row
        var isSyncingAmoled = false
        val amoledDropdownContainer = LinearLayout(context).apply {
            tag = "container_amoled_dropdown"
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val amoledDivider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1).coerceAtLeast(1)
            ).apply {
                topMargin = dp(10)
                bottomMargin = dp(8)
            }
        }
        val amoledSubRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPadding(dp(8), dp(6), dp(10), dp(6))
        }
        val amoledCheckBox = MaterialCheckBox(context).apply {
            tag = "checkbox_amoled_pure_black"
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                marginEnd = dp(6)
            }
            minWidth = 0
            minHeight = 0
            scaleX = 0.9f
            scaleY = 0.9f
            contentDescription = context.getString(R.string.theme_amoled_title)
            setOnCheckedChangeListener { _, isChecked ->
                if (!isSyncingAmoled) {
                    viewModel.setAmoledPureBlack(isChecked)
                    com.msi.openchat.core.motion.AppMotion.animateThemeCrossfade(context as? android.app.Activity)
                }
            }
        }
        val amoledTextCol = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            orientation = LinearLayout.VERTICAL
        }
        val amoledTitleTv = TextView(context).apply {
            text = context.getString(R.string.theme_amoled_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
        }
        val amoledSubTv = TextView(context).apply {
            text = context.getString(R.string.theme_amoled_desc)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        amoledTextCol.addView(amoledTitleTv)
        amoledTextCol.addView(amoledSubTv)
        amoledSubRow.addView(amoledCheckBox)
        amoledSubRow.addView(amoledTextCol)
        amoledSubRow.setOnClickListener {
            if (amoledCheckBox.isEnabled) {
                amoledCheckBox.performClick()
            }
        }
        amoledDropdownContainer.addView(amoledDivider)
        amoledDropdownContainer.addView(amoledSubRow)
        inner.addView(amoledDropdownContainer)

        updaters.add { cfg, res ->
            val g = res.global
            modeHeadingTv.setTextColor(g.secondaryText)
            activeModeBadge.text = when (cfg.mode) {
                AppThemeMode.SYSTEM -> context.getString(
                    if (res.isDark) R.string.theme_mode_system_dark else R.string.theme_mode_system_light
                )
                AppThemeMode.LIGHT, AppThemeMode.DARK -> context.getString(cfg.mode.displayNameRes)
            }
            activeModeBadge.setTextColor(g.primary)
            activeModeBadge.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(999f)
                setColor(ColorUtils.setAlphaComponent(g.primary, 24))
            }

            pillTrack.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(999f)
                setColor(g.surfaceVariant)
                setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(g.divider, 160))
            }
            activeIndicatorBg.setColor(g.primary)

            val selectedIndex = modes.indexOf(cfg.mode).coerceAtLeast(0)
            val shouldAnimateIndicator = lastSelectedIndex != -1 && lastSelectedIndex != selectedIndex
            positionModeIndicator(selectedIndex, animate = shouldAnimateIndicator)
            lastSelectedIndex = selectedIndex

            modeCards.forEach { holder ->
                val selected = cfg.mode == holder.mode
                val wasSelected = holder.card.isSelected
                holder.card.isSelected = selected
                holder.card.setCardBackgroundColor(Color.TRANSPARENT)
                holder.card.strokeWidth = 0
                holder.card.rippleColor = ColorStateList.valueOf(
                    ColorUtils.setAlphaComponent(if (selected) g.onPrimary else g.primary, 36)
                )
                holder.iconIv.imageTintList = ColorStateList.valueOf(
                    if (selected) g.onPrimary else g.secondaryText
                )
                holder.labelTv.setTextColor(
                    if (selected) g.onPrimary else g.primaryText
                )
                if (selected && !wasSelected && pillTrack.isLaidOut) {
                    holder.iconIv.scaleX = 0.85f
                    holder.iconIv.scaleY = 0.85f
                    holder.iconIv.animate().scaleX(1f).scaleY(1f).setDuration(200L).start()
                }
            }

            val showAmoled = viewModel.isAmoledOptionAvailable(cfg, res)
            val targetVis = if (showAmoled) View.VISIBLE else View.GONE
            if (amoledDropdownContainer.visibility != targetVis) {
                if (modeCard.isLaidOut) {
                    TransitionManager.beginDelayedTransition(
                        modeCard,
                        AutoTransition().apply { duration = 150L }
                    )
                }
                amoledDropdownContainer.visibility = targetVis
            }

            amoledDivider.setBackgroundColor(ColorUtils.setAlphaComponent(g.divider, 150))
            amoledSubRow.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(14f)
                setColor(ColorUtils.setAlphaComponent(g.surfaceVariant, 155))
            }
            amoledTitleTv.setTextColor(g.primaryText)
            amoledSubTv.setTextColor(g.secondaryText)

            val states = arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf()
            )
            amoledCheckBox.buttonTintList = ColorStateList(states, intArrayOf(g.primary, g.secondaryText))

            val checked = showAmoled && cfg.global.amoledPureBlack
            isSyncingAmoled = true
            amoledCheckBox.isEnabled = showAmoled
            if (amoledCheckBox.isChecked != checked) {
                amoledCheckBox.isChecked = checked
            }
            isSyncingAmoled = false
        }

        modeCard.addView(inner)
        container.addView(modeCard)

        container.addView(sectionLabel(R.string.theme_section_global_wallpaper))
        container.addView(
            wallpaperCard(
                isGlobal = true,
                readWallpaper = { cfg -> cfg.global.wallpaper },
                onSelectPreset = { type, value -> viewModel.setGlobalWallpaperOption(type, value) },
                onOpacityChange = { viewModel.setGlobalWallpaperOpacity(it) },
                onApplyHomeToggle = { viewModel.setApplyWallpaperToHome(it) },
                onReset = { viewModel.resetGlobalWallpaper() }
            )
        )

        container.addView(sectionLabel(R.string.theme_section_glass_effect))
        container.addView(glassEffectCard())

        container.addView(sectionLabel(R.string.theme_section_global_colors))
        container.addView(
            tokenListCard(ThemeRegistry.tokensForCategory(ThemeCategory.HOME)) { token ->
                if (token.id == "home.searchBgColor") PreviewMode.HOME_TITLE_BAR else PreviewMode.HOME_SCREEN
            }
        )
    }

    private fun buildTitleBarSection(container: LinearLayout, config: ThemeConfig, resolved: ResolvedTheme) {
        container.addView(sectionLabel(R.string.theme_section_home_behavior))
        container.addView(styledCard().apply {
            val inner = verticalColumn()
            val til = TextInputLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                hint = context.getString(R.string.theme_home_subtitle_label)
                helperText = context.getString(R.string.theme_home_subtitle_hint)
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                setBoxCornerRadii(dpF(14f), dpF(14f), dpF(14f), dpF(14f))
            }
            var syncingText = false
            val et = TextInputEditText(til.context).apply {
                setText(config.home.toolbarSubtitleText.orEmpty())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(11), dp(9), dp(11), dp(9))
                maxLines = 1
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        if (!syncingText) {
                            viewModel.setHomeToolbarSubtitle(s?.toString().orEmpty())
                        }
                    }
                    override fun afterTextChanged(s: Editable?) {}
                })
            }
            til.addView(et)
            updaters.add { cfg, res ->
                val g = res.global
                til.boxStrokeColor = g.primary
                til.defaultHintTextColor = ColorStateList.valueOf(g.secondaryText)
                til.setHelperTextColor(ColorStateList.valueOf(g.secondaryText))
                et.setTextColor(g.primaryText)
                val target = cfg.home.toolbarSubtitleText.orEmpty()
                if (!et.hasFocus() && et.text?.toString().orEmpty() != target) {
                    syncingText = true
                    et.setText(target)
                    syncingText = false
                }
            }
            inner.addView(til)
            addView(inner)
        })

        val titleBarTokens = ThemeRegistry.tokensForCategory(ThemeCategory.TITLE_BAR)
        container.addView(sectionLabel(R.string.theme_section_home_toolbar))
        container.addView(
            tokenListCard(titleBarTokens.filter { it.id.startsWith("home.toolbar") }) {
                PreviewMode.HOME_TITLE_BAR
            }
        )

        container.addView(sectionLabel(R.string.theme_section_chat_toolbar))
        container.addView(
            tokenListCard(titleBarTokens.filter { it.id.startsWith("chat.toolbar") }) {
                PreviewMode.CHAT_TITLE_BAR
            }
        )
    }

    private fun buildBottomNavSection(container: LinearLayout, config: ThemeConfig, resolved: ResolvedTheme) {
        container.addView(sectionLabel(R.string.theme_section_home_behavior))
        container.addView(styledCard().apply {
            val inner = verticalColumn()
            inner.addView(
                switchRow(
                    title = { context.getString(R.string.settings_show_nav_labels_title) },
                    subtitle = { context.getString(R.string.settings_show_nav_labels_desc) },
                    iconRes = R.drawable.ic_theme_token_bottom_nav_24,
                    readChecked = { cfg -> cfg.home.showNavLabels },
                    readEnabled = { true },
                    onToggle = { enabled ->
                        viewModel.setShowNavLabels(enabled)
                    }
                )
            )
            addView(inner)
        })

        container.addView(sectionLabel(R.string.theme_section_home_nav))
        container.addView(
            tokenListCard(ThemeRegistry.tokensForCategory(ThemeCategory.BOTTOM_NAV)) {
                PreviewMode.HOME_BOTTOM_NAV
            }
        )
    }

    private fun buildChatBarSection(container: LinearLayout, config: ThemeConfig, resolved: ResolvedTheme) {
        container.addView(sectionLabel(R.string.theme_section_chat_wallpaper))
        container.addView(styledCard().apply {
            val inner = verticalColumn()
            inner.addView(
                switchRow(
                    title = { context.getString(R.string.theme_chat_inherit_bg_title) },
                    subtitle = { context.getString(R.string.theme_chat_inherit_bg_desc) },
                    iconRes = R.drawable.ic_wallpaper_24,
                    readChecked = { cfg -> cfg.chat.inheritGlobalBackground },
                    readEnabled = { true },
                    onToggle = { inherit ->
                        viewModel.setChatInheritGlobalBackground(inherit)
                    }
                )
            )
            addView(inner)
        })

        if (!config.chat.inheritGlobalBackground) {
            container.addView(
                wallpaperCard(
                    isGlobal = false,
                    readWallpaper = { cfg -> cfg.chat.chatWallpaper ?: WallpaperConfig(applyToHome = false) },
                    onSelectPreset = { type, value -> viewModel.setChatWallpaperOption(type, value) },
                    onOpacityChange = { viewModel.setChatWallpaperOpacity(it) },
                    onApplyHomeToggle = null,
                    onReset = { viewModel.resetChatWallpaper() }
                )
            )
        }

        val chatBarTokens = ThemeRegistry.tokensForCategory(ThemeCategory.CHAT_BAR)
        if (chatBarTokens.isNotEmpty()) {
            container.addView(sectionLabel(R.string.theme_token_chat_bg_color))
            container.addView(
                tokenListCard(chatBarTokens) {
                    PreviewMode.CHAT_TITLE_BAR
                }
            )
        }
    }

    private fun buildComposerSection(container: LinearLayout, config: ThemeConfig, resolved: ResolvedTheme) {
        container.addView(sectionLabel(R.string.theme_section_chat_composer))
        container.addView(
            tokenListCard(ThemeRegistry.tokensForCategory(ThemeCategory.COMPOSER)) {
                PreviewMode.CHAT_COMPOSER
            }
        )
    }

    private fun buildBubblesSection(container: LinearLayout, config: ThemeConfig, resolved: ResolvedTheme) {
        container.addView(sectionLabel(R.string.theme_section_bubble_shape))
        container.addView(styledCard().apply {
            val inner = verticalColumn()

            val styleHeading = TextView(context).apply {
                text = context.getString(R.string.theme_bubble_style_label)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, 0, 0, dp(5))
            }
            inner.addView(styleHeading)

            val styleGroup = ChipGroup(context).apply {
                isSingleSelection = true
                isSelectionRequired = true
                chipSpacingHorizontal = dp(5)
                chipSpacingVertical = dp(4)
            }
            val styleChips = mutableListOf<Pair<BubbleCornerStyle, Chip>>()
            BubbleCornerStyle.values().forEach { style ->
                val chip = createCompactChip(context.getString(style.labelRes)) {
                    viewModel.setBubbleCornerStyle(style)
                }
                styleChips.add(style to chip)
                styleGroup.addView(chip)
            }
            updaters.add { cfg, res ->
                val g = res.global
                styleHeading.setTextColor(g.primaryText)
                styleChips.forEach { (style, chip) ->
                    val checked = cfg.bubbles.cornerStyle == style
                    chip.isChecked = checked
                    styleChip(chip, checked, res)
                }
            }
            inner.addView(styleGroup)
            inner.addView(divider())

            // [0] Corner Radius (0%..100% smooth mapped to MIN..MAX dp)
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.settings_bubble_corner_radius_title),
                    from = 0f,
                    to = 100f,
                    readValue = { cfg, _ ->
                        dpToPercent(
                            cfg.bubbles.cornerRadiusDp,
                            SessionManager.MIN_BUBBLE_CORNER_RADIUS_DP,
                            SessionManager.MAX_BUBBLE_CORNER_RADIUS_DP
                        )
                    },
                    formatValue = { context.getString(R.string.theme_pct_value, round(it).toInt()) }
                ) { pct ->
                    viewModel.setBubbleCornerRadius(
                        percentToDp(
                            pct,
                            SessionManager.MIN_BUBBLE_CORNER_RADIUS_DP,
                            SessionManager.MAX_BUBBLE_CORNER_RADIUS_DP
                        )
                    )
                }
            )
            // [1] Bubble Size Scale (smooth percent)
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.settings_bubble_size_title),
                    from = 80f,
                    to = 135f,
                    readValue = { cfg, _ -> cfg.bubbles.sizeScale * 100f },
                    formatValue = { context.getString(R.string.theme_pct_value, round(it).toInt()) }
                ) { viewModel.setBubbleSizeScale(it / 100f) }
            )
            // [2] Bubble Transparency (smooth percent)
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.settings_bubble_transparency_title),
                    from = SessionManager.MIN_BUBBLE_TRANSPARENCY_PERCENT,
                    to = SessionManager.MAX_BUBBLE_TRANSPARENCY_PERCENT,
                    readValue = { cfg, _ -> cfg.bubbles.transparencyPercent },
                    formatValue = { context.getString(R.string.theme_pct_value, round(it).toInt()) }
                ) { viewModel.setBubbleTransparency(it) }
            )
            // [3] Horizontal Padding (0%..100% smooth mapped to MIN..MAX dp)
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_bubble_h_padding_title),
                    from = 0f,
                    to = 100f,
                    readValue = { cfg, _ ->
                        dpToPercent(
                            cfg.bubbles.horizontalPaddingDp,
                            BubbleThemeTokens.MIN_HORIZONTAL_PADDING_DP,
                            BubbleThemeTokens.MAX_HORIZONTAL_PADDING_DP
                        )
                    },
                    formatValue = { context.getString(R.string.theme_pct_value, round(it).toInt()) }
                ) { pct ->
                    viewModel.setBubbleHorizontalPadding(
                        percentToDp(
                            pct,
                            BubbleThemeTokens.MIN_HORIZONTAL_PADDING_DP,
                            BubbleThemeTokens.MAX_HORIZONTAL_PADDING_DP
                        )
                    )
                }
            )
            // [4] Vertical Padding (0%..100% smooth mapped to MIN..MAX dp)
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_bubble_v_padding_title),
                    from = 0f,
                    to = 100f,
                    readValue = { cfg, _ ->
                        dpToPercent(
                            cfg.bubbles.verticalPaddingDp,
                            BubbleThemeTokens.MIN_VERTICAL_PADDING_DP,
                            BubbleThemeTokens.MAX_VERTICAL_PADDING_DP
                        )
                    },
                    formatValue = { context.getString(R.string.theme_pct_value, round(it).toInt()) }
                ) { pct ->
                    viewModel.setBubbleVerticalPadding(
                        percentToDp(
                            pct,
                            BubbleThemeTokens.MIN_VERTICAL_PADDING_DP,
                            BubbleThemeTokens.MAX_VERTICAL_PADDING_DP
                        )
                    )
                }
            )
            // [5] Message Spacing (0%..100% smooth mapped to MIN..MAX dp)
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_bubble_spacing_title),
                    from = 0f,
                    to = 100f,
                    readValue = { cfg, _ ->
                        dpToPercent(
                            cfg.bubbles.itemSpacingDp,
                            BubbleThemeTokens.MIN_ITEM_SPACING_DP,
                            BubbleThemeTokens.MAX_ITEM_SPACING_DP
                        )
                    },
                    formatValue = { context.getString(R.string.theme_pct_value, round(it).toInt()) }
                ) { pct ->
                    viewModel.setBubbleItemSpacing(
                        percentToDp(
                            pct,
                            BubbleThemeTokens.MIN_ITEM_SPACING_DP,
                            BubbleThemeTokens.MAX_ITEM_SPACING_DP
                        )
                    )
                }
            )
            // [6] Max Bubble Width (smooth percent)
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_bubble_max_width_title),
                    from = BubbleThemeTokens.MIN_MAX_WIDTH_PERCENT.toFloat(),
                    to = BubbleThemeTokens.MAX_MAX_WIDTH_PERCENT.toFloat(),
                    readValue = { cfg, _ -> cfg.bubbles.maxWidthPercent.toFloat() },
                    formatValue = { context.getString(R.string.theme_pct_value, round(it).toInt()) }
                ) { viewModel.setBubbleMaxWidthPercent(round(it).toInt()) }
            )
            addView(inner)
        })

        container.addView(sectionLabel(R.string.theme_section_bubble_colors))
        container.addView(tokenListCard(ThemeRegistry.tokensForCategory(ThemeCategory.BUBBLES)) {
            PreviewMode.CHAT_BUBBLES
        })
    }

    private fun buildProfileSection(container: LinearLayout, config: ThemeConfig, resolved: ResolvedTheme) {
        container.addView(sectionLabel(R.string.theme_section_profile_layout))
        container.addView(styledCard().apply {
            val inner = verticalColumn()
            inner.addView(
                switchRow(
                    title = { context.getString(R.string.theme_profile_show_wave_title) },
                    subtitle = { context.getString(R.string.theme_profile_show_wave_desc) },
                    iconRes = R.drawable.ic_theme_token_wave_24,
                    readChecked = { cfg -> cfg.profile.showHeaderWave },
                    readEnabled = { true },
                    onToggle = { show ->
                        viewModel.selectPreviewMode(PreviewMode.PROFILE)
                        viewModel.setProfileShowHeaderWave(show)
                    }
                )
            )
            inner.addView(divider())
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_profile_card_radius_title),
                    from = 0f,
                    to = 100f,
                    readValue = { cfg, _ ->
                        dpToPercent(
                            cfg.profile.cardCornerRadiusDp,
                            ProfileThemeTokens.MIN_CARD_CORNER_RADIUS_DP,
                            ProfileThemeTokens.MAX_CARD_CORNER_RADIUS_DP
                        )
                    },
                    formatValue = { context.getString(R.string.theme_pct_value, round(it).toInt()) }
                ) { pct ->
                    viewModel.selectPreviewMode(PreviewMode.PROFILE)
                    viewModel.setProfileCardCornerRadius(
                        percentToDp(
                            pct,
                            ProfileThemeTokens.MIN_CARD_CORNER_RADIUS_DP,
                            ProfileThemeTokens.MAX_CARD_CORNER_RADIUS_DP
                        )
                    )
                }
            )
            addView(inner)
        })

        val profileTokens = ThemeRegistry.tokensForCategory(ThemeCategory.PROFILE)
        val headerIds = setOf(
            "profile.screenBgColor",
            "profile.headerWaveColor",
            "profile.topBarIconColor",
            "profile.avatarRingColor",
            "profile.cameraBadgeBgColor",
            "profile.cameraBadgeIconColor"
        )
        val cardIds = setOf(
            "profile.nameTextColor",
            "profile.usernameTextColor",
            "profile.cardBgColor",
            "profile.cardStrokeColor",
            "profile.detailIconColor",
            "profile.detailLabelColor",
            "profile.detailValueColor"
        )
        val actionIds = setOf(
            "profile.actionButtonBgColor",
            "profile.actionButtonTextColor"
        )

        container.addView(sectionLabel(R.string.theme_section_profile_header))
        container.addView(tokenListCard(profileTokens.filter { it.id in headerIds }) {
            PreviewMode.PROFILE
        })

        container.addView(sectionLabel(R.string.theme_section_profile_card))
        container.addView(tokenListCard(profileTokens.filter { it.id in cardIds }) {
            PreviewMode.PROFILE
        })

        container.addView(sectionLabel(R.string.theme_section_profile_actions))
        container.addView(tokenListCard(profileTokens.filter { it.id in actionIds }) {
            PreviewMode.PROFILE
        })
    }

    private fun buildAiStudioSection(
        container: LinearLayout,
        @Suppress("UNUSED_PARAMETER") config: ThemeConfig,
        @Suppress("UNUSED_PARAMETER") resolved: ResolvedTheme
    ) {
        val aiTokens = ThemeRegistry.tokensForCategory(ThemeCategory.AI_STUDIO)
        val studioIds = setOf(
            "aiStudio.accentColor",
            "aiStudio.activeGreenColor",
            "aiStudio.surfaceColor",
            "aiStudio.cardStrokeColor"
        )
        val chatSurfaceIds = setOf(
            "aiStudio.sidebarBgColor",
            "aiStudio.actionButtonColor",
            "aiStudio.codeBlockBgColor"
        )
        val mediaIds = setOf(
            "aiStudio.mediaCardBgColor",
            "aiStudio.mediaCardStrokeColor"
        )

        // 1. Live AI Preview Card (reflects accent, active green, surface, sidebar, code, action pill & media card live)
        container.addView(sectionLabel(R.string.theme_section_ai_preview))
        val previewCard = FrameLayout(context).apply {
            tag = "ai_studio_live_preview"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val previewCol = verticalColumn()

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val sparkleIcon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) }
            setImageResource(R.drawable.ic_sparkles_24)
            contentDescription = null
        }
        val modelTitle = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = context.getString(R.string.theme_ai_preview_model_name)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val activePill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }
        val activeDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(5) }
        }
        val activeLabel = TextView(context).apply {
            text = context.getString(R.string.theme_ai_preview_active)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        activePill.addView(activeDot)
        activePill.addView(activeLabel)
        headerRow.addView(sparkleIcon)
        headerRow.addView(modelTitle)
        headerRow.addView(activePill)
        previewCol.addView(headerRow)

        val sampleBubble = verticalColumn().apply {
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val sampleMsg = TextView(context).apply {
            text = context.getString(R.string.theme_ai_preview_sample_msg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        val sampleCode = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
            text = context.getString(R.string.theme_ai_preview_code_sample)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(8), dp(5), dp(8), dp(5))
        }
        sampleBubble.addView(sampleMsg)
        sampleBubble.addView(sampleCode)
        previewCol.addView(sampleBubble)

        val actionMediaRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val actionPillPreview = TextView(context).apply {
            text = context.getString(R.string.theme_ai_preview_action_btn)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }
        val mediaPreviewCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            }
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val mediaPreviewIcon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(5) }
            setImageResource(R.drawable.ic_play_24)
            contentDescription = null
        }
        val mediaPreviewText = TextView(context).apply {
            text = context.getString(R.string.theme_ai_preview_media_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
        }
        mediaPreviewCard.addView(mediaPreviewIcon)
        mediaPreviewCard.addView(mediaPreviewText)
        actionMediaRow.addView(actionPillPreview)
        actionMediaRow.addView(mediaPreviewCard)
        previewCol.addView(actionMediaRow)

        previewCard.addView(previewCol)
        updaters.add { _, res ->
            val ai = res.aiStudio
            val g = res.global
            val strokePx = dp(1).coerceAtLeast(1)
            previewCard.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(16f)
                setColor(ai.surface)
                setStroke(strokePx, ai.cardStroke)
            }
            sparkleIcon.imageTintList = ColorStateList.valueOf(ai.accent)
            modelTitle.setTextColor(g.primaryText)

            activePill.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(999f)
                setColor(ColorUtils.setAlphaComponent(ai.activeGreen, if (res.isDark) 40 else 24))
                setStroke(strokePx, ColorUtils.setAlphaComponent(ai.activeGreen, if (res.isDark) 145 else 120))
            }
            activeDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ai.activeGreen)
            }
            activeLabel.setTextColor(
                if (res.isDark) ColorUtils.blendARGB(ai.activeGreen, Color.WHITE, 0.25f)
                else ColorUtils.blendARGB(ai.activeGreen, Color.BLACK, 0.18f)
            )

            sampleBubble.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(12f)
                setColor(res.bubbles.incomingBg)
                setStroke(strokePx, ColorUtils.setAlphaComponent(ai.cardStroke, 150))
            }
            sampleMsg.setTextColor(res.bubbles.incomingText)
            sampleCode.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(8f)
                setColor(ai.codeBlockBg)
                setStroke(strokePx, ColorUtils.setAlphaComponent(g.divider, 160))
            }
            sampleCode.setTextColor(
                if (ColorUtils.calculateContrast(res.bubbles.incomingText, ColorUtils.setAlphaComponent(ai.codeBlockBg, 255)) >= 4.5) {
                    res.bubbles.incomingText
                } else if (res.isDark) Color.WHITE else Color.parseColor("#111B21")
            )

            actionPillPreview.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(999f)
                setColor(ColorUtils.setAlphaComponent(ai.actionButton, 24))
                setStroke(strokePx, ColorUtils.setAlphaComponent(ai.actionButton, 135))
            }
            actionPillPreview.setTextColor(ai.actionButton)

            mediaPreviewCard.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(ai.mediaCornerRadiusDp)
                setColor(ai.mediaCardBg)
                if (ai.showMediaBorders) {
                    setStroke(strokePx, ai.mediaCardStroke)
                }
            }
            mediaPreviewIcon.imageTintList = ColorStateList.valueOf(ai.accent)
            mediaPreviewText.setTextColor(g.primaryText)
        }
        container.addView(previewCard)

        // 2. AI Studio & Highlights tokens
        container.addView(sectionLabel(R.string.theme_section_ai_studio))
        container.addView(tokenListCard(aiTokens.filter { it.id in studioIds }) {
            PreviewMode.AI_STUDIO
        })

        // 3. AI Chat, Sidebar & Code tokens
        container.addView(sectionLabel(R.string.theme_section_ai_chat_surfaces))
        container.addView(tokenListCard(aiTokens.filter { it.id in chatSurfaceIds }) {
            PreviewMode.AI_STUDIO
        })

        // 4. Media Cards shape, borders & colors
        container.addView(sectionLabel(R.string.theme_section_ai_media))
        container.addView(styledCard().apply {
            val inner = verticalColumn()
            inner.addView(
                switchRow(
                    title = { context.getString(R.string.theme_ai_media_borders_title) },
                    subtitle = { context.getString(R.string.theme_ai_media_borders_desc) },
                    iconRes = R.drawable.ic_theme_token_border_24,
                    switchTag = "switch_ai_media_borders",
                    readChecked = { it.aiStudio.showMediaBorders },
                    readEnabled = { true },
                    onToggle = { enabled -> viewModel.setAiShowMediaBorders(enabled) }
                )
            )
            inner.addView(divider())
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_ai_media_radius_title),
                    from = AiStudioThemeTokens.MIN_MEDIA_CORNER_RADIUS_DP,
                    to = AiStudioThemeTokens.MAX_MEDIA_CORNER_RADIUS_DP,
                    sliderTag = "slider_ai_media_corner_radius",
                    readValue = { cfg, _ -> cfg.aiStudio.mediaCornerRadiusDp },
                    formatValue = { "${round(it).toInt()} dp" },
                    onChange = { radius -> viewModel.setAiMediaCornerRadius(radius) }
                )
            )
            addView(inner)
        })
        container.addView(tokenListCard(aiTokens.filter { it.id in mediaIds }) {
            PreviewMode.AI_STUDIO
        })

        // 5. Quick shortcut button to open AI Intelligence Studio
        val openAiStudioBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            tag = "btn_open_ai_intelligence_from_theme"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(4)
            }
            minimumHeight = dp(48)
            cornerRadius = dp(999)
            text = context.getString(R.string.theme_ai_open_studio_btn)
            setIconResource(R.drawable.ic_sparkles_24)
            iconSize = dp(18)
            setOnClickListener {
                val intent = Intent(
                    context,
                    com.msi.openchat.feature.ai.settings.OpenChatAISettingsActivity::class.java
                )
                context.startActivity(intent)
            }
        }
        updaters.add { _, res ->
            openAiStudioBtn.setTextColor(res.aiStudio.accent)
            openAiStudioBtn.iconTint = ColorStateList.valueOf(res.aiStudio.accent)
            openAiStudioBtn.strokeColor = ColorStateList.valueOf(res.aiStudio.cardStroke)
        }
        container.addView(openAiStudioBtn)
    }

    private fun buildComponentsSection(
        container: LinearLayout,
        config: ThemeConfig,
        resolved: ResolvedTheme,
        selectedComponentId: String
    ) {
        val spec = ThemeRegistry.componentSpecs.firstOrNull { it.id == selectedComponentId }
            ?: ThemeRegistry.componentSpecs.first()

        container.addView(sectionLabel(R.string.theme_component_select_label))
        container.addView(styledCard().apply {
            val inner = verticalColumn()
            val chipGroup = ChipGroup(context).apply {
                chipSpacingHorizontal = dp(5)
                chipSpacingVertical = dp(4)
            }
            val compChips = mutableListOf<Pair<String, Chip>>()
            ThemeRegistry.componentSpecs.forEach { comp ->
                val chip = createCompactChip(
                    label = context.getString(comp.labelRes),
                    iconRes = ThemeTokenIconResolver.forComponentChip(comp.id)
                ) {
                    viewModel.selectComponent(comp.id)
                }
                compChips.add(comp.id to chip)
                chipGroup.addView(chip)
            }
            val descTv = TextView(context).apply {
                text = context.getString(spec.descriptionRes)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(0, dp(5), 0, 0)
            }
            updaters.add { _, res ->
                descTv.setTextColor(res.global.secondaryText)
                compChips.forEach { (id, chip) ->
                    val checked = id == spec.id
                    chip.isChecked = checked
                    styleChip(chip, checked, res)
                }
            }
            inner.addView(chipGroup)
            inner.addView(descTv)
            addView(inner)
        })

        container.addView(styledCard().apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(4)
            val inner = verticalColumn()
            val rows: List<ComponentColorSpec> = listOf(
                ComponentColorSpec(
                    key = "${spec.id}.background",
                    labelRes = R.string.theme_component_bg,
                    iconRes = R.drawable.ic_theme_token_surface_24,
                    isSurface = true,
                    supportsAlpha = false,
                    readRaw = { it?.backgroundColor },
                    readResolved = { it.backgroundColor },
                    readPartner = { it.textColor },
                    applyToOverride = { ov, c -> ov.copy(backgroundColor = c) },
                    write = { c -> viewModel.updateComponentOverride(spec.id) { it.copy(backgroundColor = c) } }
                ),
                ComponentColorSpec(
                    key = "${spec.id}.text",
                    labelRes = R.string.theme_component_text,
                    iconRes = R.drawable.ic_theme_token_text_24,
                    isSurface = false,
                    supportsAlpha = false,
                    readRaw = { it?.textColor },
                    readResolved = { it.textColor },
                    readPartner = { it.backgroundColor },
                    applyToOverride = { ov, c -> ov.copy(textColor = c) },
                    write = { c -> viewModel.updateComponentOverride(spec.id) { it.copy(textColor = c) } }
                ),
                ComponentColorSpec(
                    key = "${spec.id}.secondaryText",
                    labelRes = R.string.theme_component_secondary_text,
                    iconRes = R.drawable.ic_subtitles_24,
                    isSurface = false,
                    supportsAlpha = false,
                    readRaw = { it?.secondaryTextColor },
                    readResolved = { it.secondaryTextColor },
                    readPartner = { it.backgroundColor },
                    applyToOverride = { ov, c -> ov.copy(secondaryTextColor = c) },
                    write = { c -> viewModel.updateComponentOverride(spec.id) { it.copy(secondaryTextColor = c) } }
                ),
                ComponentColorSpec(
                    key = "${spec.id}.icon",
                    labelRes = R.string.theme_component_icon,
                    iconRes = R.drawable.ic_sparkles_24,
                    isSurface = false,
                    supportsAlpha = false,
                    readRaw = { it?.iconColor },
                    readResolved = { it.iconColor },
                    readPartner = { it.backgroundColor },
                    applyToOverride = { ov, c -> ov.copy(iconColor = c) },
                    write = { c -> viewModel.updateComponentOverride(spec.id) { it.copy(iconColor = c) } }
                ),
                ComponentColorSpec(
                    key = "${spec.id}.accent",
                    labelRes = R.string.theme_component_accent,
                    iconRes = R.drawable.ic_theme_token_accent_24,
                    isSurface = false,
                    supportsAlpha = false,
                    readRaw = { it?.accentColor },
                    readResolved = { it.accentColor },
                    readPartner = { it.backgroundColor },
                    applyToOverride = { ov, c -> ov.copy(accentColor = c) },
                    write = { c -> viewModel.updateComponentOverride(spec.id) { it.copy(accentColor = c) } }
                ),
                ComponentColorSpec(
                    key = "${spec.id}.border",
                    labelRes = R.string.theme_component_border,
                    iconRes = R.drawable.ic_theme_token_border_24,
                    isSurface = false,
                    supportsAlpha = true,
                    readRaw = { it?.borderColor },
                    readResolved = { it.borderColor },
                    readPartner = { it.backgroundColor },
                    applyToOverride = { ov, c -> ov.copy(borderColor = c) },
                    write = { c -> viewModel.updateComponentOverride(spec.id) { it.copy(borderColor = c) } }
                )
            )
            rows.forEachIndexed { idx, rowSpec ->
                inner.addView(
                    colorRow(
                        tokenKey = rowSpec.key,
                        label = context.getString(rowSpec.labelRes),
                        iconRes = rowSpec.iconRes,
                        isSurface = rowSpec.isSurface,
                        supportsAlpha = rowSpec.supportsAlpha,
                        readRaw = { cfg -> rowSpec.readRaw(cfg.componentOverrides[spec.id]) },
                        readResolved = { res -> rowSpec.readResolved(res.component(spec.id)) },
                        readContrastPartner = { res -> rowSpec.readPartner(res.component(spec.id)) },
                        previewMode = PreviewMode.COMPONENT,
                        componentId = spec.id,
                        previewMutator = { cfg, picked ->
                            val currentOv = cfg.componentOverrides[spec.id] ?: ComponentThemeOverride()
                            val nextOv = rowSpec.applyToOverride(currentOv, picked)
                            cfg.copy(componentOverrides = cfg.componentOverrides + (spec.id to nextOv))
                        },
                        onSelectColor = rowSpec.write,
                        onResetColor = { rowSpec.write(null) }
                    )
                )
                if (idx < rows.lastIndex) inner.addView(divider())
            }

            inner.addView(divider())
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_component_radius),
                    from = 0f,
                    to = 100f,
                    readValue = { _, res ->
                        dpToPercent(res.component(spec.id).cornerRadiusDp, 0f, 32f)
                    },
                    formatValue = { context.getString(R.string.theme_pct_value, round(it).toInt()) }
                ) { pct ->
                    viewModel.updateComponentOverride(spec.id) {
                        it.copy(cornerRadiusDp = percentToDp(pct, 0f, 32f))
                    }
                }
            )

            val resetCompBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(40)
                ).apply { topMargin = dp(6) }
                insetTop = 0
                insetBottom = 0
                text = context.getString(R.string.theme_component_reset)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                cornerRadius = dp(20)
                setOnClickListener { viewModel.resetComponent(spec.id) }
            }
            updaters.add { cfg, res ->
                val raw = cfg.componentOverrides[spec.id] ?: ComponentThemeOverride()
                resetCompBtn.isEnabled = !raw.isEmpty
                resetCompBtn.setTextColor(res.global.primary)
                resetCompBtn.strokeColor = ColorStateList.valueOf(res.global.divider)
            }
            inner.addView(resetCompBtn)
            addView(inner)
        })
    }

    private fun tokenListCard(
        tokens: List<ThemeTokenDescriptor>,
        previewModeResolver: ((ThemeTokenDescriptor) -> PreviewMode)? = null
    ): MaterialCardView {
        return styledCard().apply {
            val inner = verticalColumn()
            tokens.forEachIndexed { idx, token ->
                val iconSpec = ThemeTokenIconResolver.forToken(token.id)
                val targetPreviewMode = previewModeResolver?.invoke(token) ?: PreviewMode.HOME_SCREEN
                inner.addView(
                    colorRow(
                        tokenKey = token.id,
                        label = context.getString(token.labelRes),
                        iconRes = iconSpec.iconRes,
                        isSurface = iconSpec.isSurface,
                        supportsAlpha = token.supportsAlpha,
                        readRaw = token.readRaw,
                        readResolved = token.readResolved,
                        readContrastPartner = token.readContrastPartner,
                        previewMode = targetPreviewMode,
                        previewMutator = { cfg, picked -> token.write(cfg, picked) },
                        onFocus = { viewModel.selectPreviewMode(targetPreviewMode) },
                        onSelectColor = { picked -> viewModel.updateTokenColor(token.id, picked) },
                        onResetColor = { viewModel.resetTokenColor(token.id) }
                    )
                )
                if (idx < tokens.lastIndex) inner.addView(divider())
            }
            addView(inner)
        }
    }

    private fun colorRow(
        tokenKey: String,
        label: String,
        @DrawableRes iconRes: Int,
        isSurface: Boolean,
        supportsAlpha: Boolean,
        readRaw: (ThemeConfig) -> Int?,
        readResolved: (ResolvedTheme) -> Int,
        readContrastPartner: ((ResolvedTheme) -> Int)?,
        previewMode: PreviewMode = PreviewMode.HOME_SCREEN,
        componentId: String? = null,
        previewMutator: ((ThemeConfig, Int) -> ThemeConfig)? = null,
        onFocus: (() -> Unit)? = null,
        onSelectColor: (Int) -> Unit,
        onResetColor: () -> Unit
    ): View {
        var latestResolvedColor = Color.GRAY
        var latestPartner: Int? = null
        var latestIsCustom = false

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(2), dp(5), dp(2), dp(5))
            val outValue = TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
                setBackgroundResource(outValue.resourceId)
            }
            setOnClickListener {
                onFocus?.invoke()
                ColorPickerDialogHelper.show(
                    context = context,
                    title = label,
                    initialColor = latestResolvedColor,
                    supportsAlpha = supportsAlpha,
                    contrastPartnerColor = latestPartner,
                    showReset = latestIsCustom,
                    previewMode = previewMode,
                    previewConfig = viewModel.draftConfig.value,
                    componentId = componentId,
                    previewMutator = previewMutator,
                    onColorSelected = onSelectColor,
                    onReset = onResetColor
                )
            }
        }

        // Leading exact component/token icon badge with smart live color preview
        val iconBadge = FrameLayout(context).apply {
            tag = "badge_token:$tokenKey"
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(12) }
        }
        val iconIv = ImageView(context).apply {
            tag = "icon_token:$tokenKey"
            layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        iconBadge.addView(iconIv)

        val textCol = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            orientation = LinearLayout.VERTICAL
        }
        val titleTv = TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val hexTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
            typeface = Typeface.MONOSPACE
            maxLines = 1
        }
        textCol.addView(titleTv)
        textCol.addView(hexTv)

        // Trailing compact circular color swatch for fast palette scanning
        val swatch = View(context).apply {
            tag = "swatch_token:$tokenKey"
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(2) }
        }

        val resetBtn = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginStart = dp(4) }
            setPadding(dp(7), dp(7), dp(7), dp(7))
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundResource(android.R.color.transparent)
            setImageResource(R.drawable.ic_close_24)
            contentDescription = context.getString(R.string.theme_reset_token_cd)
            setOnClickListener { onResetColor() }
        }

        row.addView(iconBadge)
        row.addView(textCol)
        row.addView(swatch)
        row.addView(resetBtn)

        updaters.add { cfg, res ->
            val g = res.global
            val rawColor = readRaw(cfg)
            val resolvedColor = readResolved(res)
            latestResolvedColor = resolvedColor
            latestPartner = readContrastPartner?.invoke(res)
            latestIsCustom = rawColor != null

            val opaqueComposite = ColorUtils.compositeColors(resolvedColor, g.surface)
            val badgeBgColor: Int
            val iconTintColor: Int
            if (isSurface) {
                badgeBgColor = opaqueComposite
                iconTintColor = if (ColorUtils.calculateLuminance(opaqueComposite) > 0.46) {
                    Color.parseColor("#FF0F172A")
                } else {
                    Color.parseColor("#FFF8FAFC")
                }
            } else {
                val opaqueToken = ColorUtils.setAlphaComponent(resolvedColor, 255)
                val baseBackdrop = g.surfaceVariant
                val ratio = ColorUtils.calculateContrast(opaqueToken, ColorUtils.setAlphaComponent(baseBackdrop, 255))
                badgeBgColor = if (ratio >= 2.6) {
                    baseBackdrop
                } else if (ColorUtils.calculateLuminance(opaqueToken) > 0.5) {
                    Color.parseColor("#FF1E293B")
                } else {
                    Color.parseColor("#FFE2E8F0")
                }
                iconTintColor = opaqueToken
            }

            iconBadge.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(11f)
                setColor(badgeBgColor)
                setStroke(
                    dp(1).coerceAtLeast(1),
                    if (latestIsCustom) ColorUtils.setAlphaComponent(g.primary, 150) else g.divider
                )
            }
            iconIv.imageTintList = ColorStateList.valueOf(iconTintColor)

            swatch.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(opaqueComposite)
                setStroke(
                    dp(1.25f).coerceAtLeast(1),
                    if (latestIsCustom) g.primary else g.divider
                )
            }
            titleTv.setTextColor(g.primaryText)
            val statusText = if (latestIsCustom) context.getString(R.string.theme_token_state_custom)
            else context.getString(R.string.theme_token_state_inherited)
            hexTv.text = "${ThemeResolver.formatHex(resolvedColor, supportsAlpha)} • $statusText"
            hexTv.setTextColor(if (latestIsCustom) g.primary else g.secondaryText)
            resetBtn.imageTintList = ColorStateList.valueOf(g.secondaryText)
            resetBtn.visibility = if (latestIsCustom) View.VISIBLE else View.GONE
        }
        return row
    }

    private fun wallpaperCard(
        isGlobal: Boolean,
        readWallpaper: (ThemeConfig) -> WallpaperConfig,
        onSelectPreset: (type: String, value: String) -> Unit,
        onOpacityChange: (Float) -> Unit,
        onApplyHomeToggle: ((Boolean) -> Unit)?,
        onReset: () -> Unit
    ): MaterialCardView {
        var latestWallpaper = WallpaperConfig()
        var latestResolvedBg = Color.WHITE
        var latestPrimaryText = Color.BLACK

        return styledCard().apply {
            val inner = verticalColumn()

            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val wpHeaderIcon = ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) }
                setImageResource(R.drawable.ic_wallpaper_24)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val descTv = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val resetWpBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(32)
                )
                insetTop = 0
                insetBottom = 0
                minWidth = 0
                minHeight = dp(32)
                setPadding(dp(12), 0, dp(12), 0)
                text = context.getString(R.string.settings_bubble_reset)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                cornerRadius = dp(999)
                setOnClickListener { onReset() }
            }
            headerRow.addView(wpHeaderIcon)
            headerRow.addView(descTv)
            headerRow.addView(resetWpBtn)
            inner.addView(headerRow)

            // Solid Color quick swatches (No gradient presets)
            val solidLabel = TextView(context).apply {
                text = context.getString(R.string.theme_bg_solid_colors)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(10), 0, dp(6))
            }
            inner.addView(solidLabel)

            val solidsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(2), 0, dp(4))
            }

            var currentCustomImagePath: String? = null
            val customPhotoCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(10) }
                visibility = View.GONE
                setOnClickListener {
                    val path = currentCustomImagePath
                    if (!path.isNullOrBlank()) {
                        onSelectPreset(AppBackgroundConfig.TYPE_IMAGE, path)
                    } else {
                        onPickWallpaperImage(isGlobal)
                    }
                }
            }
            val customPhotoCard = MaterialCardView(context).apply {
                tag = "swatch_custom_image"
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                radius = dpF(20f)
                cardElevation = 0f
            }
            val customPhotoFrame = FrameLayout(context)
            val customPhotoImg = ImageView(context).apply {
                tag = "img_swatch_custom_image"
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = context.getString(R.string.theme_bg_image_preview_cd)
            }
            val customPhotoScrim = View(context).apply {
                tag = "scrim_swatch_custom_image"
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(Color.parseColor("#66000000"))
                visibility = View.GONE
            }
            val customPhotoCheck = ImageView(context).apply {
                tag = "check_swatch_custom_image"
                layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
                setImageResource(R.drawable.ic_check_24)
                setColorFilter(Color.WHITE)
                visibility = View.GONE
            }
            customPhotoFrame.addView(customPhotoImg)
            customPhotoFrame.addView(customPhotoScrim)
            customPhotoFrame.addView(customPhotoCheck)
            customPhotoCard.addView(customPhotoFrame)
            val customPhotoLabel = TextView(context).apply {
                text = context.getString(R.string.theme_bg_image_preview_short)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setPadding(0, dp(3), 0, 0)
                maxLines = 1
            }
            customPhotoCol.addView(customPhotoCard)
            customPhotoCol.addView(customPhotoLabel)
            solidsRow.addView(customPhotoCol)

            val solidHolders = mutableListOf<PresetHolder>()
            AppBackgroundManager.solidColorOptions.forEach { solid ->
                val itemCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(10) }
                    setOnClickListener { onSelectPreset(solid.type, solid.value) }
                }
                val card = MaterialCardView(context).apply {
                    tag = "swatch_solid:${solid.value}"
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                    radius = dpF(20f)
                    cardElevation = 0f
                }
                val frame = FrameLayout(context)
                frame.addView(View(context).apply {
                    setBackgroundColor(solid.startColor)
                })
                val checkIv = ImageView(context).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
                    setImageResource(R.drawable.ic_check_24)
                    val light = ColorUtils.calculateLuminance(solid.startColor) > 0.45
                    setColorFilter(if (light) Color.BLACK else Color.WHITE)
                    visibility = View.GONE
                }
                frame.addView(checkIv)
                card.addView(frame)
                val labelTv = TextView(context).apply {
                    text = context.getString(solid.labelRes)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                    setPadding(0, dp(3), 0, 0)
                    maxLines = 1
                }
                itemCol.addView(card)
                itemCol.addView(labelTv)
                solidsRow.addView(itemCol)
                solidHolders.add(PresetHolder(solid.type, solid.value, card, checkIv, labelTv))
            }
            inner.addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(solidsRow)
            })

            // Color Importer & Image Importer buttons
            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
            val pickColorImporterBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                tag = "btn_wallpaper_color_importer"
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) }
                insetTop = 0
                insetBottom = 0
                minHeight = dp(40)
                setPadding(dp(10), 0, dp(10), 0)
                text = context.getString(R.string.theme_bg_color_importer)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                cornerRadius = dp(20)
                setIconResource(R.drawable.ic_palette_24)
                iconSize = dp(16)
                iconPadding = dp(6)
                setOnClickListener {
                    val currentSolid = ThemeResolver.parseHexOrNull(latestWallpaper.value) ?: latestResolvedBg
                    val dialogPreviewMode = if (isGlobal) PreviewMode.HOME_SCREEN else PreviewMode.CHAT_BUBBLES
                    ColorPickerDialogHelper.show(
                        context = context,
                        title = context.getString(R.string.theme_bg_color_importer),
                        initialColor = currentSolid,
                        supportsAlpha = false,
                        contrastPartnerColor = latestPrimaryText,
                        showReset = latestWallpaper.type == AppBackgroundConfig.TYPE_SOLID,
                        previewMode = dialogPreviewMode,
                        previewConfig = viewModel.draftConfig.value,
                        previewMutator = { cfg, picked ->
                            val hex = ThemeResolver.formatHex(picked)
                            if (isGlobal) {
                                cfg.copy(
                                    global = cfg.global.copy(
                                        wallpaper = cfg.global.wallpaper.copy(
                                            type = AppBackgroundConfig.TYPE_SOLID,
                                            value = hex
                                        )
                                    )
                                )
                            } else {
                                val currentChatWp = cfg.chat.chatWallpaper ?: WallpaperConfig(applyToHome = false)
                                cfg.copy(
                                    chat = cfg.chat.copy(
                                        inheritGlobalBackground = false,
                                        chatWallpaper = currentChatWp.copy(
                                            type = AppBackgroundConfig.TYPE_SOLID,
                                            value = hex,
                                            applyToHome = false
                                        )
                                    )
                                )
                            }
                        },
                        onColorSelected = { picked ->
                            onSelectPreset(AppBackgroundConfig.TYPE_SOLID, ThemeResolver.formatHex(picked))
                        },
                        onReset = onReset
                    )
                }
            }
            val pickImageBtn = MaterialButton(
                ContextThemeWrapper(context, com.google.android.material.R.style.Widget_Material3_Button_TonalButton)
            ).apply {
                tag = "btn_wallpaper_image_importer"
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                insetTop = 0
                insetBottom = 0
                minHeight = dp(40)
                setPadding(dp(10), 0, dp(10), 0)
                text = context.getString(R.string.theme_bg_image_importer)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                cornerRadius = dp(20)
                setIconResource(R.drawable.ic_image_24)
                iconSize = dp(16)
                iconPadding = dp(6)
                setOnClickListener { onPickWallpaperImage(isGlobal) }
            }
            btnRow.addView(pickColorImporterBtn)
            btnRow.addView(pickImageBtn)
            inner.addView(btnRow)

            inner.addView(divider())
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.settings_app_background_opacity_title),
                    from = AppBackgroundConfig.MIN_OPACITY_PERCENT,
                    to = AppBackgroundConfig.MAX_OPACITY_PERCENT,
                    readValue = { cfg, _ -> readWallpaper(cfg).opacityPercent },
                    formatValue = { v -> context.getString(R.string.settings_app_background_opacity_value, round(v).toInt()) },
                    onChange = onOpacityChange
                )
            )

            if (onApplyHomeToggle != null) {
                inner.addView(divider())
                inner.addView(
                    switchRow(
                        title = { context.getString(R.string.settings_app_background_apply_home_title) },
                        subtitle = { context.getString(R.string.settings_app_background_apply_home_desc) },
                        iconRes = R.drawable.ic_image_24,
                        readChecked = { cfg -> readWallpaper(cfg).applyToHome },
                        readEnabled = { true },
                        onToggle = onApplyHomeToggle
                    )
                )
            }

            updaters.add { cfg, res ->
                val g = res.global
                val wp = readWallpaper(cfg)
                latestWallpaper = wp
                latestResolvedBg = g.background
                latestPrimaryText = g.primaryText

                wpHeaderIcon.imageTintList = ColorStateList.valueOf(g.primary)
                val desc = AppBackgroundManager.describeCurrentBackground(context, wp.toAppBackgroundConfig())
                descTv.text = context.getString(R.string.settings_app_background_current, desc)
                descTv.setTextColor(g.primaryText)
                solidLabel.setTextColor(g.secondaryText)

                resetWpBtn.isEnabled = wp.isCustom
                resetWpBtn.setTextColor(if (wp.isCustom) g.primary else g.secondaryText)
                resetWpBtn.strokeColor = ColorStateList.valueOf(g.divider)

                val tonal = res.component(ThemeConfig.COMPONENT_BUTTON_TONAL)
                pickImageBtn.backgroundTintList = ColorStateList.valueOf(tonal.backgroundColor)
                pickImageBtn.setTextColor(tonal.textColor)
                pickImageBtn.iconTint = ColorStateList.valueOf(tonal.iconColor)

                pickColorImporterBtn.setTextColor(g.primaryText)
                pickColorImporterBtn.iconTint = ColorStateList.valueOf(g.primary)
                pickColorImporterBtn.strokeColor = ColorStateList.valueOf(g.divider)

                val filePrefix = if (isGlobal) "app_bg_" else "chat_bg_"
                val resolvedPhotoPath = when {
                    wp.type == AppBackgroundConfig.TYPE_IMAGE && wp.value.isNotBlank() -> wp.value
                    else -> AppBackgroundManager.findSavedBackgroundImagePath(context, filePrefix)
                }
                currentCustomImagePath = resolvedPhotoPath
                if (!resolvedPhotoPath.isNullOrBlank()) {
                    customPhotoCol.visibility = View.VISIBLE
                    val thumb = AppBackgroundManager.loadThumbnailBitmap(context, resolvedPhotoPath, dp(48))
                    if (thumb != null) {
                        customPhotoImg.setImageBitmap(thumb)
                    } else {
                        customPhotoImg.load(java.io.File(resolvedPhotoPath)) { crossfade(false) }
                    }
                    val isPhotoActive = wp.isCustom &&
                        wp.type == AppBackgroundConfig.TYPE_IMAGE &&
                        wp.value.isNotBlank()
                    customPhotoCard.strokeWidth = if (isPhotoActive) dp(2.5f).coerceAtLeast(2) else dp(1)
                    customPhotoCard.strokeColor = if (isPhotoActive) g.primary else g.divider
                    customPhotoScrim.visibility = if (isPhotoActive) View.VISIBLE else View.GONE
                    customPhotoCheck.visibility = if (isPhotoActive) View.VISIBLE else View.GONE
                    customPhotoLabel.setTextColor(if (isPhotoActive) g.primary else g.secondaryText)
                } else {
                    customPhotoCol.visibility = View.GONE
                }

                solidHolders.forEach { h ->
                    val isSelected = wp.isCustom &&
                        wp.type == AppBackgroundConfig.TYPE_SOLID &&
                        wp.value.equals(h.value, ignoreCase = true)
                    h.card.strokeWidth = if (isSelected) dp(2.5f).coerceAtLeast(2) else dp(1)
                    h.card.strokeColor = if (isSelected) g.primary else g.divider
                    h.checkView.visibility = if (isSelected) View.VISIBLE else View.GONE
                    h.labelTv.setTextColor(if (isSelected) g.primary else g.secondaryText)
                }
            }
            addView(inner)
        }
    }

    private fun glassEffectCard(): MaterialCardView {
        return styledCard().apply {
            val inner = verticalColumn()
            inner.addView(
                switchRow(
                    title = { context.getString(R.string.theme_glass_enable_title) },
                    subtitle = { context.getString(R.string.theme_glass_enable_desc) },
                    iconRes = R.drawable.ic_sparkles_24,
                    switchTag = "switch_glass_effect_enabled",
                    readChecked = { cfg -> cfg.global.glassEffectEnabled },
                    readEnabled = { true },
                    onToggle = { enabled ->
                        viewModel.setGlassEffectEnabled(enabled)
                    }
                )
            )
            inner.addView(divider())
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_glass_strength_label),
                    from = GlobalThemeTokens.MIN_GLASS_EFFECT_PERCENT,
                    to = GlobalThemeTokens.MAX_GLASS_EFFECT_PERCENT,
                    sliderTag = "slider_glass_effect_strength",
                    valueTag = "text_glass_strength_value",
                    readEnabled = { cfg, _ -> cfg.global.glassEffectEnabled },
                    disabledLabel = context.getString(R.string.theme_glass_off_label),
                    readValue = { cfg, _ -> cfg.global.glassEffectStrengthPercent },
                    formatValue = { v ->
                        context.getString(R.string.theme_glass_value_format, round(v).toInt())
                    },
                    onChange = { value ->
                        viewModel.setGlassEffectStrength(value)
                    }
                )
            )
            addView(inner)
        }
    }

    private fun switchRow(
        title: (ThemeConfig) -> String,
        subtitle: (ThemeConfig) -> String,
        @DrawableRes iconRes: Int? = null,
        switchTag: String? = null,
        readChecked: (ThemeConfig) -> Boolean,
        readEnabled: (ThemeConfig) -> Boolean,
        onToggle: (Boolean) -> Unit
    ): View {
        var isSyncing = false
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(40)
            setPadding(dp(2), dp(3), 0, dp(3))
        }
        var leadBadge: FrameLayout? = null
        var leadIcon: ImageView? = null
        if (iconRes != null) {
            leadBadge = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(9) }
            }
            leadIcon = ImageView(context).apply {
                layoutParams = FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER)
                setImageResource(iconRes)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            leadBadge.addView(leadIcon)
            row.addView(leadBadge)
        }
        val textCol = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            orientation = LinearLayout.VERTICAL
        }
        val titleTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        }
        textCol.addView(titleTv)
        textCol.addView(subTv)

        val toggle = MaterialSwitch(context).apply {
            if (switchTag != null) {
                tag = switchTag
            }
            scaleX = 0.82f
            scaleY = 0.82f
            minHeight = 0
            setOnCheckedChangeListener { _, isChecked ->
                if (!isSyncing) onToggle(isChecked)
            }
        }
        row.setOnClickListener {
            if (toggle.isEnabled) {
                toggle.performClick()
            }
        }
        row.addView(textCol)
        row.addView(toggle)

        updaters.add { cfg, res ->
            val g = res.global
            val enabled = readEnabled(cfg)
            val checked = readChecked(cfg) && enabled

            leadBadge?.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(8f)
                setColor(
                    if (checked) ColorUtils.setAlphaComponent(g.primary, 28) else g.surfaceVariant
                )
            }
            leadIcon?.imageTintList = ColorStateList.valueOf(
                if (checked) g.primary else g.secondaryText
            )

            titleTv.text = title(cfg)
            subTv.text = subtitle(cfg)
            titleTv.setTextColor(g.primaryText)
            subTv.setTextColor(g.secondaryText)

            row.isEnabled = enabled
            row.alpha = if (enabled) 1.0f else 0.46f

            isSyncing = true
            toggle.isEnabled = enabled
            if (toggle.isChecked != checked) {
                toggle.isChecked = checked
            }
            isSyncing = false

            val states = arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf()
            )
            toggle.thumbTintList = ColorStateList(states, intArrayOf(g.onPrimary, g.secondaryText))
            toggle.trackTintList = ColorStateList(states, intArrayOf(g.primary, g.surfaceVariant))
        }
        return row
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun sliderRow(
        title: String,
        from: Float,
        to: Float,
        step: Float = 0f,
        sliderTag: String? = null,
        valueTag: String? = null,
        readEnabled: (ThemeConfig, ResolvedTheme) -> Boolean = { _, _ -> true },
        disabledLabel: String? = null,
        readValue: (ThemeConfig, ResolvedTheme) -> Float,
        formatValue: (Float) -> String,
        onChange: (Float) -> Unit
    ): View {
        var isUserDragging = false

        val col = verticalColumn().apply { setPadding(0, dp(6), 0, dp(2)) }
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val valTv = TextView(context).apply {
            if (valueTag != null) {
                tag = valueTag
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(9), dp(3), dp(9), dp(3))
        }
        top.addView(titleTv)
        top.addView(valTv)
        col.addView(top)

        val slider = Slider(context).apply {
            if (sliderTag != null) {
                tag = sliderTag
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            )
            valueFrom = from
            valueTo = to
            stepSize = step
            trackHeight = dp(6)
            thumbRadius = dp(9)
            haloRadius = dp(15)
            labelBehavior = LabelFormatter.LABEL_FLOATING
            setLabelFormatter { v -> formatValue(snapToStep(v, from, to, step)) }

            addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(s: Slider) {
                    isUserDragging = true
                    s.parent?.requestDisallowInterceptTouchEvent(true)
                }

                override fun onStopTrackingTouch(s: Slider) {
                    isUserDragging = false
                    s.parent?.requestDisallowInterceptTouchEvent(false)
                    val snapped = snapToStep(s.value, from, to, step)
                    valTv.text = formatValue(snapped)
                    onChange(snapped)
                }
            })

            addOnChangeListener { _, rawVal, fromUser ->
                val snapped = snapToStep(rawVal, from, to, step)
                valTv.text = formatValue(snapped)
                if (fromUser) {
                    onChange(snapped)
                }
            }
        }
        col.addView(slider)

        updaters.add { cfg, res ->
            val g = res.global
            val enabled = readEnabled(cfg, res)
            val target = snapToStep(readValue(cfg, res), from, to, step)
            col.alpha = if (enabled) 1.0f else 0.46f
            slider.isEnabled = enabled
            titleTv.setTextColor(g.primaryText)
            valTv.setTextColor(if (enabled) g.primary else g.secondaryText)
            valTv.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(999f)
                setColor(
                    if (enabled) ColorUtils.setAlphaComponent(g.primary, 24)
                    else g.surfaceVariant
                )
            }
            if (!isUserDragging) {
                if (abs(slider.value - target) > 0.001f) {
                    slider.value = target
                }
                valTv.text = if (!enabled && disabledLabel != null) disabledLabel else formatValue(target)
            } else if (!enabled && disabledLabel != null) {
                valTv.text = disabledLabel
            }
            slider.thumbTintList = ColorStateList.valueOf(g.primary)
            slider.trackActiveTintList = ColorStateList.valueOf(g.primary)
            slider.trackInactiveTintList = ColorStateList.valueOf(g.divider)
            slider.haloTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(g.primary, 48))
        }
        return col
    }

    private fun dpToPercent(value: Float, min: Float, max: Float): Float {
        if (max <= min) return 0f
        return (((value - min) / (max - min)) * 100f).coerceIn(0f, 100f)
    }

    private fun percentToDp(percent: Float, min: Float, max: Float): Float {
        return (min + (percent.coerceIn(0f, 100f) / 100f) * (max - min)).coerceIn(min, max)
    }

    private fun snapToStep(value: Float, from: Float, to: Float, step: Float): Float {
        val clamped = value.coerceIn(from, to)
        if (step <= 0f) return clamped
        val steps = round((clamped - from) / step)
        return (from + steps * step).coerceIn(from, to)
    }

    private fun createCompactChip(
        label: String,
        @DrawableRes iconRes: Int? = null,
        onClick: () -> Unit
    ): Chip {
        return Chip(context).apply {
            text = label
            isCheckable = true
            setEnsureMinTouchTargetSize(false)
            chipMinHeight = dpF(34f)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            chipStartPadding = dpF(10f)
            chipEndPadding = dpF(10f)
            textStartPadding = dpF(5f)
            textEndPadding = dpF(5f)
            shapeAppearanceModel = shapeAppearanceModel.toBuilder()
                .setAllCornerSizes(dpF(999f))
                .build()
            if (iconRes != null) {
                setChipIconResource(iconRes)
                chipIconSize = dpF(15f)
                isChipIconVisible = true
                isCheckedIconVisible = false
            }
            setOnClickListener { onClick() }
        }
    }

    private fun styleChip(chip: Chip, checked: Boolean, resolved: ResolvedTheme) {
        val g = resolved.global
        chip.chipBackgroundColor = ColorStateList.valueOf(if (checked) g.primary else g.surfaceVariant)
        chip.chipStrokeColor = ColorStateList.valueOf(if (checked) g.primary else g.divider)
        chip.chipStrokeWidth = if (checked) 0f else dpF(1f)
        chip.setTextColor(if (checked) g.onPrimary else g.primaryText)
        chip.chipIconTint = ColorStateList.valueOf(if (checked) g.onPrimary else g.secondaryText)
        chip.checkedIconTint = ColorStateList.valueOf(g.onPrimary)
    }

    private fun styledCard(): MaterialCardView {
        val card = MaterialCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
            cardElevation = 0f
            radius = 0f
            strokeWidth = 0
            setCardBackgroundColor(Color.TRANSPARENT)
            setContentPadding(0, dp(4), 0, dp(4))
        }
        updaters.add { _, _ ->
            card.cardElevation = 0f
            card.radius = 0f
            card.strokeWidth = 0
            card.setCardBackgroundColor(Color.TRANSPARENT)
        }
        return card
    }

    private fun verticalColumn(): LinearLayout = LinearLayout(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        orientation = LinearLayout.VERTICAL
    }

    private fun sectionLabel(resId: Int): TextView {
        val tv = TextView(context).apply {
            text = context.getString(resId)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.03f
            setPadding(dp(4), dp(8), dp(4), dp(5))
        }
        updaters.add { _, res -> tv.setTextColor(res.global.primary) }
        return tv
    }

    private fun divider(): View {
        val v = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpF(0.5f).toInt().coerceAtLeast(1)
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            }
        }
        updaters.add { _, res -> v.setBackgroundColor(ColorUtils.setAlphaComponent(res.global.divider, 130)) }
        return v
    }

    private fun dp(v: Int): Int = (v * density).toInt()
    private fun dp(v: Float): Int = (v * density).toInt()
    private fun dpF(v: Float): Float = v * density

    private data class ModeTileHolder(
        val mode: AppThemeMode,
        val card: MaterialCardView,
        val iconIv: ImageView,
        val labelTv: TextView
    )

    private data class PresetHolder(
        val type: String,
        val value: String,
        val card: MaterialCardView,
        val checkView: ImageView,
        val labelTv: TextView
    )

    private data class ComponentColorSpec(
        val key: String,
        val labelRes: Int,
        @DrawableRes val iconRes: Int,
        val isSurface: Boolean,
        val supportsAlpha: Boolean,
        val readRaw: (ComponentThemeOverride?) -> Int?,
        val readResolved: (com.msi.openchat.core.theme.ResolvedComponentTheme) -> Int,
        val readPartner: (com.msi.openchat.core.theme.ResolvedComponentTheme) -> Int,
        val applyToOverride: (ComponentThemeOverride, Int?) -> ComponentThemeOverride,
        val write: (Int?) -> Unit
    )
}
