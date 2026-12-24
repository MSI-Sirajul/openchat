package com.msi.openchat.core.theme

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatDelegate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Central reactive runtime hub for OpenChat's Dynamic Theme Engine.
 * Owns active [ThemeConfig] and [ResolvedTheme] StateFlows, handles cascading token updates
 * and resets, and notifies subscribed [ThemeAware] observers without forcing Activity recreation.
 */
class ThemeRuntime(
    private val context: Context,
    private val repository: ThemeRepository,
    private val resolver: ThemeResolver
) {
    private val appContext = context.applicationContext
    private val observers = CopyOnWriteArraySet<ThemeAware>()

    private val _config = MutableStateFlow(repository.loadConfig())
    val config: StateFlow<ThemeConfig> = _config.asStateFlow()

    private val _resolvedTheme = MutableStateFlow(resolver.resolve(appContext, _config.value))
    val resolvedTheme: StateFlow<ResolvedTheme> = _resolvedTheme.asStateFlow()

    init {
        applyNightMode(_config.value.mode)
    }

    fun registerObserver(observer: ThemeAware, dispatchImmediately: Boolean = true) {
        observers.add(observer)
        if (dispatchImmediately) {
            val snapshot = _resolvedTheme.value
            val allDomains = ThemeDomain.values().toSet()
            if (observer.themeDomains.any { it in allDomains }) {
                observer.onThemeChanged(snapshot, observer.themeDomains)
            }
        }
    }

    fun unregisterObserver(observer: ThemeAware) {
        observers.remove(observer)
    }

    fun applyConfig(newConfig: ThemeConfig, cleanupUnusedWallpapers: Boolean = true): ResolvedTheme {
        val oldConfig = _config.value
        val oldResolved = _resolvedTheme.value
        val persisted = repository.saveConfig(
            newConfig.copy(updatedAtMs = System.currentTimeMillis())
        )
        if (cleanupUnusedWallpapers) {
            repository.cleanupUnusedWallpapers(oldConfig, persisted)
        }

        if (oldConfig.mode != persisted.mode) {
            applyNightMode(persisted.mode)
        }
        resolver.invalidateCache()
        val newResolved = resolver.resolve(appContext, persisted)

        _config.value = persisted
        _resolvedTheme.value = newResolved
        syncSessionManagerIfReady(persisted)

        val changedDomains = ThemeDomainDiff.computeChangedDomains(
            oldConfig = oldConfig,
            newConfig = persisted,
            oldResolved = oldResolved,
            newResolved = newResolved
        )
        dispatchToObservers(newResolved, changedDomains)
        return newResolved
    }

    fun updateConfig(transform: (ThemeConfig) -> ThemeConfig): ResolvedTheme {
        return applyConfig(transform(_config.value))
    }

    fun resetIndividual(tokenId: String): ResolvedTheme {
        val descriptor = ThemeRegistry.findToken(tokenId) ?: return _resolvedTheme.value
        return updateConfig { current -> descriptor.write(current, null) }
    }

    fun resetSection(category: ThemeCategory): ResolvedTheme {
        return updateConfig { current -> resetCategoryTokens(current, category) }
    }

    fun resetComponent(componentId: String): ResolvedTheme {
        return updateConfig { current ->
            current.copy(componentOverrides = current.componentOverrides - componentId)
        }
    }

    fun resetAll(): ResolvedTheme {
        val oldConfig = _config.value
        val oldResolved = _resolvedTheme.value
        val defaultConfig = repository.resetAll()
        if (oldConfig.mode != defaultConfig.mode) {
            applyNightMode(defaultConfig.mode)
        }
        resolver.invalidateCache()
        val newResolved = resolver.resolve(appContext, defaultConfig)

        _config.value = defaultConfig
        _resolvedTheme.value = newResolved
        syncSessionManagerIfReady(defaultConfig)

        val changedDomains = ThemeDomainDiff.computeChangedDomains(
            oldConfig = oldConfig,
            newConfig = defaultConfig,
            oldResolved = oldResolved,
            newResolved = newResolved
        )
        dispatchToObservers(newResolved, changedDomains)
        return newResolved
    }

    fun refreshForConfiguration(configurationContext: Context) {
        val oldResolved = _resolvedTheme.value
        resolver.invalidateCache()
        val current = _config.value
        val newResolved = resolver.resolve(configurationContext, current)
        if (newResolved != oldResolved) {
            _resolvedTheme.value = newResolved
            val changed = ThemeDomainDiff.computeChangedDomains(
                oldConfig = current,
                newConfig = current,
                oldResolved = oldResolved,
                newResolved = newResolved
            )
            dispatchToObservers(newResolved, changed)
        }
    }

    fun resolvePreview(draftConfig: ThemeConfig, previewContext: Context = appContext): ResolvedTheme {
        return resolver.resolve(previewContext, draftConfig.normalized())
    }

    fun applyNightMode(mode: AppThemeMode) {
        val targetNightMode = when (mode) {
            AppThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            AppThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
            AppThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != targetNightMode) {
            AppCompatDelegate.setDefaultNightMode(targetNightMode)
        }
    }

    private fun dispatchToObservers(resolved: ResolvedTheme, changedDomains: Set<ThemeDomain>) {
        if (changedDomains.isEmpty()) return
        val deliver = Runnable {
            observers.forEach { observer ->
                val intersection = observer.themeDomains.intersect(changedDomains)
                if (intersection.isNotEmpty()) {
                    observer.onThemeChanged(resolved, intersection)
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            deliver.run()
        } else {
            Handler(Looper.getMainLooper()).post(deliver)
        }
    }

    private fun syncSessionManagerIfReady(config: ThemeConfig) {
        try {
            if (com.msi.openchat.core.di.ServiceLocator.contextOrNull() != null) {
                com.msi.openchat.core.di.ServiceLocator.sessionManager.syncFromThemeConfig(config)
            }
        } catch (_: Exception) {}
    }

    companion object {
        @JvmStatic
        fun current(context: Context): ResolvedTheme {
            return try {
                com.msi.openchat.core.di.ServiceLocator.themeRuntime.resolvedTheme.value
            } catch (_: Throwable) {
                ThemeResolver().resolve(context, ThemeConfig())
            }
        }

        fun resetCategoryTokens(config: ThemeConfig, category: ThemeCategory): ThemeConfig {
            return when (category) {
                ThemeCategory.HOME -> config.copy(
                    mode = AppThemeMode.SYSTEM,
                    global = GlobalThemeTokens(),
                    home = config.home.copy(searchBgColor = null)
                )
                ThemeCategory.TITLE_BAR -> config.copy(
                    home = config.home.copy(
                        toolbarSubtitleText = null,
                        toolbarBackgroundColor = null,
                        toolbarTitleColor = null,
                        toolbarSubtitleColor = null,
                        toolbarProfileRingColor = null,
                        toolbarAiIconColor = null,
                        toolbarRequestsIconColor = null,
                        toolbarSettingsIconColor = null,
                        toolbarSelectionIconColor = null
                    ),
                    chat = config.chat.copy(
                        toolbarBackgroundColor = null,
                        toolbarTitleColor = null,
                        toolbarSubtitleColor = null,
                        toolbarBackIconColor = null,
                        toolbarAudioCallIconColor = null,
                        toolbarVideoCallIconColor = null,
                        toolbarOverflowIconColor = null
                    )
                )
                ThemeCategory.BOTTOM_NAV -> config.copy(
                    home = config.home.copy(
                        showNavLabels = true,
                        bottomNavBgColor = null,
                        bottomNavSelectedIconColor = null,
                        bottomNavUnselectedIconColor = null,
                        bottomNavSelectedTextColor = null,
                        bottomNavUnselectedTextColor = null,
                        bottomNavIndicatorColor = null,
                        bottomNavDividerColor = null,
                        bottomNavRippleColor = null,
                        fabBgColor = null,
                        fabIconColor = null,
                        badgeBgColor = null,
                        badgeTextColor = null
                    )
                )
                ThemeCategory.CHAT_BAR -> config.copy(
                    chat = config.chat.copy(
                        inheritGlobalBackground = true,
                        chatWallpaper = null,
                        chatBackgroundColor = null,
                        dividerColor = null
                    )
                )
                ThemeCategory.BUBBLES -> config.copy(
                    bubbles = BubbleThemeTokens()
                )
                ThemeCategory.COMPOSER -> config.copy(
                    chat = config.chat.copy(
                        composerBgColor = null,
                        composerInputBgColor = null,
                        composerInputBorderColor = null,
                        composerTextColor = null,
                        composerHintColor = null,
                        composerCursorColor = null,
                        composerAttachIconColor = null,
                        composerAiIconColor = null,
                        composerCameraIconColor = null,
                        composerEmojiIconColor = null,
                        composerSendBgColor = null,
                        composerSendIconColor = null
                    )
                )
                ThemeCategory.PROFILE -> config.copy(
                    profile = ProfileThemeTokens()
                )
                ThemeCategory.AI_STUDIO -> config.copy(
                    aiStudio = AiStudioThemeTokens()
                )
                ThemeCategory.COMPONENTS -> config.copy(
                    componentOverrides = emptyMap()
                )
            }
        }
    }
}
