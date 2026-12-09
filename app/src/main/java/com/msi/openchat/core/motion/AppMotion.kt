package com.msi.openchat.core.motion

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.annotation.AnimRes
import androidx.annotation.RawRes
import androidx.fragment.app.FragmentTransaction
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.airbnb.lottie.LottieProperty
import com.airbnb.lottie.RenderMode
import com.airbnb.lottie.model.KeyPath
import com.airbnb.lottie.value.LottieValueCallback
import com.example.R
import com.msi.openchat.core.performance.DevicePerformanceTier
import com.msi.openchat.feature.calls.AudioCallActivity
import com.msi.openchat.feature.videocall.VideoCallActivity

/**
 * Lightweight, zero-preference GPU transition and empty-state animation coordinator.
 *
 * Key performance guarantees for both flagship and <2 GHz budget devices:
 * - Zero SharedPreferences reads at runtime; fixed, crisp GPU-composited animations.
 * - System reduced-motion (`ANIMATOR_DURATION_SCALE == 0`) is cached in memory and refreshed
 *   at most once per foreground transition (never on scroll, touch, or ViewHolder bind).
 * - Zero-allocation theme crossfade (`alpha` micro-fade only; no full-window Bitmap capture).
 * - Vector animations (Lottie) are strictly limited to empty states, cached, tinted only when
 *   the accent color actually changes, and paused immediately whenever hidden or paused.
 */
object AppMotion {

    private val FAST_DECEL = DecelerateInterpolator(1.5f)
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

    /**
     * Ultra-light, zero-allocation theme polarity crossfade (`alpha 0.90 -> 1.0`, 120ms).
     * Automatically skipped on reduced-motion and low-end (<2 GHz) devices for instant response.
     */
    @JvmStatic
    fun animateThemeCrossfade(activity: Activity?) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return
        if (isSystemReducedMotion(activity) || DevicePerformanceTier.isLowEnd(activity)) return
        val content = activity.findViewById<View>(android.R.id.content) ?: return
        if (!content.isAttachedToWindow) return
        content.animate().cancel()
        content.alpha = 0.90f
        content.animate()
            .alpha(1f)
            .setDuration(120L)
            .setInterpolator(FAST_DECEL)
            .setListener(null)
            .start()
    }

    /**
     * Pure alpha visibility toggle (no translation re-rasterization).
     */
    @JvmStatic
    @JvmOverloads
    fun setVisibleAnimated(view: View?, visible: Boolean, durationMs: Long = 140L) {
        if (view == null) return
        val shouldAnimate = !isSystemReducedMotion(view.context) &&
            !DevicePerformanceTier.isLowEnd(view.context) &&
            view.isAttachedToWindow
        if (!shouldAnimate) {
            view.animate().cancel()
            view.alpha = 1f
            view.visibility = if (visible) View.VISIBLE else View.GONE
            return
        }
        if (visible) {
            if (view.visibility == View.VISIBLE && view.alpha >= 0.99f) return
            view.animate().cancel()
            view.alpha = 0f
            view.visibility = View.VISIBLE
            view.animate()
                .alpha(1f)
                .setDuration(durationMs)
                .setInterpolator(FAST_DECEL)
                .setListener(null)
                .start()
        } else {
            if (view.visibility != View.VISIBLE) return
            view.animate().cancel()
            view.animate()
                .alpha(0f)
                .setDuration((durationMs * 0.8f).toLong().coerceAtLeast(80L))
                .setInterpolator(FAST_DECEL)
                .setListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        view.visibility = View.GONE
                        view.alpha = 1f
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
            .setDuration(160L)
            .setInterpolator(FAST_DECEL)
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
            .setDuration(130L)
            .setInterpolator(FAST_DECEL)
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
     * Strict lifecycle-aware empty-state vector animation binder.
     *
     * - When [visible] is `false`, immediately pauses/cancels the choreographer loop so zero CPU
     *   or GPU ticks occur while content is displayed.
     * - When system reduced-motion is active, cleanly falls back to [fallbackView].
     * - Caches parsed composition and skips redundant `setAnimation` / `PorterDuffColorFilter`
     *   allocations across repeated theme emissions.
     */
    @JvmStatic
    @JvmOverloads
    fun bindEmptyStateLottie(
        lottieView: LottieAnimationView?,
        fallbackView: View? = null,
        @RawRes rawRes: Int,
        visible: Boolean,
        accentColor: Int? = null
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
                lottieView.setRenderMode(RenderMode.AUTOMATIC)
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
            if (!lottieView.isAnimating) {
                lottieView.playAnimation()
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
}
