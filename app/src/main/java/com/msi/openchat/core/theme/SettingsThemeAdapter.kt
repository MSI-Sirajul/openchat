package com.msi.openchat.core.theme

import android.content.res.ColorStateList
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import com.example.databinding.FragmentSettingsBinding
import com.msi.openchat.core.ui.AppBackgroundManager

object SettingsThemeAdapter {

    fun apply(binding: FragmentSettingsBinding, resolved: ResolvedTheme) {
        val g = resolved.global
        val cardTheme = resolved.component(ThemeConfig.COMPONENT_CARD)
        val tonalTheme = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL)
        val density = binding.root.resources.displayMetrics.density
        val cardRadiusPx = cardTheme.cornerRadiusDp * density
        val wpCfg = g.wallpaper.toAppBackgroundConfig()
        val hasWallpaper = wpCfg.isCustom
        val barAlpha = AppBackgroundManager.computeBarAlpha(wpCfg)

        binding.scrollSettingsRoot.setBackgroundColor(if (hasWallpaper) Color.TRANSPARENT else g.background)

        binding.toolbarSettings.setBackgroundColor(
            if (hasWallpaper) ColorUtils.setAlphaComponent(g.surface, barAlpha) else g.surface
        )
        binding.toolbarSettings.setTitleTextColor(g.primaryText)
        binding.toolbarSettings.navigationIcon?.let { icon ->
            val wrapped = icon.mutate()
            wrapped.setTint(g.primaryText)
            binding.toolbarSettings.navigationIcon = wrapped
        }
        binding.toolbarSettings.setNavigationIconTint(g.primaryText)
        binding.viewSettingsToolbarDivider.setBackgroundColor(g.divider)

        listOf(
            binding.cardSettingsProfile,
            binding.cardCustomizeTheme,
            binding.cardShowNavLabels,
            binding.cardSoundsNotifications,
            binding.cardOpenchatAiStudio,
            binding.cardSettingsAiSync,
            binding.cardPrivacySecurity,
            binding.cardSettingsStorage
        ).forEach { card ->
            GlassEffectStyler.styleCard(
                card = card,
                resolved = resolved,
                customBg = cardTheme.backgroundColor,
                customBorder = cardTheme.borderColor,
                cornerRadiusDp = cardTheme.cornerRadiusDp
            )
        }

        // Primary labels
        listOf(
            binding.textSettingsName,
            binding.textCustomizeThemeTitle,
            binding.textShowNavLabelsTitle,
            binding.textSoundsNotificationsTitle,
            binding.textOpenchatAiStudioTitle,
            binding.textSettingsAiSyncTitle,
            binding.textPrivacySecurityTitle,
            binding.textSettingsOfflineCacheTitle
        ).forEach { it.setTextColor(cardTheme.textColor) }

        // Secondary subtitles
        listOf(
            binding.textSettingsUsername,
            binding.textCustomizeThemeSummary,
            binding.textShowNavLabelsSummary,
            binding.textSoundsNotificationsSummary,
            binding.textOpenchatAiStudioSubtitle,
            binding.textSettingsAiSyncStatus,
            binding.textPrivacySecuritySummary,
            binding.textCacheSize
        ).forEach { it.setTextColor(cardTheme.secondaryTextColor) }

        // Icons & Avatar badge
        binding.textSettingsAvatar.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.textSettingsAvatar.setTextColor(g.avatarText)
        binding.layoutCustomizeThemeIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgCustomizeThemeIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.imgCustomizeThemeArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)
        binding.layoutShowNavLabelsIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgShowNavLabelsIcon.imageTintList = ColorStateList.valueOf(g.primary)
        val switchStates = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        binding.switchShowNavLabels.thumbTintList = ColorStateList(
            switchStates,
            intArrayOf(g.onPrimary, g.secondaryText)
        )
        binding.switchShowNavLabels.trackTintList = ColorStateList(
            switchStates,
            intArrayOf(g.primary, ColorUtils.setAlphaComponent(g.surfaceVariant, 220))
        )
        binding.switchShowNavLabels.trackDecorationTintList = ColorStateList(
            switchStates,
            intArrayOf(g.primary, g.divider)
        )
        binding.layoutSoundsNotificationsIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgSoundsNotificationsIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.imgSoundsNotificationsArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)
        binding.layoutOpenchatAiStudioIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgOpenchatAiStudioIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.imgOpenchatAiStudioArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)
        binding.layoutSettingsAiSyncIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgSettingsAiSyncIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.layoutPrivacySecurityIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgPrivacySecurityIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.imgPrivacySecurityArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)

        // Buttons
        listOf(binding.btnEditProfile, binding.btnClearCache, binding.btnSettingsAiSync).forEach { btn ->
            btn.backgroundTintList = ColorStateList.valueOf(tonalTheme.backgroundColor)
            btn.setTextColor(tonalTheme.textColor)
            btn.iconTint = ColorStateList.valueOf(tonalTheme.iconColor)
        }
        val onErrorColor = ThemeResolver.suggestReadableOnColor(g.error)
        binding.btnSettingsLogout.backgroundTintList = ColorStateList.valueOf(g.error)
        binding.btnSettingsLogout.setTextColor(onErrorColor)
        binding.btnSettingsLogout.iconTint = ColorStateList.valueOf(onErrorColor)
    }
}
