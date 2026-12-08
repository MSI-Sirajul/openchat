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
            binding.cardMotionStudio,
            binding.cardSoundsNotifications,
            binding.cardSettingsAi,
            binding.cardPrivacySecurity,
            binding.cardSettingsStorage
        ).forEach { card ->
            card.setCardBackgroundColor(cardTheme.backgroundColor)
            card.strokeColor = cardTheme.borderColor
            card.radius = cardRadiusPx
        }

        // Section headers
        listOf(
            binding.textSettingsHeaderAppearance,
            binding.textSettingsHeaderAi,
            binding.textSettingsHeaderSecurity,
            binding.textSettingsHeaderStorage
        ).forEach { it.setTextColor(g.secondaryText) }

        // Primary labels
        listOf(
            binding.textSettingsName,
            binding.textCustomizeThemeTitle,
            binding.textMotionStudioTitle,
            binding.textSoundsNotificationsTitle,
            binding.textSettingsAiTitle,
            binding.textPrivacySecurityTitle,
            binding.textSettingsOfflineCacheTitle
        ).forEach { it.setTextColor(cardTheme.textColor) }

        // Secondary subtitles
        listOf(
            binding.textSettingsUsername,
            binding.textCustomizeThemeSummary,
            binding.textMotionStudioSummary,
            binding.textSoundsNotificationsSummary,
            binding.textSettingsAiDesc,
            binding.textPrivacySecuritySummary,
            binding.textCacheSize
        ).forEach { it.setTextColor(cardTheme.secondaryTextColor) }

        // Icons & Avatar badge
        binding.textSettingsAvatar.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.textSettingsAvatar.setTextColor(g.avatarText)
        binding.layoutCustomizeThemeIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgCustomizeThemeIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.imgCustomizeThemeArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)
        binding.layoutMotionStudioIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgMotionStudioIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.imgMotionStudioArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)
        binding.layoutSoundsNotificationsIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgSoundsNotificationsIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.imgSoundsNotificationsArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)
        binding.layoutPrivacySecurityIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgPrivacySecurityIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.imgPrivacySecurityArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)
        binding.imgSettingsAiIcon.imageTintList = ColorStateList.valueOf(g.primary)

        // MaterialSwitches
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        val thumbTint = ColorStateList(
            states,
            intArrayOf(g.onPrimary, g.secondaryText)
        )
        val trackTint = ColorStateList(
            states,
            intArrayOf(g.primary, ColorUtils.setAlphaComponent(g.surfaceVariant, 220))
        )
        val trackDecoTint = ColorStateList(
            states,
            intArrayOf(g.primary, g.divider)
        )
        listOf(
            binding.switchOpenchatAiEnabled
        ).forEach { sw ->
            sw.thumbTintList = thumbTint
            sw.trackTintList = trackTint
            sw.trackDecorationTintList = trackDecoTint
        }

        // Buttons
        listOf(binding.btnEditProfile, binding.btnClearCache).forEach { btn ->
            btn.backgroundTintList = ColorStateList.valueOf(tonalTheme.backgroundColor)
            btn.setTextColor(tonalTheme.textColor)
        }
        val onErrorColor = ThemeResolver.suggestReadableOnColor(g.error)
        binding.btnSettingsLogout.backgroundTintList = ColorStateList.valueOf(g.error)
        binding.btnSettingsLogout.setTextColor(onErrorColor)
        binding.btnSettingsLogout.iconTint = ColorStateList.valueOf(onErrorColor)
    }
}
