package com.msi.openchat.feature.ai

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.LinearLayout
import kotlin.math.abs

/**
 * Left history sidebar container supporting natural left-swipe-to-close gestures
 * without interfering with vertical RecyclerView scrolling or item click/long-press.
 */
class SwipeableSidebarLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    var onSwipeProgress: ((openFraction: Float) -> Unit)? = null
    var onSwipeCloseRequested: (() -> Unit)? = null
    var onSwipeSnapOpenRequested: (() -> Unit)? = null
    var swipeEnabled: Boolean = true

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downRawX = 0f
    private var downRawY = 0f
    private var isDragging = false
    private var velocityTracker: VelocityTracker? = null

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!swipeEnabled || visibility != VISIBLE) {
            return super.onInterceptTouchEvent(ev)
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = ev.rawX
                downRawY = ev.rawY
                isDragging = false
                resetVelocityTracker()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY
                if (dx < -touchSlop && abs(dx) > abs(dy) * 1.15f) {
                    isDragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!isDragging) {
                    recycleVelocityTracker()
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!swipeEnabled || visibility != VISIBLE) {
            return super.onTouchEvent(event)
        }
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain()
        }
        velocityTracker?.addMovement(event)

        val panelWidth = width.takeIf { it > 0 }?.toFloat()
            ?: (300f * resources.displayMetrics.density)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                if (!isDragging && dx < -touchSlop && abs(dx) > abs(event.rawY - downRawY) * 1.15f) {
                    isDragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (isDragging) {
                    val clampedTx = dx.coerceIn(-panelWidth, 0f)
                    translationX = clampedTx
                    val openFraction = (1f + (clampedTx / panelWidth)).coerceIn(0f, 1f)
                    onSwipeProgress?.invoke(openFraction)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasDragging = isDragging
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)

                val vx = velocityTracker?.let { vt ->
                    vt.computeCurrentVelocity(1000)
                    vt.xVelocity
                } ?: 0f
                recycleVelocityTracker()

                if (wasDragging) {
                    val shouldClose = vx < -420f || translationX < -panelWidth * 0.30f
                    if (shouldClose) {
                        onSwipeCloseRequested?.invoke()
                    } else {
                        onSwipeSnapOpenRequested?.invoke()
                    }
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun resetVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    override fun onDetachedFromWindow() {
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }
}
