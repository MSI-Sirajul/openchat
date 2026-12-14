package com.msi.openchat.core.security

import android.content.Context
import android.content.SharedPreferences
import com.msi.openchat.core.common.Constants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SessionManager(val context: Context) {
    val secureStorage = SecureStorageManager(context)

    private val prefs: SharedPreferences =
        context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)

    private val _currentUserId = MutableStateFlow<String?>(
        prefs.getString(Constants.KEY_USER_ID, null) ?: secureStorage.getCachedUserId()
    )
    val currentUserId: StateFlow<String?> = _currentUserId.asStateFlow()

    private val _accessToken = MutableStateFlow<String?>(
        prefs.getString(Constants.KEY_ACCESS_TOKEN, null) ?: secureStorage.getCachedAccessToken()
    )
    val accessToken: StateFlow<String?> = _accessToken.asStateFlow()

    private val _isSessionValid = MutableStateFlow(isAuthenticated())
    val isSessionValid: StateFlow<Boolean> = _isSessionValid.asStateFlow()

    private val _openChatAiEnabled = MutableStateFlow(prefs.getBoolean(KEY_OPENCHAT_AI_ENABLED, true))
    val openChatAiEnabled: StateFlow<Boolean> = _openChatAiEnabled.asStateFlow()

    private val _globalAiEnabled = MutableStateFlow(isGlobalAiEnabled())
    val globalAiEnabled: StateFlow<Boolean> = _globalAiEnabled.asStateFlow()

    private val _showNavLabels = MutableStateFlow(prefs.getBoolean(KEY_SHOW_NAV_LABELS, false))
    val showNavLabels: StateFlow<Boolean> = _showNavLabels.asStateFlow()

    private val _bubbleCornerRadiusDp = MutableStateFlow(getBubbleCornerRadiusDp())
    val bubbleCornerRadiusDp: StateFlow<Float> = _bubbleCornerRadiusDp.asStateFlow()

    private val _bubbleSizeScale = MutableStateFlow(getBubbleSizeScale())
    val bubbleSizeScale: StateFlow<Float> = _bubbleSizeScale.asStateFlow()

    private val _bubbleTransparencyPercent = MutableStateFlow(getBubbleTransparencyPercent())
    val bubbleTransparencyPercent: StateFlow<Float> = _bubbleTransparencyPercent.asStateFlow()

    private val _appBackgroundConfig = MutableStateFlow(getAppBackgroundConfig())
    val appBackgroundConfig: StateFlow<com.msi.openchat.core.ui.AppBackgroundConfig> = _appBackgroundConfig.asStateFlow()

    fun saveSession(accessToken: String, refreshToken: String?, userId: String, email: String?) {
        prefs.edit()
            .putString(Constants.KEY_ACCESS_TOKEN, accessToken)
            .putString(Constants.KEY_REFRESH_TOKEN, refreshToken)
            .putString(Constants.KEY_USER_ID, userId)
            .putString(Constants.KEY_USER_EMAIL, email)
            .apply()
        secureStorage.saveTokens(accessToken, refreshToken)

        _accessToken.value = accessToken
        _currentUserId.value = userId
        _isSessionValid.value = true
    }

    fun saveFullCredentials(
        identifier: String,
        password: String,
        email: String?,
        userId: String,
        username: String? = null,
        phoneNumber: String? = null
    ) {
        secureStorage.saveUserCredentials(
            identifier = identifier,
            password = password,
            email = email,
            userId = userId,
            username = username,
            phoneNumber = phoneNumber
        )
    }

    fun updateAccessToken(newAccessToken: String) {
        prefs.edit()
            .putString(Constants.KEY_ACCESS_TOKEN, newAccessToken)
            .apply()
        secureStorage.saveTokens(newAccessToken, getRefreshToken())
        _accessToken.value = newAccessToken
        _isSessionValid.value = true
    }

    fun getAccessToken(): String? =
        prefs.getString(Constants.KEY_ACCESS_TOKEN, null) ?: secureStorage.getCachedAccessToken()

    fun getRefreshToken(): String? =
        prefs.getString(Constants.KEY_REFRESH_TOKEN, null) ?: secureStorage.getCachedRefreshToken()

    fun getUserId(): String? =
        prefs.getString(Constants.KEY_USER_ID, null) ?: secureStorage.getCachedUserId()

    fun getUserEmail(): String? =
        prefs.getString(Constants.KEY_USER_EMAIL, null) ?: secureStorage.getCachedEmail()

    fun getAccessTokenExpiration(): Long? {
        val token = getAccessToken() ?: return null
        return parseJwtExpiration(token)
    }

    private fun parseJwtExpiration(token: String): Long? {
        try {
            val parts = token.split(".")
            if (parts.size >= 2) {
                val payload = String(android.util.Base64.decode(parts[1], android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP))
                val json = org.json.JSONObject(payload)
                if (json.has("exp")) {
                    return json.getLong("exp")
                }
            }
        } catch (_: Exception) {}
        return null
    }

    fun isTokenExpiring(bufferSeconds: Long = 60): Boolean {
        val exp = getAccessTokenExpiration() ?: return true
        val now = System.currentTimeMillis() / 1000
        return (exp - bufferSeconds) <= now
    }

    fun invalidateSession() {
        _isSessionValid.value = false
    }

    fun markSessionValid() {
        _isSessionValid.value = true
    }

    fun getUserScopedPrefs(userId: String?): SharedPreferences {
        val safeId = if (userId.isNullOrBlank()) "guest" else userId.replace("[^a-zA-Z0-9_]".toRegex(), "_")
        return context.getSharedPreferences("openchat_user_${safeId}_prefs", Context.MODE_PRIVATE)
    }

    fun clearUserScopedPrefs(userId: String) {
        val safeId = userId.replace("[^a-zA-Z0-9_]".toRegex(), "_")
        try {
            context.getSharedPreferences("openchat_user_${safeId}_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        } catch (_: Exception) {}
    }

    fun clearSession() {
        val uid = getUserId()
        if (!uid.isNullOrBlank()) {
            clearUserScopedPrefs(uid)
        }
        val onboardingCompleted = isPermissionOnboardingCompleted()
        prefs.edit()
            .remove(Constants.KEY_ACCESS_TOKEN)
            .remove(Constants.KEY_REFRESH_TOKEN)
            .remove(Constants.KEY_USER_ID)
            .remove(Constants.KEY_USER_EMAIL)
            .remove(KEY_GLOBAL_AI_ENABLED)
            .putBoolean(Constants.KEY_PERMISSION_ONBOARDING_COMPLETED, onboardingCompleted)
            .commit()
        secureStorage.clearAllAuthData()
        _accessToken.value = null
        _currentUserId.value = null
        _isSessionValid.value = false
        _globalAiEnabled.value = false
    }

    /**
     * User is authenticated if they have active tokens OR secure cached credentials in storage.
     * When relaunching, if secureStorage.hasCachedCredentials() is true, the user is kept logged in!
     */
    fun isAuthenticated(): Boolean {
        val hasActiveToken = !getAccessToken().isNullOrBlank() && !getUserId().isNullOrBlank()
        val hasCachedCreds = secureStorage.hasCachedCredentials()
        return hasActiveToken || hasCachedCreds
    }

    fun hasSecureCredentials(): Boolean = secureStorage.hasCachedCredentials()

    fun isPermissionOnboardingCompleted(): Boolean {
        return prefs.getBoolean(Constants.KEY_PERMISSION_ONBOARDING_COMPLETED, false)
    }

    fun setPermissionOnboardingCompleted(completed: Boolean) {
        prefs.edit().putBoolean(Constants.KEY_PERMISSION_ONBOARDING_COMPLETED, completed).apply()
    }

    fun isOpenChatAiEnabled(): Boolean {
        return prefs.getBoolean(KEY_OPENCHAT_AI_ENABLED, true)
    }

    fun setOpenChatAiEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_OPENCHAT_AI_ENABLED, enabled).apply()
        _openChatAiEnabled.value = enabled
    }

    fun hasGlobalAiPreference(userId: String? = getUserId()): Boolean {
        return getUserScopedPrefs(userId).contains(KEY_GLOBAL_AI_ENABLED) ||
            prefs.contains(KEY_GLOBAL_AI_ENABLED)
    }

    fun isGlobalAiEnabled(userId: String? = getUserId()): Boolean {
        val scoped = getUserScopedPrefs(userId)
        if (scoped.contains(KEY_GLOBAL_AI_ENABLED)) {
            return scoped.getBoolean(KEY_GLOBAL_AI_ENABLED, false)
        }
        return prefs.getBoolean(KEY_GLOBAL_AI_ENABLED, false)
    }

    fun setGlobalAiEnabled(enabled: Boolean, userId: String? = getUserId()) {
        getUserScopedPrefs(userId).edit().putBoolean(KEY_GLOBAL_AI_ENABLED, enabled).apply()
        prefs.edit().putBoolean(KEY_GLOBAL_AI_ENABLED, enabled).apply()
        _globalAiEnabled.value = enabled
    }

    @Volatile
    private var isSyncingFromThemeRuntime = false

    fun syncFromThemeConfig(config: com.msi.openchat.core.theme.ThemeConfig) {
        isSyncingFromThemeRuntime = true
        try {
            _showNavLabels.value = config.home.showNavLabels
            _bubbleCornerRadiusDp.value = config.bubbles.cornerRadiusDp
            _bubbleSizeScale.value = config.bubbles.sizeScale
            _bubbleTransparencyPercent.value = config.bubbles.transparencyPercent
            _appBackgroundConfig.value = config.global.wallpaper.toAppBackgroundConfig()
        } finally {
            isSyncingFromThemeRuntime = false
        }
    }

    private fun updateThemeRuntimeIfReady(transform: (com.msi.openchat.core.theme.ThemeConfig) -> com.msi.openchat.core.theme.ThemeConfig) {
        if (isSyncingFromThemeRuntime) return
        if (com.msi.openchat.core.di.ServiceLocator.contextOrNull() != null) {
            try {
                com.msi.openchat.core.di.ServiceLocator.themeRuntime.updateConfig(transform)
            } catch (_: Exception) {}
        }
    }

    fun isShowNavLabelsEnabled(): Boolean {
        return prefs.getBoolean(KEY_SHOW_NAV_LABELS, false)
    }

    fun setShowNavLabelsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_NAV_LABELS, enabled).apply()
        _showNavLabels.value = enabled
        updateThemeRuntimeIfReady { cfg ->
            cfg.copy(home = cfg.home.copy(showNavLabels = enabled))
        }
    }

    fun getBubbleCornerRadiusDp(): Float {
        return prefs.getFloat(KEY_BUBBLE_CORNER_RADIUS_DP, DEFAULT_BUBBLE_CORNER_RADIUS_DP)
            .coerceIn(MIN_BUBBLE_CORNER_RADIUS_DP, MAX_BUBBLE_CORNER_RADIUS_DP)
    }

    fun setBubbleCornerRadiusDp(radiusDp: Float) {
        val clamped = radiusDp.coerceIn(MIN_BUBBLE_CORNER_RADIUS_DP, MAX_BUBBLE_CORNER_RADIUS_DP)
        prefs.edit().putFloat(KEY_BUBBLE_CORNER_RADIUS_DP, clamped).apply()
        _bubbleCornerRadiusDp.value = clamped
        updateThemeRuntimeIfReady { cfg ->
            cfg.copy(bubbles = cfg.bubbles.copy(cornerRadiusDp = clamped))
        }
    }

    fun getBubbleSizeScale(): Float {
        return prefs.getFloat(KEY_BUBBLE_SIZE_SCALE, DEFAULT_BUBBLE_SIZE_SCALE)
            .coerceIn(MIN_BUBBLE_SIZE_SCALE, MAX_BUBBLE_SIZE_SCALE)
    }

    fun setBubbleSizeScale(scale: Float) {
        val clamped = scale.coerceIn(MIN_BUBBLE_SIZE_SCALE, MAX_BUBBLE_SIZE_SCALE)
        prefs.edit().putFloat(KEY_BUBBLE_SIZE_SCALE, clamped).apply()
        _bubbleSizeScale.value = clamped
        updateThemeRuntimeIfReady { cfg ->
            cfg.copy(bubbles = cfg.bubbles.copy(sizeScale = clamped))
        }
    }

    fun getBubbleTransparencyPercent(): Float {
        return prefs.getFloat(KEY_BUBBLE_TRANSPARENCY_PERCENT, DEFAULT_BUBBLE_TRANSPARENCY_PERCENT)
            .coerceIn(MIN_BUBBLE_TRANSPARENCY_PERCENT, MAX_BUBBLE_TRANSPARENCY_PERCENT)
    }

    fun setBubbleTransparencyPercent(percent: Float) {
        val clamped = percent.coerceIn(MIN_BUBBLE_TRANSPARENCY_PERCENT, MAX_BUBBLE_TRANSPARENCY_PERCENT)
        prefs.edit().putFloat(KEY_BUBBLE_TRANSPARENCY_PERCENT, clamped).apply()
        _bubbleTransparencyPercent.value = clamped
        updateThemeRuntimeIfReady { cfg ->
            cfg.copy(bubbles = cfg.bubbles.copy(transparencyPercent = clamped))
        }
    }

    fun getAppBackgroundConfig(): com.msi.openchat.core.ui.AppBackgroundConfig {
        val type = prefs.getString(KEY_APP_BG_TYPE, com.msi.openchat.core.ui.AppBackgroundConfig.TYPE_DEFAULT)
            ?: com.msi.openchat.core.ui.AppBackgroundConfig.TYPE_DEFAULT
        val value = prefs.getString(KEY_APP_BG_VALUE, "").orEmpty()
        val applyToHome = prefs.getBoolean(KEY_APP_BG_APPLY_HOME, true)
        val opacityPercent = prefs.getFloat(KEY_APP_BG_OPACITY_PERCENT, DEFAULT_APP_BG_OPACITY_PERCENT)
            .coerceIn(MIN_APP_BG_OPACITY_PERCENT, MAX_APP_BG_OPACITY_PERCENT)
        return com.msi.openchat.core.ui.AppBackgroundConfig(
            type = type,
            value = value,
            applyToHome = applyToHome,
            opacityPercent = opacityPercent
        )
    }

    fun setAppBackground(type: String, value: String) {
        prefs.edit()
            .putString(KEY_APP_BG_TYPE, type)
            .putString(KEY_APP_BG_VALUE, value)
            .apply()
        val updated = getAppBackgroundConfig()
        _appBackgroundConfig.value = updated
        updateThemeRuntimeIfReady { cfg ->
            cfg.copy(
                global = cfg.global.copy(
                    wallpaper = cfg.global.wallpaper.copy(type = type, value = value)
                )
            )
        }
    }

    fun setApplyBackgroundToHome(apply: Boolean) {
        prefs.edit().putBoolean(KEY_APP_BG_APPLY_HOME, apply).apply()
        _appBackgroundConfig.value = getAppBackgroundConfig()
        updateThemeRuntimeIfReady { cfg ->
            cfg.copy(
                global = cfg.global.copy(
                    wallpaper = cfg.global.wallpaper.copy(applyToHome = apply)
                )
            )
        }
    }

    fun setAppBackgroundOpacityPercent(percent: Float) {
        val clamped = percent.coerceIn(MIN_APP_BG_OPACITY_PERCENT, MAX_APP_BG_OPACITY_PERCENT)
        prefs.edit().putFloat(KEY_APP_BG_OPACITY_PERCENT, clamped).apply()
        _appBackgroundConfig.value = getAppBackgroundConfig()
        updateThemeRuntimeIfReady { cfg ->
            cfg.copy(
                global = cfg.global.copy(
                    wallpaper = cfg.global.wallpaper.copy(opacityPercent = clamped)
                )
            )
        }
    }

    fun resetAppBackground() {
        val previous = getAppBackgroundConfig()
        prefs.edit()
            .putString(KEY_APP_BG_TYPE, com.msi.openchat.core.ui.AppBackgroundConfig.TYPE_DEFAULT)
            .putString(KEY_APP_BG_VALUE, "")
            .putFloat(KEY_APP_BG_OPACITY_PERCENT, DEFAULT_APP_BG_OPACITY_PERCENT)
            .apply()
        if (previous.type == com.msi.openchat.core.ui.AppBackgroundConfig.TYPE_IMAGE && previous.value.isNotBlank()) {
            try {
                java.io.File(previous.value.removePrefix("file://")).delete()
            } catch (_: Exception) {}
        }
        com.msi.openchat.core.ui.AppBackgroundManager.clearSavedBackgroundFiles(context, filePrefix = "app_bg_")
        _appBackgroundConfig.value = getAppBackgroundConfig()
        updateThemeRuntimeIfReady { cfg ->
            cfg.copy(
                global = cfg.global.copy(
                    wallpaper = com.msi.openchat.core.theme.WallpaperConfig(
                        applyToHome = cfg.global.wallpaper.applyToHome
                    )
                )
            )
        }
    }

    companion object {
        private const val KEY_OPENCHAT_AI_ENABLED = "openchat_ai_enabled"
        private const val KEY_GLOBAL_AI_ENABLED = "openchat_global_ai_enabled"
        private const val KEY_SHOW_NAV_LABELS = "show_nav_labels"
        private const val KEY_BUBBLE_CORNER_RADIUS_DP = "chat_bubble_corner_radius_dp"
        private const val KEY_BUBBLE_SIZE_SCALE = "chat_bubble_size_scale"
        private const val KEY_BUBBLE_TRANSPARENCY_PERCENT = "chat_bubble_transparency_percent"
        private const val KEY_APP_BG_TYPE = "openchat_app_bg_type"
        private const val KEY_APP_BG_VALUE = "openchat_app_bg_value"
        private const val KEY_APP_BG_APPLY_HOME = "openchat_app_bg_apply_home"
        private const val KEY_APP_BG_OPACITY_PERCENT = "openchat_app_bg_opacity_percent"
        const val DEFAULT_BUBBLE_CORNER_RADIUS_DP = 16f
        const val MIN_BUBBLE_CORNER_RADIUS_DP = 4f
        const val MAX_BUBBLE_CORNER_RADIUS_DP = 28f
        const val DEFAULT_BUBBLE_SIZE_SCALE = 1.0f
        const val MIN_BUBBLE_SIZE_SCALE = 0.80f
        const val MAX_BUBBLE_SIZE_SCALE = 1.35f
        const val DEFAULT_BUBBLE_TRANSPARENCY_PERCENT = 0f
        const val MIN_BUBBLE_TRANSPARENCY_PERCENT = 0f
        const val MAX_BUBBLE_TRANSPARENCY_PERCENT = 80f
        const val DEFAULT_APP_BG_OPACITY_PERCENT = 100f
        const val MIN_APP_BG_OPACITY_PERCENT = 0f
        const val MAX_APP_BG_OPACITY_PERCENT = 100f
    }
}
