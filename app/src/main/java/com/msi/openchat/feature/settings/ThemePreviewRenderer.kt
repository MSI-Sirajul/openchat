package com.msi.openchat.feature.settings

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.core.graphics.ColorUtils
import com.example.databinding.ActivityCustomizeThemeBinding
import com.msi.openchat.core.theme.BubbleThemeAdapter
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.ui.AppBackgroundManager

object ThemePreviewRenderer {

    fun render(
        binding: ActivityCustomizeThemeBinding,
        resolved: ResolvedTheme,
        previewMode: PreviewMode
    ) {
        val g = resolved.global
        val h = resolved.home
        val ch = resolved.chat
        val b = resolved.bubbles
        val density = binding.root.resources.displayMetrics.density

        val isHome = previewMode == PreviewMode.HOME
        binding.layoutPreviewHome.visibility = if (isHome) View.VISIBLE else View.GONE
        binding.layoutPreviewChat.visibility = if (isHome) View.GONE else View.VISIBLE

        // Style segmented preview switcher track & pills
        binding.layoutPreviewSwitcherTrack.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 22f * density
            setColor(g.surfaceVariant)
            setStroke((1f * density).toInt().coerceAtLeast(1), g.divider)
        }
        binding.btnPreviewModeHome.backgroundTintList = ColorStateList.valueOf(
            if (isHome) g.primary else Color.TRANSPARENT
        )
        binding.btnPreviewModeHome.setTextColor(if (isHome) g.onPrimary else g.secondaryText)
        binding.btnPreviewModeChat.backgroundTintList = ColorStateList.valueOf(
            if (!isHome) g.primary else Color.TRANSPARENT
        )
        binding.btnPreviewModeChat.setTextColor(if (!isHome) g.onPrimary else g.secondaryText)

        if (isHome) {
            renderHomePreview(binding, resolved, density)
        } else {
            renderChatPreview(binding, resolved, density)
        }
    }

    private fun renderHomePreview(
        binding: ActivityCustomizeThemeBinding,
        resolved: ResolvedTheme,
        density: Float
    ) {
        val g = resolved.global
        val h = resolved.home

        binding.layoutPreviewHome.setBackgroundColor(g.background)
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

        binding.previewHomeToolbar.setBackgroundColor(ColorUtils.setAlphaComponent(h.toolbarBackground, alpha))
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

        binding.previewHomeSearchPill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f * density
            setColor(h.searchBg)
            setStroke((1f * density).toInt().coerceAtLeast(1), h.searchStroke)
        }
        binding.previewHomeSearchIcon.imageTintList = ColorStateList.valueOf(h.searchIcon)
        binding.previewHomeSearchHint.setTextColor(h.searchHint)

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

        binding.previewHomeBottomNav.setBackgroundColor(ColorUtils.setAlphaComponent(h.bottomNavBg, alpha))
        binding.previewNavIndicator.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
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

    private fun renderChatPreview(
        binding: ActivityCustomizeThemeBinding,
        resolved: ResolvedTheme,
        density: Float
    ) {
        val ch = resolved.chat
        val b = resolved.bubbles

        binding.layoutPreviewChat.setBackgroundColor(ch.chatBackground)
        AppBackgroundManager.applyBackground(
            imageView = binding.imgPreviewChatBg,
            scrimView = binding.viewPreviewChatScrim,
            config = ch.effectiveWallpaper.toAppBackgroundConfig(),
            isDark = resolved.isDark,
            forHome = false
        )

        binding.previewChatToolbar.setBackgroundColor(ch.toolbarBackground)
        binding.previewChatBackIcon.imageTintList = ColorStateList.valueOf(ch.toolbarBackIcon)
        binding.previewChatTitle.setTextColor(ch.toolbarTitle)
        binding.previewChatSubtitle.setTextColor(ch.toolbarSubtitle)
        binding.previewChatVideoIcon.imageTintList = ColorStateList.valueOf(ch.toolbarVideoCallIcon)
        binding.previewChatAudioIcon.imageTintList = ColorStateList.valueOf(ch.toolbarAudioCallIcon)
        binding.previewChatMoreIcon.imageTintList = ColorStateList.valueOf(ch.toolbarOverflowIcon)

        binding.previewChatDateCapsule.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10f * density
            setColor(b.dateCapsuleBg)
        }
        binding.previewChatDateCapsule.setTextColor(b.dateCapsuleText)

        BubbleThemeAdapter.applyPreviewBubbleTextView(binding.previewBubbleIncoming, b, isOutgoing = false)
        BubbleThemeAdapter.applyPreviewBubbleTextView(binding.previewBubbleOutgoing, b, isOutgoing = true)

        // Apply live bubble spacing & max-width proportion to preview bubbles
        val parentWidthPx = (binding.layoutPreviewChat.width.takeIf { it > 0 }
            ?: (binding.root.resources.displayMetrics.widthPixels - (48f * density).toInt()))
        val sideAllowancePx = ((parentWidthPx * (100 - b.maxWidthPercent) / 100f)).toInt()
            .coerceAtLeast((20f * density).toInt())
        val gapTopPx = (b.itemSpacingDp * 0.55f * density).toInt().coerceAtLeast(0)

        (binding.previewBubbleIncoming.layoutParams as? android.widget.LinearLayout.LayoutParams)?.let { lp ->
            lp.marginEnd = sideAllowancePx
            binding.previewBubbleIncoming.layoutParams = lp
        }
        (binding.previewBubbleOutgoing.layoutParams as? android.widget.LinearLayout.LayoutParams)?.let { lp ->
            lp.marginStart = sideAllowancePx
            lp.topMargin = gapTopPx
            binding.previewBubbleOutgoing.layoutParams = lp
        }

        binding.previewBubbleIncomingTs.setTextColor(b.timestampIncoming)
        binding.previewBubbleOutgoingTs.setTextColor(b.timestampOutgoing)
        binding.previewBubbleReadTick.imageTintList = ColorStateList.valueOf(b.readReceipt)

        binding.previewChatComposerBar.setBackgroundColor(ch.composerBg)
        binding.previewChatAttachIcon.imageTintList = ColorStateList.valueOf(ch.composerAttachIcon)
        binding.previewChatAiIcon.imageTintList = ColorStateList.valueOf(ch.composerAiIcon)
        binding.previewChatInputPill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * density
            setColor(ch.composerInputBg)
            setStroke((1f * density).toInt().coerceAtLeast(1), ch.composerInputBorder)
        }
        binding.previewChatInputPill.setTextColor(ch.composerHint)
        binding.previewChatSendBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ch.composerSendBg)
        }
        binding.previewChatSendIcon.imageTintList = ColorStateList.valueOf(ch.composerSendIcon)
    }
}
