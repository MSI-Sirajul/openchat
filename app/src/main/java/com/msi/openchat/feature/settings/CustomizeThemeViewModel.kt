package com.msi.openchat.feature.settings

import android.content.Context
import androidx.annotation.ColorInt
import androidx.lifecycle.ViewModel
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.AppThemeMode
import com.msi.openchat.core.theme.BubbleCornerStyle
import com.msi.openchat.core.theme.BubbleThemeTokens
import com.msi.openchat.core.theme.ComponentThemeOverride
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
    HOME,
    CHAT
}

class CustomizeThemeViewModel(
    private val themeRuntime: ThemeRuntime = ServiceLocator.themeRuntime,
    private val appContext: Context = ServiceLocator.context
) : ViewModel() {

    private val _appliedConfig = MutableStateFlow(themeRuntime.config.value)
    val appliedConfig: StateFlow<ThemeConfig> = _appliedConfig.asStateFlow()

    private val _draftConfig = MutableStateFlow(_appliedConfig.value)
    val draftConfig: StateFlow<ThemeConfig> = _draftConfig.asStateFlow()

    private val _draftResolved = MutableStateFlow(themeRuntime.resolvePreview(_draftConfig.value, appContext))
    val draftResolved: StateFlow<ResolvedTheme> = _draftResolved.asStateFlow()

    private val _selectedCategory = MutableStateFlow(ThemeCategory.GLOBAL)
    val selectedCategory: StateFlow<ThemeCategory> = _selectedCategory.asStateFlow()

    private val _previewMode = MutableStateFlow(PreviewMode.HOME)
    val previewMode: StateFlow<PreviewMode> = _previewMode.asStateFlow()

    private val _selectedComponentId = MutableStateFlow(ThemeConfig.COMPONENT_CARD)
    val selectedComponentId: StateFlow<String> = _selectedComponentId.asStateFlow()

    private val _hasUnsavedChanges = MutableStateFlow(false)
    val hasUnsavedChanges: StateFlow<Boolean> = _hasUnsavedChanges.asStateFlow()

    fun selectCategory(category: ThemeCategory) {
        _selectedCategory.value = category
        when (category) {
            ThemeCategory.HOME -> _previewMode.value = PreviewMode.HOME
            ThemeCategory.CHAT, ThemeCategory.BUBBLES -> _previewMode.value = PreviewMode.CHAT
            ThemeCategory.GLOBAL, ThemeCategory.COMPONENTS -> Unit
        }
    }

    fun selectPreviewMode(mode: PreviewMode) {
        _previewMode.value = mode
    }

    fun selectComponent(componentId: String) {
        _selectedComponentId.value = componentId
    }

    private fun updateDraft(transform: (ThemeConfig) -> ThemeConfig) {
        val next = transform(_draftConfig.value).normalized()
        _draftConfig.value = next
        _draftResolved.value = themeRuntime.resolvePreview(next, appContext)
        _hasUnsavedChanges.value = stripTimestamp(next) != stripTimestamp(_appliedConfig.value)
    }

    fun refreshPreviewResolution(context: Context = appContext) {
        _draftResolved.value = themeRuntime.resolvePreview(_draftConfig.value, context)
    }

    fun setThemeMode(mode: AppThemeMode) {
        updateDraft { it.copy(mode = mode) }
    }

    fun setAmoledPureBlack(enabled: Boolean) {
        updateDraft { cfg ->
            cfg.copy(global = cfg.global.copy(amoledPureBlack = enabled))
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
        updateDraft { cfg ->
            cfg.copy(
                global = cfg.global.copy(
                    wallpaper = cfg.global.wallpaper.copy(opacityPercent = opacityPercent)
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
        updateDraft { cfg ->
            val currentChatWp = cfg.chat.chatWallpaper ?: WallpaperConfig(applyToHome = false)
            cfg.copy(
                chat = cfg.chat.copy(
                    chatWallpaper = currentChatWp.copy(opacityPercent = opacityPercent)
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
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(cornerRadiusDp = radiusDp)) }
    }

    fun setBubbleSizeScale(scale: Float) {
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(sizeScale = scale)) }
    }

    fun setBubbleTransparency(percent: Float) {
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(transparencyPercent = percent)) }
    }

    fun setBubbleHorizontalPadding(dp: Float) {
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(horizontalPaddingDp = dp)) }
    }

    fun setBubbleVerticalPadding(dp: Float) {
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(verticalPaddingDp = dp)) }
    }

    fun setBubbleItemSpacing(dp: Float) {
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(itemSpacingDp = dp)) }
    }

    fun setBubbleMaxWidthPercent(pct: Int) {
        updateDraft { cfg -> cfg.copy(bubbles = cfg.bubbles.copy(maxWidthPercent = pct)) }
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
        _draftConfig.value = persisted
        _draftResolved.value = resetResolved
        _hasUnsavedChanges.value = false
        return resetResolved
    }

    fun applyTheme(): ResolvedTheme {
        val applied = themeRuntime.applyConfig(_draftConfig.value)
        val persisted = themeRuntime.config.value
        _appliedConfig.value = persisted
        _draftConfig.value = persisted
        _draftResolved.value = applied
        _hasUnsavedChanges.value = false
        return applied
    }

    fun discardChanges() {
        val applied = _appliedConfig.value
        _draftConfig.value = applied
        _draftResolved.value = themeRuntime.resolvePreview(applied, appContext)
        _hasUnsavedChanges.value = false
    }

    private fun stripTimestamp(config: ThemeConfig): ThemeConfig = config.copy(updatedAtMs = 0L)
}
