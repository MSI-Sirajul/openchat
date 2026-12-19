package com.msi.openchat.feature.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.roundToInt

/**
 * Real-time scrolling amplitude waveform view displayed inside the composer recording bar.
 * Driven by [AudioRecorderHelper.amplitudeFlow] (normalized 0f..1f samples).
 */
class LiveWaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = context.resources.displayMetrics.density
    private val barWidthPx = 2.6f * density
    private val barGapPx = 2.4f * density
    private val minBarHeightPx = 3f * density
    private val cornerRadiusPx = 999f

    private val maxBars = 42
    private val amplitudes = ArrayDeque<Float>(maxBars)
    private val rect = RectF()

    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E53935")
        style = Paint.Style.FILL
    }

    private val idlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#55E53935")
        style = Paint.Style.FILL
    }

    fun setBarColor(color: Int) {
        activePaint.color = color
        idlePaint.color = Color.argb(
            82,
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
        invalidate()
    }

    fun pushAmplitude(normalized: Float) {
        val clamped = normalized.coerceIn(0f, 1f)
        if (amplitudes.size >= maxBars) {
            amplitudes.removeFirst()
        }
        amplitudes.addLast(clamped)
        invalidate()
    }

    fun reset() {
        amplitudes.clear()
        invalidate()
    }

    internal fun sampleCount(): Int = amplitudes.size

    internal fun getSamplesSnapshot(): List<Float> = amplitudes.toList()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val step = barWidthPx + barGapPx
        val visibleSlots = (w / step).roundToInt().coerceAtLeast(1)
        val centerY = h / 2f
        val maxHalfH = (h - 2f * density).coerceAtLeast(minBarHeightPx) / 2f
        val minHalfH = minBarHeightPx / 2f

        val samples = amplitudes.toList()
        val startOffset = (visibleSlots - samples.size).coerceAtLeast(0)

        for (slot in 0 until visibleSlots) {
            val sampleIndex = slot - startOffset + (samples.size - visibleSlots).coerceAtLeast(0)
            val left = slot * step
            val right = left + barWidthPx
            if (right > w) break

            val isSampled = sampleIndex in samples.indices
            val amp = if (isSampled) samples[sampleIndex] else 0f
            val halfH = (minHalfH + (maxHalfH - minHalfH) * amp).coerceIn(minHalfH, maxHalfH)

            rect.set(left, centerY - halfH, right, centerY + halfH)
            canvas.drawRoundRect(
                rect,
                cornerRadiusPx,
                cornerRadiusPx,
                if (isSampled) activePaint else idlePaint
            )
        }
    }
}
