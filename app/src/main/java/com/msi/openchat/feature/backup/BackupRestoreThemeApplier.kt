package com.msi.openchat.feature.backup

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import com.example.databinding.ActivityBackupRestoreBinding
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.SystemBarsThemeAdapter
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.ui.AppBackgroundManager

/**
 * Applies OpenChat's Dynamic Theme Engine tokens cleanly across BackupRestoreActivity
 * keeping flat transparent list rows and crisp 0.5dp dividers over the active background.
 */
object BackupRestoreThemeApplier {

    fun apply(
        activity: Activity,
        binding: ActivityBackupRestoreBinding,
        resolved: ResolvedTheme
    ) {
        val g = resolved.global
        val tonalBtn = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL)

        val wpCfg = g.wallpaper.toAppBackgroundConfig()
        val hasWallpaper = wpCfg.isCustom
        val barBg = if (hasWallpaper) {
            ColorUtils.setAlphaComponent(g.surface, AppBackgroundManager.computeBarAlpha(wpCfg))
        } else {
            g.surface
        }

        SystemBarsThemeAdapter.apply(
            activity = activity,
            rootView = binding.backupRestoreRoot,
            statusBarColor = barBg,
            navigationBarColor = if (hasWallpaper) barBg else g.background,
            transparentSystemBars = hasWallpaper
        )
        if (hasWallpaper) {
            activity.window.decorView.setBackgroundColor(g.background)
        }

        AppBackgroundManager.applyBackground(
            binding.imgBackupRestoreBackground,
            binding.viewBackupRestoreBackgroundScrim,
            wpCfg,
            resolved.isDark,
            false,
            resolved.glass.wallpaperBlurDp
        )

        binding.scrollBackupRestore.setBackgroundColor(if (hasWallpaper) Color.TRANSPARENT else g.background)
        binding.layoutBackupRestoreContent.setBackgroundColor(Color.TRANSPARENT)

        com.msi.openchat.core.ui.AppBlurHelper.applyChromeBarBlur(
            barView = binding.layoutBackupRestoreHeader,
            hostWindow = activity.window,
            resolved = resolved,
            baseColor = g.surface,
            isBottomBar = false,
            backgroundImageView = binding.imgBackupRestoreBackground,
            backgroundScrimView = binding.viewBackupRestoreBackgroundScrim
        )
        binding.toolbarBackupRestore.setBackgroundColor(Color.TRANSPARENT)
        binding.toolbarBackupRestore.setTitleTextColor(g.primaryText)
        binding.toolbarBackupRestore.navigationIcon?.let { navIcon ->
            val wrapped = navIcon.mutate()
            wrapped.setTint(g.primaryText)
            binding.toolbarBackupRestore.navigationIcon = wrapped
        }
        binding.toolbarBackupRestore.setNavigationIconTint(g.primaryText)

        val softDivider = ColorUtils.setAlphaComponent(g.divider, 130)
        listOf(
            binding.viewBackupRestoreToolbarDivider,
            binding.divBackupStatus,
            binding.divBackup1,
            binding.divBackup2,
            binding.divBackup3,
            binding.divBackupBottom
        ).forEach { it.setBackgroundColor(softDivider) }

        listOf(
            binding.layoutBackupStatus,
            binding.rowAutoBackup,
            binding.rowBackupNow,
            binding.rowCheckCloudBackup,
            binding.rowRestoreBackup
        ).forEach { row ->
            row.setBackgroundColor(Color.TRANSPARENT)
            row.clipToOutline = false
        }

        binding.textHeaderBackupOptions.setTextColor(g.primary)

        listOf(
            binding.textBackupStatusTitle,
            binding.titleAutoBackup,
            binding.titleBackupNow,
            binding.titleCheckCloudBackup,
            binding.titleRestoreBackup
        ).forEach { it.setTextColor(g.primaryText) }

        listOf(
            binding.textBackupStatusSubtitle,
            binding.descAutoBackup,
            binding.descBackupNow,
            binding.descCheckCloudBackup,
            binding.descRestoreBackup,
            binding.textBackupRestoreNote
        ).forEach { it.setTextColor(g.secondaryText) }

        binding.layoutBackupStatusIconBg.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        val primaryTint = ColorStateList.valueOf(g.primary)
        listOf(
            binding.imgBackupStatusIcon,
            binding.imgAutoBackup,
            binding.imgBackupNow,
            binding.imgCheckCloudBackup,
            binding.imgRestoreBackup
        ).forEach { it.imageTintList = primaryTint }

        binding.progressBackupRestore.setIndicatorColor(g.primary)

        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        binding.switchAutoBackup.thumbTintList = ColorStateList(
            states,
            intArrayOf(g.onPrimary, g.secondaryText)
        )
        binding.switchAutoBackup.trackTintList = ColorStateList(
            states,
            intArrayOf(g.primary, ColorUtils.setAlphaComponent(g.surfaceVariant, 220))
        )
        binding.switchAutoBackup.trackDecorationTintList = ColorStateList(
            states,
            intArrayOf(g.primary, g.divider)
        )

        listOf(
            binding.btnBackupNow,
            binding.btnCheckCloudBackup,
            binding.btnRestoreBackup
        ).forEach { btn ->
            btn.backgroundTintList = ColorStateList.valueOf(tonalBtn.backgroundColor)
            btn.setTextColor(tonalBtn.textColor)
            btn.iconTint = ColorStateList.valueOf(tonalBtn.textColor)
        }
    }
}
