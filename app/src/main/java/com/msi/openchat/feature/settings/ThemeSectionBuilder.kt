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
import com.msi.openchat.core.theme.AppThemeMode
import com.msi.openchat.core.theme.BubbleCornerStyle
import com.msi.openchat.core.theme.BubbleThemeTokens
import com.msi.openchat.core.theme.ComponentThemeOverride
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

        // Compact Icon-Based Segmented Track (System / Light / Dark)
        val modeTrack = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val modeButtons = mutableListOf<Pair<AppThemeMode, MaterialButton>>()
        AppThemeMode.values().forEachIndexed { index, mode ->
            val iconRes = when (mode) {
                AppThemeMode.SYSTEM -> R.drawable.ic_theme_system_24
                AppThemeMode.LIGHT -> R.drawable.ic_theme_light_24
                AppThemeMode.DARK -> R.drawable.ic_theme_dark_24
            }
            val labelText = context.getString(mode.displayNameRes)
            val btn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                tag = "btn_theme_mode_${mode.storageKey}"
                layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                    if (index < AppThemeMode.values().lastIndex) marginEnd = dp(3)
                }
                insetTop = 0
                insetBottom = 0
                insetLeft = 0
                insetRight = 0
                minWidth = 0
                minHeight = dp(36)
                setPadding(0, 0, 0, 0)
                text = ""
                contentDescription = labelText
                setIconResource(iconRes)
                iconSize = dp(18)
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                iconPadding = 0
                cornerRadius = dp(8)
                strokeWidth = 0
                setOnClickListener { viewModel.setThemeMode(mode) }
            }
            TooltipCompat.setTooltipText(btn, labelText)
            modeButtons.add(mode to btn)
            modeTrack.addView(btn)
        }
        inner.addView(modeTrack)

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
                topMargin = dp(6)
                bottomMargin = dp(5)
            }
        }
        val amoledSubRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(38)
            setPadding(dp(4), dp(3), dp(8), dp(3))
        }
        val amoledCheckBox = MaterialCheckBox(context).apply {
            tag = "checkbox_amoled_pure_black"
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                marginEnd = dp(4)
            }
            minWidth = 0
            minHeight = 0
            scaleX = 0.88f
            scaleY = 0.88f
            contentDescription = context.getString(R.string.theme_amoled_title)
            setOnCheckedChangeListener { _, isChecked ->
                if (!isSyncingAmoled) {
                    viewModel.setAmoledPureBlack(isChecked)
                }
            }
        }
        val amoledTextCol = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            orientation = LinearLayout.VERTICAL
        }
        val amoledTitleTv = TextView(context).apply {
            text = context.getString(R.string.theme_amoled_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
        }
        val amoledSubTv = TextView(context).apply {
            text = context.getString(R.string.theme_amoled_desc)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            maxLines = 1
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
                cornerRadius = dpF(6f)
                setColor(ColorUtils.setAlphaComponent(g.primary, 24))
            }

            modeTrack.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(10f)
                setColor(g.surfaceVariant)
                setStroke(dp(1).coerceAtLeast(1), g.divider)
            }

            modeButtons.forEach { (mode, btn) ->
                val selected = cfg.mode == mode
                btn.isSelected = selected
                btn.backgroundTintList = ColorStateList.valueOf(
                    if (selected) g.primary else Color.TRANSPARENT
                )
                btn.iconTint = ColorStateList.valueOf(
                    if (selected) g.onPrimary else g.secondaryText
                )
                btn.strokeWidth = 0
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
                cornerRadius = dpF(9f)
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
                setBoxCornerRadii(dpF(9f), dpF(9f), dpF(9f), dpF(9f))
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

            // [0] Corner Radius
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.settings_bubble_corner_radius_title),
                    from = SessionManager.MIN_BUBBLE_CORNER_RADIUS_DP,
                    to = SessionManager.MAX_BUBBLE_CORNER_RADIUS_DP,
                    step = 2f,
                    readValue = { cfg, _ -> cfg.bubbles.cornerRadiusDp },
                    formatValue = { context.getString(R.string.theme_dp_value, round(it).toInt()) }
                ) { viewModel.setBubbleCornerRadius(it) }
            )
            // [1] Bubble Size Scale
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.settings_bubble_size_title),
                    from = 80f,
                    to = 135f,
                    step = 5f,
                    readValue = { cfg, _ -> cfg.bubbles.sizeScale * 100f },
                    formatValue = { context.getString(R.string.theme_pct_value, round(it).toInt()) }
                ) { viewModel.setBubbleSizeScale(it / 100f) }
            )
            // [2] Bubble Transparency
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.settings_bubble_transparency_title),
                    from = SessionManager.MIN_BUBBLE_TRANSPARENCY_PERCENT,
                    to = SessionManager.MAX_BUBBLE_TRANSPARENCY_PERCENT,
                    step = 5f,
                    readValue = { cfg, _ -> cfg.bubbles.transparencyPercent },
                    formatValue = { context.getString(R.string.theme_pct_value, round(it).toInt()) }
                ) { viewModel.setBubbleTransparency(it) }
            )
            // [3] Horizontal Padding
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_bubble_h_padding_title),
                    from = BubbleThemeTokens.MIN_HORIZONTAL_PADDING_DP,
                    to = BubbleThemeTokens.MAX_HORIZONTAL_PADDING_DP,
                    step = 1f,
                    readValue = { cfg, _ -> cfg.bubbles.horizontalPaddingDp },
                    formatValue = { context.getString(R.string.theme_dp_value, round(it).toInt()) }
                ) { viewModel.setBubbleHorizontalPadding(it) }
            )
            // [4] Vertical Padding
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_bubble_v_padding_title),
                    from = BubbleThemeTokens.MIN_VERTICAL_PADDING_DP,
                    to = BubbleThemeTokens.MAX_VERTICAL_PADDING_DP,
                    step = 1f,
                    readValue = { cfg, _ -> cfg.bubbles.verticalPaddingDp },
                    formatValue = { context.getString(R.string.theme_dp_value, round(it).toInt()) }
                ) { viewModel.setBubbleVerticalPadding(it) }
            )
            // [5] Message Spacing
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_bubble_spacing_title),
                    from = BubbleThemeTokens.MIN_ITEM_SPACING_DP,
                    to = BubbleThemeTokens.MAX_ITEM_SPACING_DP,
                    step = 1f,
                    readValue = { cfg, _ -> cfg.bubbles.itemSpacingDp },
                    formatValue = { context.getString(R.string.theme_dp_value, round(it).toInt()) }
                ) { viewModel.setBubbleItemSpacing(it) }
            )
            // [6] Max Bubble Width
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_bubble_max_width_title),
                    from = BubbleThemeTokens.MIN_MAX_WIDTH_PERCENT.toFloat(),
                    to = BubbleThemeTokens.MAX_MAX_WIDTH_PERCENT.toFloat(),
                    step = 2f,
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
                    from = ProfileThemeTokens.MIN_CARD_CORNER_RADIUS_DP,
                    to = ProfileThemeTokens.MAX_CARD_CORNER_RADIUS_DP,
                    step = 2f,
                    readValue = { cfg, _ -> cfg.profile.cardCornerRadiusDp },
                    formatValue = { context.getString(R.string.theme_dp_value, round(it).toInt()) }
                ) {
                    viewModel.selectPreviewMode(PreviewMode.PROFILE)
                    viewModel.setProfileCardCornerRadius(it)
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
                    to = 32f,
                    step = 2f,
                    readValue = { _, res -> res.component(spec.id).cornerRadiusDp },
                    formatValue = { context.getString(R.string.theme_dp_value, round(it).toInt()) }
                ) { r ->
                    viewModel.updateComponentOverride(spec.id) { it.copy(cornerRadiusDp = round(r)) }
                }
            )

            val resetCompBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(34)
                ).apply { topMargin = dp(4) }
                insetTop = 0
                insetBottom = 0
                text = context.getString(R.string.theme_component_reset)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                cornerRadius = dp(9)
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
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(10) }
        }
        val iconIv = ImageView(context).apply {
            tag = "icon_token:$tokenKey"
            layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val hexTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            typeface = Typeface.MONOSPACE
            maxLines = 1
        }
        textCol.addView(titleTv)
        textCol.addView(hexTv)

        // Trailing compact circular color swatch for fast palette scanning
        val swatch = View(context).apply {
            tag = "swatch_token:$tokenKey"
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(2) }
        }

        val resetBtn = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginStart = dp(2) }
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
                cornerRadius = dpF(8.5f)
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
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) }
                setImageResource(R.drawable.ic_wallpaper_24)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val descTv = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val resetWpBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(28)
                )
                insetTop = 0
                insetBottom = 0
                minWidth = 0
                minHeight = dp(28)
                setPadding(dp(10), 0, dp(10), 0)
                text = context.getString(R.string.settings_bubble_reset)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                cornerRadius = dp(8)
                setOnClickListener { onReset() }
            }
            headerRow.addView(wpHeaderIcon)
            headerRow.addView(descTv)
            headerRow.addView(resetWpBtn)
            inner.addView(headerRow)

            // Image & Solid picker buttons (compact high-DPI)
            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(7) }
            }
            val pickImageBtn = MaterialButton(
                ContextThemeWrapper(context, com.google.android.material.R.style.Widget_Material3_Button_TonalButton)
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) }
                insetTop = 0
                insetBottom = 0
                minHeight = dp(34)
                setPadding(dp(8), 0, dp(8), 0)
                text = context.getString(R.string.settings_app_background_pick_image)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                maxLines = 1
                cornerRadius = dp(9)
                setIconResource(R.drawable.ic_image_24)
                iconSize = dp(15)
                iconPadding = dp(5)
                setOnClickListener { onPickWallpaperImage(isGlobal) }
            }
            val pickSolidBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
                insetTop = 0
                insetBottom = 0
                minHeight = dp(34)
                setPadding(dp(8), 0, dp(8), 0)
                text = context.getString(R.string.settings_app_background_pick_color)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                maxLines = 1
                cornerRadius = dp(9)
                setIconResource(R.drawable.ic_palette_24)
                iconSize = dp(15)
                iconPadding = dp(5)
                setOnClickListener {
                    val currentSolid = ThemeResolver.parseHexOrNull(latestWallpaper.value) ?: latestResolvedBg
                    val dialogPreviewMode = if (isGlobal) PreviewMode.HOME_SCREEN else PreviewMode.CHAT_BUBBLES
                    ColorPickerDialogHelper.show(
                        context = context,
                        title = context.getString(R.string.settings_app_background_pick_color),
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
            btnRow.addView(pickImageBtn)
            btnRow.addView(pickSolidBtn)
            inner.addView(btnRow)

            // Presets Horizontal Row (compact swatches)
            val presetsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, dp(2))
            }
            val presetHolders = mutableListOf<PresetHolder>()
            AppBackgroundManager.builtInPresets.forEach { preset ->
                val itemCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(7) }
                    setOnClickListener { onSelectPreset(preset.type, preset.value) }
                }
                val card = MaterialCardView(context).apply {
                    tag = "swatch_preset:${preset.value}"
                    layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                    radius = dpF(10f)
                    cardElevation = 0f
                }
                val frame = FrameLayout(context)
                frame.addView(View(context).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(preset.startColor, preset.endColor)
                    )
                })
                val checkIv = ImageView(context).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER)
                    setImageResource(R.drawable.ic_check_24)
                    val light = ColorUtils.calculateLuminance(preset.startColor) > 0.45
                    setColorFilter(if (light) Color.BLACK else Color.WHITE)
                    visibility = View.GONE
                }
                frame.addView(checkIv)
                card.addView(frame)
                val labelTv = TextView(context).apply {
                    text = context.getString(preset.labelRes)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                    setPadding(0, dp(2), 0, 0)
                }
                itemCol.addView(card)
                itemCol.addView(labelTv)
                presetsRow.addView(itemCol)
                presetHolders.add(PresetHolder(preset.type, preset.value, card, checkIv, labelTv))
            }
            inner.addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(presetsRow)
            })

            inner.addView(divider())
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.settings_app_background_opacity_title),
                    from = AppBackgroundConfig.MIN_OPACITY_PERCENT,
                    to = AppBackgroundConfig.MAX_OPACITY_PERCENT,
                    step = 5f,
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

                resetWpBtn.isEnabled = wp.isCustom
                resetWpBtn.setTextColor(if (wp.isCustom) g.primary else g.secondaryText)
                resetWpBtn.strokeColor = ColorStateList.valueOf(g.divider)

                val tonal = res.component(ThemeConfig.COMPONENT_BUTTON_TONAL)
                pickImageBtn.backgroundTintList = ColorStateList.valueOf(tonal.backgroundColor)
                pickImageBtn.setTextColor(tonal.textColor)
                pickImageBtn.iconTint = ColorStateList.valueOf(tonal.iconColor)

                pickSolidBtn.setTextColor(g.primaryText)
                pickSolidBtn.iconTint = ColorStateList.valueOf(g.primary)
                pickSolidBtn.strokeColor = ColorStateList.valueOf(g.divider)

                presetHolders.forEach { h ->
                    val isSelected = if (!wp.isCustom) {
                        h.type == AppBackgroundConfig.TYPE_DEFAULT
                    } else {
                        wp.type == h.type && wp.value == h.value
                    }
                    h.card.strokeWidth = if (isSelected) dp(2.5f).coerceAtLeast(2) else dp(1)
                    h.card.strokeColor = if (isSelected) g.primary else g.divider
                    h.checkView.visibility = if (isSelected) View.VISIBLE else View.GONE
                    h.labelTv.setTextColor(if (isSelected) g.primary else g.secondaryText)
                }
            }
            addView(inner)
        }
    }

    private fun switchRow(
        title: (ThemeConfig) -> String,
        subtitle: (ThemeConfig) -> String,
        @DrawableRes iconRes: Int? = null,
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
        step: Float,
        readValue: (ThemeConfig, ResolvedTheme) -> Float,
        formatValue: (Float) -> String,
        onChange: (Float) -> Unit
    ): View {
        var isUserDragging = false

        val col = verticalColumn().apply { setPadding(0, dp(4), 0, dp(1)) }
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val valTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(7), dp(2), dp(7), dp(2))
        }
        top.addView(titleTv)
        top.addView(valTv)
        col.addView(top)

        val slider = Slider(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(32)
            )
            valueFrom = from
            valueTo = to
            stepSize = step
            trackHeight = dp(4)
            thumbRadius = dp(7)
            haloRadius = dp(13)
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
            val target = snapToStep(readValue(cfg, res), from, to, step)
            titleTv.setTextColor(g.primaryText)
            valTv.setTextColor(g.primary)
            valTv.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(6f)
                setColor(ColorUtils.setAlphaComponent(g.primary, 24))
            }
            if (!isUserDragging) {
                if (abs(slider.value - target) > 0.001f) {
                    slider.value = target
                }
                valTv.text = formatValue(target)
            }
            slider.thumbTintList = ColorStateList.valueOf(g.primary)
            slider.trackActiveTintList = ColorStateList.valueOf(g.primary)
            slider.trackInactiveTintList = ColorStateList.valueOf(g.divider)
            slider.haloTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(g.primary, 48))
            slider.tickActiveTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(g.onPrimary, 110))
            slider.tickInactiveTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(g.secondaryText, 85))
        }
        return col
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
            chipMinHeight = dpF(28f)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            chipStartPadding = dpF(6f)
            chipEndPadding = dpF(6f)
            textStartPadding = dpF(4f)
            textEndPadding = dpF(4f)
            shapeAppearanceModel = shapeAppearanceModel.toBuilder()
                .setAllCornerSizes(dpF(8f))
                .build()
            if (iconRes != null) {
                setChipIconResource(iconRes)
                chipIconSize = dpF(13.5f)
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
            cardElevation = 0.5f * density
            setContentPadding(dp(10), dp(7), dp(10), dp(7))
        }
        updaters.add { _, res ->
            val comp = res.component(ThemeConfig.COMPONENT_CARD)
            card.setCardBackgroundColor(comp.backgroundColor)
            card.strokeColor = comp.borderColor
            card.strokeWidth = dp(1).coerceAtLeast(1)
            card.radius = dpF((comp.cornerRadiusDp * 0.8f).coerceIn(4f, 16f))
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.03f
            setPadding(dp(3), dp(5), dp(3), dp(3))
        }
        updaters.add { _, res -> tv.setTextColor(res.global.secondaryText) }
        return tv
    }

    private fun divider(): View {
        val v = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                topMargin = dp(2)
                bottomMargin = dp(2)
            }
        }
        updaters.add { _, res -> v.setBackgroundColor(ColorUtils.setAlphaComponent(res.global.divider, 160)) }
        return v
    }

    private fun dp(v: Int): Int = (v * density).toInt()
    private fun dp(v: Float): Int = (v * density).toInt()
    private fun dpF(v: Float): Float = v * density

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
