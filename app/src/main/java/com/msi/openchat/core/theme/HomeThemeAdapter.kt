package com.msi.openchat.core.theme

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.example.R
import com.example.databinding.FragmentHomeBinding
import com.google.android.material.chip.Chip
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.navigation.NavigationBarView
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.core.ui.AppBlurHelper
import kotlin.math.round

object HomeThemeAdapter {

    fun apply(binding: FragmentHomeBinding, resolved: ResolvedTheme) {
        val g = resolved.global
        val h = resolved.home
        val density = binding.root.resources.displayMetrics.density

        // 1. Root background + Global Home Wallpaper (share MainActivity's fixed full-screen layer when hosted there)
        val wallpaperCfg = g.wallpaper.toAppBackgroundConfig()
        val hasHomeWallpaper = wallpaperCfg.isCustom && wallpaperCfg.applyToHome
        val hostMainBg = binding.root.rootView?.findViewById<View>(R.id.img_main_app_background)
        val hostMainScrim = binding.root.rootView?.findViewById<View>(R.id.view_main_app_background_scrim)
        val useSharedHostBg = hasHomeWallpaper && hostMainBg != null

        binding.homeRoot.setBackgroundColor(if (useSharedHostBg) Color.TRANSPARENT else g.background)
        if (useSharedHostBg) {
            AppBackgroundManager.clearBackground(binding.imgHomeBackground, binding.viewHomeBackgroundScrim)
        } else {
            AppBackgroundManager.applyBackground(
                imageView = binding.imgHomeBackground,
                scrimView = binding.viewHomeBackgroundScrim,
                config = wallpaperCfg,
                isDark = resolved.isDark,
                forHome = true,
                blurRadiusDp = resolved.glass.wallpaperBlurDp
            )
        }

        val opacityFraction = AppBackgroundManager.computeBackgroundAlpha(wallpaperCfg.opacityPercent)
        val searchAlpha = if (hasHomeWallpaper) {
            round(255f - (40f * opacityFraction)).toInt().coerceIn(200, 255)
        } else {
            255
        }

        val hostWindow = (binding.root.context as? android.app.Activity)?.window
        val blurBgView: View? = if (useSharedHostBg) hostMainBg else binding.imgHomeBackground
        val blurScrimView: View? = if (useSharedHostBg) hostMainScrim else binding.viewHomeBackgroundScrim

        // 2. Top Toolbar (subtle frosted blur over wallpaper)
        AppBlurHelper.applyChromeBarBlur(
            barView = binding.appBarHome,
            hostWindow = hostWindow,
            resolved = resolved,
            baseColor = h.toolbarBackground,
            isBottomBar = false,
            dividerColor = g.divider,
            backgroundImageView = blurBgView,
            backgroundScrimView = blurScrimView
        )
        binding.appBarHome.elevation = if (hasHomeWallpaper) 0f else 2f * density

        binding.textHomeAppName.setTextColor(h.toolbarTitle)
        if (!h.toolbarSubtitleText.isNullOrBlank()) {
            binding.textHomeSubtitle.visibility = View.VISIBLE
            binding.textHomeSubtitle.text = h.toolbarSubtitleText
            binding.textHomeSubtitle.setTextColor(h.toolbarSubtitle)
        } else {
            binding.textHomeSubtitle.visibility = View.GONE
        }

        // Profile avatar ring & placeholder
        binding.imgHomeProfileAvatar.strokeColor = ColorStateList.valueOf(h.toolbarProfileRing)
        binding.textHomeProfileAvatar.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        binding.textHomeProfileAvatar.setTextColor(g.avatarText)

        // Toolbar Overflow & Selection Icons
        binding.imgHomeOverflowIcon.imageTintList = ColorStateList.valueOf(h.toolbarSettingsIcon)
        binding.btnSelectionClose.imageTintList = ColorStateList.valueOf(h.toolbarSelectionIcon)
        binding.btnSelectionPin.imageTintList = ColorStateList.valueOf(h.toolbarSelectionIcon)
        binding.btnSelectionMute.imageTintList = ColorStateList.valueOf(h.toolbarSelectionIcon)
        binding.btnSelectionMarkRead.imageTintList = ColorStateList.valueOf(h.toolbarSelectionIcon)
        binding.btnSelectionDelete.imageTintList = ColorStateList.valueOf(h.toolbarSelectionIcon)
        binding.textSelectionCount.setTextColor(h.toolbarTitle)

        // Badge
        binding.badgeRequestCount.backgroundTintList = ColorStateList.valueOf(h.badgeBg)
        binding.badgeRequestCount.setTextColor(h.badgeText)

        // 3. Search Capsule (never touch layoutSearchBox.background or elevation)
        val effectiveSearchBg = if (hasHomeWallpaper && resolved.glass.enabled) {
            GlassEffectStyler.computeGlassPanelColor(h.searchBg, resolved)
        } else {
            ColorUtils.setAlphaComponent(h.searchBg, searchAlpha)
        }
        val effectiveSearchStroke = if (hasHomeWallpaper && resolved.glass.enabled) {
            GlassEffectStyler.computeGlassBorderColor(h.searchStroke, resolved)
        } else {
            h.searchStroke
        }
        binding.layoutSearchBox.boxBackgroundColor = effectiveSearchBg
        binding.layoutSearchBox.boxStrokeColor = effectiveSearchStroke
        binding.layoutSearchBox.setStartIconTintList(ColorStateList.valueOf(h.searchIcon))
        binding.layoutSearchBox.setEndIconTintList(ColorStateList.valueOf(h.searchIcon))
        binding.etSearchFilter.setTextColor(h.searchText)
        binding.etSearchFilter.setHintTextColor(h.searchHint)

        // 4. Bottom Navigation Bar (subtle frosted blur over wallpaper)
        val nav = binding.homeBottomNavigation
        AppBlurHelper.applyChromeBarBlur(
            barView = nav,
            hostWindow = hostWindow,
            resolved = resolved,
            baseColor = h.bottomNavBg,
            isBottomBar = true,
            dividerColor = h.bottomNavDivider,
            backgroundImageView = blurBgView,
            backgroundScrimView = blurScrimView
        )
        nav.elevation = if (hasHomeWallpaper) 0f else 10f * density

        val navStates = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        nav.itemIconTintList = ColorStateList(
            navStates,
            intArrayOf(h.bottomNavSelectedIcon, h.bottomNavUnselectedIcon)
        )
        nav.itemTextColor = ColorStateList(
            navStates,
            intArrayOf(h.bottomNavSelectedText, h.bottomNavUnselectedText)
        )
        nav.itemActiveIndicatorColor = ColorStateList.valueOf(h.bottomNavIndicator)
        nav.itemRippleColor = ColorStateList.valueOf(h.bottomNavRipple)
        nav.labelVisibilityMode = if (h.showNavLabels) {
            NavigationBarView.LABEL_VISIBILITY_LABELED
        } else {
            NavigationBarView.LABEL_VISIBILITY_UNLABELED
        }
    }

