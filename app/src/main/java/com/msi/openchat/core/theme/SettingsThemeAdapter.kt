package com.msi.openchat.core.theme

import android.content.res.ColorStateList
import com.example.databinding.FragmentSettingsBinding

object SettingsThemeAdapter {

    fun apply(binding: FragmentSettingsBinding, resolved: ResolvedTheme) {
        val g = resolved.global
        val cardTheme = resolved.component(ThemeConfig.COMPONENT_CARD)
        val tonalTheme = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL)
        val density = binding.root.resources.displayMetrics.density
        val cardRadiusPx = cardTheme.cornerRadiusDp * density

        binding.scrollSettingsRoot.setBackgroundColor(g.background)

        binding.toolbarSettings.setBackgroundColor(g.surface)
        binding.toolbarSettings.setTitleTextColor(g.primaryText)
        binding.toolbarSettings.navigationIcon?.let { icon ->
            val wrapped = icon.mutate()
            wrapped.setTint(g.primaryText)
            binding.toolbarSettings.navigationIcon = wrapped
        }
        binding.toolbarSettings.setNavigationIconTint(g.primaryText)

        listOf(
            binding.cardSettingsProfile,
            binding.cardCustomizeTheme,
            binding.cardSettingsAi,
            binding.cardSettingsSecurity,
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
            binding.textSettingsAiTitle,
            binding.textSettingsPasscodeTitle,
            binding.textSettingsBiometricTitle,
            binding.textSettingsOfflineCacheTitle
        ).forEach { it.setTextColor(cardTheme.textColor) }

        // Secondary subtitles
        listOf(
            binding.textSettingsUsername,
            binding.textCustomizeThemeSummary,
            binding.textSettingsAiDesc,
            binding.textSettingsPasscodeDesc,
            binding.textSettingsBiometricDesc,
            binding.textCacheSize
        ).forEach { it.setTextColor(cardTheme.secondaryTextColor) }

        // Icons & Avatar badge
        binding.textSettingsAvatar.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.textSettingsAvatar.setTextColor(g.avatarText)
        binding.layoutCustomizeThemeIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.imgCustomizeThemeIcon.imageTintList = ColorStateList.valueOf(g.primary)
        binding.imgCustomizeThemeArrow.imageTintList = ColorStateList.valueOf(g.secondaryText)
        binding.imgSettingsAiIcon.imageTintList = ColorStateList.valueOf(g.primary)

        // Buttons
        listOf(binding.btnEditProfile, binding.btnClearCache).forEach { btn ->
            btn.backgroundTintList = ColorStateList.valueOf(tonalTheme.backgroundColor)
            btn.setTextColor(tonalTheme.textColor)
        }
        binding.btnChangePin.strokeColor = ColorStateList.valueOf(g.divider)
        binding.btnChangePin.setTextColor(g.primaryText)
        binding.btnSettingsLogout.backgroundTintList = ColorStateList.valueOf(g.error)
    }
}
