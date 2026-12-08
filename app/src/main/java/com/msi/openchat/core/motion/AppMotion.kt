package com.msi.openchat.core.motion

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.os.Build
import android.os.Bundle
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import androidx.annotation.AnimRes
import androidx.annotation.RawRes
import androidx.fragment.app.FragmentTransaction
import androidx.viewpager2.widget.ViewPager2
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.airbnb.lottie.LottieProperty
import com.airbnb.lottie.RenderMode
import com.airbnb.lottie.model.KeyPath
import com.airbnb.lottie.value.LottieValueCallback
import com.example.R
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.msi.openchat.feature.calls.AudioCallActivity
import com.msi.openchat.feature.videocall.VideoCallActivity
import kotlin.math.abs

/**
 * Unified, high-performance Motion & Transition coordinator for OpenChat.
 *
 * Provides Java & Kotlin friendly `@JvmStatic` APIs covering:
 * - Activity opening & closing transitions (API 34+ `overrideActivityTransition` & legacy fallback)
 * - Global `ActivityLifecycleCallbacks` auto-registration so even `ActivityResultLauncher` & back gestures animate
 * - Fragment transitions mapped directly to the active [TransitionPreset]
 * - Layout change transitions (`AutoTransition` with Material 3 emphasized decelerate curve)
 * - Tactile spring press micro-interactions on buttons & cards (preserving Material ripple & clickability)
 * - Staggered card entrance & newly-arrived message bubble pop-in
 * - Fullscreen overlay open/close animations & bottom navigation active icon pop
 * - Safe, theme-adaptive `LottieAnimationView` setup with Robolectric & reduced-motion guards
 */
object AppMotion {

