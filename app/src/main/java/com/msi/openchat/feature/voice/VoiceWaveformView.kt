package com.msi.openchat.feature.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.example.R
import kotlin.math.abs

/**
 * Lightweight deterministic voice-note waveform scrubber.
 * Generates consistent bar heights from [waveformSeed] (typically the message ID) so
 * RecyclerView recycling never flickers, and supports tap + horizontal drag seeking.
 */
class VoiceWaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val barCount = 28
    private var barHeights: FloatArray = generateBars("default")
    private var currentSeed: String = "default"

    private var _progress: Float = 0f
    var progress: Float
        get() = _progress
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (abs(_progress - clamped) > 0.001f) {
                _progress = clamped
                invalidate()
            }
        }

    var onSeek: ((Float) -> Unit)? = null
    var onSeekFinished: ((Float) -> Unit)? = null

    private var isDragging = false

    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.color_voice_seek_active)
    }

    private val inactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ColorUtils.setAlphaComponent(
            ContextCompat.getColor(context, R.color.color_voice_seek_active),
            76
        )
    }

    private val barRect = RectF()
    private val cornerRadiusPx = 2.5f * resources.displayMetrics.density

    init {
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.chat_voice_waveform_cd)
    }

    fun setWaveformSeed(seed: String) {
        val safeSeed = seed.ifBlank { "default" }
        if (currentSeed != safeSeed) {
            currentSeed = safeSeed
            barHeights = generateBars(safeSeed)
            invalidate()
        }
    }

    fun getBarHeightsSnapshot(): FloatArray = barHeights.copyOf()

    fun setColors(@ColorInt activeColor: Int, @ColorInt inactiveColor: Int = ColorUtils.setAlphaComponent(activeColor, 82)) {
        if (activePaint.color != activeColor || inactivePaint.color != inactiveColor) {
            activePaint.color = activeColor
            inactivePaint.color = inactiveColor
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val availableWidth = (width - paddingLeft - paddingRight).toFloat()
        val availableHeight = (height - paddingTop - paddingBottom).toFloat()
        if (availableWidth <= 0f || availableHeight <= 0f) return

        val slotWidth = availableWidth / barCount
        val barWidth = (slotWidth * 0.56f).coerceAtLeast(2f * resources.displayMetrics.density)
        val centerY = paddingTop + availableHeight / 2f
        val minBarHeight = (4f * resources.displayMetrics.density).coerceAtMost(availableHeight)
        val maxBarHeight = availableHeight * 0.92f
        val progressIndex = _progress * barCount

        for (i in 0 until barCount) {
            val amplitude = barHeights[i]
            val h = (minBarHeight + (maxBarHeight - minBarHeight) * amplitude).coerceIn(minBarHeight, availableHeight)
            val left = paddingLeft + i * slotWidth + (slotWidth - barWidth) / 2f
            val top = centerY - h / 2f
            barRect.set(left, top, left + barWidth, top + h)
            val paint = if (i + 0.5f <= progressIndex && _progress > 0f) activePaint else inactivePaint
            canvas.drawRoundRect(barRect, cornerRadiusPx, cornerRadiusPx, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val availableWidth = (width - paddingLeft - paddingRight).toFloat()
        if (availableWidth <= 0f) return super.onTouchEvent(event)

        val fraction = ((event.x - paddingLeft) / availableWidth).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isDragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                progress = fraction
                onSeek?.invoke(fraction)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) {
                    progress = fraction
                    onSeek?.invoke(fraction)
                    return true
                }
            }
            MotionEvent.ACTION_UP -> {
                if (isDragging) {
                    isDragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    progress = fraction
                    onSeek?.invoke(fraction)
                    onSeekFinished?.invoke(fraction)
                    performClick()
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun generateBars(seed: String): FloatArray {
        var state = seed.hashCode().toLong() and 0xFFFFFFFFL
        if (state == 0L) state = 0x5DEECE66DL
        return FloatArray(barCount) { index ->
            // Deterministic xorshift/LCG blend with gentle speech-like envelope
            state = (state * 1664525L + 1013904223L) and 0xFFFFFFFFL
            val rand = (state and 0xFFFFL).toFloat() / 65535f
            val envelope = when {
                index < 2 || index >= barCount - 2 -> 0.42f
                index in 6..12 || index in 16..21 -> 0.92f
                else -> 0.72f
            }
            (0.18f + rand * 0.82f * envelope).coerceIn(0.16f, 1.0f)
        }
    }
}
