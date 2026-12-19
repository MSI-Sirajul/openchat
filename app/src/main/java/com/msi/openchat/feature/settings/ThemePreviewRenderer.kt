package com.msi.openchat.feature.settings

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import com.example.databinding.LayoutThemePreviewStageBinding
import com.msi.openchat.core.theme.BubbleThemeAdapter
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ProfileThemeAdapter
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.ui.AppBackgroundManager

object ThemePreviewRenderer {

    fun render(
        binding: LayoutThemePreviewStageBinding,
        resolved: ResolvedTheme,
        previewMode: PreviewMode,
        componentId: String? = null
    ) {
        val density = binding.root.resources.displayMetrics.density

        val isHomeCanvas = previewMode == PreviewMode.HOME_TITLE_BAR ||
            previewMode == PreviewMode.HOME_BOTTOM_NAV ||
            previewMode == PreviewMode.HOME_SCREEN
        val isChatCanvas = previewMode == PreviewMode.CHAT_TITLE_BAR ||
            previewMode == PreviewMode.CHAT_BUBBLES ||
            previewMode == PreviewMode.CHAT_COMPOSER
        val isProfile = previewMode == PreviewMode.PROFILE
        val isComponent = previewMode == PreviewMode.COMPONENT || previewMode == PreviewMode.AI_STUDIO

        binding.layoutPreviewHomeCanvas.visibility = if (isHomeCanvas) View.VISIBLE else View.GONE
        binding.layoutPreviewChatCanvas.visibility = if (isChatCanvas) View.VISIBLE else View.GONE
        binding.layoutPreviewProfile.visibility = if (isProfile) View.VISIBLE else View.GONE
        binding.layoutPreviewComponent.visibility = if (isComponent) View.VISIBLE else View.GONE

        binding.layoutPreviewHomeTitleBar.visibility =
            if (previewMode == PreviewMode.HOME_TITLE_BAR) View.VISIBLE else View.GONE
        binding.layoutPreviewHomeBottomNav.visibility =
            if (previewMode == PreviewMode.HOME_BOTTOM_NAV) View.VISIBLE else View.GONE
        binding.layoutPreviewHome.visibility =
            if (previewMode == PreviewMode.HOME_SCREEN) View.VISIBLE else View.GONE

        binding.layoutPreviewChatTitleBar.visibility =
            if (previewMode == PreviewMode.CHAT_TITLE_BAR) View.VISIBLE else View.GONE
        binding.layoutPreviewChat.visibility =
            if (previewMode == PreviewMode.CHAT_BUBBLES) View.VISIBLE else View.GONE
        binding.layoutPreviewChatComposer.visibility =
            if (previewMode == PreviewMode.CHAT_COMPOSER) View.VISIBLE else View.GONE

        applyStageOutline(binding.cardPreviewStage, resolved, stageRadiusDp = 18f)

        when {
            isHomeCanvas -> renderHomeStages(binding, resolved, previewMode, density)
            isChatCanvas -> renderChatStages(binding, resolved, previewMode, density)
            isProfile -> renderProfileStage(binding, resolved, density)
            else -> renderComponentStage(binding, resolved, componentId, density)
        }
    }