    fun applyTabChrome(
        resolved: ResolvedTheme,
        swipeRefresh: SwipeRefreshLayout? = null,
        fab: FloatingActionButton? = null,
        emptyCard: View? = null,
        emptyIconBg: View? = null,
        emptyIcon: ImageView? = null,
        emptyTitle: TextView? = null,
        emptySubtitle: TextView? = null
    ) {
        val g = resolved.global
        val h = resolved.home
        val cardTheme = resolved.component(ThemeConfig.COMPONENT_CARD)

        swipeRefresh?.setColorSchemeColors(g.primary, g.accent)
        swipeRefresh?.setProgressBackgroundColorSchemeColor(g.surface)

        fab?.let {
            it.backgroundTintList = ColorStateList.valueOf(h.fabBg)
            it.imageTintList = ColorStateList.valueOf(h.fabIcon)
        }

        emptyCard?.let {
            GlassEffectStyler.styleSurface(
                view = it,
                resolved = resolved,
                customBg = cardTheme.backgroundColor,
                customBorder = g.divider,
                cornerRadiusDp = 24f,
                strokeWidthDp = 0f
            )
        }
        emptyIconBg?.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        emptyIcon?.imageTintList = ColorStateList.valueOf(g.primary)
        emptyTitle?.setTextColor(g.primaryText)
        emptySubtitle?.setTextColor(g.secondaryText)
    }

    fun applyFilterChip(chip: Chip, resolved: ResolvedTheme) {
        val g = resolved.global
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        val selectedBg = ColorUtils.setAlphaComponent(
            g.primary,
            if (resolved.isDark) 58 else 34
        )
        val unselectedBg = if (resolved.isAmoled) {
            ColorUtils.setAlphaComponent(Color.WHITE, 18)
        } else {
            ColorUtils.blendARGB(g.surface, g.primaryText, if (resolved.isDark) 0.08f else 0.04f)
        }
        val selectedStroke = ColorUtils.setAlphaComponent(g.primary, if (resolved.isDark) 190 else 155)
        val unselectedStroke = ColorUtils.setAlphaComponent(g.divider, if (resolved.isDark) 160 else 185)
        val selectedText = if (resolved.isDark) {
            ColorUtils.blendARGB(g.primary, Color.WHITE, 0.35f)
        } else {
            ColorUtils.blendARGB(g.primary, Color.BLACK, 0.15f)
        }

        chip.chipBackgroundColor = ColorStateList(states, intArrayOf(selectedBg, unselectedBg))
        chip.chipStrokeColor = ColorStateList(states, intArrayOf(selectedStroke, unselectedStroke))
        chip.setTextColor(ColorStateList(states, intArrayOf(selectedText, g.secondaryText)))
        chip.rippleColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(g.primary, 45))
    }
}