    private val EMPHASIZED_DECEL = PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f)
    private val STANDARD_DECEL = PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)
    private val SPRING_OUT = OvershootInterpolator(1.35f)

    enum class ActivityStyle {
        DEFAULT,
        MODAL,
        CALL,
        CROSSFADE
    }

    data class TransitionAnimQuad(
        @AnimRes val enter: Int,
        @AnimRes val exit: Int,
        @AnimRes val popEnter: Int,
        @AnimRes val popExit: Int
    )

    @Volatile
    private var globalCallbacksRegistered = false

    /**
     * Registers global `ActivityLifecycleCallbacks` so every Activity launched anywhere in
     * OpenChat inherits smooth opening & closing animations (honoring API 34+ predictive back
     * `overrideActivityTransition` and user [MotionConfig]).
     */
    @JvmStatic
    fun registerGlobalActivityTransitions(application: Application) {
        MotionPreferences.initialize(application)
        if (globalCallbacksRegistered) return
        globalCallbacksRegistered = true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val style = resolveDefaultStyleFor(activity, isRecreation = savedInstanceState != null)
                    configureApi34Transitions(activity, style)
                }
            }

            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    private fun resolveDefaultStyleFor(activity: Activity, isRecreation: Boolean): ActivityStyle {
        if (isRecreation) return ActivityStyle.CROSSFADE
        if (activity is AudioCallActivity || activity is VideoCallActivity) return ActivityStyle.CALL
        val name = activity.javaClass.simpleName
        return if (name == "PrivacyAuthActivity" || name == "WallpaperEditorActivity") {
            ActivityStyle.MODAL
        } else {
            ActivityStyle.DEFAULT
        }
    }

    @JvmStatic
    fun isAnimationEnabled(context: Context?): Boolean {
        val cfg = MotionPreferences.getConfig(context)
        return cfg.isMotionActive && !MotionPreferences.isSystemReducedMotion(context)
    }

    @JvmStatic
    fun resolveFragmentAnimQuad(
        context: Context?,
        isRootFade: Boolean = false,
        isModal: Boolean = false
    ): TransitionAnimQuad {
        val cfg = MotionPreferences.getConfig(context)
        if (!cfg.isMotionActive || MotionPreferences.isSystemReducedMotion(context)) {
            return TransitionAnimQuad(0, 0, 0, 0)
        }
        if (isRootFade) {
            return TransitionAnimQuad(
                enter = R.anim.fade_in,
                exit = R.anim.fade_out,
                popEnter = R.anim.fade_in,
                popExit = R.anim.fade_out
            )
        }
        if (isModal) {
            return TransitionAnimQuad(
                enter = R.anim.rise_up_enter,
                exit = R.anim.rise_up_exit,
                popEnter = R.anim.rise_down_pop_enter,
                popExit = R.anim.rise_down_pop_exit
            )
        }
        return resolveQuadForPreset(cfg.transitionPreset)
    }

    @JvmStatic
    fun resolveQuadForPreset(preset: TransitionPreset): TransitionAnimQuad {
        return when (preset) {
            TransitionPreset.SHARED_AXIS -> TransitionAnimQuad(
                enter = R.anim.m3_shared_axis_x_enter,
                exit = R.anim.m3_shared_axis_x_exit,
                popEnter = R.anim.m3_shared_axis_x_pop_enter,
                popExit = R.anim.m3_shared_axis_x_pop_exit
            )
            TransitionPreset.DEPTH_ZOOM -> TransitionAnimQuad(
                enter = R.anim.depth_zoom_enter,
                exit = R.anim.depth_zoom_exit,
                popEnter = R.anim.depth_zoom_pop_enter,
                popExit = R.anim.depth_zoom_pop_exit
            )
            TransitionPreset.ELEGANT_RISE -> TransitionAnimQuad(
                enter = R.anim.rise_up_enter,
                exit = R.anim.rise_up_exit,
                popEnter = R.anim.rise_down_pop_enter,
                popExit = R.anim.rise_down_pop_exit
            )
            TransitionPreset.CRISP_FADE -> TransitionAnimQuad(
                enter = R.anim.fade_in,
                exit = R.anim.fade_out,
                popEnter = R.anim.fade_in,
                popExit = R.anim.fade_out
            )
            TransitionPreset.REDUCED -> TransitionAnimQuad(0, 0, 0, 0)
        }
    }

    @JvmStatic
    fun resolveActivityAnimQuad(context: Context?, style: ActivityStyle): TransitionAnimQuad {
        val cfg = MotionPreferences.getConfig(context)
        if (!cfg.isMotionActive || MotionPreferences.isSystemReducedMotion(context)) {
            return TransitionAnimQuad(0, 0, 0, 0)
        }
        return when (style) {
            ActivityStyle.DEFAULT -> resolveQuadForPreset(cfg.transitionPreset)
            ActivityStyle.MODAL -> TransitionAnimQuad(
                enter = R.anim.rise_up_enter,
                exit = R.anim.rise_up_exit,
                popEnter = R.anim.rise_down_pop_enter,
                popExit = R.anim.rise_down_pop_exit
            )
            ActivityStyle.CALL -> TransitionAnimQuad(
                enter = R.anim.call_enter,
                exit = R.anim.fade_out,
                popEnter = R.anim.fade_in,
                popExit = R.anim.call_exit
            )
            ActivityStyle.CROSSFADE -> TransitionAnimQuad(
                enter = R.anim.theme_crossfade_in,
                exit = R.anim.theme_crossfade_out,
                popEnter = R.anim.theme_crossfade_in,
                popExit = R.anim.theme_crossfade_out
            )
        }
    }

    @JvmStatic
    fun applyFragmentTransition(
        transaction: FragmentTransaction,
        context: Context?,
        isRootFade: Boolean = false,
        isModal: Boolean = false
    ): FragmentTransaction {
        val quad = resolveFragmentAnimQuad(context, isRootFade = isRootFade, isModal = isModal)
        if (quad.enter != 0 || quad.exit != 0 || quad.popEnter != 0 || quad.popExit != 0) {
            transaction.setCustomAnimations(quad.enter, quad.exit, quad.popEnter, quad.popExit)
        }
        return transaction
    }

    @JvmStatic
    fun applyActivityOpenTransition(activity: Activity, style: ActivityStyle = ActivityStyle.DEFAULT) {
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
    fun applyActivityCloseTransition(activity: Activity, style: ActivityStyle = ActivityStyle.DEFAULT) {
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
    fun applyActivityOpenTransition(activity: Activity) =
        applyActivityOpenTransition(activity, ActivityStyle.DEFAULT)

    @JvmStatic
    fun applyActivityCloseTransition(activity: Activity) =
        applyActivityCloseTransition(activity, ActivityStyle.DEFAULT)

    @JvmStatic
    fun startActivityAnimated(
        context: Context,
        intent: Intent,
        style: ActivityStyle = ActivityStyle.DEFAULT
    ) {
        context.startActivity(intent)
        if (context is Activity) {
            applyActivityOpenTransition(context, style)
        }
    }

    @JvmStatic
    fun finishAnimated(activity: Activity, style: ActivityStyle = ActivityStyle.DEFAULT) {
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
     * Smoothly animates layout bounds/visibility changes inside [container] using an
     * emphasized deceleration curve. Safe in Robolectric and when unlaid-out.
     */
    @JvmStatic
    @JvmOverloads
    fun animateLayoutChange(container: ViewGroup?, baseDurationMs: Long = 220L) {
        if (container == null || !container.isAttachedToWindow || !container.isLaidOut) return
        val cfg = MotionPreferences.getConfig(container.context)
        if (!cfg.masterEnabled || !cfg.layoutAnimationsEnabled || MotionPreferences.isSystemReducedMotion(container.context)) {
            return
        }
        try {
            val transition = AutoTransition().apply {
                duration = cfg.scaleDuration(baseDurationMs)
                interpolator = EMPHASIZED_DECEL
            }
            TransitionManager.beginDelayedTransition(container, transition)
        } catch (_: Throwable) {}
    }

    /**
     * Smoothly swaps visibility of a view with fade + subtle vertical slide.
     */
    @JvmStatic
    @JvmOverloads
    fun setVisibleAnimated(view: View?, visible: Boolean, baseDurationMs: Long = 200L) {
        if (view == null) return
        val cfg = MotionPreferences.getConfig(view.context)
        val shouldAnimate = cfg.masterEnabled && cfg.layoutAnimationsEnabled &&
            !MotionPreferences.isSystemReducedMotion(view.context) &&
            view.isAttachedToWindow
        if (!shouldAnimate) {
            view.animate().cancel()
            view.alpha = if (visible) 1f else 0f
            view.translationY = 0f
            view.visibility = if (visible) View.VISIBLE else View.GONE
            return
        }
        val duration = cfg.scaleDuration(baseDurationMs)
        val slidePx = 8f * view.resources.displayMetrics.density
        if (visible) {
            if (view.visibility == View.VISIBLE && view.alpha >= 0.99f) return
            view.animate().cancel()
            view.alpha = 0f
            view.translationY = -slidePx
            view.visibility = View.VISIBLE
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(duration)
                .setInterpolator(STANDARD_DECEL)
                .setListener(null)
                .start()
        } else {
            if (view.visibility != View.VISIBLE) return
            view.animate().cancel()
            view.animate()
                .alpha(0f)
                .translationY(-slidePx * 0.5f)
                .setDuration((duration * 0.8f).toLong().coerceAtLeast(80L))
                .setInterpolator(STANDARD_DECEL)
                .setListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        view.visibility = View.GONE
                        view.alpha = 1f
                        view.translationY = 0f
                    }
                })
                .start()
        }
    }

    /**
     * Smooth scale-and-fade entrance for fullscreen media viewers / overlays.
     */
    @JvmStatic
    fun animateOverlayIn(overlay: View?) {
        if (overlay == null) return
        val cfg = MotionPreferences.getConfig(overlay.context)
        overlay.animate().cancel()
        overlay.visibility = View.VISIBLE
        if (!cfg.masterEnabled || !cfg.layoutAnimationsEnabled || MotionPreferences.isSystemReducedMotion(overlay.context)) {
            overlay.alpha = 1f
            overlay.scaleX = 1f
            overlay.scaleY = 1f
            return
        }
        overlay.alpha = 0f
        overlay.scaleX = 0.94f
        overlay.scaleY = 0.94f
        overlay.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(cfg.scaleDuration(240L))
            .setInterpolator(EMPHASIZED_DECEL)
            .setListener(null)
            .start()
    }

    /**
     * Smooth scale-and-fade exit for fullscreen media viewers / overlays.
     */
    @JvmStatic
    @JvmOverloads
    fun animateOverlayOut(overlay: View?, onEnd: Runnable? = null) {
        if (overlay == null) {
            onEnd?.run()
            return
        }
        val cfg = MotionPreferences.getConfig(overlay.context)
        overlay.animate().cancel()
        if (!cfg.masterEnabled || !cfg.layoutAnimationsEnabled || MotionPreferences.isSystemReducedMotion(overlay.context) || !overlay.isAttachedToWindow) {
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
            .setDuration(cfg.scaleDuration(180L))
            .setInterpolator(STANDARD_DECEL)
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
     * Attaches a subtle, springy tactile scale micro-interaction (`1.0 -> 0.965 -> 1.0`)
     * to interactive views. Always returns `false` so ripple effects, click listeners,
     * and long-press listeners remain completely untouched.
     */
    @JvmStatic
    @SuppressLint("ClickableViewAccessibility")
    fun attachSpringPress(vararg views: View?) {
        views.forEach { view ->
            if (view == null) return@forEach
            view.setOnTouchListener { v, event ->
                val cfg = MotionPreferences.getConfig(v.context)
                if (!cfg.masterEnabled || !cfg.pressFeedbackEnabled || MotionPreferences.isSystemReducedMotion(v.context)) {
                    return@setOnTouchListener false
                }
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(0.968f)
                            .scaleY(0.968f)
                            .setDuration(90L)
                            .setInterpolator(STANDARD_DECEL)
                            .start()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.animate().cancel()
                        v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(190L)
                            .setInterpolator(SPRING_OUT)
                            .start()
                    }
                }
                false
            }
        }
    }

    /**
     * Plays a crisp staggered entrance (`alpha` + subtle vertical glide) for direct visible
     * children inside [container]. Ideal for Settings, Privacy, and Motion Studio card stacks.
     */
    @JvmStatic
    @JvmOverloads
    fun runStaggeredEntrance(container: ViewGroup?, maxAnimated: Int = 10, stepDelayMs: Long = 34L) {
        if (container == null) return
        val cfg = MotionPreferences.getConfig(container.context)
        if (!cfg.masterEnabled || !cfg.listStaggerEnabled || MotionPreferences.isSystemReducedMotion(container.context)) {
            return
        }
        val offsetPx = 14f * container.resources.displayMetrics.density
        val duration = cfg.scaleDuration(280L)
        var animatedCount = 0
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            if (animatedCount >= maxAnimated) break
            child.animate().cancel()
            child.alpha = 0f
            child.translationY = offsetPx
            child.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(animatedCount * stepDelayMs)
                .setDuration(duration)
                .setInterpolator(EMPHASIZED_DECEL)
                .withEndAction {
                    child.alpha = 1f
                    child.translationY = 0f
                }
                .start()
            animatedCount++
        }
    }

    /**
     * Gentle upward glide + micro-scale pop for newly arriving chat bubbles.
     */
    @JvmStatic
    fun animateMessageItemIn(view: View?, isOutgoing: Boolean) {
        if (view == null) return
        val cfg = MotionPreferences.getConfig(view.context)
        if (!cfg.masterEnabled || !cfg.listStaggerEnabled || MotionPreferences.isSystemReducedMotion(view.context)) {
            return
        }
        val density = view.resources.displayMetrics.density
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = 12f * density
        view.translationX = (if (isOutgoing) 8f else -8f) * density
        view.scaleX = 0.97f
        view.scaleY = 0.97f
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .translationX(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(cfg.scaleDuration(210L))
            .setInterpolator(EMPHASIZED_DECEL)
            .start()
    }

    /**
     * Tactile bounce pulse on the newly selected bottom navigation tab item.
     */
    @JvmStatic
    fun animateNavIconPop(bottomNav: BottomNavigationView?, menuItemId: Int) {
        if (bottomNav == null) return
        val cfg = MotionPreferences.getConfig(bottomNav.context)
        if (!cfg.masterEnabled || !cfg.pressFeedbackEnabled || MotionPreferences.isSystemReducedMotion(bottomNav.context)) {
            return
        }
        val itemView = bottomNav.findViewById<View>(menuItemId) ?: return
        val pulse = ObjectAnimator.ofPropertyValuesHolder(
            itemView,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.88f, 1.06f, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.88f, 1.06f, 1f)
        )
        pulse.duration = cfg.scaleDuration(240L)
        pulse.interpolator = STANDARD_DECEL
        pulse.start()
    }

    /**
     * Smooth cross-swap animation when switching sections inside a container (e.g., Customize Theme tabs).
     */
    @JvmStatic
    fun animateSectionSwap(sectionView: View?) {
        if (sectionView == null) return
        val cfg = MotionPreferences.getConfig(sectionView.context)
        if (!cfg.masterEnabled || !cfg.layoutAnimationsEnabled || MotionPreferences.isSystemReducedMotion(sectionView.context)) {
            sectionView.alpha = 1f
            sectionView.translationY = 0f
            return
        }
        val density = sectionView.resources.displayMetrics.density
        sectionView.animate().cancel()
        sectionView.alpha = 0.08f
        sectionView.translationY = 10f * density
        sectionView.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(cfg.scaleDuration(210L))
            .setInterpolator(EMPHASIZED_DECEL)
            .start()
    }

    /**
     * Subtle depth-scale & soft alpha transformer for `HomeFragment`'s `ViewPager2`.
     */
    @JvmStatic
    fun createSmoothPageTransformer(): ViewPager2.PageTransformer {
        return ViewPager2.PageTransformer { page, position ->
            val cfg = MotionPreferences.getConfig(page.context)
            if (!cfg.masterEnabled || cfg.transitionPreset == TransitionPreset.REDUCED) {
                page.alpha = 1f
                page.scaleX = 1f
                page.scaleY = 1f
                page.translationX = 0f
                return@PageTransformer
            }
            val clamped = abs(position).coerceIn(0f, 1f)
            val scale = 1f - (0.032f * clamped)
            val alpha = 1f - (0.24f * clamped)
            page.scaleX = scale
            page.scaleY = scale
            page.alpha = alpha
        }
    }

    /**
     * Safely configures a [LottieAnimationView] with a bundled raw JSON resource, automatic
     * hardware/software rendering, optional accent color tinting, failure guard (so tests never crash),
     * and full compliance with user `lottieEnabled` + system reduced-motion settings.
     */
    @JvmStatic
    @JvmOverloads
    fun setupLottie(
        lottieView: LottieAnimationView?,
        @RawRes rawRes: Int,
        loop: Boolean = true,
        accentColor: Int? = null,
        fallbackView: View? = null,
        forcePlay: Boolean = false
    ) {
        if (lottieView == null) return
        val cfg = MotionPreferences.getConfig(lottieView.context)
        val allowLottie = forcePlay || (cfg.masterEnabled && cfg.lottieEnabled && !MotionPreferences.isSystemReducedMotion(lottieView.context))

        if (!allowLottie) {
            lottieView.cancelAnimation()
            if (fallbackView != null) {
                lottieView.visibility = View.GONE
                fallbackView.visibility = View.VISIBLE
            } else {
                lottieView.progress = 0.5f
            }
            return
        }

        try {
            lottieView.setRenderMode(RenderMode.AUTOMATIC)
            lottieView.setFailureListener {
                lottieView.visibility = View.GONE
                fallbackView?.visibility = View.VISIBLE
            }
            lottieView.repeatCount = if (loop) LottieDrawable.INFINITE else 0
            lottieView.speed = cfg.speed.lottieSpeed
            lottieView.setAnimation(rawRes)
            applyLottieTint(lottieView, accentColor)
            lottieView.visibility = View.VISIBLE
            fallbackView?.visibility = View.GONE
            lottieView.playAnimation()
        } catch (_: Throwable) {
            lottieView.visibility = View.GONE
            fallbackView?.visibility = View.VISIBLE
        }
    }

    @JvmStatic
    fun applyLottieTint(lottieView: LottieAnimationView?, accentColor: Int?) {
        if (lottieView == null) return
        try {
            if (accentColor != null) {
                val filter = PorterDuffColorFilter(accentColor, PorterDuff.Mode.SRC_ATOP)
                lottieView.addValueCallback(
                    KeyPath("**"),
                    LottieProperty.COLOR_FILTER,
                    LottieValueCallback(filter)
                )
            } else {
                lottieView.addValueCallback(
                    KeyPath("**"),
                    LottieProperty.COLOR_FILTER,
                    LottieValueCallback(null)
                )
            }
        } catch (_: Throwable) {}
    }

    /**
     * Shows a brief centered toast-sized floating Lottie checkmark animation over the window
     * after major save/clear actions (non-blocking, auto-removes cleanly).
     */
    @JvmStatic
    fun playSuccessCheckBurst(activity: Activity?, accentColor: Int? = null) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return
        val cfg = MotionPreferences.getConfig(activity)
        if (!cfg.masterEnabled || !cfg.lottieEnabled || MotionPreferences.isSystemReducedMotion(activity)) return
        val root = activity.window?.decorView as? ViewGroup ?: return
        if (!root.isAttachedToWindow || !root.isLaidOut) return

        try {
            val density = activity.resources.displayMetrics.density
            val sizePx = (78 * density).toInt()
            val badge = LottieAnimationView(activity).apply {
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    sizePx,
                    sizePx,
                    android.view.Gravity.CENTER
                )
                elevation = 16f * density
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setRenderMode(RenderMode.AUTOMATIC)
                setFailureListener { root.removeView(this) }
                setAnimation(R.raw.lottie_success_check)
                repeatCount = 0
                speed = (cfg.speed.lottieSpeed * 1.15f).coerceIn(0.8f, 1.8f)
                if (accentColor != null) {
                    applyLottieTint(this, accentColor)
                }
                alpha = 0f
                scaleX = 0.7f
                scaleY = 0.7f
            }
            root.addView(badge)
            badge.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(160L)
                .setInterpolator(SPRING_OUT)
                .start()
            badge.addAnimatorListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    badge.animate()
                        .alpha(0f)
                        .scaleX(0.85f)
                        .scaleY(0.85f)
                        .setDuration(180L)
                        .withEndAction {
                            try {
                                root.removeView(badge)
                            } catch (_: Throwable) {}
                        }
                        .start()
                }
            })
            badge.playAnimation()
        } catch (_: Throwable) {}
    }
}
