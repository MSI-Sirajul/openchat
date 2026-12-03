package com.msi.openchat.feature.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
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
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import com.example.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.core.theme.AppThemeMode
import com.msi.openchat.core.theme.BubbleCornerStyle
import com.msi.openchat.core.theme.BubbleThemeTokens
import com.msi.openchat.core.theme.ComponentThemeOverride
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeCategory
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.theme.ThemeRegistry
import com.msi.openchat.core.theme.ThemeResolver
import com.msi.openchat.core.theme.ThemeTokenDescriptor
import com.msi.openchat.core.theme.WallpaperConfig
import com.msi.openchat.core.ui.AppBackgroundConfig
import com.msi.openchat.core.ui.AppBackgroundManager
import kotlin.math.round

class ThemeSectionBuilder(
    private val context: Context,
    private val viewModel: CustomizeThemeViewModel,
    private val onPickWallpaperImage: (isGlobal: Boolean) -> Unit,
    private val onRequestRebuild: () -> Unit
) {
    private val density = context.resources.displayMetrics.density

    fun buildSection(
        container: LinearLayout,
        category: ThemeCategory,
        config: ThemeConfig,
        resolved: ResolvedTheme,
        selectedComponentId: String
    ) {
        container.removeAllViews()
        when (category) {
            ThemeCategory.GLOBAL -> buildGlobalSection(container, config, resolved)
            ThemeCategory.HOME -> buildHomeSection(container, config, resolved)
            ThemeCategory.CHAT -> buildChatSection(container, config, resolved)
            ThemeCategory.BUBBLES -> buildBubblesSection(container, config, resolved)
            ThemeCategory.COMPONENTS -> buildComponentsSection(container, config, resolved, selectedComponentId)
        }
    }

    private fun buildGlobalSection(container: LinearLayout, config: ThemeConfig, resolved: ResolvedTheme) {
        val g = resolved.global
        container.addView(sectionLabel(R.string.theme_section_mode_title, g.secondaryText))
        container.addView(styledCard(resolved).apply {
            val inner = verticalColumn()
            val chips = ChipGroup(context).apply {
                isSingleSelection = true
                isSelectionRequired = true
            }
            AppThemeMode.values().forEach { mode ->
                chips.addView(Chip(context).apply {
                    text = context.getString(mode.displayNameRes)
                    isCheckable = true
                    isChecked = config.mode == mode
                    setOnClickListener { viewModel.setThemeMode(mode) }
                })
            }
            inner.addView(chips)
            inner.addView(divider(g.divider))
            inner.addView(
                switchRow(
                    title = context.getString(R.string.theme_amoled_title),
                    subtitle = context.getString(R.string.theme_amoled_desc),
                    checked = config.global.amoledPureBlack,
                    resolved = resolved
                ) { enabled -> viewModel.setAmoledPureBlack(enabled) }
            )
            addView(inner)
        })

        container.addView(sectionLabel(R.string.theme_section_global_wallpaper, g.secondaryText))
        container.addView(
            wallpaperCard(
                wallpaper = config.global.wallpaper,
                isGlobal = true,
                resolved = resolved,
                onSelectPreset = { type, value -> viewModel.setGlobalWallpaperOption(type, value) },
                onOpacityChange = { viewModel.setGlobalWallpaperOpacity(it) },
                onApplyHomeToggle = { viewModel.setApplyWallpaperToHome(it) },
                onReset = { viewModel.resetGlobalWallpaper() }
            )
        )

        container.addView(sectionLabel(R.string.theme_section_global_colors, g.secondaryText))
        container.addView(tokenListCard(ThemeRegistry.tokensForCategory(ThemeCategory.GLOBAL), config, resolved))
    }

    private fun buildHomeSection(container: LinearLayout, config: ThemeConfig, resolved: ResolvedTheme) {
        val g = resolved.global
        container.addView(sectionLabel(R.string.theme_section_home_behavior, g.secondaryText))
        container.addView(styledCard(resolved).apply {
            val inner = verticalColumn()
            inner.addView(
                switchRow(
                    title = context.getString(R.string.settings_show_nav_labels_title),
                    subtitle = context.getString(R.string.settings_show_nav_labels_desc),
                    checked = config.home.showNavLabels,
                    resolved = resolved
                ) { enabled -> viewModel.setShowNavLabels(enabled) }
            )
            inner.addView(divider(g.divider))

            val til = TextInputLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                hint = context.getString(R.string.theme_home_subtitle_label)
                helperText = context.getString(R.string.theme_home_subtitle_hint)
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                setBoxCornerRadii(dpF(12f), dpF(12f), dpF(12f), dpF(12f))
            }
            val et = TextInputEditText(til.context).apply {
                setText(config.home.toolbarSubtitleText.orEmpty())
                maxLines = 1
                setTextColor(g.primaryText)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        viewModel.setHomeToolbarSubtitle(s?.toString().orEmpty())
                    }
                    override fun afterTextChanged(s: Editable?) {}
                })
            }
            til.addView(et)
            inner.addView(til)
            addView(inner)
        })

        val allHomeTokens = ThemeRegistry.tokensForCategory(ThemeCategory.HOME)
        container.addView(sectionLabel(R.string.theme_section_home_toolbar, g.secondaryText))
        container.addView(tokenListCard(allHomeTokens.filter { it.id.startsWith("home.toolbar") }, config, resolved))

        container.addView(sectionLabel(R.string.theme_section_home_nav, g.secondaryText))
        container.addView(tokenListCard(allHomeTokens.filter { !it.id.startsWith("home.toolbar") }, config, resolved))
    }

    private fun buildChatSection(container: LinearLayout, config: ThemeConfig, resolved: ResolvedTheme) {
        val g = resolved.global
        container.addView(sectionLabel(R.string.theme_section_chat_wallpaper, g.secondaryText))
        container.addView(styledCard(resolved).apply {
            val inner = verticalColumn()
            inner.addView(
                switchRow(
                    title = context.getString(R.string.theme_chat_inherit_bg_title),
                    subtitle = context.getString(R.string.theme_chat_inherit_bg_desc),
                    checked = config.chat.inheritGlobalBackground,
                    resolved = resolved
                ) { inherit ->
                    viewModel.setChatInheritGlobalBackground(inherit)
                    onRequestRebuild()
                }
            )
            addView(inner)
        })

        if (!config.chat.inheritGlobalBackground) {
            container.addView(
                wallpaperCard(
                    wallpaper = config.chat.chatWallpaper ?: WallpaperConfig(applyToHome = false),
                    isGlobal = false,
                    resolved = resolved,
                    onSelectPreset = { type, value -> viewModel.setChatWallpaperOption(type, value) },
                    onOpacityChange = { viewModel.setChatWallpaperOpacity(it) },
                    onApplyHomeToggle = null,
                    onReset = { viewModel.resetChatWallpaper() }
                )
            )
        }

        val chatTokens = ThemeRegistry.tokensForCategory(ThemeCategory.CHAT)
        container.addView(sectionLabel(R.string.theme_section_chat_toolbar, g.secondaryText))
        container.addView(
            tokenListCard(
                chatTokens.filter { it.id.startsWith("chat.toolbar") || it.id == "chat.chatBackgroundColor" },
                config,
                resolved
            )
        )

        container.addView(sectionLabel(R.string.theme_section_chat_composer, g.secondaryText))
        container.addView(tokenListCard(chatTokens.filter { it.id.startsWith("chat.composer") }, config, resolved))
    }

    private fun buildBubblesSection(container: LinearLayout, config: ThemeConfig, resolved: ResolvedTheme) {
        val g = resolved.global
        val b = config.bubbles
        container.addView(sectionLabel(R.string.theme_section_bubble_shape, g.secondaryText))
        container.addView(styledCard(resolved).apply {
            val inner = verticalColumn()

            inner.addView(TextView(context).apply {
                text = context.getString(R.string.theme_bubble_style_label)
                setTextColor(g.primaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(0, 0, 0, dp(6))
            })
            val styleGroup = ChipGroup(context).apply {
                isSingleSelection = true
                isSelectionRequired = true
            }
            BubbleCornerStyle.values().forEach { style ->
                styleGroup.addView(Chip(context).apply {
                    text = context.getString(style.labelRes)
                    isCheckable = true
                    isChecked = b.cornerStyle == style
                    setOnClickListener { viewModel.setBubbleCornerStyle(style) }
                })
            }
            inner.addView(styleGroup)
            inner.addView(divider(g.divider))

            inner.addView(
                sliderRow(
                    title = context.getString(R.string.settings_bubble_corner_radius_title),
                    valueText = context.getString(R.string.theme_dp_value, round(b.cornerRadiusDp).toInt()),
                    from = SessionManager.MIN_BUBBLE_CORNER_RADIUS_DP,
                    to = SessionManager.MAX_BUBBLE_CORNER_RADIUS_DP,
                    step = 2f,
                    current = b.cornerRadiusDp,
                    resolved = resolved
                ) { viewModel.setBubbleCornerRadius(it) }
            )
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.settings_bubble_size_title),
                    valueText = context.getString(R.string.theme_pct_value, round(b.sizeScale * 100f).toInt()),
                    from = 80f,
                    to = 135f,
                    step = 5f,
                    current = (round(b.sizeScale * 20f) * 5f).coerceIn(80f, 135f),
                    resolved = resolved
                ) { viewModel.setBubbleSizeScale(it / 100f) }
            )
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.settings_bubble_transparency_title),
                    valueText = context.getString(R.string.theme_pct_value, round(b.transparencyPercent).toInt()),
                    from = SessionManager.MIN_BUBBLE_TRANSPARENCY_PERCENT,
                    to = SessionManager.MAX_BUBBLE_TRANSPARENCY_PERCENT,
                    step = 5f,
                    current = b.transparencyPercent,
                    resolved = resolved
                ) { viewModel.setBubbleTransparency(it) }
            )
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_bubble_h_padding_title),
                    valueText = context.getString(R.string.theme_dp_value, round(b.horizontalPaddingDp).toInt()),
                    from = BubbleThemeTokens.MIN_HORIZONTAL_PADDING_DP,
                    to = BubbleThemeTokens.MAX_HORIZONTAL_PADDING_DP,
                    step = 1f,
                    current = b.horizontalPaddingDp,
                    resolved = resolved
                ) { viewModel.setBubbleHorizontalPadding(it) }
            )
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_bubble_v_padding_title),
                    valueText = context.getString(R.string.theme_dp_value, round(b.verticalPaddingDp).toInt()),
                    from = BubbleThemeTokens.MIN_VERTICAL_PADDING_DP,
                    to = BubbleThemeTokens.MAX_VERTICAL_PADDING_DP,
                    step = 1f,
                    current = b.verticalPaddingDp,
                    resolved = resolved
                ) { viewModel.setBubbleVerticalPadding(it) }
            )
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_bubble_spacing_title),
                    valueText = context.getString(R.string.theme_dp_value, round(b.itemSpacingDp).toInt()),
                    from = BubbleThemeTokens.MIN_ITEM_SPACING_DP,
                    to = BubbleThemeTokens.MAX_ITEM_SPACING_DP,
                    step = 1f,
                    current = b.itemSpacingDp,
                    resolved = resolved
                ) { viewModel.setBubbleItemSpacing(it) }
            )
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_bubble_max_width_title),
                    valueText = context.getString(R.string.theme_pct_value, b.maxWidthPercent),
                    from = BubbleThemeTokens.MIN_MAX_WIDTH_PERCENT.toFloat(),
                    to = BubbleThemeTokens.MAX_MAX_WIDTH_PERCENT.toFloat(),
                    step = 2f,
                    current = b.maxWidthPercent.toFloat(),
                    resolved = resolved
                ) { viewModel.setBubbleMaxWidthPercent(round(it).toInt()) }
            )
            addView(inner)
        })

        container.addView(sectionLabel(R.string.theme_section_bubble_colors, g.secondaryText))
        container.addView(tokenListCard(ThemeRegistry.tokensForCategory(ThemeCategory.BUBBLES), config, resolved))
    }

    private fun buildComponentsSection(
        container: LinearLayout,
        config: ThemeConfig,
        resolved: ResolvedTheme,
        selectedComponentId: String
    ) {
        val g = resolved.global
        val spec = ThemeRegistry.componentSpecs.firstOrNull { it.id == selectedComponentId }
            ?: ThemeRegistry.componentSpecs.first()
        val raw = config.componentOverrides[spec.id] ?: ComponentThemeOverride()
        val resComp = resolved.component(spec.id)

        container.addView(sectionLabel(R.string.theme_component_select_label, g.secondaryText))
        container.addView(styledCard(resolved).apply {
            val inner = verticalColumn()
            val chipGroup = ChipGroup(context)
            ThemeRegistry.componentSpecs.forEach { comp ->
                chipGroup.addView(Chip(context).apply {
                    text = context.getString(comp.labelRes)
                    isCheckable = true
                    isChecked = comp.id == spec.id
                    setOnClickListener {
                        viewModel.selectComponent(comp.id)
                        onRequestRebuild()
                    }
                })
            }
            inner.addView(chipGroup)
            inner.addView(TextView(context).apply {
                text = context.getString(spec.descriptionRes)
                setTextColor(g.secondaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, dp(6), 0, 0)
            })
            addView(inner)
        })

        container.addView(styledCard(resolved).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
            val inner = verticalColumn()
            val rows = listOf(
                Triple(R.string.theme_component_bg, raw.backgroundColor, resComp.backgroundColor) to
                    { c: Int? -> viewModel.updateComponentOverride(spec.id) { it.copy(backgroundColor = c) } },
                Triple(R.string.theme_component_text, raw.textColor, resComp.textColor) to
                    { c: Int? -> viewModel.updateComponentOverride(spec.id) { it.copy(textColor = c) } },
                Triple(R.string.theme_component_secondary_text, raw.secondaryTextColor, resComp.secondaryTextColor) to
                    { c: Int? -> viewModel.updateComponentOverride(spec.id) { it.copy(secondaryTextColor = c) } },
                Triple(R.string.theme_component_icon, raw.iconColor, resComp.iconColor) to
                    { c: Int? -> viewModel.updateComponentOverride(spec.id) { it.copy(iconColor = c) } },
                Triple(R.string.theme_component_accent, raw.accentColor, resComp.accentColor) to
                    { c: Int? -> viewModel.updateComponentOverride(spec.id) { it.copy(accentColor = c) } },
                Triple(R.string.theme_component_border, raw.borderColor, resComp.borderColor) to
                    { c: Int? -> viewModel.updateComponentOverride(spec.id) { it.copy(borderColor = c) } }
            )
            rows.forEachIndexed { idx, (meta, setter) ->
                val (labelRes, rawVal, resVal) = meta
                inner.addView(
                    colorRow(
                        label = context.getString(labelRes),
                        rawColor = rawVal,
                        resolvedColor = resVal,
                        contrastPartner = if (labelRes == R.string.theme_component_bg) resComp.textColor else resComp.backgroundColor,
                        supportsAlpha = labelRes == R.string.theme_component_border,
                        resolved = resolved,
                        onSelectColor = { setter(it) },
                        onResetColor = { setter(null) }
                    )
                )
                if (idx < rows.lastIndex) inner.addView(divider(g.divider))
            }

            inner.addView(divider(g.divider))
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.theme_component_radius),
                    valueText = context.getString(R.string.theme_dp_value, round(resComp.cornerRadiusDp).toInt()),
                    from = 0f,
                    to = 32f,
                    step = 2f,
                    current = resComp.cornerRadiusDp.coerceIn(0f, 32f),
                    resolved = resolved
                ) { r ->
                    viewModel.updateComponentOverride(spec.id) { it.copy(cornerRadiusDp = r) }
                }
            )

            inner.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = context.getString(R.string.theme_component_reset)
                isEnabled = !raw.isEmpty
                setOnClickListener { viewModel.resetComponent(spec.id) }
            })
            addView(inner)
        })
    }

    private fun tokenListCard(
        tokens: List<ThemeTokenDescriptor>,
        config: ThemeConfig,
        resolved: ResolvedTheme
    ): MaterialCardView {
        return styledCard(resolved).apply {
            val inner = verticalColumn()
            tokens.forEachIndexed { idx, token ->
                val raw = token.readRaw(config)
                val res = token.readResolved(resolved)
                val partner = token.readContrastPartner?.invoke(resolved)
                inner.addView(
                    colorRow(
                        label = context.getString(token.labelRes),
                        rawColor = raw,
                        resolvedColor = res,
                        contrastPartner = partner,
                        supportsAlpha = token.supportsAlpha,
                        resolved = resolved,
                        onSelectColor = { picked -> viewModel.updateTokenColor(token.id, picked) },
                        onResetColor = { viewModel.resetTokenColor(token.id) }
                    )
                )
                if (idx < tokens.lastIndex) inner.addView(divider(resolved.global.divider))
            }
            addView(inner)
        }
    }

    private fun colorRow(
        label: String,
        @ColorInt rawColor: Int?,
        @ColorInt resolvedColor: Int,
        @ColorInt contrastPartner: Int?,
        supportsAlpha: Boolean,
        resolved: ResolvedTheme,
        onSelectColor: (Int) -> Unit,
        onResetColor: () -> Unit
    ): View {
        val g = resolved.global
        val isCustom = rawColor != null
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(0, dp(8), 0, dp(8))
            setOnClickListener {
                ColorPickerDialogHelper.show(
                    context = context,
                    title = label,
                    initialColor = resolvedColor,
                    supportsAlpha = supportsAlpha,
                    contrastPartnerColor = contrastPartner,
                    showReset = isCustom,
                    onColorSelected = onSelectColor,
                    onReset = onResetColor
                )
            }
        }

        val swatch = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(12) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(resolvedColor)
                setStroke(dp(1).coerceAtLeast(1), g.divider)
            }
        }

        val textCol = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            orientation = LinearLayout.VERTICAL
        }
        textCol.addView(TextView(context).apply {
            text = label
            setTextColor(g.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        })
        val statusText = if (isCustom) context.getString(R.string.theme_token_state_custom)
        else context.getString(R.string.theme_token_state_inherited)
        textCol.addView(TextView(context).apply {
            text = "${ThemeResolver.formatHex(resolvedColor, supportsAlpha)} • $statusText"
            setTextColor(if (isCustom) g.primary else g.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        })

        row.addView(swatch)
        row.addView(textCol)

        if (isCustom) {
            row.addView(ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                setBackgroundResource(android.R.color.transparent)
                setImageResource(R.drawable.ic_close_24)
                imageTintList = ColorStateList.valueOf(g.secondaryText)
                contentDescription = context.getString(R.string.theme_reset_token_cd)
                setOnClickListener { onResetColor() }
            })
        }
        return row
    }

    private fun wallpaperCard(
        wallpaper: WallpaperConfig,
        isGlobal: Boolean,
        resolved: ResolvedTheme,
        onSelectPreset: (type: String, value: String) -> Unit,
        onOpacityChange: (Float) -> Unit,
        onApplyHomeToggle: ((Boolean) -> Unit)?,
        onReset: () -> Unit
    ): MaterialCardView {
        val g = resolved.global
        val appBgCfg = wallpaper.toAppBackgroundConfig()
        return styledCard(resolved).apply {
            val inner = verticalColumn()

            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            headerRow.addView(TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                val desc = AppBackgroundManager.describeCurrentBackground(context, appBgCfg)
                text = context.getString(R.string.settings_app_background_current, desc)
                setTextColor(g.primaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            })
            headerRow.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = context.getString(R.string.settings_bubble_reset)
                isEnabled = wallpaper.isCustom
                setOnClickListener { onReset() }
            })
            inner.addView(headerRow)

            // Image & Solid picker buttons
            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
            btnRow.addView(
                MaterialButton(
                    ContextThemeWrapper(context, com.google.android.material.R.style.Widget_Material3_Button_TonalButton)
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                    text = context.getString(R.string.settings_app_background_pick_image)
                    setIconResource(R.drawable.ic_image_24)
                    setOnClickListener { onPickWallpaperImage(isGlobal) }
                }
            )
            btnRow.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = context.getString(R.string.settings_app_background_pick_color)
                setIconResource(R.drawable.ic_palette_24)
                setOnClickListener {
                    val currentSolid = ThemeResolver.parseHexOrNull(wallpaper.value) ?: g.background
                    ColorPickerDialogHelper.show(
                        context = context,
                        title = context.getString(R.string.settings_app_background_pick_color),
                        initialColor = currentSolid,
                        supportsAlpha = false,
                        contrastPartnerColor = g.primaryText,
                        showReset = wallpaper.type == AppBackgroundConfig.TYPE_SOLID,
                        onColorSelected = { picked ->
                            onSelectPreset(AppBackgroundConfig.TYPE_SOLID, ThemeResolver.formatHex(picked))
                        },
                        onReset = onReset
                    )
                }
            })
            inner.addView(btnRow)

            // Presets Horizontal Row
            val presetsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, dp(4))
            }
            AppBackgroundManager.builtInPresets.forEach { preset ->
                val isSelected = if (!wallpaper.isCustom) {
                    preset.type == AppBackgroundConfig.TYPE_DEFAULT
                } else {
                    wallpaper.type == preset.type && wallpaper.value == preset.value
                }
                val itemCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(10) }
                    setOnClickListener { onSelectPreset(preset.type, preset.value) }
                }
                val card = MaterialCardView(context).apply {
                    tag = "swatch_preset:${preset.value}"
                    layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                    radius = dpF(12f)
                    cardElevation = 0f
                    strokeWidth = if (isSelected) dp(2.5f).coerceAtLeast(2) else dp(1)
                    strokeColor = if (isSelected) g.primary else g.divider
                }
                val frame = FrameLayout(context)
                frame.addView(View(context).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(preset.startColor, preset.endColor)
                    )
                })
                if (isSelected) {
                    frame.addView(ImageView(context).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
                        setImageResource(R.drawable.ic_check_24)
                        val light = ColorUtils.calculateLuminance(preset.startColor) > 0.45
                        setColorFilter(if (light) Color.BLACK else Color.WHITE)
                    })
                }
                card.addView(frame)
                itemCol.addView(card)
                itemCol.addView(TextView(context).apply {
                    text = context.getString(preset.labelRes)
                    setTextColor(g.secondaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(0, dp(4), 0, 0)
                })
                presetsRow.addView(itemCol)
            }
            inner.addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(presetsRow)
            })

            inner.addView(divider(g.divider))
            inner.addView(
                sliderRow(
                    title = context.getString(R.string.settings_app_background_opacity_title),
                    valueText = context.getString(R.string.settings_app_background_opacity_value, round(wallpaper.opacityPercent).toInt()),
                    from = AppBackgroundConfig.MIN_OPACITY_PERCENT,
                    to = AppBackgroundConfig.MAX_OPACITY_PERCENT,
                    step = 5f,
                    current = (round(wallpaper.opacityPercent / 5f) * 5f).coerceIn(0f, 100f),
                    resolved = resolved,
                    onChange = onOpacityChange
                )
            )

            if (onApplyHomeToggle != null) {
                inner.addView(divider(g.divider))
                inner.addView(
                    switchRow(
                        title = context.getString(R.string.settings_app_background_apply_home_title),
                        subtitle = context.getString(R.string.settings_app_background_apply_home_desc),
                        checked = wallpaper.applyToHome,
                        resolved = resolved,
                        onToggle = onApplyHomeToggle
                    )
                )
            }
            addView(inner)
        }
    }

    private fun switchRow(
        title: String,
        subtitle: String,
        checked: Boolean,
        resolved: ResolvedTheme,
        onToggle: (Boolean) -> Unit
    ): View {
        val g = resolved.global
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(0, dp(6), 0, dp(6))
        }
        val textCol = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12)
            }
            orientation = LinearLayout.VERTICAL
        }
        textCol.addView(TextView(context).apply {
            text = title
            setTextColor(g.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        })
        textCol.addView(TextView(context).apply {
            text = subtitle
            setTextColor(g.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        })
        val toggle = MaterialSwitch(context).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        row.addView(textCol)
        row.addView(toggle)
        return row
    }

    private fun sliderRow(
        title: String,
        valueText: String,
        from: Float,
        to: Float,
        step: Float,
        current: Float,
        resolved: ResolvedTheme,
        onChange: (Float) -> Unit
    ): View {
        val g = resolved.global
        val col = verticalColumn().apply { setPadding(0, dp(6), 0, dp(2)) }
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = title
            setTextColor(g.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        val valTv = TextView(context).apply {
            text = valueText
            setTextColor(g.primary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        top.addView(titleTv)
        top.addView(valTv)
        col.addView(top)

        col.addView(Slider(context).apply {
            valueFrom = from
            valueTo = to
            stepSize = step
            value = current.coerceIn(from, to)
            thumbTintList = ColorStateList.valueOf(g.primary)
            trackActiveTintList = ColorStateList.valueOf(g.primary)
            trackInactiveTintList = ColorStateList.valueOf(g.divider)
            addOnChangeListener { _, v, fromUser ->
                if (fromUser) onChange(v)
            }
        })
        return col
    }

    private fun styledCard(resolved: ResolvedTheme): MaterialCardView {
        val comp = resolved.component(ThemeConfig.COMPONENT_CARD)
        return MaterialCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setCardBackgroundColor(comp.backgroundColor)
            strokeColor = comp.borderColor
            strokeWidth = dp(1).coerceAtLeast(1)
            radius = dpF(comp.cornerRadiusDp)
            cardElevation = 0.5f * density
            setContentPadding(dp(14), dp(10), dp(14), dp(10))
        }
    }

    private fun verticalColumn(): LinearLayout = LinearLayout(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        orientation = LinearLayout.VERTICAL
    }

    private fun sectionLabel(resId: Int, @ColorInt color: Int): TextView = TextView(context).apply {
        text = context.getString(resId)
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        setPadding(dp(2), dp(8), dp(2), dp(6))
    }

    private fun divider(@ColorInt color: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        }
        setBackgroundColor(color)
    }

    private fun dp(v: Int): Int = (v * density).toInt()
    private fun dp(v: Float): Int = (v * density).toInt()
    private fun dpF(v: Float): Float = v * density
}
