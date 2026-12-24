package com.msi.openchat.feature.settings

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.ColorInt
import androidx.lifecycle.ViewModel
import java.lang.ref.WeakReference
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.AiStudioThemeTokens
import com.msi.openchat.core.theme.AppThemeMode
import com.msi.openchat.core.theme.BubbleCornerStyle
import com.msi.openchat.core.theme.BubbleThemeTokens
import com.msi.openchat.core.theme.ComponentThemeOverride
import com.msi.openchat.core.theme.GlobalThemeTokens
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeCategory
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.theme.ThemeRegistry
import com.msi.openchat.core.theme.ThemeRuntime
import com.msi.openchat.core.theme.WallpaperConfig
import com.msi.openchat.core.ui.AppBackgroundConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PreviewMode {
    HOME_TITLE_BAR,
    HOME_BOTTOM_NAV,
    HOME_SCREEN,
    CHAT_TITLE_BAR,
    CHAT_BUBBLES,
    CHAT_COMPOSER,
    PROFILE,
    AI_STUDIO,
    COMPONENT
}

class CustomizeThemeViewModel(
    private val themeRuntime: ThemeRuntime = ServiceLocator.themeRuntime,
    private val appContext: Context = ServiceLocator.context
) : ViewModel() {

    private var resolutionContextRef: WeakReference<Context> = WeakReference(appContext)
    private var isApplyingInternalUpdate: Boolean = false
    private fun activeContext(): Context = resolutionContextRef.get() ?: appContext

    private val _appliedConfig = MutableStateFlow(themeRuntime.config.value)
    val appliedConfig: StateFlow<ThemeConfig> = _appliedConfig.asStateFlow()

    private val _draftConfig = MutableStateFlow(_appliedConfig.value)
    val draftConfig: StateFlow<ThemeConfig> = _draftConfig.asStateFlow()

    private val _draftResolved = MutableStateFlow(themeRuntime.resolvePreview(_draftConfig.value, activeContext()))
    val draftResolved: StateFlow<ResolvedTheme> = _draftResolved.asStateFlow()

    private val _selectedCategory = MutableStateFlow(ThemeCategory.HOME)
    val selectedCategory: StateFlow<ThemeCategory> = _selectedCategory.asStateFlow()

    private val _previewMode = MutableStateFlow(PreviewMode.HOME_SCREEN)
    val previewMode: StateFlow<PreviewMode> = _previewMode.asStateFlow()

    private val _selectedComponentId = MutableStateFlow(ThemeConfig.COMPONENT_CARD)
    val selectedComponentId: StateFlow<String> = _selectedComponentId.asStateFlow()

    private val _hasUnsavedChanges = MutableStateFlow(false)
    val hasUnsavedChanges: StateFlow<Boolean> = _hasUnsavedChanges.asStateFlow()

    fun selectCategory(category: ThemeCategory) {
        _selectedCategory.value = category
        _previewMode.value = when (category) {
            ThemeCategory.HOME -> PreviewMode.HOME_SCREEN
            ThemeCategory.TITLE_BAR -> PreviewMode.HOME_TITLE_BAR
            ThemeCategory.BOTTOM_NAV -> PreviewMode.HOME_BOTTOM_NAV
            ThemeCategory.CHAT_BAR -> PreviewMode.CHAT_TITLE_BAR
            ThemeCategory.BUBBLES -> PreviewMode.CHAT_BUBBLES
            ThemeCategory.COMPOSER -> PreviewMode.CHAT_COMPOSER
            ThemeCategory.PROFILE -> PreviewMode.PROFILE
            ThemeCategory.AI_STUDIO -> PreviewMode.AI_STUDIO
            ThemeCategory.COMPONENTS -> PreviewMode.COMPONENT
        }
    }

    fun selectPreviewMode(mode: PreviewMode) {
        _previewMode.value = mode
    }

    fun selectComponent(componentId: String) {
        _selectedComponentId.value = componentId
    }

    private fun updateDraft(transform: (ThemeConfig) -> ThemeConfig) {
        val previewContext = activeContext()
        val current = themeRuntime.config.value
        val next = transform(current).normalized()
        if (stripTimestamp(next) == stripTimestamp(current)) {
            _appliedConfig.value = current
            _draftConfig.value = current
            _draftResolved.value = themeRuntime.resolvePreview(current, previewContext)
            _hasUnsavedChanges.value = false
            return
        }
        isApplyingInternalUpdate = true
        try {
            themeRuntime.applyConfig(next, cleanupUnusedWallpapers = false)
        } finally {
            isApplyingInternalUpdate = false
        }
        val persisted = themeRuntime.config.value
        _appliedConfig.value = persisted
        _draftConfig.value = persisted
        _draftResolved.value = themeRuntime.resolvePreview(persisted, previewContext)
        _hasUnsavedChanges.value = false
    }

    fun isSystemDarkMode(context: Context = activeContext()): Boolean {
        val flags = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return flags == Configuration.UI_MODE_NIGHT_YES
    }

    fun isAmoledOptionAvailable(
        config: ThemeConfig = _draftConfig.value,
        resolved: ResolvedTheme = _draftResolved.value
    ): Boolean {
        return config.mode == AppThemeMode.DARK ||
            (config.mode == AppThemeMode.SYSTEM && resolved.isDark)
    }

    fun refreshPreviewResolution(context: Context = activeContext()) {
        if (isApplyingInternalUpdate) return
        resolutionContextRef = WeakReference(context)
        _draftResolved.value = themeRuntime.resolvePreview(_draftConfig.value, context)
    }

    fun setThemeMode(mode: AppThemeMode) {
        if (_draftConfig.value.mode == mode) return
        updateDraft { cfg ->
            val cleared = cfg.clearAllColorOverrides()
            cleared.copy(
                mode = mode,
                global = cleared.global.copy(amoledPureBlack = false)
            )
        }
    }

    fun setAmoledPureBlack(enabled: Boolean) {
        val current = _draftConfig.value
        val allowed = current.mode == AppThemeMode.DARK ||
            (current.mode == AppThemeMode.SYSTEM && isSystemDarkMode(activeContext()))
        val target = allowed && enabled
        if (current.global.amoledPureBlack == target && (allowed || !enabled)) {
            return
        }
        updateDraft { cfg ->
            val cleared = cfg.clearAllColorOverrides()
            cleared.copy(global = cleared.global.copy(amoledPureBlack = target))
        }
    }

    fun updateTokenColor(tokenId: String, @ColorInt color: Int?) {
        val descriptor = ThemeRegistry.findToken(tokenId) ?: return
        updateDraft { cfg -> descriptor.write(cfg, color) }
    }

    fun resetTokenColor(tokenId: String) {
        updateTokenColor(tokenId, null)
    }

    fun setShowNavLabels(enabled: Boolean) {
        updateDraft { cfg ->
            cfg.copy(home = cfg.home.copy(showNavLabels = enabled))
        }
    }

    fun setHomeToolbarSubtitle(subtitle: String) {
        val clean = subtitle.trim().ifBlank { null }
        if (_draftConfig.value.home.toolbarSubtitleText == clean) return
        updateDraft { cfg ->
            cfg.copy(home = cfg.home.copy(toolbarSubtitleText = clean))
        }
    }

    fun setGlobalWallpaperOption(type: String, value: String) {
        if (type == AppBackgroundConfig.TYPE_DEFAULT) {
            resetGlobalWallpaper()
            return
        }
        updateDraft { cfg ->
            cfg.copy(
                global = cfg.global.copy(
                    wallpaper = cfg.global.wallpaper.copy(type = type, value = value)
                )
            )
        }
    }

    fun setGlobalWallpaperOpacity(opacityPercent: Float) {
        val clean = kotlin.math.round(opacityPercent)
        if (_draftConfig.value.global.wallpaper.opacityPercent == clean) return
        updateDraft { cfg ->
            cfg.copy(
                global = cfg.global.copy(
                    wallpaper = cfg.global.wallpaper.copy(opacityPercent = clean)
                )
            )
        }
    }

    fun setApplyWallpaperToHome(apply: Boolean) {
        updateDraft { cfg ->
            cfg.copy(
                global = cfg.global.copy(
                    wallpaper = cfg.global.wallpaper.copy(applyToHome = apply)
                )
            )
        }
    }

    fun resetGlobalWallpaper() {
        updateDraft { cfg ->
            cfg.copy(
                global = cfg.global.copy(
                    wallpaper = WallpaperConfig(applyToHome = cfg.global.wallpaper.applyToHome)
                )
            )
        }
    }

    fun setGlassEffectEnabled(enabled: Boolean) {
        if (_draftConfig.value.global.glassEffectEnabled == enabled) return
        updateDraft { cfg ->
            cfg.copy(
                global = cfg.global.copy(glassEffectEnabled = enabled)
            )
        }
    }

    fun setGlassEffectStrength(strengthPercent: Float) {
        val clean = kotlin.math.round(strengthPercent).coerceIn(
            GlobalThemeTokens.MIN_GLASS_EFFECT_PERCENT,
            GlobalThemeTokens.MAX_GLASS_EFFECT_PERCENT
        )
        if (_draftConfig.value.global.glassEffectStrengthPercent == clean) return
        updateDraft { cfg ->
            cfg.copy(
                global = cfg.global.copy(glassEffectStrengthPercent = clean)
            )
        }
    }

    fun setChatInheritGlobalBackground(inherit: Boolean) {
        updateDraft { cfg ->
            cfg.copy(chat = cfg.chat.copy(inheritGlobalBackground = inherit))
        }
    }

    fun setChatWallpaperOption(type: String, value: String) {
        if (type == AppBackgroundConfig.TYPE_DEFAULT) {
            resetChatWallpaper()
            return
        }
        updateDraft { cfg ->
            val currentChatWp = cfg.chat.chatWallpaper ?: WallpaperConfig(applyToHome = false)
            cfg.copy(
                chat = cfg.chat.copy(
                    inheritGlobalBackground = false,
                    chatWallpaper = currentChatWp.copy(
                        type = type,
                        value = value,
                        applyToHome = false
                    )
                )
            )
        }
    }

    fun setChatWallpaperOpacity(opacityPercent: Float) {
        val clean = kotlin.math.round(opacityPercent)
        updateDraft { cfg ->
            val currentChatWp = cfg.chat.chatWallpaper ?: WallpaperConfig(applyToHome = false)
            cfg.copy(
                chat = cfg.chat.copy(
                    chatWallpaper = currentChatWp.copy(opacityPercent = clean)
                )
            )
        }
    }

    fun resetChatWallpaper() {
        updateDraft { cfg ->
            cfg.copy(
                chat = cfg.chat.copy(
                    inheritGlobalBackground = true,
                    chatWallpaper = null
                )
            )
        }
    }

    fun setBubbleCornerStyle(style: BubbleCornerStyle) {
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(cornerStyle = style)) }
    }

    fun setBubbleCornerRadius(radiusDp: Float) {
        val clean = kotlin.math.round(radiusDp)
        if (_draftConfig.value.bubbles.cornerRadiusDp == clean) return
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(cornerRadiusDp = clean)) }
    }

    fun setBubbleSizeScale(scale: Float) {
        val clean = kotlin.math.round(scale * 100f) / 100f
        if (_draftConfig.value.bubbles.sizeScale == clean) return
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(sizeScale = clean)) }
    }

    fun setBubbleTransparency(percent: Float) {
        val clean = kotlin.math.round(percent)
        if (_draftConfig.value.bubbles.transparencyPercent == clean) return
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(transparencyPercent = clean)) }
    }

    fun setBubbleHorizontalPadding(dp: Float) {
        val clean = kotlin.math.round(dp)
        if (_draftConfig.value.bubbles.horizontalPaddingDp == clean) return
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(horizontalPaddingDp = clean)) }
    }

    fun setBubbleVerticalPadding(dp: Float) {
        val clean = kotlin.math.round(dp)
        if (_draftConfig.value.bubbles.verticalPaddingDp == clean) return
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(verticalPaddingDp = clean)) }
    }

    fun setBubbleItemSpacing(dp: Float) {
        val clean = kotlin.math.round(dp)
        if (_draftConfig.value.bubbles.itemSpacingDp == clean) return
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(itemSpacingDp = clean)) }
    }

    fun setBubbleMaxWidthPercent(pct: Int) {
        if (_draftConfig.value.bubbles.maxWidthPercent == pct) return
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(maxWidthPercent = pct)) }
    }

    fun setProfileShowHeaderWave(show: Boolean) {
        if (_draftConfig.value.profile.showHeaderWave == show) return
        updateDraft { cfg -> cfg.copy(profile = cfg.profile.copy(showHeaderWave = show)) }
    }

    fun setProfileCardCornerRadius(radiusDp: Float) {
        val clean = kotlin.math.round(radiusDp)
        if (_draftConfig.value.profile.cardCornerRadiusDp == clean) return
        updateDraft { cfg -> cfg.copy(profile = cfg.profile.copy(cardCornerRadiusDp = clean)) }
    }

    fun setAiMediaCornerRadius(radiusDp: Float) {
        val clean = kotlin.math.round(radiusDp).coerceIn(
            AiStudioThemeTokens.MIN_MEDIA_CORNER_RADIUS_DP,
            AiStudioThemeTokens.MAX_MEDIA_CORNER_RADIUS_DP
        )
        if (_draftConfig.value.aiStudio.mediaCornerRadiusDp == clean) return
        updateDraft { cfg -> cfg.copy(aiStudio = cfg.aiStudio.copy(mediaCornerRadiusDp = clean)) }
    }

    fun setAiShowMediaBorders(show: Boolean) {
        if (_draftConfig.value.aiStudio.showMediaBorders == show) return
        updateDraft { cfg -> cfg.copy(aiStudio = cfg.aiStudio.copy(showMediaBorders = show)) }
    }

    fun updateComponentOverride(
        componentId: String,
        transform: (ComponentThemeOverride) -> ComponentThemeOverride
    ) {
        updateDraft { cfg ->
            val current = cfg.componentOverrides[componentId] ?: ComponentThemeOverride()
            val updated = transform(current)
            val nextMap = if (updated.isEmpty) {
                cfg.componentOverrides - componentId
            } else {
                cfg.componentOverrides + (componentId to updated)
            }
            cfg.copy(componentOverrides = nextMap)
        }
    }

    fun resetComponent(componentId: String) {
        updateDraft { cfg ->
            cfg.copy(componentOverrides = cfg.componentOverrides - componentId)
        }
    }

    fun resetCurrentSection() {
        val cat = _selectedCategory.value
        updateDraft { cfg -> ThemeRuntime.resetCategoryTokens(cfg, cat) }
    }

    fun resetAll(): ResolvedTheme {
        val resetResolved = themeRuntime.resetAll()
        val persisted = themeRuntime.config.value
        _appliedConfig.value = persisted
        _hasUnsavedChanges.value = false
        _draftConfig.value = persisted
        _draftResolved.value = resetResolved
        return resetResolved
    }

    fun applyTheme(): ResolvedTheme {
        val applied = themeRuntime.applyConfig(_draftConfig.value)
        val persisted = themeRuntime.config.value
        _appliedConfig.value = persisted
        _hasUnsavedChanges.value = false
        _draftConfig.value = persisted
        _draftResolved.value = applied
        return applied
    }

    fun discardChanges() {
        val applied = themeRuntime.config.value
        _appliedConfig.value = applied
        _hasUnsavedChanges.value = false
        _draftConfig.value = applied
        _draftResolved.value = themeRuntime.resolvePreview(applied, activeContext())
    }

    private fun stripTimestamp(config: ThemeConfig): ThemeConfig = config.copy(updatedAtMs = 0L)
}
