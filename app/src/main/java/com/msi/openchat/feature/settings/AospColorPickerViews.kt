package com.msi.openchat.feature.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.annotation.ColorInt

/**
 * 2D AOSP-style Saturation (X) x Brightness/Value (Y) color spectrum pad.
 */
class AospColorSpectrumView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val cornerRadiusPx = 10f * density
    private val rect = RectF()
    private val spectrumPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (1f * density).coerceAtLeast(1f)
        color = Color.argb(45, 128, 128, 128)
    }
    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = Color.WHITE
        setShadowLayer(3f * density, 0f, 1f * density, Color.argb(140, 0, 0, 0))
    }
    private val innerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * density
        color = Color.argb(190, 0, 0, 0)
    }
    private val fillReticlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private var hue = 205f
    private var saturation = 1f
    private var value = 1f
    private var cachedWidth = 0
    private var cachedHeight = 0
    private var cachedHue = -1f

    var onSatValChanged: ((sat: Float, brightness: Float) -> Unit)? = null

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        isFocusable = true
        isClickable = true
    }

    fun setHsv(h: Float, s: Float, v: Float) {
        val cleanH = ((h % 360f) + 360f) % 360f
        val cleanS = s.coerceIn(0f, 1f)
        val cleanV = v.coerceIn(0f, 1f)
        if (hue == cleanH && saturation == cleanS && value == cleanV) return
        hue = cleanH
        saturation = cleanS
        value = cleanV
        if (cachedHue != hue) {
            rebuildShader()
        }
        invalidate()
    }

    fun setBorderColor(@ColorInt color: Int) {
        borderPaint.color = color
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rect.set(0f, 0f, w.toFloat(), h.toFloat())
        cachedWidth = w
        cachedHeight = h
        rebuildShader()
    }

    private fun rebuildShader() {
        if (cachedWidth <= 0 || cachedHeight <= 0) return
        cachedHue = hue
        val pureHueColor = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        val satShader = LinearGradient(
            0f, 0f, cachedWidth.toFloat(), 0f,
            Color.WHITE, pureHueColor, Shader.TileMode.CLAMP
        )
        val valShader = LinearGradient(
            0f, 0f, 0f, cachedHeight.toFloat(),
            Color.WHITE, Color.BLACK, Shader.TileMode.CLAMP
        )
        spectrumPaint.shader = ComposeShader(valShader, satShader, PorterDuff.Mode.MULTIPLY)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (rect.width() <= 0f || rect.height() <= 0f) return
        if (spectrumPaint.shader == null) rebuildShader()

        canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, spectrumPaint)
        canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, borderPaint)

        val cx = (saturation * rect.width()).coerceIn(6f * density, rect.width() - 6f * density)
        val cy = ((1f - value) * rect.height()).coerceIn(6f * density, rect.height() - 6f * density)
        val radius = 7.5f * density
        fillReticlePaint.color = Color.HSVToColor(floatArrayOf(hue, saturation, value))
        canvas.drawCircle(cx, cy, radius - 1.25f * density, fillReticlePaint)
        canvas.drawCircle(cx, cy, radius, outerRingPaint)
        canvas.drawCircle(cx, cy, radius + 1f * density, innerRingPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || width <= 0 || height <= 0) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                updateFromTouch(event.x, event.y)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(x: Float, y: Float) {
        val nextS = (x / width.toFloat()).coerceIn(0f, 1f)
        val nextV = (1f - (y / height.toFloat())).coerceIn(0f, 1f)
        saturation = nextS
        value = nextV
        invalidate()
        onSatValChanged?.invoke(nextS, nextV)
    }
}

/**
 * Horizontal 360-degree AOSP Hue Spectrum Slider Bar.
 */
class AospHueBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val rect = RectF()
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val thumbStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = Color.WHITE
        setShadowLayer(3f * density, 0f, 1f * density, Color.argb(140, 0, 0, 0))
    }
    private val thumbOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.argb(120, 0, 0, 0)
    }

    private var hue = 0f
    var onHueChanged: ((Float) -> Unit)? = null

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        isFocusable = true
        isClickable = true
    }

    fun setHue(h: Float) {
        val clean = ((h % 360f) + 360f) % 360f
        if (hue == clean) return
        hue = clean
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val pad = 10f * density
        val barHeight = 10f * density
        val top = (h - barHeight) / 2f
        rect.set(pad, top, (w - pad).coerceAtLeast(pad + 1f), top + barHeight)

        val rainbow = intArrayOf(
            Color.RED,
            Color.YELLOW,
            Color.GREEN,
            Color.CYAN,
            Color.BLUE,
            Color.MAGENTA,
            Color.RED
        )
        trackPaint.shader = LinearGradient(
            rect.left, 0f, rect.right, 0f,
            rainbow, null, Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (rect.width() <= 0f) return
        val r = rect.height() / 2f
        canvas.drawRoundRect(rect, r, r, trackPaint)

        val fraction = (hue / 360f).coerceIn(0f, 1f)
        val cx = rect.left + fraction * rect.width()
        val cy = rect.centerY()
        val thumbRadius = 8.5f * density
        thumbFillPaint.color = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        canvas.drawCircle(cx, cy, thumbRadius, thumbFillPaint)
        canvas.drawCircle(cx, cy, thumbRadius, thumbStrokePaint)
        canvas.drawCircle(cx, cy, thumbRadius + 1f * density, thumbOuterPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || rect.width() <= 0f) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateHue(event.x)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateHue(event.x)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                updateHue(event.x)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateHue(x: Float) {
        val frac = ((x - rect.left) / rect.width()).coerceIn(0f, 1f)
        val nextHue = frac * 360f
        hue = nextHue
        invalidate()
        onHueChanged?.invoke(nextHue)
    }
}

/**
 * Lightweight AOSP checkerboard backdrop for semi-transparent color comparisons.
 */
class CheckerboardDrawable(private val cellSizePx: Float) : Drawable() {
    private val lightPaint = Paint().apply { color = Color.parseColor("#FFF8FAFC") }
    private val darkPaint = Paint().apply { color = Color.parseColor("#FFCBD5E1") }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty || cellSizePx <= 0f) return
        canvas.save()
        canvas.clipRect(b)
        val cols = kotlin.math.ceil(b.width() / cellSizePx).toInt()
        val rows = kotlin.math.ceil(b.height() / cellSizePx).toInt()
        for (row in 0..rows) {
            for (col in 0..cols) {
                val paint = if ((row + col) % 2 == 0) lightPaint else darkPaint
                val left = b.left + col * cellSizePx
                val top = b.top + row * cellSizePx
                canvas.drawRect(left, top, left + cellSizePx, top + cellSizePx, paint)
            }
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        lightPaint.alpha = alpha
        darkPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        lightPaint.colorFilter = colorFilter
        darkPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
