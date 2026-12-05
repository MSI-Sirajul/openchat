package com.msi.openchat.core.theme

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate
import com.msi.openchat.core.di.ServiceLocator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Facade over [ThemeRuntime] preserving backward-compatible APIs for System / Light / Dark / AMOLED
 * resolution and runtime updates without forcing Activity recreation.
 */
class ThemeManager(
    private val context: Context,
    injectedRuntime: ThemeRuntime? = null
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val runtime: ThemeRuntime by lazy {
        injectedRuntime ?: if (ServiceLocator.contextOrNull() != null) {
            ServiceLocator.themeRuntime
        } else {
            val repo = ThemeRepository(appContext)
            ThemeRuntime(appContext, repo, ThemeResolver())
        }
    }

    private val _themeMode = MutableStateFlow(runtime.config.value.mode)
    val themeMode: StateFlow<AppThemeMode> = _themeMode.asStateFlow()

    private val _amoledMode = MutableStateFlow(runtime.config.value.global.amoledPureBlack)
    val amoledMode: StateFlow<Boolean> = _amoledMode.asStateFlow()

    val config: StateFlow<ThemeConfig>
        get() = runtime.config

    val resolvedTheme: StateFlow<ResolvedTheme>
        get() = runtime.resolvedTheme

    init {
        runtime.applyNightMode(runtime.config.value.mode)
        scope.launch {
            runtime.config.collect { cfg ->
                if (_themeMode.value != cfg.mode) {
                    _themeMode.value = cfg.mode
                }
                if (_amoledMode.value != cfg.global.amoledPureBlack) {
                    _amoledMode.value = cfg.global.amoledPureBlack
                }
            }
        }
    }

    /**
     * Updates theme mode, persists synchronously via [ThemeRuntime], updates AppCompatDelegate,
     * and notifies active screens reactively without calling Activity.recreate().
     */
    fun setThemeMode(mode: AppThemeMode, @Suppress("UNUSED_PARAMETER") activity: Activity? = null) {
        val current = runtime.config.value
        if (current.mode == mode) {
            runtime.applyNightMode(mode)
            return
        }
        val cleared = current.clearAllColorOverrides()
        runtime.applyConfig(
            cleared.copy(
                mode = mode,
                global = cleared.global.copy(amoledPureBlack = false)
            )
        )
    }

    fun setAmoledMode(enabled: Boolean) {
        val current = runtime.config.value
        val allowed = current.mode == AppThemeMode.DARK ||
            (current.mode == AppThemeMode.SYSTEM && isDarkMode(appContext))
        val targetEnabled = allowed && enabled
        if (current.global.amoledPureBlack == targetEnabled) return
        val cleared = current.clearAllColorOverrides()
        runtime.applyConfig(
            cleared.copy(global = cleared.global.copy(amoledPureBlack = targetEnabled))
        )
    }

    fun isDarkMode(context: Context): Boolean {
        val mode = runtime.config.value.mode
        return when (mode) {
            AppThemeMode.DARK -> true
            AppThemeMode.LIGHT -> false
            AppThemeMode.SYSTEM -> {
                val nightModeFlags = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                nightModeFlags == Configuration.UI_MODE_NIGHT_YES
            }
        }
    }

    fun isAmoledMode(context: Context): Boolean {
        return runtime.config.value.mode != AppThemeMode.LIGHT &&
            isDarkMode(context) &&
            runtime.config.value.global.amoledPureBlack
    }

    internal fun dispose() {
        scope.cancel()
    }

    companion object {
        const val PREFS_NAME = ThemeRepository.LEGACY_THEME_PREFS_NAME
        const val KEY_THEME_MODE = ThemeRepository.KEY_LEGACY_THEME_MODE

        fun getSavedThemeMode(context: Context): AppThemeMode {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val savedKey = prefs.getString(KEY_THEME_MODE, AppThemeMode.SYSTEM.storageKey)
            if (savedKey == "dynamic") return AppThemeMode.SYSTEM
            return AppThemeMode.values().firstOrNull { it.storageKey == savedKey } ?: AppThemeMode.SYSTEM
        }

        /**
         * Applies the persisted theme mode immediately.
         * Must be called in Application.onCreate() and Activity.onCreate() on cold start.
         */
        fun applySavedTheme(context: Context) {
            val mode = getSavedThemeMode(context)
            val targetNightMode = when (mode) {
                AppThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                AppThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
                AppThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            AppCompatDelegate.setDefaultNightMode(targetNightMode)
        }
    }
}
