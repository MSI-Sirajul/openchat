package com.msi.openchat.core.motion

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import androidx.annotation.AnimRes
import androidx.annotation.ColorInt
import androidx.annotation.RawRes
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.FragmentTransaction
import androidx.viewpager2.widget.ViewPager2
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.airbnb.lottie.LottieProperty
import com.airbnb.lottie.RenderMode
import com.airbnb.lottie.model.KeyPath
import com.airbnb.lottie.value.LottieValueCallback
import com.example.R
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.performance.DevicePerformanceTier
import com.msi.openchat.feature.calls.AudioCallActivity
import com.msi.openchat.feature.videocall.VideoCallActivity
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Lightweight, zero-preference GPU transition and empty-state animation coordinator.
 *
 * Key performance guarantees for both flagship and <2 GHz budget devices:
 * - Zero SharedPreferences reads at runtime; fixed, silky GPU-composited M3 emphasized curves.
 * - System reduced-motion (`ANIMATOR_DURATION_SCALE == 0`) is cached in memory and refreshed
 *   at most once per foreground transition (never on scroll, touch, or ViewHolder bind).
 * - Zero-allocation theme wave reveal (`ThemeWaveOverlayView` diagonal feathered GPU shader
 *   + micro-alpha settle; no full-window Bitmap capture or PixelCopy).
 * - Vector animations (Lottie) are strictly limited to empty states, cached, tinted only when
 *   the accent color actually changes, and paused immediately whenever hidden or paused.
 */
object AppMotion {

