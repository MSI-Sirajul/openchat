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
        val wpCfg = g.wallpaper.toAppBackgroundConfig()
        val hasWallpaper = wpCfg.isCustom
        val barAlpha = AppBackgroundManager.computeBarAlpha(wpCfg)

        binding.scrollSettingsRoot.setBackgroundColor(if (hasWallpaper) Color.TRANSPARENT else g.background)

        com.msi.openchat.core.ui.AppBlurHelper.applyChromeBarBlur(
            barView = binding.toolbarSettings,
            hostWindow = (binding.root.context as? android.app.Activity)?.window,
            resolved = resolved,
            baseColor = g.surface,
            isBottomBar = false
        )
        binding.toolbarSettings.setTitleTextColor(g.primaryText)
        binding.toolbarSettings.navigationIcon?.let { icon ->
            val wrapped = icon.mutate()
            wrapped.setTint(g.primaryText)
            binding.toolbarSettings.navigationIcon = wrapped
        }
        binding.toolbarSettings.setNavigationIconTint(g.primaryText)
        binding.viewSettingsToolbarDivider.setBackgroundColor(ColorUtils.setAlphaComponent(g.divider, 130))

        listOf(
            binding.cardSettingsProfile,
            binding.cardCustomizeTheme,
            binding.cardSoundsNotifications,
            binding.cardOpenchatAiStudio,
            binding.cardSettingsAiSync,
            binding.cardPrivacySecurity,
            binding.cardSettingsStorage
        ).forEach { row ->
            row.setBackgroundColor(Color.TRANSPARENT)
            row.clipToOutline = false
        }
        val softDivider = ColorUtils.setAlphaComponent(g.divider, 130)
        val rowsParent = binding.cardCustomizeTheme.parent as? android.view.ViewGroup
        if (rowsParent != null) {
            for (i in 0 until rowsParent.childCount) {
                val child = rowsParent.getChildAt(i)
                if (child is com.google.android.material.divider.MaterialDivider) {
                    child.dividerColor = softDivider
                } else if (child.javaClass == android.view.View::class.java) {
                    child.setBackgroundColor(softDivider)
                }
            }
        }

        // Primary labels matched directly to main background
        listOf(
            binding.textSettingsName,
            binding.textCustomizeThemeTitle,
            binding.textSoundsNotificationsTitle,
            binding.textOpenchatAiStudioTitle,
            binding.textSettingsAiSyncTitle,
            binding.textPrivacySecurityTitle,
            binding.textSettingsOfflineCacheTitle
        ).forEach { it.setTextColor(g.primaryText) }

        // Secondary subtitles matched directly to main background
        listOf(
            binding.textSettingsUsername,
            binding.textCustomizeThemeSummary,
            binding.textSoundsNotificationsSummary,
            binding.textOpenchatAiStudioSubtitle,
            binding.textSettingsAiSyncStatus,
            binding.textPrivacySecuritySummary,
            binding.textCacheSize
        ).forEach { it.setTextColor(g.secondaryText) }

        // Icons & Avatar badge
        binding.textSettingsAvatar.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.textSettingsAvatar.setTextColor(g.avatarText)
        binding.layoutCustomizeThemeIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgCustomizeThemeIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.imgCustomizeThemeArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)
        binding.layoutSoundsNotificationsIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgSoundsNotificationsIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.imgSoundsNotificationsArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)
        binding.layoutOpenchatAiStudioIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgOpenchatAiStudioIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.imgOpenchatAiStudioArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)
        binding.layoutSettingsAiSyncIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgSettingsAiSyncIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.imgSettingsAiSyncArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)
        binding.layoutPrivacySecurityIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgPrivacySecurityIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.imgPrivacySecurityArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)

        // Buttons
        listOf(binding.btnEditProfile, binding.btnClearCache).forEach { btn ->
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
