package com.msi.openchat.feature.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Interactive wallpaper crop, pan, pinch/slider zoom, and 90-degree rotation stage.
 * Draws the transformed image underneath a rule-of-thirds crop frame with draggable corner handles.
 */
class WallpaperCropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var sourceBitmap: Bitmap? = null
    private var rotationDegrees: Int = 0
    private var zoomScale: Float = 1f
    private var panX: Float = 0f
    private var panY: Float = 0f
    private var targetAspectRatio: Float? = null

    private val stageRect = RectF()
    private val cropRect = RectF()
    private val imageBounds = RectF()
    private val imageMatrix = Matrix()

    private val density = resources.displayMetrics.density
    private val stagePadPx = 18f * density
    private val minCropSizePx = 72f * density
    private val handleHitRadiusPx = 28f * density
    private val handleArmLenPx = 20f * density

    private enum class DragMode {
        NONE,
        PAN,
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_LEFT,
        BOTTOM_RIGHT
    }

    private var dragMode = DragMode.NONE
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private val lastTouch = PointF()

    var onZoomChangedListener: ((Float) -> Unit)? = null

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scrimPaint = Paint().apply {
        color = Color.argb(148, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(110, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 0.85f * density
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                setZoom(zoomScale * detector.scaleFactor, notifyListener = true)
                return true
            }
        }
    )

    fun setBitmap(bitmap: Bitmap?) {
        sourceBitmap = bitmap
        rotationDegrees = 0
        zoomScale = 1f
        panX = 0f
        panY = 0f
        resetCropRectForCurrentBounds()
        onZoomChangedListener?.invoke(zoomScale)
        invalidate()
    }

    fun getRotationDegrees(): Int = rotationDegrees

    fun rotateBy(deltaDegrees: Int) {
        rotationDegrees = ((rotationDegrees + deltaDegrees) % 360 + 360) % 360
        panX = 0f
        panY = 0f
        resetCropRectForCurrentBounds()
        invalidate()
    }

    fun getZoom(): Float = zoomScale

    fun setZoom(scale: Float, notifyListener: Boolean = false) {
        val clamped = scale.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (abs(clamped - zoomScale) < 0.0005f) return
        zoomScale = clamped
        clampPan()
        if (notifyListener) {
            onZoomChangedListener?.invoke(zoomScale)
        }
        invalidate()
    }

    fun setAspectRatio(ratio: Float?) {
        targetAspectRatio = ratio?.takeIf { it > 0.05f }
        resetCropRectForCurrentBounds()
        invalidate()
    }

    fun getCropRect(): RectF = RectF(cropRect)

    fun resetTransform() {
        rotationDegrees = 0
        zoomScale = 1f
        panX = 0f
        panY = 0f
        resetCropRectForCurrentBounds()
        onZoomChangedListener?.invoke(zoomScale)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            stageRect.set(
                stagePadPx,
                stagePadPx,
                max(stagePadPx + minCropSizePx, w - stagePadPx),
                max(stagePadPx + minCropSizePx, h - stagePadPx)
            )
            resetCropRectForCurrentBounds()
        }
    }

    private fun resetCropRectForCurrentBounds() {
        val bounds = if (stageRect.width() > 0f && stageRect.height() > 0f) {
            stageRect
        } else {
            RectF(0f, 0f, FALLBACK_STAGE_WIDTH, FALLBACK_STAGE_HEIGHT)
        }
        val fitRect = computeFitImageBounds(bounds)
        val availW = if (fitRect.width() >= minCropSizePx) fitRect.width() else bounds.width()
        val availH = if (fitRect.height() >= minCropSizePx) fitRect.height() else bounds.height()
        val centerX = if (fitRect.width() >= minCropSizePx) fitRect.centerX() else bounds.centerX()
        val centerY = if (fitRect.height() >= minCropSizePx) fitRect.centerY() else bounds.centerY()

        val aspect = targetAspectRatio
        val targetW: Float
        val targetH: Float
        if (aspect == null) {
            targetW = availW
            targetH = availH
        } else if (availW / availH > aspect) {
            targetH = availH
            targetW = targetH * aspect
        } else {
            targetW = availW
            targetH = targetW / aspect
        }

        cropRect.set(
            centerX - targetW / 2f,
            centerY - targetH / 2f,
            centerX + targetW / 2f,
            centerY + targetH / 2f
        )
        clampPan(bounds)
    }

    private fun computeFitImageBounds(bounds: RectF): RectF {
        val bmp = sourceBitmap ?: return RectF(bounds)
        if (bmp.width <= 0 || bmp.height <= 0) return RectF(bounds)
        val rotW = if (rotationDegrees % 180 == 0) bmp.width.toFloat() else bmp.height.toFloat()
        val rotH = if (rotationDegrees % 180 == 0) bmp.height.toFloat() else bmp.width.toFloat()
        val fitScale = min(bounds.width() / rotW, bounds.height() / rotH)
        val drawW = rotW * fitScale
        val drawH = rotH * fitScale
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        return RectF(cx - drawW / 2f, cy - drawH / 2f, cx + drawW / 2f, cy + drawH / 2f)
    }

    private fun computeTransform(bounds: RectF): Matrix? {
        val bmp = sourceBitmap ?: return null
        if (bmp.width <= 0 || bmp.height <= 0) return null

        val rotW = if (rotationDegrees % 180 == 0) bmp.width.toFloat() else bmp.height.toFloat()
        val rotH = if (rotationDegrees % 180 == 0) bmp.height.toFloat() else bmp.width.toFloat()
        val baseScale = min(bounds.width() / rotW, bounds.height() / rotH)
        val totalScale = baseScale * zoomScale

        val matrix = Matrix()
        matrix.postTranslate(-bmp.width / 2f, -bmp.height / 2f)
        if (rotationDegrees != 0) {
            matrix.postRotate(rotationDegrees.toFloat())
        }
        matrix.postScale(totalScale, totalScale)
        matrix.postTranslate(bounds.centerX() + panX, bounds.centerY() + panY)
        return matrix
    }

    private fun clampPan(bounds: RectF = activeStageBounds()) {
        val bmp = sourceBitmap ?: return
        if (bmp.width <= 0 || bmp.height <= 0 || cropRect.isEmpty) return

        val rotW = if (rotationDegrees % 180 == 0) bmp.width.toFloat() else bmp.height.toFloat()
        val rotH = if (rotationDegrees % 180 == 0) bmp.height.toFloat() else bmp.width.toFloat()
        val baseScale = min(bounds.width() / rotW, bounds.height() / rotH)
        val halfDrawW = (rotW * baseScale * zoomScale) / 2f
        val halfDrawH = (rotH * baseScale * zoomScale) / 2f

        val cx = bounds.centerX()
        val cy = bounds.centerY()

        // Allow free movement across stage when zoomed out, or clamp edges cleanly to cropRect when zoomed in
        val minCenterX = cropRect.right - halfDrawW
        val maxCenterX = cropRect.left + halfDrawW
        val targetCenterX = if (minCenterX <= maxCenterX) {
            (cx + panX).coerceIn(minCenterX, maxCenterX)
        } else {
            (cx + panX).coerceIn(maxCenterX, minCenterX)
        }
        panX = targetCenterX - cx

        val minCenterY = cropRect.bottom - halfDrawH
        val maxCenterY = cropRect.top + halfDrawH
        val targetCenterY = if (minCenterY <= maxCenterY) {
            (cy + panY).coerceIn(minCenterY, maxCenterY)
        } else {
            (cy + panY).coerceIn(maxCenterY, minCenterY)
        }
        panY = targetCenterY - cy
    }

    private fun activeStageBounds(): RectF {
        return if (stageRect.width() > 0f && stageRect.height() > 0f) {
            stageRect
        } else {
            RectF(0f, 0f, FALLBACK_STAGE_WIDTH, FALLBACK_STAGE_HEIGHT)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bounds = activeStageBounds()
        val matrix = computeTransform(bounds)
        val bmp = sourceBitmap
        if (bmp != null && !bmp.isRecycled && matrix != null) {
            imageMatrix.set(matrix)
            imageBounds.set(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat())
            imageMatrix.mapRect(imageBounds)
            canvas.drawBitmap(bmp, imageMatrix, bitmapPaint)
        }

        if (cropRect.isEmpty) return

        val w = width.toFloat()
        val h = height.toFloat()

        // Dark outer scrim outside the crop frame
        canvas.drawRect(0f, 0f, w, cropRect.top, scrimPaint)
        canvas.drawRect(0f, cropRect.bottom, w, h, scrimPaint)
        canvas.drawRect(0f, cropRect.top, cropRect.left, cropRect.bottom, scrimPaint)
        canvas.drawRect(cropRect.right, cropRect.top, w, cropRect.bottom, scrimPaint)

        // Rule-of-thirds guide grid
        val thirdW = cropRect.width() / 3f
        val thirdH = cropRect.height() / 3f
        canvas.drawLine(cropRect.left + thirdW, cropRect.top, cropRect.left + thirdW, cropRect.bottom, gridPaint)
        canvas.drawLine(cropRect.left + 2f * thirdW, cropRect.top, cropRect.left + 2f * thirdW, cropRect.bottom, gridPaint)
        canvas.drawLine(cropRect.left, cropRect.top + thirdH, cropRect.right, cropRect.top + thirdH, gridPaint)
        canvas.drawLine(cropRect.left, cropRect.top + 2f * thirdH, cropRect.right, cropRect.top + 2f * thirdH, gridPaint)

        // Outer crop border
        canvas.drawRect(cropRect, borderPaint)

        // L-shaped corner handles
        val l = cropRect.left
        val t = cropRect.top
        val r = cropRect.right
        val b = cropRect.bottom
        val arm = min(handleArmLenPx, min(cropRect.width(), cropRect.height()) / 3f)

        // Top-left
        canvas.drawLine(l, t, l + arm, t, handlePaint)
        canvas.drawLine(l, t, l, t + arm, handlePaint)
        // Top-right
        canvas.drawLine(r - arm, t, r, t, handlePaint)
        canvas.drawLine(r, t, r, t + arm, handlePaint)
        // Bottom-left
        canvas.drawLine(l, b - arm, l, b, handlePaint)
        canvas.drawLine(l, b, l + arm, b, handlePaint)
        // Bottom-right
        canvas.drawLine(r - arm, b, r, b, handlePaint)
        canvas.drawLine(r, b - arm, r, b, handlePaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (sourceBitmap == null) return false
        scaleDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                activePointerId = event.getPointerId(0)
                lastTouch.set(event.x, event.y)
                dragMode = resolveCornerHit(event.x, event.y)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                dragMode = DragMode.PAN
            }
            MotionEvent.ACTION_MOVE -> {
                if (scaleDetector.isInProgress) {
                    return true
                }
                val idx = event.findPointerIndex(activePointerId)
                if (idx < 0) return true
                val x = event.getX(idx)
                val y = event.getY(idx)
                val dx = x - lastTouch.x
                val dy = y - lastTouch.y
                lastTouch.set(x, y)

                when (dragMode) {
                    DragMode.PAN -> {
                        panX += dx
                        panY += dy
                        clampPan()
                        invalidate()
                    }
                    DragMode.TOP_LEFT,
                    DragMode.TOP_RIGHT,
                    DragMode.BOTTOM_LEFT,
                    DragMode.BOTTOM_RIGHT -> {
                        updateCropCorner(dragMode, dx, dy)
                        clampPan()
                        invalidate()
                    }
                    DragMode.NONE -> Unit
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                val pointerId = event.getPointerId(pointerIndex)
                if (pointerId == activePointerId) {
                    val newIndex = if (pointerIndex == 0) 1 else 0
                    if (newIndex < event.pointerCount) {
                        activePointerId = event.getPointerId(newIndex)
                        lastTouch.set(event.getX(newIndex), event.getY(newIndex))
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragMode = DragMode.NONE
                activePointerId = MotionEvent.INVALID_POINTER_ID
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    private fun resolveCornerHit(x: Float, y: Float): DragMode {
        val corners = listOf(
            DragMode.TOP_LEFT to PointF(cropRect.left, cropRect.top),
            DragMode.TOP_RIGHT to PointF(cropRect.right, cropRect.top),
            DragMode.BOTTOM_LEFT to PointF(cropRect.left, cropRect.bottom),
            DragMode.BOTTOM_RIGHT to PointF(cropRect.right, cropRect.bottom)
        )
        var bestMode = DragMode.PAN
        var bestDistSq = handleHitRadiusPx * handleHitRadiusPx
        for ((mode, pt) in corners) {
            val dx = x - pt.x
            val dy = y - pt.y
            val distSq = dx * dx + dy * dy
            if (distSq <= bestDistSq) {
                bestDistSq = distSq
                bestMode = mode
            }
        }
        return bestMode
    }

    private fun updateCropCorner(corner: DragMode, dx: Float, dy: Float) {
        val bounds = activeStageBounds()
        val aspect = targetAspectRatio
        val minW = minCropSizePx
        val minH = if (aspect != null) max(minCropSizePx, minCropSizePx / aspect) else minCropSizePx

        var left = cropRect.left
        var top = cropRect.top
        var right = cropRect.right
        var bottom = cropRect.bottom

        when (corner) {
            DragMode.TOP_LEFT -> {
                left = (left + dx).coerceIn(bounds.left, right - minW)
                top = (top + dy).coerceIn(bounds.top, bottom - minH)
                if (aspect != null) {
                    val maxW = min(right - bounds.left, (bottom - bounds.top) * aspect)
                    var newW = (right - left).coerceIn(minW, maxW)
                    var newH = newW / aspect
                    if (newH < minH) {
                        newH = minH
                        newW = newH * aspect
                    }
                    left = right - newW
                    top = bottom - newH
                }
            }
            DragMode.TOP_RIGHT -> {
                right = (right + dx).coerceIn(left + minW, bounds.right)
                top = (top + dy).coerceIn(bounds.top, bottom - minH)
                if (aspect != null) {
                    val maxW = min(bounds.right - left, (bottom - bounds.top) * aspect)
                    var newW = (right - left).coerceIn(minW, maxW)
                    var newH = newW / aspect
                    if (newH < minH) {
                        newH = minH
                        newW = newH * aspect
                    }
                    right = left + newW
                    top = bottom - newH
                }
            }
            DragMode.BOTTOM_LEFT -> {
                left = (left + dx).coerceIn(bounds.left, right - minW)
                bottom = (bottom + dy).coerceIn(top + minH, bounds.bottom)
                if (aspect != null) {
                    val maxW = min(right - bounds.left, (bounds.bottom - top) * aspect)
                    var newW = (right - left).coerceIn(minW, maxW)
                    var newH = newW / aspect
                    if (newH < minH) {
                        newH = minH
                        newW = newH * aspect
                    }
                    left = right - newW
                    bottom = top + newH
                }
            }
            DragMode.BOTTOM_RIGHT -> {
                right = (right + dx).coerceIn(left + minW, bounds.right)
                bottom = (bottom + dy).coerceIn(top + minH, bounds.bottom)
                if (aspect != null) {
                    val maxW = min(bounds.right - left, (bounds.bottom - top) * aspect)
                    var newW = (right - left).coerceIn(minW, maxW)
                    var newH = newW / aspect
                    if (newH < minH) {
                        newH = minH
                        newW = newH * aspect
                    }
                    right = left + newW
                    bottom = top + newH
                }
            }
            DragMode.PAN, DragMode.NONE -> return
        }

        cropRect.set(left, top, right, bottom)
    }

    /**
     * Renders the visible region inside [cropRect] into a clean bitmap capped at [maxOutputPx].
     */
    fun renderCroppedBitmap(maxOutputPx: Int = 1920): Bitmap? {
        val bmp = sourceBitmap ?: return null
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return null

        val bounds = activeStageBounds()
        if (cropRect.isEmpty) {
            resetCropRectForCurrentBounds()
        }
        val matrix = computeTransform(bounds) ?: return null

        val cropW = cropRect.width().coerceAtLeast(1f)
        val cropH = cropRect.height().coerceAtLeast(1f)
        val rotW = if (rotationDegrees % 180 == 0) bmp.width.toFloat() else bmp.height.toFloat()
        val rotH = if (rotationDegrees % 180 == 0) bmp.height.toFloat() else bmp.width.toFloat()
        val baseScale = min(bounds.width() / rotW, bounds.height() / rotH)
        val totalScale = (baseScale * zoomScale).coerceAtLeast(0.01f)

        val srcCropLongest = max(cropW / totalScale, cropH / totalScale)
        val targetLongest = srcCropLongest.coerceIn(MIN_OUTPUT_PX.toFloat(), maxOutputPx.toFloat())
        val viewLongest = max(cropW, cropH)
        val outScale = targetLongest / viewLongest

        val outW = (cropW * outScale).roundToInt().coerceIn(1, maxOutputPx)
        val outH = (cropH * outScale).roundToInt().coerceIn(1, maxOutputPx)

        val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(Color.BLACK)

        val drawMatrix = Matrix(matrix)
        drawMatrix.postTranslate(-cropRect.left, -cropRect.top)
        drawMatrix.postScale(outW / cropW, outH / cropH)
        canvas.drawBitmap(bmp, drawMatrix, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        return output
    }

    companion object {
        const val MIN_ZOOM = 1.0f
        const val MAX_ZOOM = 4.0f
        private const val MIN_OUTPUT_PX = 256
        private const val FALLBACK_STAGE_WIDTH = 1080f
        private const val FALLBACK_STAGE_HEIGHT = 1600f
    }
}
