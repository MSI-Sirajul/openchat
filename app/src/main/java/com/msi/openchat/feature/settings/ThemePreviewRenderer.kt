package com.msi.openchat.feature.settings

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import com.example.databinding.ActivityCustomizeThemeBinding
import com.google.android.material.button.MaterialButton
import com.msi.openchat.core.theme.BubbleThemeAdapter
import com.msi.openchat.core.theme.ProfileThemeAdapter
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.ui.AppBackgroundManager

object ThemePreviewRenderer {

    fun render(
        binding: ActivityCustomizeThemeBinding,
        resolved: ResolvedTheme,
        previewMode: PreviewMode
    ) {
        val g = resolved.global
        val density = binding.root.resources.displayMetrics.density

        val isHomeCanvas = previewMode == PreviewMode.HOME_TITLE_BAR ||
            previewMode == PreviewMode.HOME_BOTTOM_NAV ||
            previewMode == PreviewMode.HOME_SCREEN
        val isChatCanvas = previewMode == PreviewMode.CHAT_TITLE_BAR ||
            previewMode == PreviewMode.CHAT_BUBBLES ||
            previewMode == PreviewMode.CHAT_COMPOSER
        val isProfile = previewMode == PreviewMode.PROFILE

        binding.layoutPreviewHomeCanvas.visibility = if (isHomeCanvas) View.VISIBLE else View.GONE
        binding.layoutPreviewChatCanvas.visibility = if (isChatCanvas) View.VISIBLE else View.GONE
        binding.layoutPreviewProfile.visibility = if (isProfile) View.VISIBLE else View.GONE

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

        // Style slim scrollable preview mode pills
        binding.layoutPreviewSwitcherTrack.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 18f * density
            setColor(g.surfaceVariant)
            setStroke((1f * density).toInt().coerceAtLeast(1), g.divider)
        }

        val modeButtons: List<Pair<PreviewMode, MaterialButton>> = listOf(
            PreviewMode.HOME_TITLE_BAR to binding.btnPreviewHomeTitleBar,
            PreviewMode.HOME_BOTTOM_NAV to binding.btnPreviewHomeBottomNav,
            PreviewMode.HOME_SCREEN to binding.btnPreviewHomeFull,
            PreviewMode.CHAT_TITLE_BAR to binding.btnPreviewChatTitleBar,
            PreviewMode.CHAT_BUBBLES to binding.btnPreviewChatBubbles,
            PreviewMode.CHAT_COMPOSER to binding.btnPreviewChatComposer,
            PreviewMode.PROFILE to binding.btnPreviewProfile
        )
        var selectedBtn: MaterialButton? = null
        modeButtons.forEach { (mode, btn) ->
            val selected = mode == previewMode
            if (selected) selectedBtn = btn
            btn.backgroundTintList = ColorStateList.valueOf(
                if (selected) g.primary else Color.TRANSPARENT
            )
            btn.setTextColor(if (selected) g.onPrimary else g.secondaryText)
            btn.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        selectedBtn?.let { target ->
            binding.scrollPreviewModeTabs.post {
                val scrollWidth = binding.scrollPreviewModeTabs.width
                if (scrollWidth > 0 && target.width > 0) {
                    val centerX = (target.left - (scrollWidth - target.width) / 2).coerceAtLeast(0)
                    binding.scrollPreviewModeTabs.smoothScrollTo(centerX, 0)
                }
            }
        }

        when {
            isHomeCanvas -> renderHomeStages(binding, resolved, previewMode, density)
            isChatCanvas -> renderChatStages(binding, resolved, previewMode, density)
            else -> renderProfileStage(binding, resolved, density)
        }
    }

    private fun renderHomeStages(
        binding: ActivityCustomizeThemeBinding,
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
            forHome = true
        )

        val hasHomeWp = wpCfg.isCustom && wpCfg.applyToHome
        val alpha = if (hasHomeWp) {
            (255f - 140f * AppBackgroundManager.computeBackgroundAlpha(wpCfg.opacityPercent)).toInt().coerceIn(96, 255)
        } else {
            255
        }
        val toolbarColor = ColorUtils.setAlphaComponent(h.toolbarBackground, alpha)
        val bottomNavColor = ColorUtils.setAlphaComponent(h.bottomNavBg, alpha)

        // Stage 1: Home Title Bar + Search Pill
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
            binding.previewHomeTitlebarIconAi.imageTintList = ColorStateList.valueOf(h.toolbarAiIcon)
            binding.previewHomeTitlebarIconRequests.imageTintList = ColorStateList.valueOf(h.toolbarRequestsIcon)
            binding.previewHomeTitlebarIconSettings.imageTintList = ColorStateList.valueOf(h.toolbarSettingsIcon)