    fun applyStageOutline(stageView: View, resolved: ResolvedTheme, stageRadiusDp: Float) {
        val density = stageView.resources.displayMetrics.density
        stageView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = stageRadiusDp * density
            setColor(resolved.global.surface)
            setStroke((1f * density).toInt().coerceAtLeast(1), resolved.global.divider)
        }
        stageView.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        stageView.clipToOutline = true
    }

    private fun renderHomeStages(
        binding: LayoutThemePreviewStageBinding,
        resolved: ResolvedTheme,
        previewMode: PreviewMode,
        density: Float
    ) {
        val g = resolved.global
        val h = resolved.home

        binding.layoutPreviewHomeCanvas.setBackgroundColor(g.background)
        val wpCfg = g.wallpaper.toAppBackgroundConfig()
        AppBackgroundManager.applyBackground(
            imageView = binding.imgPreviewHomeBg,
            scrimView = binding.viewPreviewHomeScrim,
            config = wpCfg,
            isDark = resolved.isDark,
            forHome = true,
            blurRadiusDp = resolved.glass.wallpaperBlurDp
        )

        val hasHomeWp = wpCfg.isCustom && wpCfg.applyToHome
        val alpha = if (hasHomeWp) {
            (255f - 140f * AppBackgroundManager.computeBackgroundAlpha(wpCfg.opacityPercent)).toInt().coerceIn(96, 255)
        } else {
            255
        }
        val toolbarColor = ColorUtils.setAlphaComponent(h.toolbarBackground, alpha)
        val bottomNavColor = ColorUtils.setAlphaComponent(h.bottomNavBg, alpha)

        if (previewMode == PreviewMode.HOME_TITLE_BAR) {
            binding.previewHomeTitlebarToolbar.setBackgroundColor(toolbarColor)
            binding.previewHomeTitlebarTitle.setTextColor(h.toolbarTitle)
            if (!h.toolbarSubtitleText.isNullOrBlank()) {
                binding.previewHomeTitlebarSubtitle.visibility = View.VISIBLE
                binding.previewHomeTitlebarSubtitle.text = h.toolbarSubtitleText
                binding.previewHomeTitlebarSubtitle.setTextColor(h.toolbarSubtitle)
            } else {
                binding.previewHomeTitlebarSubtitle.visibility = View.GONE
            }
            binding.previewHomeTitlebarAvatarRing.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke((1.5f * density).toInt().coerceAtLeast(1), h.toolbarProfileRing)
            }
            binding.previewHomeTitlebarAvatarText.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
            binding.previewHomeTitlebarAvatarText.setTextColor(g.avatarText)
            binding.previewHomeTitlebarIconOverflow.imageTintList = ColorStateList.valueOf(h.toolbarSettingsIcon)

            val searchBg = if (hasHomeWp && resolved.glass.enabled) {
                GlassEffectStyler.computeGlassPanelColor(h.searchBg, resolved)
            } else {
                h.searchBg
            }
            val searchStroke = if (hasHomeWp && resolved.glass.enabled) {
                GlassEffectStyler.computeGlassBorderColor(h.searchStroke, resolved)
            } else {
                h.searchStroke
            }
            binding.previewHomeTitlebarSearchPill.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 15f * density
                setColor(searchBg)
                setStroke((1f * density).toInt().coerceAtLeast(1), searchStroke)
            }
            binding.previewHomeTitlebarSearchIcon.imageTintList = ColorStateList.valueOf(h.searchIcon)
            binding.previewHomeTitlebarSearchHint.setTextColor(h.searchHint)
        }

        if (previewMode == PreviewMode.HOME_BOTTOM_NAV) {
            binding.previewHomeNavSampleAvatar.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
            binding.previewHomeNavSampleAvatar.setTextColor(g.avatarText)
            binding.previewHomeNavSampleName.setTextColor(g.primaryText)
            binding.previewHomeNavSampleMsg.setTextColor(g.secondaryText)

            binding.previewHomeNavAiFab.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(g.surface)
                setStroke((1f * density).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(g.primary, 100))
            }
            binding.previewHomeNavAiIcon.imageTintList = ColorStateList.valueOf(h.toolbarAiIcon)

            binding.previewHomeNavFab.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(h.fabBg)
            }
            binding.previewHomeNavFabIcon.imageTintList = ColorStateList.valueOf(h.fabIcon)

            binding.previewHomeNavDivider.setBackgroundColor(h.bottomNavDivider)
            binding.previewHomeNavBar.setBackgroundColor(bottomNavColor)
            binding.previewHomeNavIndicator.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 11f * density
                setColor(h.bottomNavIndicator)
            }
            binding.previewHomeNavSelectedIcon.imageTintList = ColorStateList.valueOf(h.bottomNavSelectedIcon)
            binding.previewHomeNavSelectedLabel.setTextColor(h.bottomNavSelectedText)
            binding.previewHomeNavUnselectedIcon1.imageTintList = ColorStateList.valueOf(h.bottomNavUnselectedIcon)
            binding.previewHomeNavUnselectedIcon2.imageTintList = ColorStateList.valueOf(h.bottomNavUnselectedIcon)
            binding.previewHomeNavUnselectedIcon3.imageTintList = ColorStateList.valueOf(h.bottomNavUnselectedIcon)
            binding.previewHomeNavUnselectedLabel1.setTextColor(h.bottomNavUnselectedText)
            binding.previewHomeNavUnselectedLabel2.setTextColor(h.bottomNavUnselectedText)
            binding.previewHomeNavUnselectedLabel3.setTextColor(h.bottomNavUnselectedText)

            val labelVis = if (h.showNavLabels) View.VISIBLE else View.GONE
            binding.previewHomeNavSelectedLabel.visibility = labelVis
            binding.previewHomeNavUnselectedLabel1.visibility = labelVis
            binding.previewHomeNavUnselectedLabel2.visibility = labelVis
            binding.previewHomeNavUnselectedLabel3.visibility = labelVis
        }

        if (previewMode == PreviewMode.HOME_SCREEN) {
            binding.previewHomeToolbar.setBackgroundColor(toolbarColor)
            binding.previewHomeTitle.setTextColor(h.toolbarTitle)
            if (!h.toolbarSubtitleText.isNullOrBlank()) {
                binding.previewHomeSubtitle.visibility = View.VISIBLE
                binding.previewHomeSubtitle.text = h.toolbarSubtitleText
                binding.previewHomeSubtitle.setTextColor(h.toolbarSubtitle)
            } else {
                binding.previewHomeSubtitle.visibility = View.GONE
            }
            binding.previewHomeAvatarRing.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke((1.5f * density).toInt().coerceAtLeast(1), h.toolbarProfileRing)
            }
            binding.previewHomeAvatarText.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
            binding.previewHomeAvatarText.setTextColor(g.avatarText)
            binding.previewHomeIconOverflow.imageTintList = ColorStateList.valueOf(h.toolbarSettingsIcon)

            val searchBg = if (hasHomeWp && resolved.glass.enabled) {
                GlassEffectStyler.computeGlassPanelColor(h.searchBg, resolved)
            } else {
                h.searchBg
            }
            val searchStroke = if (hasHomeWp && resolved.glass.enabled) {
                GlassEffectStyler.computeGlassBorderColor(h.searchStroke, resolved)
            } else {
                h.searchStroke
            }
            binding.previewHomeSearchPill.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(searchBg)
                setStroke((1f * density).toInt().coerceAtLeast(1), searchStroke)
            }
            binding.previewHomeSearchIcon.imageTintList = ColorStateList.valueOf(h.searchIcon)
            binding.previewHomeSearchHint.setTextColor(h.searchHint)

            binding.previewHomeRowAvatar.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
            binding.previewHomeRowAvatar.setTextColor(g.avatarText)
            binding.previewHomeRowName.setTextColor(g.primaryText)
            binding.previewHomeRowMsg.setTextColor(g.secondaryText)
            binding.previewHomeRowTime.setTextColor(g.secondaryText)

            binding.previewHomeAiFab.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(g.surface)
                setStroke((1f * density).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(g.primary, 100))
            }
            binding.previewHomeAiFabIcon.imageTintList = ColorStateList.valueOf(h.toolbarAiIcon)

            binding.previewHomeFab.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(h.fabBg)
            }
            binding.previewHomeFabIcon.imageTintList = ColorStateList.valueOf(h.fabIcon)

            binding.previewHomeBottomNavDivider.setBackgroundColor(h.bottomNavDivider)
            binding.previewHomeBottomNav.setBackgroundColor(bottomNavColor)
            binding.previewNavIndicator.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(h.bottomNavIndicator)
            }
            binding.previewNavSelectedIcon.imageTintList = ColorStateList.valueOf(h.bottomNavSelectedIcon)
            binding.previewNavSelectedLabel.setTextColor(h.bottomNavSelectedText)
            binding.previewNavUnselectedIcon1.imageTintList = ColorStateList.valueOf(h.bottomNavUnselectedIcon)
            binding.previewNavUnselectedIcon2.imageTintList = ColorStateList.valueOf(h.bottomNavUnselectedIcon)
            binding.previewNavUnselectedIcon3.imageTintList = ColorStateList.valueOf(h.bottomNavUnselectedIcon)
            binding.previewNavUnselectedLabel1.setTextColor(h.bottomNavUnselectedText)
            binding.previewNavUnselectedLabel2.setTextColor(h.bottomNavUnselectedText)
            binding.previewNavUnselectedLabel3.setTextColor(h.bottomNavUnselectedText)

            val labelVis = if (h.showNavLabels) View.VISIBLE else View.GONE
            binding.previewNavSelectedLabel.visibility = labelVis
            binding.previewNavUnselectedLabel1.visibility = labelVis
            binding.previewNavUnselectedLabel2.visibility = labelVis
            binding.previewNavUnselectedLabel3.visibility = labelVis
        }
    }

    private fun renderChatStages(
        binding: LayoutThemePreviewStageBinding,
        resolved: ResolvedTheme,
        previewMode: PreviewMode,
        density: Float
    ) {
        val g = resolved.global
        val ch = resolved.chat
        val b = resolved.bubbles

        binding.layoutPreviewChatCanvas.setBackgroundColor(ch.chatBackground)
        AppBackgroundManager.applyBackground(
            imageView = binding.imgPreviewChatBg,
            scrimView = binding.viewPreviewChatScrim,
            config = ch.effectiveWallpaper.toAppBackgroundConfig(),
            isDark = resolved.isDark,
            forHome = false,
            blurRadiusDp = resolved.glass.wallpaperBlurDp
        )

        if (previewMode == PreviewMode.CHAT_TITLE_BAR) {
            binding.previewChatToolbar.setBackgroundColor(ch.toolbarBackground)
            binding.previewChatBackIcon.imageTintList = ColorStateList.valueOf(ch.toolbarBackIcon)
            binding.previewChatAvatar.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
            binding.previewChatAvatar.setTextColor(g.avatarText)
            binding.previewChatTitle.setTextColor(ch.toolbarTitle)
            binding.previewChatSubtitle.setTextColor(ch.toolbarSubtitle)
            binding.previewChatVideoIcon.imageTintList = ColorStateList.valueOf(ch.toolbarVideoCallIcon)
            binding.previewChatAudioIcon.imageTintList = ColorStateList.valueOf(ch.toolbarAudioCallIcon)
            binding.previewChatMoreIcon.imageTintList = ColorStateList.valueOf(ch.toolbarOverflowIcon)
            binding.previewChatToolbarDivider.setBackgroundColor(ch.divider)

            binding.previewChatToolbarDateHint.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(b.dateCapsuleBg)
            }
            binding.previewChatToolbarDateHint.setTextColor(b.dateCapsuleText)
        }

        if (previewMode == PreviewMode.CHAT_BUBBLES) {
            binding.previewChatDateCapsule.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(b.dateCapsuleBg)
            }
            binding.previewChatDateCapsule.setTextColor(b.dateCapsuleText)

            BubbleThemeAdapter.applyPreviewBubbleTextView(binding.previewBubbleIncoming, b, isOutgoing = false)
            BubbleThemeAdapter.applyPreviewBubbleTextView(binding.previewBubbleOutgoing, b, isOutgoing = true)

            val parentWidthPx = (binding.layoutPreviewChatCanvas.width.takeIf { it > 0 }
                ?: (binding.root.resources.displayMetrics.widthPixels - (56f * density).toInt()))
            val sideAllowancePx = ((parentWidthPx * (100 - b.maxWidthPercent) / 100f)).toInt()
                .coerceAtLeast((18f * density).toInt())
            val gapTopPx = (b.itemSpacingDp * 0.45f * density).toInt().coerceAtLeast(0)

            (binding.previewBubbleIncoming.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                lp.marginEnd = sideAllowancePx
                binding.previewBubbleIncoming.layoutParams = lp
            }
            (binding.previewBubbleOutgoing.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                lp.marginStart = sideAllowancePx
                lp.topMargin = gapTopPx
                binding.previewBubbleOutgoing.layoutParams = lp
            }

            binding.previewBubbleIncomingTs.setTextColor(b.timestampIncoming)
            binding.previewBubbleOutgoingTs.setTextColor(b.timestampOutgoing)
            binding.previewBubbleReadTick.imageTintList = ColorStateList.valueOf(b.readReceipt)
        }

        if (previewMode == PreviewMode.CHAT_COMPOSER) {
            BubbleThemeAdapter.applyPreviewBubbleTextView(binding.previewChatComposerSampleBubble, b, isOutgoing = false)
            binding.previewChatComposerDivider.setBackgroundColor(ch.divider)
            binding.previewChatComposerBar.setBackgroundColor(ch.composerBg)
            binding.previewChatAttachIcon.imageTintList = ColorStateList.valueOf(ch.composerAttachIcon)
            binding.previewChatAiIcon.imageTintList = ColorStateList.valueOf(ch.composerAiIcon)
            binding.previewChatInputPill.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 15f * density
                setColor(ch.composerInputBg)
                setStroke((1f * density).toInt().coerceAtLeast(1), ch.composerInputBorder)
            }
            binding.previewChatInputText.setTextColor(ch.composerText)
            binding.previewChatCursorBar.setBackgroundColor(ch.composerCursor)
            binding.previewChatInputHint.setTextColor(ch.composerHint)
            binding.previewChatSendBtn.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ch.composerSendBg)
            }
            binding.previewChatSendIcon.imageTintList = ColorStateList.valueOf(ch.composerSendIcon)
        }
    }

    private fun renderProfileStage(
        binding: LayoutThemePreviewStageBinding,
        resolved: ResolvedTheme,
        density: Float
    ) {
        val p = resolved.profile
        binding.layoutPreviewProfile.setBackgroundColor(p.screenBg)

        if (p.showHeaderWave) {
            binding.previewProfileWave.visibility = View.VISIBLE
            binding.previewProfileWave.setImageDrawable(
                ProfileThemeAdapter.ProfileHeaderWaveDrawable(
                    lightColor = p.headerWaveLight,
                    midColor = p.headerWaveMid,
                    baseColor = p.screenBg
                )
            )
        } else {
            binding.previewProfileWave.visibility = View.GONE
        }

        binding.previewProfileBackIcon.imageTintList = ColorStateList.valueOf(p.topBarIcon)
        binding.previewProfileMenuIcon.imageTintList = ColorStateList.valueOf(p.topBarIcon)

        binding.previewProfileAvatar.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(p.avatarBg)
            setStroke((2f * density).toInt().coerceAtLeast(1), p.avatarRing)
        }
        binding.previewProfileAvatar.setTextColor(resolved.global.onPrimary)

        binding.previewProfileCameraBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(p.cameraBadgeBg)
            setStroke((1.5f * density).toInt().coerceAtLeast(1), p.avatarRing)
        }
        binding.previewProfileCameraIcon.imageTintList = ColorStateList.valueOf(p.cameraBadgeIcon)

        binding.previewProfileName.setTextColor(p.nameText)
        binding.previewProfileUsername.setTextColor(p.usernameText)

        GlassEffectStyler.styleSurface(
            view = binding.previewProfileCard,
            resolved = resolved,
            customBg = p.cardBg,
            customBorder = p.cardStroke,
            cornerRadiusDp = 0f,
            strokeWidthDp = 0f,
            preserveExactBg = p.hasExplicitCardBg
        )
        binding.previewProfileDetailIcon.imageTintList = ColorStateList.valueOf(p.detailIcon)
        binding.previewProfileDetailLabel.setTextColor(p.detailLabel)
        binding.previewProfileDetailValue.setTextColor(p.detailValue)

        binding.previewProfileActionBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(p.actionButtonBg)
        }
        binding.previewProfileActionIcon.imageTintList = ColorStateList.valueOf(p.actionButtonText)
        binding.previewProfileActionText.setTextColor(p.actionButtonText)
    }

    private fun renderComponentStage(
        binding: LayoutThemePreviewStageBinding,
        resolved: ResolvedTheme,
        componentId: String?,
        density: Float
    ) {
        val targetId = componentId ?: ThemeConfig.COMPONENT_CARD
        val targetTheme = resolved.component(targetId)
        val containerTheme = when (targetId) {
            ThemeConfig.COMPONENT_DIALOG,
            ThemeConfig.COMPONENT_LIST_ITEM,
            ThemeConfig.COMPONENT_CARD -> targetTheme
            else -> resolved.component(ThemeConfig.COMPONENT_CARD)
        }
        val primaryTheme = if (targetId == ThemeConfig.COMPONENT_BUTTON_PRIMARY) {
            targetTheme
        } else {
            resolved.component(ThemeConfig.COMPONENT_BUTTON_PRIMARY)
        }
        val tonalTheme = if (targetId == ThemeConfig.COMPONENT_BUTTON_TONAL) {
            targetTheme
        } else {
            resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL)
        }
        val badgeTheme = if (targetId == ThemeConfig.COMPONENT_BADGE) {
            targetTheme
        } else {
            resolved.component(ThemeConfig.COMPONENT_BADGE)
        }

        binding.layoutPreviewComponent.setBackgroundColor(resolved.global.background)

        GlassEffectStyler.styleSurface(
            view = binding.previewCompCard,
            resolved = resolved,
            customBg = containerTheme.backgroundColor,
            customBorder = containerTheme.borderColor,
            cornerRadiusDp = 0f,
            strokeWidthDp = 0f
        )
        binding.previewCompIcon.imageTintList = ColorStateList.valueOf(containerTheme.iconColor)
        binding.previewCompTitle.setTextColor(containerTheme.textColor)
        binding.previewCompSubtitle.setTextColor(containerTheme.secondaryTextColor)

        binding.previewCompBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = badgeTheme.cornerRadiusDp.coerceIn(6f, 16f) * density
            setColor(badgeTheme.backgroundColor)
            setStroke((1f * density).toInt().coerceAtLeast(1), badgeTheme.borderColor)
        }
        binding.previewCompBadge.setTextColor(badgeTheme.textColor)

        binding.previewCompPrimaryBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = primaryTheme.cornerRadiusDp.coerceIn(4f, 18f) * density
            setColor(primaryTheme.backgroundColor)
            setStroke((1f * density).toInt().coerceAtLeast(1), primaryTheme.borderColor)
        }
        binding.previewCompPrimaryBtn.setTextColor(primaryTheme.textColor)

        binding.previewCompTonalBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = tonalTheme.cornerRadiusDp.coerceIn(4f, 18f) * density
            setColor(tonalTheme.backgroundColor)
            setStroke((1f * density).toInt().coerceAtLeast(1), tonalTheme.borderColor)
        }
        binding.previewCompTonalBtn.setTextColor(tonalTheme.textColor)
    }
}
