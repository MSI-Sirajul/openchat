package com.msi.openchat.core.theme

import android.content.Context
import android.content.SharedPreferences
import com.msi.openchat.core.common.Constants
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.core.ui.AppBackgroundConfig
import com.msi.openchat.core.ui.AppBackgroundManager
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File

/**
 * Persistent storage and legacy-preference migration layer for [ThemeConfig].
 * Stores structured schema-v2 JSON via Moshi and mirrors legacy SharedPreferences keys
 * so cold-start AppCompatDelegate setup and existing SessionManager consumers stay synchronized.
 */
class ThemeRepository(private val context: Context) {

    private val enginePrefs: SharedPreferences =
        context.getSharedPreferences(ENGINE_PREFS_NAME, Context.MODE_PRIVATE)
    private val legacyThemePrefs: SharedPreferences =
        context.getSharedPreferences(LEGACY_THEME_PREFS_NAME, Context.MODE_PRIVATE)
    private val appPrefs: SharedPreferences =
        context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)

    private val moshi: Moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    private val configAdapter by lazy {
        moshi.adapter(ThemeConfig::class.java)
    }

    @Synchronized
    fun loadConfig(): ThemeConfig {
        val rawJson = enginePrefs.getString(KEY_THEME_CONFIG_JSON, null)
        if (!rawJson.isNullOrBlank()) {
            val parsed = try {
                configAdapter.fromJson(rawJson)?.normalized()
            } catch (_: Exception) {
                null
            }
            if (parsed != null) {
                return parsed
            }
        }

        val migrated = migrateFromLegacyPrefs().normalized()
        saveConfig(migrated)
        return migrated
    }

    @Synchronized
    fun saveConfig(config: ThemeConfig): ThemeConfig {
        val normalized = config.normalized()
        val json = configAdapter.toJson(normalized)
        enginePrefs.edit()
            .putString(KEY_THEME_CONFIG_JSON, json)
            .putInt(KEY_THEME_SCHEMA_VERSION, ThemeConfig.CURRENT_SCHEMA_VERSION)
            .commit()

        mirrorLegacyPrefs(normalized)
        return normalized
    }

    @Synchronized
    fun resetAll(): ThemeConfig {
        AppBackgroundManager.clearSavedBackgroundFiles(context)
        val defaultConfig = ThemeConfig(updatedAtMs = System.currentTimeMillis()).normalized()
        return saveConfig(defaultConfig)
    }

    fun cleanupUnusedWallpapers(previous: ThemeConfig, current: ThemeConfig) {
        val previousPaths = collectLocalImagePaths(previous)
        val currentPaths = collectLocalImagePaths(current)
        val removed = previousPaths - currentPaths
        removed.forEach { path ->
            try {
                val file = File(path.removePrefix("file://"))
                if (AppBackgroundManager.isAllowedLocalBackgroundFile(context, file) && file.exists()) {
                    file.delete()
                }
            } catch (_: Exception) {}
        }
    }

    private fun collectLocalImagePaths(config: ThemeConfig): Set<String> {
        return buildSet {
            if (config.global.wallpaper.type == AppBackgroundConfig.TYPE_IMAGE &&
                config.global.wallpaper.value.isNotBlank()
            ) {
                add(config.global.wallpaper.value)
            }
            val chatWp = config.chat.chatWallpaper
            if (chatWp != null &&
                chatWp.type == AppBackgroundConfig.TYPE_IMAGE &&
                chatWp.value.isNotBlank()
            ) {
                add(chatWp.value)
            }
        }
    }

    private fun migrateFromLegacyPrefs(): ThemeConfig {
        val savedModeKey = legacyThemePrefs.getString(KEY_LEGACY_THEME_MODE, AppThemeMode.SYSTEM.storageKey)
        val mode = if (savedModeKey == "dynamic") {
            AppThemeMode.SYSTEM
        } else {
            AppThemeMode.values().firstOrNull { it.storageKey == savedModeKey } ?: AppThemeMode.SYSTEM
        }

        val showNavLabels = appPrefs.getBoolean(KEY_SHOW_NAV_LABELS, false)
        val cornerRadius = appPrefs.getFloat(
            KEY_BUBBLE_CORNER_RADIUS_DP,
            SessionManager.DEFAULT_BUBBLE_CORNER_RADIUS_DP
        )
        val sizeScale = appPrefs.getFloat(
            KEY_BUBBLE_SIZE_SCALE,
            SessionManager.DEFAULT_BUBBLE_SIZE_SCALE
        )
        val transparency = appPrefs.getFloat(
            KEY_BUBBLE_TRANSPARENCY_PERCENT,
            SessionManager.DEFAULT_BUBBLE_TRANSPARENCY_PERCENT
        )

        val bgType = appPrefs.getString(KEY_APP_BG_TYPE, AppBackgroundConfig.TYPE_DEFAULT)
            ?: AppBackgroundConfig.TYPE_DEFAULT
        val bgValue = appPrefs.getString(KEY_APP_BG_VALUE, "").orEmpty()
        val applyToHome = appPrefs.getBoolean(KEY_APP_BG_APPLY_HOME, true)
        val opacity = appPrefs.getFloat(
            KEY_APP_BG_OPACITY_PERCENT,
            SessionManager.DEFAULT_APP_BG_OPACITY_PERCENT
        )

        return ThemeConfig(
            schemaVersion = ThemeConfig.CURRENT_SCHEMA_VERSION,
            mode = mode,
            global = GlobalThemeTokens(
                wallpaper = WallpaperConfig(
                    type = bgType,
                    value = bgValue,
                    applyToHome = applyToHome,
                    opacityPercent = opacity
                )
            ),
            home = HomeThemeTokens(
                showNavLabels = showNavLabels
            ),
            bubbles = BubbleThemeTokens(
                cornerRadiusDp = cornerRadius,
                sizeScale = sizeScale,
                transparencyPercent = transparency
            )
        )
    }

    private fun mirrorLegacyPrefs(config: ThemeConfig) {
        legacyThemePrefs.edit()
            .putString(KEY_LEGACY_THEME_MODE, config.mode.storageKey)
            .commit()

        appPrefs.edit()
            .putBoolean(KEY_SHOW_NAV_LABELS, config.home.showNavLabels)
            .putFloat(KEY_BUBBLE_CORNER_RADIUS_DP, config.bubbles.cornerRadiusDp)
            .putFloat(KEY_BUBBLE_SIZE_SCALE, config.bubbles.sizeScale)
            .putFloat(KEY_BUBBLE_TRANSPARENCY_PERCENT, config.bubbles.transparencyPercent)
            .putString(KEY_APP_BG_TYPE, config.global.wallpaper.type)
            .putString(KEY_APP_BG_VALUE, config.global.wallpaper.value)
            .putBoolean(KEY_APP_BG_APPLY_HOME, config.global.wallpaper.applyToHome)
            .putFloat(KEY_APP_BG_OPACITY_PERCENT, config.global.wallpaper.opacityPercent)
            .commit()
    }

    companion object {
        const val ENGINE_PREFS_NAME = "openchat_theme_engine_prefs"
        const val KEY_THEME_CONFIG_JSON = "theme_config_json"
        const val KEY_THEME_SCHEMA_VERSION = "theme_schema_version"

        const val LEGACY_THEME_PREFS_NAME = "openchat_theme_prefs"
        const val KEY_LEGACY_THEME_MODE = "app_theme_mode"

        private const val KEY_SHOW_NAV_LABELS = "show_nav_labels"
        private const val KEY_BUBBLE_CORNER_RADIUS_DP = "chat_bubble_corner_radius_dp"
        private const val KEY_BUBBLE_SIZE_SCALE = "chat_bubble_size_scale"
        private const val KEY_BUBBLE_TRANSPARENCY_PERCENT = "chat_bubble_transparency_percent"
        private const val KEY_APP_BG_TYPE = "openchat_app_bg_type"
        private const val KEY_APP_BG_VALUE = "openchat_app_bg_value"
        private const val KEY_APP_BG_APPLY_HOME = "openchat_app_bg_apply_home"
        private const val KEY_APP_BG_OPACITY_PERCENT = "openchat_app_bg_opacity_percent"
    }
}