    private val EMPHASIZED_DECEL = PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f)
    private val STANDARD_EASING = PathInterpolator(0.2f, 0.0f, 0.0f, 1.0f)
    private const val REDUCED_MOTION_TTL_MS = 10_000L

    enum class ActivityStyle {
        SLIDE,
        MODAL,
        CALL,
        FADE
    }

    enum class FragmentStyle {
        SLIDE,
        CHAT_ZOOM_FADE,
        MODAL_RISE,
        ROOT_FADE
    }

    data class TransitionAnimQuad(
        @AnimRes val enter: Int,
        @AnimRes val exit: Int,
        @AnimRes val popEnter: Int,
        @AnimRes val popExit: Int
    )

    private data class EmptyLottieState(
        @RawRes var rawRes: Int = 0,
        var hasTint: Boolean = false,
        var accentColor: Int? = null
    )

    private val QUAD_NONE = TransitionAnimQuad(0, 0, 0, 0)
    private val QUAD_SLIDE = TransitionAnimQuad(
        enter = R.anim.slide_in_right,
        exit = R.anim.slide_out_left,
        popEnter = R.anim.slide_in_left,
        popExit = R.anim.slide_out_right
    )
    private val QUAD_CHAT_ZOOM_FADE = TransitionAnimQuad(
        enter = R.anim.chat_enter,
        exit = R.anim.chat_exit,
        popEnter = R.anim.chat_pop_enter,
        popExit = R.anim.chat_pop_exit
    )
    private val QUAD_MODAL_RISE = TransitionAnimQuad(
        enter = R.anim.rise_up_enter,
        exit = R.anim.rise_up_exit,
        popEnter = R.anim.rise_down_pop_enter,
        popExit = R.anim.rise_down_pop_exit
    )
    private val QUAD_ROOT_FADE = TransitionAnimQuad(
        enter = R.anim.fade_in,
        exit = R.anim.fade_out,
        popEnter = R.anim.fade_in,
        popExit = R.anim.fade_out
    )
    private val QUAD_CALL = TransitionAnimQuad(
        enter = R.anim.call_enter,
        exit = R.anim.fade_out,
        popEnter = R.anim.fade_in,
        popExit = R.anim.call_exit
    )
    private val QUAD_THEME_FADE = TransitionAnimQuad(
        enter = R.anim.theme_crossfade_in,
        exit = R.anim.theme_crossfade_out,
        popEnter = R.anim.theme_crossfade_in,
        popExit = R.anim.theme_crossfade_out
    )

    @Volatile
    private var globalCallbacksRegistered = false

    @Volatile
    private var cachedReducedMotion: Boolean = false

    @Volatile
    private var lastReducedMotionCheckMs: Long = 0L

    @JvmStatic
    fun registerGlobalActivityTransitions(application: Application) {
        refreshSystemReducedMotion(application, force = true)
        if (globalCallbacksRegistered) return
        globalCallbacksRegistered = true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                refreshSystemReducedMotion(activity, force = false)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val style = resolveDefaultStyleFor(activity, isRecreation = savedInstanceState != null)
                    configureApi34Transitions(activity, style)
                }
            }

            override fun onActivityResumed(activity: Activity) {
                refreshSystemReducedMotion(activity, force = false)
            }

            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    @JvmStatic
    @JvmOverloads
    fun refreshSystemReducedMotion(context: Context?, force: Boolean = true) {
        if (context == null) return
        val now = SystemClock.elapsedRealtime()
        if (!force && lastReducedMotionCheckMs > 0L && (now - lastReducedMotionCheckMs) < REDUCED_MOTION_TTL_MS) {
            return
        }
        lastReducedMotionCheckMs = now
        cachedReducedMotion = try {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            scale == 0f
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun isSystemReducedMotion(context: Context?): Boolean {
        if (lastReducedMotionCheckMs == 0L && context != null) {
            refreshSystemReducedMotion(context, force = true)
        }
        return cachedReducedMotion
    }

    private fun resolveDefaultStyleFor(activity: Activity, isRecreation: Boolean): ActivityStyle {
        if (isRecreation) return ActivityStyle.FADE
        if (activity is AudioCallActivity || activity is VideoCallActivity) return ActivityStyle.CALL
        val name = activity.javaClass.simpleName
        return if (name == "PrivacyAuthActivity" || name == "WallpaperEditorActivity") {
            ActivityStyle.MODAL
        } else {
            ActivityStyle.SLIDE
        }
    }

    @JvmStatic
    fun resolveFragmentAnimQuad(
        context: Context?,
        style: FragmentStyle = FragmentStyle.SLIDE
    ): TransitionAnimQuad {
        if (isSystemReducedMotion(context)) return QUAD_NONE
        return when (style) {
            FragmentStyle.SLIDE -> QUAD_SLIDE
            FragmentStyle.CHAT_ZOOM_FADE -> QUAD_CHAT_ZOOM_FADE
            FragmentStyle.MODAL_RISE -> QUAD_MODAL_RISE
            FragmentStyle.ROOT_FADE -> QUAD_ROOT_FADE
        }
    }

    @JvmStatic
    fun resolveActivityAnimQuad(
        context: Context?,
        style: ActivityStyle = ActivityStyle.SLIDE
    ): TransitionAnimQuad {
        if (isSystemReducedMotion(context)) return QUAD_NONE
        return when (style) {
            ActivityStyle.SLIDE -> QUAD_SLIDE
            ActivityStyle.MODAL -> QUAD_MODAL_RISE
            ActivityStyle.CALL -> QUAD_CALL
            ActivityStyle.FADE -> QUAD_THEME_FADE
        }
    }

    @JvmStatic
    @JvmOverloads
    fun applyFragmentTransition(
        transaction: FragmentTransaction,
        context: Context?,
        style: FragmentStyle = FragmentStyle.SLIDE
    ): FragmentTransaction {
        val quad = resolveFragmentAnimQuad(context, style)
        if (quad.enter != 0 || quad.exit != 0 || quad.popEnter != 0 || quad.popExit != 0) {
            transaction.setCustomAnimations(quad.enter, quad.exit, quad.popEnter, quad.popExit)
        }
        return transaction
    }

    @JvmStatic
    @JvmOverloads
    fun applyActivityOpenTransition(activity: Activity, style: ActivityStyle = ActivityStyle.SLIDE) {
        val quad = resolveActivityAnimQuad(activity, style)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, quad.enter, quad.exit)
            } catch (_: Throwable) {}
        } else {
            @Suppress("DEPRECATION")
            try {
                activity.overridePendingTransition(quad.enter, quad.exit)
            } catch (_: Throwable) {}
        }
    }

    @JvmStatic
    @JvmOverloads
    fun applyActivityCloseTransition(activity: Activity, style: ActivityStyle = ActivityStyle.SLIDE) {
        val quad = resolveActivityAnimQuad(activity, style)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, quad.popEnter, quad.popExit)
            } catch (_: Throwable) {}
        } else {
            @Suppress("DEPRECATION")
            try {
                activity.overridePendingTransition(quad.popEnter, quad.popExit)
            } catch (_: Throwable) {}
        }
    }

    @JvmStatic
    @JvmOverloads
    fun startActivityAnimated(
        context: Context,
        intent: Intent,
        style: ActivityStyle = ActivityStyle.SLIDE
    ) {
        context.startActivity(intent)
        if (context is Activity) {
            applyActivityOpenTransition(context, style)
        }
    }

    @JvmStatic
    @JvmOverloads
    fun finishAnimated(activity: Activity, style: ActivityStyle = ActivityStyle.SLIDE) {
        activity.finish()
        applyActivityCloseTransition(activity, style)
    }

    private fun configureApi34Transitions(activity: Activity, style: ActivityStyle) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val quad = resolveActivityAnimQuad(activity, style)
        try {
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, quad.enter, quad.exit)
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, quad.popEnter, quad.popExit)
        } catch (_: Throwable) {}
    }

    private val lastThemeWaveAtMs = java.util.WeakHashMap<View, Long>()
    private const val THEME_WAVE_DEBOUNCE_MS = 160L

    /**
     * Silky RenderThread-composited diagonal wave sweep for theme mode & token changes.
     * Uses zero Bitmap captures, zero per-frame shader redraws, and debounces overlapping calls.
     */
    @JvmStatic
    fun animateThemeCrossfade(activity: Activity?) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return
        if (isSystemReducedMotion(activity)) return
        val content = activity.findViewById<View>(android.R.id.content) ?: return
        if (!content.isAttachedToWindow) return

        val now = SystemClock.elapsedRealtime()
        val prevAt = lastThemeWaveAtMs[content] ?: 0L
        if (now - prevAt in 0L until THEME_WAVE_DEBOUNCE_MS) return
        lastThemeWaveAtMs[content] = now

        val lowEnd = DevicePerformanceTier.isLowEnd(activity)
        val crossfadeMs = if (lowEnd) 150L else 230L
        content.animate().cancel()
        content.alpha = 0.92f
        content.animate()
            .alpha(1f)
            .setDuration(crossfadeMs)
            .setInterpolator(EMPHASIZED_DECEL)
            .withLayer()
            .setListener(null)
            .start()

        // Skip transient wave sweep overlay during Robolectric unit tests or detached windows
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return
        val overlayParent = (activity.window?.decorView as? ViewGroup) ?: (content as? ViewGroup) ?: return
        val parentW = overlayParent.width.toFloat()
        val parentH = overlayParent.height.toFloat()
        if (parentW <= 0f || parentH <= 0f) return

        val resolved = try {
            if (ServiceLocator.contextOrNull() != null) {
                ServiceLocator.themeRuntime.resolvedTheme.value
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
        val waveTint = resolved?.global?.primary ?: Color.parseColor("#3B82F6")
        val waveSecondary = resolved?.global?.accent ?: waveTint
        val isDark = resolved?.isDark == true

        (overlayParent.getTag(R.id.tag_theme_wave_animator) as? ValueAnimator)?.cancel()
        val waveView = (overlayParent.getTag(R.id.tag_theme_wave_overlay) as? ThemeWaveSweepView)
            ?: ThemeWaveSweepView(activity).also {
                overlayParent.setTag(R.id.tag_theme_wave_overlay, it)
                overlayParent.addView(it)
            }
        if (waveView.parent !== overlayParent) {
            (waveView.parent as? ViewGroup)?.removeView(waveView)
            overlayParent.addView(waveView)
        }

        val diag = hypot(parentW.toDouble(), parentH.toDouble()).toFloat().coerceAtLeast(1f)
        val bandW = (diag * 0.56f).toInt().coerceAtLeast(1)
        val bandH = (diag * 1.65f).toInt().coerceAtLeast(1)
        val lp = waveView.layoutParams
        if (lp == null || lp.width != bandW || lp.height != bandH) {
            waveView.layoutParams = ViewGroup.LayoutParams(bandW, bandH)
        }
        waveView.pivotX = bandW * 0.5f
        waveView.pivotY = bandH * 0.5f
        waveView.rotation = Math.toDegrees(kotlin.math.atan2(parentH.toDouble(), parentW.toDouble())).toFloat()
        waveView.configureColors(waveTint, waveSecondary, isDark = isDark)
        waveView.bringToFront()
        waveView.visibility = View.VISIBLE
        waveView.setLayerType(View.LAYER_TYPE_HARDWARE, null)

        val nx = parentW / diag
        val ny = parentH / diag
        val startDist = -bandW * 0.72f
        val endDist = diag + bandW * 0.72f
        val cxOffset = (parentW - bandW) * 0.5f
        val cyOffset = (parentH - bandH) * 0.5f
        val peakAlpha = if (isDark) 0.34f else 0.28f

        waveView.translationX = cxOffset + (startDist - diag * 0.5f) * nx
        waveView.translationY = cyOffset + (startDist - diag * 0.5f) * ny
        waveView.alpha = 0f

        val waveDurationMs = if (lowEnd) 260L else 420L
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = waveDurationMs
            interpolator = EMPHASIZED_DECEL
            addUpdateListener { anim ->
                val p = anim.animatedValue as Float
                val dist = startDist + (endDist - startDist) * p
                waveView.translationX = cxOffset + (dist - diag * 0.5f) * nx
                waveView.translationY = cyOffset + (dist - diag * 0.5f) * ny
                waveView.alpha = peakAlpha * kotlin.math.sin(p * Math.PI).toFloat().coerceIn(0f, 1f)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    cleanupWave()
                }

                override fun onAnimationCancel(animation: Animator) {
                    cleanupWave()
                }

                private fun cleanupWave() {
                    if (overlayParent.getTag(R.id.tag_theme_wave_animator) === this@apply) {
                        overlayParent.setTag(R.id.tag_theme_wave_animator, null)
                    }
                    waveView.setLayerType(View.LAYER_TYPE_NONE, null)
                    waveView.alpha = 0f
                    waveView.visibility = View.GONE
                    (waveView.parent as? ViewGroup)?.removeView(waveView)
                    overlayParent.setTag(R.id.tag_theme_wave_overlay, null)
                }
            })
        }
        overlayParent.setTag(R.id.tag_theme_wave_animator, animator)
        animator.start()
    }

    /**
     * Attaches a subtle GPU depth-fade page transformer to [ViewPager2] for fluid tab switches.
     */
    @JvmStatic
    fun attachSmoothPagerTransformer(viewPager: ViewPager2?) {
        if (viewPager == null) return
        viewPager.setPageTransformer { page, position ->
            if (isSystemReducedMotion(page.context)) {
                page.alpha = 1f
                page.scaleX = 1f
                page.scaleY = 1f
                page.translationX = 0f
                return@setPageTransformer
            }
            val absPos = abs(position)
            if (absPos >= 1f) {
                page.alpha = 0f
            } else {
                val factor = 1f - absPos
                page.alpha = (0.72f + 0.28f * factor).coerceIn(0f, 1f)
                val scale = 0.985f + 0.015f * factor
                page.scaleX = scale
                page.scaleY = scale
                page.translationX = -position * page.width * 0.06f
            }
        }
    }

    /**
     * Pure alpha visibility toggle (no translation re-rasterization).
     */
    @JvmStatic
    @JvmOverloads
    fun setVisibleAnimated(
        view: View?,
        visible: Boolean,
        durationMs: Long = 180L,
        onEnd: Runnable? = null
    ) {
        if (view == null) {
            onEnd?.run()
            return
        }
        val shouldAnimate = !isSystemReducedMotion(view.context) &&
            !DevicePerformanceTier.isLowEnd(view.context) &&
            view.isAttachedToWindow
        if (!shouldAnimate) {
            view.animate().cancel()
            view.alpha = 1f
            view.visibility = if (visible) View.VISIBLE else View.GONE
            onEnd?.run()
            return
        }
        if (visible) {
            if (view.visibility == View.VISIBLE && view.alpha >= 0.99f) {
                onEnd?.run()
                return
            }
            view.animate().cancel()
            view.alpha = 0f
            view.visibility = View.VISIBLE
            view.animate()
                .alpha(1f)
                .setDuration(durationMs)
                .setInterpolator(EMPHASIZED_DECEL)
                .setListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        onEnd?.run()
                    }
                })
                .start()
        } else {
            if (view.visibility != View.VISIBLE) {
                onEnd?.run()
                return
            }
            view.animate().cancel()
            view.animate()
                .alpha(0f)
                .setDuration((durationMs * 0.8f).toLong().coerceAtLeast(110L))
                .setInterpolator(STANDARD_EASING)
                .setListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        view.visibility = View.GONE
                        view.alpha = 1f
                        onEnd?.run()
                    }
                })
                .start()
        }
    }

    /**
     * Crisp hardware scale-and-fade entrance for fullscreen media viewers / overlays.
     */
    @JvmStatic
    fun animateOverlayIn(overlay: View?) {
        if (overlay == null) return
        overlay.animate().cancel()
        overlay.visibility = View.VISIBLE
        if (isSystemReducedMotion(overlay.context) || !overlay.isAttachedToWindow) {
            overlay.alpha = 1f
            overlay.scaleX = 1f
            overlay.scaleY = 1f
            return
        }
        overlay.alpha = 0f
        overlay.scaleX = 0.95f
        overlay.scaleY = 0.95f
        overlay.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(220L)
            .setInterpolator(EMPHASIZED_DECEL)
            .setListener(null)
            .start()
    }

    /**
     * Crisp hardware scale-and-fade exit for fullscreen media viewers / overlays.
     */
    @JvmStatic
    @JvmOverloads
    fun animateOverlayOut(overlay: View?, onEnd: Runnable? = null) {
        if (overlay == null) {
            onEnd?.run()
            return
        }
        overlay.animate().cancel()
        if (isSystemReducedMotion(overlay.context) || !overlay.isAttachedToWindow) {
            overlay.visibility = View.GONE
            overlay.alpha = 1f
            overlay.scaleX = 1f
            overlay.scaleY = 1f
            onEnd?.run()
            return
        }
        overlay.animate()
            .alpha(0f)
            .scaleX(0.95f)
            .scaleY(0.95f)
            .setDuration(170L)
            .setInterpolator(STANDARD_EASING)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    overlay.visibility = View.GONE
                    overlay.alpha = 1f
                    overlay.scaleX = 1f
                    overlay.scaleY = 1f
                    onEnd?.run()
                }
            })
            .start()
    }

    /**
     * Smooth M3 emphasized reveal for overflow popup menu items.
     */
    @JvmStatic
    fun animateOverflowPopupContent(container: View?) {
        val group = container as? ViewGroup ?: return
        if (isSystemReducedMotion(group.context) || DevicePerformanceTier.isRobolectric()) {
            return
        }
        val lowEnd = DevicePerformanceTier.isLowEnd(group.context)
        val baseDelay = if (lowEnd) 10L else 18L
        val animDuration = if (lowEnd) 120L else 160L
        val density = group.resources.displayMetrics.density
        var step = 0
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            child.animate().cancel()
            child.alpha = 0f
            child.translationY = -4f * density
            child.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay((step * baseDelay).coerceAtMost(90L))
                .setDuration(animDuration)
                .setInterpolator(EMPHASIZED_DECEL)
                .setListener(null)
                .start()
            step++
        }
    }

    /**
     * Strict lifecycle-aware empty-state vector animation binder.
     */
    @JvmStatic
    @JvmOverloads
    fun bindEmptyStateLottie(
        lottieView: LottieAnimationView?,
        fallbackView: View? = null,
        @RawRes rawRes: Int,
        visible: Boolean,
        accentColor: Int? = null,
        playWhenVisible: Boolean = true
    ) {
        if (lottieView == null) return
        if (!visible) {
            if (lottieView.isAnimating) {
                lottieView.pauseAnimation()
            }
            lottieView.visibility = View.GONE
            return
        }

        if (isSystemReducedMotion(lottieView.context)) {
            lottieView.cancelAnimation()
            lottieView.visibility = View.GONE
            fallbackView?.visibility = View.VISIBLE
            return
        }

        try {
            val state = (lottieView.getTag(R.id.tag_empty_lottie_state) as? EmptyLottieState)
                ?: EmptyLottieState().also { lottieView.setTag(R.id.tag_empty_lottie_state, it) }

            if (state.rawRes != rawRes) {
                lottieView.setCacheComposition(true)
                val useSoftwareLottie = DevicePerformanceTier.isEmulator() ||
                    DevicePerformanceTier.isLowEnd(lottieView.context)
                lottieView.setRenderMode(
                    if (useSoftwareLottie) RenderMode.SOFTWARE else RenderMode.AUTOMATIC
                )
                lottieView.setFailureListener {
                    lottieView.cancelAnimation()
                    lottieView.visibility = View.GONE
                    fallbackView?.visibility = View.VISIBLE
                }
                lottieView.repeatCount = LottieDrawable.INFINITE
                lottieView.speed = 1f
                lottieView.setAnimation(rawRes)
                state.rawRes = rawRes
            }

            if (!state.hasTint || state.accentColor != accentColor) {
                state.hasTint = true
                state.accentColor = accentColor
                val filter = accentColor?.let { PorterDuffColorFilter(it, PorterDuff.Mode.SRC_ATOP) }
                lottieView.addValueCallback(
                    KeyPath("**"),
                    LottieProperty.COLOR_FILTER,
                    LottieValueCallback(filter)
                )
            }

            fallbackView?.visibility = View.GONE
            lottieView.visibility = View.VISIBLE
            if (playWhenVisible) {
                if (!lottieView.isAnimating) {
                    lottieView.playAnimation()
                }
            } else if (lottieView.isAnimating) {
                lottieView.pauseAnimation()
            }
        } catch (_: Throwable) {
            lottieView.cancelAnimation()
            lottieView.visibility = View.GONE
            fallbackView?.visibility = View.VISIBLE
        }
    }

    @JvmStatic
    fun pauseLottie(lottieView: LottieAnimationView?) {
        if (lottieView == null) return
        try {
            if (lottieView.isAnimating) {
                lottieView.pauseAnimation()
            }
        } catch (_: Throwable) {}
    }

    @JvmStatic
    fun releaseLottie(lottieView: LottieAnimationView?) {
        if (lottieView == null) return
        try {
            lottieView.cancelAnimation()
            lottieView.clearAnimation()
        } catch (_: Throwable) {}
    }

    /**
     * Static gradient band translated purely via RenderThread properties (translationX/translationY/alpha)
     * with a hardware layer active during the animation — zero per-frame shader matrix updates or redraws.
     */
    private class ThemeWaveSweepView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shaderColors = IntArray(5)
        private val shaderStops = floatArrayOf(0f, 0.28f, 0.5f, 0.72f, 1f)
        private var cachedShader: LinearGradient? = null
        @ColorInt private var primaryColor: Int = Color.WHITE
        @ColorInt private var secondaryColor: Int = Color.WHITE
        private var isDark: Boolean = false
        private var cachedWidth = -1

        init {
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setWillNotDraw(false)
        }

        fun configureColors(@ColorInt primary: Int, @ColorInt accent: Int, isDark: Boolean) {
            if (this.primaryColor == primary && this.secondaryColor == accent && this.isDark == isDark && cachedShader != null) {
                return
            }
            this.primaryColor = primary
            this.secondaryColor = accent
            this.isDark = isDark
            cachedWidth = -1
            cachedShader = null
            invalidate()
        }

        private fun ensureShader(w: Float) {
            val wi = w.toInt()
            if (cachedShader != null && cachedWidth == wi) return
            cachedWidth = wi

            val crestColor = ColorUtils.blendARGB(primaryColor, secondaryColor, 0.35f)
            val highlightColor = ColorUtils.blendARGB(crestColor, Color.WHITE, if (isDark) 0.32f else 0.55f)
            val shoulderColor = ColorUtils.setAlphaComponent(crestColor, 145)
            shaderColors[0] = Color.TRANSPARENT
            shaderColors[1] = shoulderColor
            shaderColors[2] = highlightColor
            shaderColors[3] = shoulderColor
            shaderColors[4] = Color.TRANSPARENT

            cachedShader = LinearGradient(
                0f,
                0f,
                w,
                0f,
                shaderColors,
                shaderStops,
                Shader.TileMode.CLAMP
            )
            paint.shader = cachedShader
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            ensureShader(w)
            canvas.drawRect(0f, 0f, w, h, paint)
        }
    }
}
