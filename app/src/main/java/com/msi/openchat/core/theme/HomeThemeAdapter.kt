package com.msi.openchat.core.theme

import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.example.databinding.FragmentHomeBinding
import com.google.android.material.card.MaterialCardView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.navigation.NavigationBarView
import com.msi.openchat.core.ui.AppBackgroundManager
import kotlin.math.round

object HomeThemeAdapter {

    fun apply(binding: FragmentHomeBinding, resolved: ResolvedTheme) {
        val g = resolved.global
        val h = resolved.home
        val density = binding.root.resources.displayMetrics.density

        // 1. Root background + Global Home Wallpaper
        binding.homeRoot.setBackgroundColor(g.background)
        val wallpaperCfg = g.wallpaper.toAppBackgroundConfig()
        AppBackgroundManager.applyBackground(
            imageView = binding.imgHomeBackground,
            scrimView = binding.viewHomeBackgroundScrim,
            config = wallpaperCfg,
            isDark = resolved.isDark,
            forHome = true,
            blurRadiusDp = resolved.glass.wallpaperBlurDp
        )

        val hasHomeWallpaper = wallpaperCfg.isCustom && wallpaperCfg.applyToHome
        val opacityFraction = AppBackgroundManager.computeBackgroundAlpha(wallpaperCfg.opacityPercent)
        val barAlpha = if (hasHomeWallpaper) {
            round(255f - (140f * opacityFraction)).toInt().coerceIn(96, 255)
        } else {
            255
        }
        val searchAlpha = if (hasHomeWallpaper) {
            round(255f - (40f * opacityFraction)).toInt().coerceIn(200, 255)
        } else {
            255
        }

        // 2. Top Toolbar
        val effectiveToolbarBg = ColorUtils.setAlphaComponent(h.toolbarBackground, barAlpha)
        val toolbarDivider = ColorDrawable(g.divider)
        val toolbarFill = ColorDrawable(effectiveToolbarBg)
        val toolbarLayers = LayerDrawable(arrayOf(toolbarDivider, toolbarFill)).apply {
            setLayerInset(1, 0, 0, 0, density.toInt().coerceAtLeast(1))
        }
        binding.appBarHome.background = toolbarLayers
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

        // Individual Toolbar Icons
        binding.btnHomeOpenchatAi.imageTintList = ColorStateList.valueOf(h.toolbarAiIcon)
        binding.imgHomeFriendRequestsIcon.imageTintList = ColorStateList.valueOf(h.toolbarRequestsIcon)
        binding.btnHomeSettings.imageTintList = ColorStateList.valueOf(h.toolbarSettingsIcon)
        binding.btnSelectionClose.imageTintList = ColorStateList.valueOf(h.toolbarSelectionIcon)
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

        // 4. Bottom Navigation Bar
        val navBgEffective = ColorUtils.setAlphaComponent(h.bottomNavBg, barAlpha)
        val navDividerDrawable = ColorDrawable(h.bottomNavDivider)
        val navFillDrawable = ColorDrawable(navBgEffective)
        val navBgLayers = LayerDrawable(arrayOf(navDividerDrawable, navFillDrawable)).apply {
            setLayerInset(1, 0, density.toInt().coerceAtLeast(1), 0, 0)
        }
        val nav = binding.homeBottomNavigation
        nav.background = navBgLayers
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
        emptyCard: MaterialCardView? = null,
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
            GlassEffectStyler.styleCard(
                card = it,
                resolved = resolved,
                customBg = cardTheme.backgroundColor,
                customBorder = cardTheme.borderColor,
                cornerRadiusDp = cardTheme.cornerRadiusDp
            )
        }
        emptyIconBg?.backgroundTintList = ColorStateList.valueOf(g.avatarBg)
        emptyIcon?.imageTintList = ColorStateList.valueOf(g.primary)
        emptyTitle?.setTextColor(g.primaryText)
        emptySubtitle?.setTextColor(g.secondaryText)
    }
}
