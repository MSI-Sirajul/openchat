package com.msi.openchat.core.motion

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Local SharedPreferences-backed repository for OpenChat's Animation & Motion preferences.
 * Respects system animator duration scale gracefully when deciding runtime animation enablement.
 */
object MotionPreferences {

    private const val PREFS_NAME = "openchat_motion_prefs"
    private const val KEY_MASTER = "motion_master_enabled"
    private const val KEY_TRANSITION_PRESET = "motion_transition_preset"
    private const val KEY_THEME_STYLE = "motion_theme_transition_style"
    private const val KEY_SPEED = "motion_speed"
    private const val KEY_LAYOUT = "motion_layout_enabled"
    private const val KEY_PRESS = "motion_press_feedback_enabled"
    private const val KEY_LOTTIE = "motion_lottie_enabled"
    private const val KEY_LIST_STAGGER = "motion_list_stagger_enabled"

    @Volatile
    private var appContext: Context? = null

    private val _config = MutableStateFlow(MotionConfig())
    val configFlow: StateFlow<MotionConfig> = _config.asStateFlow()

    @JvmStatic
    fun initialize(context: Context) {
        val app = context.applicationContext ?: context
        if (appContext == null) {
            appContext = app
        }
        _config.value = readFromPrefs(prefs(app))
    }

    @JvmStatic
    fun getConfig(context: Context? = appContext): MotionConfig {
        val ctx = context?.applicationContext ?: appContext ?: return _config.value
        if (appContext == null) {
            appContext = ctx
            val loaded = readFromPrefs(prefs(ctx))
            _config.value = loaded
            return loaded
        }
        return _config.value
    }

    @JvmStatic
    fun update(context: Context, transform: (MotionConfig) -> MotionConfig): MotionConfig {
        val ctx = context.applicationContext ?: context
        appContext = ctx
        val updated = transform(readFromPrefs(prefs(ctx)))
        writeToPrefs(prefs(ctx), updated)
        _config.value = updated
        return updated
    }

    @JvmStatic
    fun resetToDefaults(context: Context): MotionConfig {
        val ctx = context.applicationContext ?: context
        appContext = ctx
        val defaults = MotionConfig()
        writeToPrefs(prefs(ctx), defaults)
        _config.value = defaults
        return defaults
    }

    /**
     * Checks whether the Android system has disabled all animator durations via Accessibility
     * or Developer Options (`animator_duration_scale == 0f`).
     */
    @JvmStatic
    fun isSystemReducedMotion(context: Context?): Boolean {
        val ctx = context ?: appContext ?: return false
        return try {
            val scale = Settings.Global.getFloat(
                ctx.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            scale <= 0f
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun buildSettingsSummary(context: Context): String {
        val cfg = getConfig(context)
        if (!cfg.masterEnabled || cfg.transitionPreset == TransitionPreset.REDUCED) {
            return "Reduced motion • Instant transitions"
        }
        return "${cfg.transitionPreset.displayName} • ${cfg.themeTransitionStyle.displayName}"
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun readFromPrefs(sp: SharedPreferences): MotionConfig {
        return MotionConfig(
            masterEnabled = sp.getBoolean(KEY_MASTER, true),
            transitionPreset = TransitionPreset.fromKey(sp.getString(KEY_TRANSITION_PRESET, null)),
            themeTransitionStyle = ThemeTransitionStyle.fromKey(sp.getString(KEY_THEME_STYLE, null)),
            speed = MotionSpeed.fromKey(sp.getString(KEY_SPEED, null)),
            layoutAnimationsEnabled = sp.getBoolean(KEY_LAYOUT, true),
            pressFeedbackEnabled = sp.getBoolean(KEY_PRESS, true),
            lottieEnabled = sp.getBoolean(KEY_LOTTIE, true),
            listStaggerEnabled = sp.getBoolean(KEY_LIST_STAGGER, true)
        )
    }

    private fun writeToPrefs(sp: SharedPreferences, cfg: MotionConfig) {
        sp.edit()
            .putBoolean(KEY_MASTER, cfg.masterEnabled)
            .putString(KEY_TRANSITION_PRESET, cfg.transitionPreset.key)
            .putString(KEY_THEME_STYLE, cfg.themeTransitionStyle.key)
            .putString(KEY_SPEED, cfg.speed.key)
            .putBoolean(KEY_LAYOUT, cfg.layoutAnimationsEnabled)
            .putBoolean(KEY_PRESS, cfg.pressFeedbackEnabled)
            .putBoolean(KEY_LOTTIE, cfg.lottieEnabled)
            .putBoolean(KEY_LIST_STAGGER, cfg.listStaggerEnabled)
            .apply()
    }
}
