package com.msi.openchat.core.motion

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.fragment.app.FragmentTransaction

/**
 * Unified GPU-composited animation engine for OpenChat.
 *
 * Centralizes motion language across all screens, panels, dialogs, and controls:
 * - Activities: side-by-side slide transitions.
 * - Dialogs, overlays, menus, quick actions, and view panels: zoom-in + fade.
 * - Composer emoji tray: slide-up reveal and slide-down dismiss.
 * - Message send & composer icon swaps: fluid spring/decel micro-interactions.
 */
object OpenChatMotionEngine {

    val EMPHASIZED_DECEL = PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f)
    val EMPHASIZED_ACCEL = PathInterpolator(0.3f, 0.0f, 0.8f, 0.15f)
    val STANDARD_EASING = PathInterpolator(0.2f, 0.0f, 0.0f, 1.0f)
    val SOFT_OVERSHOOT = OvershootInterpolator(1.18f)

    const val DURATION_FAST = 150L
    const val DURATION_MEDIUM = 210L
    const val DURATION_PANEL = 230L
    const val DURATION_SEND = 250L

    @JvmStatic
    fun isReduced(context: Context?): Boolean = AppMotion.isSystemReducedMotion(context)

    @JvmStatic
    @JvmOverloads
    fun fadeZoomIn(
        view: View?,
        durationMs: Long = DURATION_MEDIUM,
        startScale: Float = 0.84f,
        overshoot: Boolean = false,
        onEnd: Runnable? = null
    ) {
        if (view == null) {
            onEnd?.run()
            return
        }
        view.animate().cancel()
        view.visibility = View.VISIBLE
        if (isReduced(view.context) || !view.isAttachedToWindow) {
            view.alpha = 1f
            view.scaleX = 1f
            view.scaleY = 1f
            onEnd?.run()
            return
        }
        view.alpha = 0f
        view.scaleX = startScale
        view.scaleY = startScale
        view.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(durationMs)
            .setInterpolator(if (overshoot) SOFT_OVERSHOOT else EMPHASIZED_DECEL)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    onEnd?.run()
                }
            })
            .start()
    }

    @JvmStatic
    @JvmOverloads
    fun fadeZoomOut(
        view: View?,
        durationMs: Long = DURATION_FAST,
        endScale: Float = 0.88f,
        hideAfter: Boolean = true,
        onEnd: Runnable? = null
    ) {
        if (view == null) {
            onEnd?.run()
            return
        }
        if (hideAfter && view.visibility != View.VISIBLE) {
            onEnd?.run()
            return
        }
        view.animate().cancel()
        if (isReduced(view.context) || !view.isAttachedToWindow) {
            if (hideAfter) view.visibility = View.GONE
            view.alpha = 1f
            view.scaleX = 1f
            view.scaleY = 1f
            onEnd?.run()
            return
        }
        view.animate()
            .alpha(0f)
            .scaleX(endScale)
            .scaleY(endScale)
            .setDuration(durationMs)
            .setInterpolator(EMPHASIZED_ACCEL)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (hideAfter) view.visibility = View.GONE
                    view.alpha = 1f
                    view.scaleX = 1f
                    view.scaleY = 1f
                    onEnd?.run()
                }
            })
            .start()
    }

    @JvmStatic
    @JvmOverloads
    fun slideUpIn(
        view: View?,
        durationMs: Long = DURATION_PANEL,
        distanceDp: Float = 260f,
        onEnd: Runnable? = null
    ) {
        if (view == null) {
            onEnd?.run()
            return
        }
        view.animate().cancel()
        view.visibility = View.VISIBLE
        if (isReduced(view.context)) {
            view.alpha = 1f
            view.translationY = 0f
            onEnd?.run()
            return
        }
        val travel = if (view.height > 0) view.height.toFloat() else distanceDp * view.resources.displayMetrics.density
        view.alpha = 0.25f
        view.translationY = travel
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(durationMs)
            .setInterpolator(EMPHASIZED_DECEL)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    view.translationY = 0f
                    view.alpha = 1f
                    onEnd?.run()
                }
            })
            .start()
    }

    @JvmStatic
    @JvmOverloads
    fun slideDownOut(
        view: View?,
        durationMs: Long = 190L,
        distanceDp: Float = 240f,
        onEnd: Runnable? = null
    ) {
        if (view == null || view.visibility == View.GONE) {
            onEnd?.run()
            return
        }
        view.animate().cancel()
        if (isReduced(view.context)) {
            view.visibility = View.GONE
            view.alpha = 1f
            view.translationY = 0f
            onEnd?.run()
            return
        }
        val travel = if (view.height > 0) view.height.toFloat() else distanceDp * view.resources.displayMetrics.density
        view.animate()
            .alpha(0f)
            .translationY(travel)
            .setDuration(durationMs)
            .setInterpolator(EMPHASIZED_ACCEL)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    view.visibility = View.GONE
                    view.alpha = 1f
                    view.translationY = 0f
                    onEnd?.run()
                }
            })
            .start()
    }

    @JvmStatic
    fun animateIconSwap(
        imageView: ImageView?,
        @DrawableRes newIconRes: Int,
        durationMs: Long = 110L
    ) {
        if (imageView == null) return
        val currentTag = imageView.getTag(com.example.R.id.tag_motion_icon_res) as? Int
        if (currentTag == newIconRes) return
        imageView.setTag(com.example.R.id.tag_motion_icon_res, newIconRes)

        if (isReduced(imageView.context) || !imageView.isAttachedToWindow) {
            imageView.setImageResource(newIconRes)
            imageView.alpha = 1f
            imageView.scaleX = 1f
            imageView.scaleY = 1f
            return
        }
        imageView.animate().cancel()
        imageView.animate()
            .scaleX(0.65f)
            .scaleY(0.65f)
            .alpha(0.15f)
            .setDuration(durationMs)
            .setInterpolator(EMPHASIZED_ACCEL)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    imageView.setImageResource(newIconRes)
                    imageView.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(durationMs + 40L)
                        .setInterpolator(SOFT_OVERSHOOT)
                        .setListener(null)
                        .start()
                }
            })
            .start()
    }

    @JvmStatic
    fun animateMessageSend(view: View?) {
        if (view == null || isReduced(view.context)) return
        val density = view.resources.displayMetrics.density
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = 26f * density
        view.scaleX = 0.92f
        view.scaleY = 0.92f
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(DURATION_SEND)
            .setInterpolator(EMPHASIZED_DECEL)
            .setListener(null)
            .start()
    }

    @JvmStatic
    fun applyFragmentZoom(transaction: FragmentTransaction, context: Context?): FragmentTransaction {
        return AppMotion.applyFragmentTransition(transaction, context, AppMotion.FragmentStyle.CHAT_ZOOM_FADE)
    }

    @JvmStatic
    fun startActivitySlide(context: Context, intent: Intent) {
        AppMotion.startActivityAnimated(context, intent, AppMotion.ActivityStyle.SLIDE)
    }

    @JvmStatic
    fun finishActivitySlide(activity: Activity) {
        AppMotion.finishAnimated(activity, AppMotion.ActivityStyle.SLIDE)
    }
}
