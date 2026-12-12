package com.msi.openchat.core.motion

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Region
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import androidx.core.graphics.ColorUtils
import java.util.WeakHashMap
import kotlin.math.hypot
import kotlin.math.max

/**
 * Flagship animated theme-switching engine for OpenChat (Dark ↔ Light ↔ System ↔ AMOLED).
 *
 * Captures the pre-switch window frame into a temporary overlay view inside `window.decorView`,
 * invokes the theme mutation underneath immediately, and animates the overlay away using either:
 * - [ThemeTransitionStyle.CIRCULAR_REVEAL]: Expanding radial cutout from the tapped button with a subtle luminous edge ring.
 * - [ThemeTransitionStyle.WAVE_RIPPLE]: Dual-ring expanding ripple sweep with gentle lens bloom.
 * - [ThemeTransitionStyle.CROSSFADE]: Silky full-window opacity crossfade.
 * - [ThemeTransitionStyle.INSTANT]: Executes immediately without an overlay.
 *
 * Completely safe against Robolectric software rendering, zero-size views, OOMs, and rapid taps.
 */
object ThemeTransitionAnimator {

    private val REVEAL_INTERPOLATOR = PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)
    private val activeOverlays = WeakHashMap<Activity, RevealOverlayView>()

    @Volatile
    private var pendingOriginX: Float = -1f

    @Volatile
    private var pendingOriginY: Float = -1f

    @Volatile
    private var pendingOriginTimestamp: Long = 0L

    /** Records the screen-window coordinates of a tapped theme button for upcoming transitions. */
    @JvmStatic
    fun recordAnchor(anchorView: View?) {
        if (anchorView == null || !anchorView.isAttachedToWindow) return
        val loc = IntArray(2)
        anchorView.getLocationInWindow(loc)
        pendingOriginX = loc[0] + anchorView.width / 2f
        pendingOriginY = loc[1] + anchorView.height / 2f
        pendingOriginTimestamp = System.currentTimeMillis()
    }

    /** Returns true while an explicit circular reveal / crossfade overlay is playing on [activity]. */
    @JvmStatic
    fun isAnimating(activity: Activity?): Boolean {
        if (activity == null) return false
        return activeOverlays[activity] != null
    }

    /**
     * Runs [applyThemeAction] wrapped inside a smooth visual reveal or crossfade on [activity].
     */
    @JvmStatic
    @JvmOverloads
    fun animateThemeChange(
        activity: Activity?,
        anchorView: View? = null,
        styleOverride: ThemeTransitionStyle? = null,
        ringColor: Int = Color.parseColor("#38BDF8"),
        applyThemeAction: Runnable
    ) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            applyThemeAction.run()
            return
        }
        if (anchorView != null) {
            recordAnchor(anchorView)
        }
        val cfg = MotionPreferences.getConfig(activity)
        val style = styleOverride ?: cfg.themeTransitionStyle
        val allowMotion = cfg.masterEnabled &&
            style != ThemeTransitionStyle.INSTANT &&
            !MotionPreferences.isSystemReducedMotion(activity)

        val decor = activity.window?.decorView as? ViewGroup
        if (!allowMotion || decor == null || !decor.isAttachedToWindow || !decor.isLaidOut ||
            decor.width <= 0 || decor.height <= 0
        ) {
            applyThemeAction.run()
            return
        }

        // Remove any previous unfinished overlay cleanly
        clearActiveOverlay(activity, decor)

        val snapshot = captureDecorSnapshot(decor)
        if (snapshot == null) {
            applyThemeAction.run()
            return
        }

        val width = decor.width.toFloat()
        val height = decor.height.toFloat()
        val useRecorded = (System.currentTimeMillis() - pendingOriginTimestamp) <= 1500L &&
            pendingOriginX >= 0f && pendingOriginY >= 0f
        val cx = if (useRecorded) pendingOriginX.coerceIn(0f, width) else width * 0.5f
        val cy = if (useRecorded) pendingOriginY.coerceIn(0f, height) else height * 0.22f

        val maxRadius = max(
            max(hypot(cx, cy), hypot(width - cx, cy)),
            max(hypot(cx, height - cy), hypot(width - cx, height - cy))
        ).coerceAtLeast(1f)

        val overlay = RevealOverlayView(
            context = activity,
            snapshot = snapshot,
            style = style,
            originX = cx,
            originY = cy,
            maxRadius = maxRadius,
            ringColor = ringColor
        ).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            elevation = 100f * activity.resources.displayMetrics.density
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        try {
            decor.addView(overlay)
            activeOverlays[activity] = overlay
        } catch (_: Throwable) {
            safeRecycle(snapshot)
            applyThemeAction.run()
            return
        }

        // Apply the new theme immediately underneath the captured old-frame overlay
        applyThemeAction.run()

        val baseDuration = when (style) {
            ThemeTransitionStyle.CIRCULAR_REVEAL -> 460L
            ThemeTransitionStyle.WAVE_RIPPLE -> 520L
            ThemeTransitionStyle.CROSSFADE -> 300L
            ThemeTransitionStyle.INSTANT -> 0L
        }
        val duration = cfg.scaleDuration(baseDuration)
        overlay.startReveal(duration) {
            clearActiveOverlay(activity, decor)
        }
    }

    /**
     * Gentle ambient crossfade triggered by [com.msi.openchat.core.theme.ThemedActivity] or
     * [com.example.MainActivity] when theme brightness/AMOLED flips from another screen or
     * system night-mode toggle while no explicit circular reveal is already in flight.
     */
    @JvmStatic
    fun animateAmbientThemeChange(
        activity: Activity?,
        ringColor: Int = Color.parseColor("#38BDF8"),
        applyThemeAction: Runnable
    ) {
        if (activity == null || isAnimating(activity)) {
            applyThemeAction.run()
            return
        }
        val cfg = MotionPreferences.getConfig(activity)
        val hasFreshAnchor = (System.currentTimeMillis() - pendingOriginTimestamp) <= 1200L
        val style = if (hasFreshAnchor) cfg.themeTransitionStyle else ThemeTransitionStyle.CROSSFADE
        animateThemeChange(
            activity = activity,
            anchorView = null,
            styleOverride = style,
            ringColor = ringColor,
            applyThemeAction = applyThemeAction
        )
    }

    private fun clearActiveOverlay(activity: Activity, decor: ViewGroup) {
        val existing = activeOverlays.remove(activity) ?: return
        existing.cancelAndRelease()
        try {
            decor.removeView(existing)
        } catch (_: Throwable) {}
    }

    private fun captureDecorSnapshot(decor: ViewGroup): Bitmap? {
        return try {
            val w = decor.width
            val h = decor.height
            if (w <= 0 || h <= 0) return null
            // Cap max dimension slightly on very high-res screens to keep memory tiny & 60fps fast
            val maxDim = 1280f
            val scale = if (w > maxDim || h > maxDim) {
                minOf(maxDim / w, maxDim / h)
            } else {
                1f
            }
            val bw = (w * scale).toInt().coerceAtLeast(1)
            val bh = (h * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            if (scale < 1f) {
                canvas.scale(scale, scale)
            }
            decor.draw(canvas)
            bitmap
        } catch (_: Throwable) {
            null
        }
    }

    private fun safeRecycle(bitmap: Bitmap?) {
        try {
            if (bitmap != null && !bitmap.isRecycled) {
                bitmap.recycle()
            }
        } catch (_: Throwable) {}
    }

    private class RevealOverlayView(
        context: Context,
        private var snapshot: Bitmap?,
        private val style: ThemeTransitionStyle,
        private val originX: Float,
        private val originY: Float,
        private val maxRadius: Float,
        ringColor: Int
    ) : View(context) {

        private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val clipPath = Path()
        private val destRect = android.graphics.RectF()
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            this.color = ColorUtils.setAlphaComponent(ringColor, 130)
            strokeWidth = 3.5f * resources.displayMetrics.density
        }
        private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            this.color = ColorUtils.setAlphaComponent(ringColor, 58)
            strokeWidth = 10f * resources.displayMetrics.density
        }
        private var progress: Float = 0f
        private var animator: ValueAnimator? = null

        fun startReveal(durationMs: Long, onFinished: () -> Unit) {
            if (durationMs <= 0L) {
                onFinished()
                return
            }
            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = durationMs
                interpolator = REVEAL_INTERPOLATOR
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var finished = false
                    override fun onAnimationEnd(animation: Animator) {
                        if (!finished) {
                            finished = true
                            onFinished()
                        }
                    }

                    override fun onAnimationCancel(animation: Animator) {
                        if (!finished) {
                            finished = true
                            onFinished()
                        }
                    }
                })
            }
            animator = anim
            // Post by one frame so the new theme paints cleanly underneath the first reveal frame
            post {
                if (snapshot != null && isAttachedToWindow) {
                    anim.start()
                } else {
                    onFinished()
                }
            }
        }

        fun cancelAndRelease() {
            animator?.cancel()
            animator = null
            safeRecycle(snapshot)
            snapshot = null
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            cancelAndRelease()
        }

        override fun onDraw(canvas: Canvas) {
            val bmp = snapshot ?: return
            if (bmp.isRecycled) return
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            destRect.set(0f, 0f, w, h)
            when (style) {
                ThemeTransitionStyle.CROSSFADE -> {
                    bitmapPaint.alpha = ((1f - progress) * 255f).toInt().coerceIn(0, 255)
                    canvas.save()
                    val subtleScale = 1f + (0.012f * progress)
                    canvas.scale(subtleScale, subtleScale, w * 0.5f, h * 0.5f)
                    canvas.drawBitmap(bmp, null, destRect, bitmapPaint)
                    canvas.restore()
                }
                ThemeTransitionStyle.CIRCULAR_REVEAL,
                ThemeTransitionStyle.WAVE_RIPPLE -> {
                    val radius = maxRadius * progress
                    canvas.save()
                    clipPath.reset()
                    clipPath.addCircle(originX, originY, radius, Path.Direction.CW)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        canvas.clipOutPath(clipPath)
                    } else {
                        @Suppress("DEPRECATION")
                        canvas.clipPath(clipPath, Region.Op.DIFFERENCE)
                    }
                    bitmapPaint.alpha = if (style == ThemeTransitionStyle.WAVE_RIPPLE) {
                        ((1f - (progress * 0.28f)) * 255f).toInt().coerceIn(0, 255)
                    } else {
                        255
                    }
                    if (style == ThemeTransitionStyle.WAVE_RIPPLE) {
                        val bloomScale = 1f + (0.018f * progress)
                        canvas.scale(bloomScale, bloomScale, originX, originY)
                    }
                    canvas.drawBitmap(bmp, null, destRect, bitmapPaint)
                    canvas.restore()

                    // Soft luminous edge ring along the expanding theme boundary
                    val edgeFade = (1f - progress).coerceIn(0f, 1f)
                    if (radius > 2f && edgeFade > 0.02f) {
                        outerRingPaint.alpha = (edgeFade * if (style == ThemeTransitionStyle.WAVE_RIPPLE) 95f else 56f).toInt()
                        ringPaint.alpha = (edgeFade * if (style == ThemeTransitionStyle.WAVE_RIPPLE) 165f else 128f).toInt()
                        canvas.drawCircle(originX, originY, radius, outerRingPaint)
                        canvas.drawCircle(originX, originY, radius, ringPaint)
                        if (style == ThemeTransitionStyle.WAVE_RIPPLE && progress > 0.12f) {
                            val trailingRadius = (maxRadius * (progress - 0.12f)).coerceAtLeast(1f)
                            ringPaint.alpha = (edgeFade * 76f).toInt()
                            canvas.drawCircle(originX, originY, trailingRadius, ringPaint)
                        }
                    }
                }
                ThemeTransitionStyle.INSTANT -> Unit
            }
        }
    }
}