            binding.previewHomeTitlebarSearchPill.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 17f * density
                setColor(h.searchBg)
                setStroke((1f * density).toInt().coerceAtLeast(1), h.searchStroke)
            }
            binding.previewHomeTitlebarSearchIcon.imageTintList = ColorStateList.valueOf(h.searchIcon)
            binding.previewHomeTitlebarSearchHint.setTextColor(h.searchHint)
        }

        // Stage 2: Home Bottom Navigation & FAB
        if (previewMode == PreviewMode.HOME_BOTTOM_NAV) {
            binding.previewHomeNavSampleAvatar.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
            binding.previewHomeNavSampleAvatar.setTextColor(g.avatarText)
            binding.previewHomeNavSampleName.setTextColor(g.primaryText)
            binding.previewHomeNavSampleMsg.setTextColor(g.secondaryText)

            binding.previewHomeNavFab.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(h.fabBg)
            }
            binding.previewHomeNavFabIcon.imageTintList = ColorStateList.valueOf(h.fabIcon)

            binding.previewHomeNavDivider.setBackgroundColor(h.bottomNavDivider)
            binding.previewHomeNavBar.setBackgroundColor(bottomNavColor)
            binding.previewHomeNavIndicator.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(h.bottomNavIndicator)
            }
            binding.previewHomeNavSelectedIcon.imageTintList = ColorStateList.valueOf(h.bottomNavSelectedIcon)
            binding.previewHomeNavSelectedLabel.setTextColor(h.bottomNavSelectedText)
            binding.previewHomeNavUnselectedIcon1.imageTintList = ColorStateList.valueOf(h.bottomNavUnselectedIcon)
            binding.previewHomeNavUnselectedIcon2.imageTintList = ColorStateList.valueOf(h.bottomNavUnselectedIcon)
            binding.previewHomeNavUnselectedLabel1.setTextColor(h.bottomNavUnselectedText)
            binding.previewHomeNavUnselectedLabel2.setTextColor(h.bottomNavUnselectedText)

            val labelVis = if (h.showNavLabels) View.VISIBLE else View.GONE
            binding.previewHomeNavSelectedLabel.visibility = labelVis
            binding.previewHomeNavUnselectedLabel1.visibility = labelVis
            binding.previewHomeNavUnselectedLabel2.visibility = labelVis
        }

        // Stage 3: Full Home Overview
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
            binding.previewHomeIconAi.imageTintList = ColorStateList.valueOf(h.toolbarAiIcon)
            binding.previewHomeIconRequests.imageTintList = ColorStateList.valueOf(h.toolbarRequestsIcon)
            binding.previewHomeIconSettings.imageTintList = ColorStateList.valueOf(h.toolbarSettingsIcon)

            binding.previewHomeRowAvatar.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
            binding.previewHomeRowAvatar.setTextColor(g.avatarText)
            binding.previewHomeRowName.setTextColor(g.primaryText)
            binding.previewHomeRowMsg.setTextColor(g.secondaryText)
            binding.previewHomeRowTime.setTextColor(g.secondaryText)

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
            binding.previewNavUnselectedLabel1.setTextColor(h.bottomNavUnselectedText)
            binding.previewNavUnselectedLabel2.setTextColor(h.bottomNavUnselectedText)

            val labelVis = if (h.showNavLabels) View.VISIBLE else View.GONE
            binding.previewNavSelectedLabel.visibility = labelVis
            binding.previewNavUnselectedLabel1.visibility = labelVis
            binding.previewNavUnselectedLabel2.visibility = labelVis
        }
    }

    private fun renderChatStages(
        binding: ActivityCustomizeThemeBinding,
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
            forHome = false
        )

        // Stage 4: Chat Title Bar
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

        // Stage 5: Message Bubbles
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
                ?: (binding.root.resources.displayMetrics.widthPixels - (48f * density).toInt()))
            val sideAllowancePx = ((parentWidthPx * (100 - b.maxWidthPercent) / 100f)).toInt()
                .coerceAtLeast((20f * density).toInt())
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

        // Stage 6: Chat Composer
        if (previewMode == PreviewMode.CHAT_COMPOSER) {
            BubbleThemeAdapter.applyPreviewBubbleTextView(binding.previewChatComposerSampleBubble, b, isOutgoing = false)
            binding.previewChatComposerDivider.setBackgroundColor(ch.divider)
            binding.previewChatComposerBar.setBackgroundColor(ch.composerBg)
            binding.previewChatAttachIcon.imageTintList = ColorStateList.valueOf(ch.composerAttachIcon)
            binding.previewChatAiIcon.imageTintList = ColorStateList.valueOf(ch.composerAiIcon)
            binding.previewChatInputPill.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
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
        binding: ActivityCustomizeThemeBinding,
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

        binding.previewProfileCard.setCardBackgroundColor(p.cardBg)
        binding.previewProfileCard.strokeColor = p.cardStroke
        binding.previewProfileCard.radius = (p.cardCornerRadiusDp * 0.6f).coerceIn(5f, 18f) * density
        binding.previewProfileDetailIcon.imageTintList = ColorStateList.valueOf(p.detailIcon)
        binding.previewProfileDetailLabel.setTextColor(p.detailLabel)
        binding.previewProfileDetailValue.setTextColor(p.detailValue)

        binding.previewProfileActionBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 13f * density
            setColor(p.actionButtonBg)
        }
        binding.previewProfileActionIcon.imageTintList = ColorStateList.valueOf(p.actionButtonText)
        binding.previewProfileActionText.setTextColor(p.actionButtonText)
    }
}
