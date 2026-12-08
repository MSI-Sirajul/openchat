package com.msi.openchat.core.motion

/**
 * Immutable snapshot of user-configurable animation & motion settings in OpenChat.
 * All preferences are persisted locally via SharedPreferences through [MotionPreferences].
 */
data class MotionConfig(
    val masterEnabled: Boolean = true,
    val transitionPreset: TransitionPreset = TransitionPreset.SHARED_AXIS,
    val themeTransitionStyle: ThemeTransitionStyle = ThemeTransitionStyle.CIRCULAR_REVEAL,
    val speed: MotionSpeed = MotionSpeed.NORMAL,
    val layoutAnimationsEnabled: Boolean = true,
    val pressFeedbackEnabled: Boolean = true,
    val lottieEnabled: Boolean = true,
    val listStaggerEnabled: Boolean = true
) {
    /** Effective animation state taking both user toggle and preset into account. */
    val isMotionActive: Boolean
        get() = masterEnabled && transitionPreset != TransitionPreset.REDUCED

    /** Scales an animation duration in ms according to the selected [MotionSpeed]. */
    fun scaleDuration(baseMs: Long): Long {
        if (!masterEnabled) return 0L
        return (baseMs * speed.durationMultiplier).toLong().coerceAtLeast(60L)
    }
}

enum class TransitionPreset(
    val key: String,
    val displayName: String,
    val shortSummary: String
) {
    SHARED_AXIS(
        key = "shared_axis",
        displayName = "Smooth Slide",
        shortSummary = "Material 3 shared-axis slide with subtle scale & parallax"
    ),
    DEPTH_ZOOM(
        key = "depth_zoom",
        displayName = "Depth Zoom",
        shortSummary = "Elevated Z-axis zoom with crisp opacity layering"
    ),
    ELEGANT_RISE(
        key = "elegant_rise",
        displayName = "Elegant Rise",
        shortSummary = "Graceful vertical lift on open and soft descent on close"
    ),
    CRISP_FADE(
        key = "crisp_fade",
        displayName = "Crisp Fade",
        shortSummary = "Minimal, distraction-free optical crossfade"
    ),
    REDUCED(
        key = "reduced",
        displayName = "Reduced Motion",
        shortSummary = "Instant transitions for maximum speed & comfort"
    );

    companion object {
        @JvmStatic
        fun fromKey(key: String?): TransitionPreset =
            entries.firstOrNull { it.key == key } ?: SHARED_AXIS
    }
}

enum class ThemeTransitionStyle(
    val key: String,
    val displayName: String,
    val shortSummary: String
) {
    CIRCULAR_REVEAL(
        key = "circular_reveal",
        displayName = "Circular Reveal",
        shortSummary = "Glowing radial sweep expanding from the tapped mode button"
    ),
    WAVE_RIPPLE(
        key = "wave_ripple",
        displayName = "Wave Ripple",
        shortSummary = "Dual-ring wave sweep with gentle lens bloom"
    ),
    CROSSFADE(
        key = "crossfade",
        displayName = "Smooth Crossfade",
        shortSummary = "Seamless full-window blend between Light, Dark, and AMOLED"
    ),
    INSTANT(
        key = "instant",
        displayName = "Instant",
        shortSummary = "Switch theme colors immediately with no overlay animation"
    );

    companion object {
        @JvmStatic
        fun fromKey(key: String?): ThemeTransitionStyle =
            entries.firstOrNull { it.key == key } ?: CIRCULAR_REVEAL
    }
}

enum class MotionSpeed(
    val key: String,
    val label: String,
    /** Multiplied against duration (smaller = faster). */
    val durationMultiplier: Float,
    /** Passed to LottieAnimationView.speed (larger = faster). */
    val lottieSpeed: Float
) {
    FAST(
        key = "fast",
        label = "0.75× Fast",
        durationMultiplier = 0.75f,
        lottieSpeed = 1.3f
    ),
    NORMAL(
        key = "normal",
        label = "1.0× Normal",
        durationMultiplier = 1.0f,
        lottieSpeed = 1.0f
    ),
    RELAXED(
        key = "relaxed",
        label = "1.25× Relaxed",
        durationMultiplier = 1.25f,
        lottieSpeed = 0.8f
    );

    companion object {
        @JvmStatic
        fun fromKey(key: String?): MotionSpeed =
            entries.firstOrNull { it.key == key } ?: NORMAL
    }
}
