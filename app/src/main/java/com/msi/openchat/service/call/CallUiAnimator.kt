package com.msi.openchat.service.call

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.interpolator.view.animation.FastOutSlowInInterpolator

/**
 * Shared 200-300ms fade/scale animation helpers for AudioCallActivity and VideoCallActivity.
 * Animations are strictly gated to state-phase transitions so timer ticks and toggle updates
 * never cause flicker or replay transitions.
 */
object CallUiAnimator {

    const val DURATION_OUT_MS = 220L
    const val DURATION_IN_MS = 260L
    const val DISABLED_ALPHA = 0.38f

    private val fastOutSlowIn = FastOutSlowInInterpolator()
    private val decelerate = DecelerateInterpolator()
    private val overshoot = OvershootInterpolator(1.08f)

    fun startPulseRing(view: View): ObjectAnimator {
        view.visibility = View.VISIBLE
        return ObjectAnimator.ofPropertyValuesHolder(
            view,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.35f, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.35f, 1f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.72f, 0.16f, 0.72f)
        ).apply {
            duration = 1800L
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    fun stopPulseRing(animator: ObjectAnimator?, view: View) {
        animator?.cancel()
        view.animate()
            .alpha(0.20f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(DURATION_OUT_MS)
            .setInterpolator(decelerate)
            .start()
    }

    fun fadeScaleIn(
        view: View,
        durationMs: Long = DURATION_IN_MS,
        startScale: Float = 0.86f
    ) {
        view.animate().cancel()
        if (view.visibility != View.VISIBLE) {
            view.alpha = 0f
            view.scaleX = startScale
            view.scaleY = startScale
            view.visibility = View.VISIBLE
        }
        view.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(durationMs)
            .setInterpolator(fastOutSlowIn)
            .withEndAction(null)
            .start()
    }

    fun fadeScaleOut(
        view: View,
        durationMs: Long = DURATION_OUT_MS,
        endScale: Float = 0.86f,
        endVisibility: Int = View.GONE
    ) {
        view.animate().cancel()
        if (view.visibility == endVisibility) return
        view.animate()
            .alpha(0f)
            .scaleX(endScale)
            .scaleY(endScale)
            .setDuration(durationMs)
            .setInterpolator(fastOutSlowIn)
            .withEndAction {
                view.visibility = endVisibility
                view.alpha = 1f
                view.scaleX = 1f
                view.scaleY = 1f
            }
            .start()
    }

    /**
     * Cross-fades Incoming controls (Receive + Decline) out and Active FAB controls in-place
     * within the exact same container — zero layout swap, zero flicker.
     */
    fun crossFadeIncomingToActive(
        incomingRow: View,
        activeRow: View,
        activeButtonsToEnable: List<View>
    ) {
        activeButtonsToEnable.forEach { btn ->
            btn.animate().cancel()
            btn.isEnabled = true
            btn.isClickable = true
            btn.alpha = 1f
            btn.scaleX = 1f
            btn.scaleY = 1f
        }
        fadeScaleOut(incomingRow, durationMs = DURATION_OUT_MS, endScale = 0.85f)
        fadeScaleIn(activeRow, durationMs = DURATION_IN_MS, startScale = 0.88f)
    }

    /**
     * Enables or disables a control (and its visual group wrapper if provided) in-place.
     * On initial bind (`animate = false`), sets alpha/enabled immediately with zero animation.
     * On transition (`animate = true`), fades + micro-scales in 260ms.
     */
    fun setControlEnabledInPlace(
        clickableView: View,
        visualView: View = clickableView,
        enabled: Boolean,
        animate: Boolean,
        durationMs: Long = DURATION_IN_MS
    ) {
        clickableView.isEnabled = enabled
        clickableView.isClickable = enabled
        val targetAlpha = if (enabled) 1f else DISABLED_ALPHA
        visualView.animate().cancel()
        if (!animate) {
            visualView.alpha = targetAlpha
            visualView.scaleX = 1f
            visualView.scaleY = 1f
            return
        }
        if (enabled) {
            if (visualView.alpha < 0.9f) {
                visualView.scaleX = 0.90f
                visualView.scaleY = 0.90f
            }
            visualView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(durationMs)
                .setInterpolator(overshoot)
                .start()
        } else {
            visualView.animate()
                .alpha(DISABLED_ALPHA)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(DURATION_OUT_MS)
                .setInterpolator(decelerate)
                .start()
        }
    }

    fun fadeVisibility(
        view: View,
        visible: Boolean,
        animate: Boolean,
        durationMs: Long = DURATION_IN_MS
    ) {
        view.animate().cancel()
        if (!animate) {
            view.visibility = if (visible) View.VISIBLE else View.GONE
            view.alpha = if (visible) 1f else 0f
            return
        }
        if (visible) {
            if (view.visibility != View.VISIBLE) {
                view.alpha = 0f
                view.visibility = View.VISIBLE
            }
            view.animate()
                .alpha(1f)
                .setDuration(durationMs)
                .setInterpolator(fastOutSlowIn)
                .withEndAction(null)
                .start()
        } else {
            if (view.visibility != View.VISIBLE) return
            view.animate()
                .alpha(0f)
                .setDuration(DURATION_OUT_MS)
                .setInterpolator(fastOutSlowIn)
                .withEndAction {
                    view.visibility = View.GONE
                    view.alpha = 1f
                }
                .start()
        }
    }
}
