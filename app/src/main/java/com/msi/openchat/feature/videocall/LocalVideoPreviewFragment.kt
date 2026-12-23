package com.msi.openchat.feature.videocall

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import androidx.fragment.app.Fragment
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import com.example.R
import com.example.databinding.FragmentLocalVideoPreviewBinding
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Dedicated Fragment for the local WebRTC self-view camera preview:
 * - Zero black bars (`SCALE_ASPECT_FILL` + transparent backing + `0dp` elevation).
 * - Smooth rounded corners via `ViewOutlineProvider` clipping.
 * - Smooth animated morph between FULLSCREEN (outgoing call) and FLOATING OVERLAY (connected call)
 *   using GPU transforms + outline clipping so the underlying SurfaceView never reallocates buffers per frame.
 * - Silky lag-free drag-to-reposition with magnetic corner snapping and smooth pinch-to-zoom.
 */
class LocalVideoPreviewFragment : Fragment() {

    private var _binding: FragmentLocalVideoPreviewBinding? = null
    private val binding get() = _binding!!

    private var onRendererReady: ((SurfaceViewRenderer) -> Unit)? = null
    private var onPreviewTap: (() -> Unit)? = null
    private var isFullscreen: Boolean = false
    private var isCameraEnabled: Boolean = true
    private var currentCornerRadiusPx: Float = 0f
    private var morphAnimator: ValueAnimator? = null
    private var morphVisualWidth: Float? = null
    private var morphVisualHeight: Float? = null
    private var morphVisualX: Float? = null
    private var morphVisualY: Float? = null
    private var pendingLayoutParent: View? = null
    private var pendingLayoutRunnable: Runnable? = null
    private var pendingResizeCenterX: Float? = null
    private var pendingResizeCenterY: Float? = null
    private var hasDraggedPreview = false

    fun setOnRendererReadyListener(listener: (SurfaceViewRenderer) -> Unit) {
        onRendererReady = listener
        _binding?.localVideoView?.let { listener(it) }
    }

    fun setOnPreviewTapListener(listener: (() -> Unit)?) {
        onPreviewTap = listener
    }

    fun getLocalVideoView(): SurfaceViewRenderer? = _binding?.localVideoView

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentLocalVideoPreviewBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val density = resources.displayMetrics.density
        currentCornerRadiusPx = if (isFullscreen) 0f else LocalVideoPreviewLayoutHelper.CORNER_RADIUS_DP * density

        // Set z-order once before window attachment so SurfaceView never churns mid-call.
        binding.localVideoView.setZOrderMediaOverlay(true)
        binding.localVideoView.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
        binding.cardLocalPreview.contentDescription = getString(R.string.call_video_swap_cd)
        applyRoundedCorners(currentCornerRadiusPx)
        binding.layoutLocalCameraOff.visibility = if (isCameraEnabled) View.GONE else View.VISIBLE

        setupGestures()
        onRendererReady?.invoke(binding.localVideoView)
    }

    fun setCameraEnabled(enabled: Boolean) {
        isCameraEnabled = enabled
        _binding?.layoutLocalCameraOff?.visibility = if (enabled) View.GONE else View.VISIBLE
    }

    fun applyRoundedCorners(cornerRadiusPx: Float) {
        currentCornerRadiusPx = cornerRadiusPx
        val b = _binding ?: return
        LocalVideoPreviewLayoutHelper.applySmoothRoundedCorners(b.cardLocalPreview, cornerRadiusPx)
        LocalVideoPreviewLayoutHelper.applySmoothRoundedCorners(b.localVideoView, cornerRadiusPx)
        LocalVideoPreviewLayoutHelper.applySmoothRoundedCorners(b.layoutLocalCameraOff, cornerRadiusPx)
    }

    private fun applyClippedOutline(
        container: View,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        cornerRadiusPx: Float
    ) {
        val b = _binding ?: return
        LocalVideoPreviewLayoutHelper.applyClippedRoundedRect(container, left, top, right, bottom, cornerRadiusPx)
        LocalVideoPreviewLayoutHelper.applyClippedRoundedRect(b.cardLocalPreview, left, top, right, bottom, cornerRadiusPx)
        LocalVideoPreviewLayoutHelper.applyClippedRoundedRect(b.localVideoView, left, top, right, bottom, cornerRadiusPx)
        LocalVideoPreviewLayoutHelper.applyClippedRoundedRect(b.layoutLocalCameraOff, left, top, right, bottom, cornerRadiusPx)
    }

    private fun commitContainerLayout(
        container: View,
        width: Int,
        height: Int,
        x: Float,
        y: Float,
        cornerRadiusPx: Float
    ) {
        container.scaleX = 1f
        container.scaleY = 1f
        container.pivotX = 0f
        container.pivotY = 0f
        val lp = container.layoutParams
        if (lp.width != width || lp.height != height) {
            lp.width = width
            lp.height = height
            container.layoutParams = lp
        }
        container.x = x
        container.y = y
        applyRoundedCorners(cornerRadiusPx)
        LocalVideoPreviewLayoutHelper.applySmoothRoundedCorners(container, cornerRadiusPx)
    }

    private fun clearMorphVisualState() {
        morphVisualWidth = null
        morphVisualHeight = null
        morphVisualX = null
        morphVisualY = null
    }

    private fun cancelPendingLayoutMode() {
        val r = pendingLayoutRunnable ?: return
        pendingLayoutParent?.removeCallbacks(r)
        pendingLayoutRunnable = null
        pendingLayoutParent = null
    }

    /**
     * Smoothly morphs the hosting container view between full-bleed self camera (outgoing call)
     * and the rounded-corner floating bottom-right overlay (connected call) without mutating
     * `layoutParams` on every animation frame (preventing SurfaceView BLASTBufferQueue rejections).
     */
    fun applyLayoutMode(
        container: View,
        parent: View,
        fullscreen: Boolean,
        animate: Boolean
    ) {
        cancelPendingLayoutMode()

        val startW = (morphVisualWidth?.roundToInt()
            ?: container.width.takeIf { it > 0 }
            ?: container.layoutParams.width).coerceAtLeast(1)
        val startH = (morphVisualHeight?.roundToInt()
            ?: container.height.takeIf { it > 0 }
            ?: container.layoutParams.height).coerceAtLeast(1)
        val startX = morphVisualX ?: container.x
        val startY = morphVisualY ?: container.y
        val startRadius = currentCornerRadiusPx

        isFullscreen = fullscreen
        morphAnimator?.cancel()
        morphAnimator = null
        clearMorphVisualState()

        val density = resources.displayMetrics.density
        val parentW = parent.width
        val parentH = parent.height

        if (parentW <= 0 || parentH <= 0) {
            // Defer until parent has measured bounds
            val deferred = Runnable {
                pendingLayoutRunnable = null
                pendingLayoutParent = null
                if (_binding != null && isAdded) {
                    applyLayoutMode(container, parent, isFullscreen, animate = false)
                }
            }
            pendingLayoutParent = parent
            pendingLayoutRunnable = deferred
            parent.post(deferred)
            return
        }

        val targetW: Int
        val targetH: Int
        val targetX: Float
        val targetY: Float
        val targetRadius: Float

        if (fullscreen) {
            targetW = parentW
            targetH = parentH
            targetX = 0f
            targetY = 0f
            targetRadius = 0f
        } else {
            val baseW = resources.getDimensionPixelSize(R.dimen.oc_video_local_preview_width)
            val baseH = resources.getDimensionPixelSize(R.dimen.oc_video_local_preview_height)
            val endMargin = resources.getDimensionPixelSize(R.dimen.oc_page_padding_h)
            val bottomMargin = resources.getDimensionPixelSize(R.dimen.oc_video_local_preview_margin_bottom)
            targetW = baseW
            targetH = baseH
            targetX = (parentW - baseW - endMargin).toFloat().coerceAtLeast(0f)
            targetY = (parentH - baseH - bottomMargin).toFloat().coerceAtLeast(0f)
            targetRadius = LocalVideoPreviewLayoutHelper.CORNER_RADIUS_DP * density
        }

        if (!animate || (startW == targetW && startH == targetH && startX == targetX && startY == targetY)) {
            commitContainerLayout(container, targetW, targetH, targetX, targetY, targetRadius)
            return
        }

        // Keep layoutParams at the larger of start/target during the entire morph so
        // the SurfaceView buffer queue resizes at most ONCE (never per frame).
        val isGrowing = targetW.toLong() * targetH.toLong() > startW.toLong() * startH.toLong()
        val surfaceWInt = if (isGrowing) targetW else startW
        val surfaceHInt = if (isGrowing) targetH else startH
        val surfaceW = surfaceWInt.toFloat()
        val surfaceH = surfaceHInt.toFloat()

        if (isGrowing) {
            val lp = container.layoutParams
            if (lp.width != surfaceWInt || lp.height != surfaceHInt) {
                lp.width = surfaceWInt
                lp.height = surfaceHInt
                container.layoutParams = lp
            }
        }

        fun applyMorphFrame(fraction: Float) {
            val curW = (startW + (targetW - startW) * fraction).coerceAtLeast(1f)
            val curH = (startH + (targetH - startH) * fraction).coerceAtLeast(1f)
            val curX = startX + (targetX - startX) * fraction
            val curY = startY + (targetY - startY) * fraction
            val curR = startRadius + (targetRadius - startRadius) * fraction

            morphVisualWidth = curW
            morphVisualHeight = curH
            morphVisualX = curX
            morphVisualY = curY
            currentCornerRadiusPx = curR

            val uniformScale = maxOf(curW / surfaceW, curH / surfaceH).coerceAtLeast(0.01f)
            val unscaledClipW = (curW / uniformScale).coerceIn(1f, surfaceW)
            val unscaledClipH = (curH / uniformScale).coerceIn(1f, surfaceH)
            val clipLeft = ((surfaceW - unscaledClipW) / 2f).roundToInt()
            val clipTop = ((surfaceH - unscaledClipH) / 2f).roundToInt()
            val clipRight = (clipLeft + unscaledClipW.roundToInt()).coerceAtMost(surfaceWInt)
            val clipBottom = (clipTop + unscaledClipH.roundToInt()).coerceAtMost(surfaceHInt)
            val clipRadius = (curR / uniformScale).coerceAtLeast(0f)

            container.pivotX = surfaceW / 2f
            container.pivotY = surfaceH / 2f
            container.scaleX = uniformScale
            container.scaleY = uniformScale
            container.x = curX + (curW - surfaceW) / 2f
            container.y = curY + (curH - surfaceH) / 2f
            applyClippedOutline(container, clipLeft, clipTop, clipRight, clipBottom, clipRadius)
        }

        // Apply frame 0 synchronously so there is no visual pop before the first tick.
        applyMorphFrame(0f)

        var wasCancelled = false
        morphAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420L
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener { anim ->
                if (_binding == null || !isAdded) {
                    anim.cancel()
                    return@addUpdateListener
                }
                applyMorphFrame(anim.animatedValue as Float)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    wasCancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    morphAnimator = null
                    clearMorphVisualState()
                    if (!wasCancelled && _binding != null && isAdded) {
                        commitContainerLayout(container, targetW, targetH, targetX, targetY, targetRadius)
                    }
                }
            })
            start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupGestures() {
        val density = resources.displayMetrics.density
        val touchSlop = ViewConfiguration.get(requireContext()).scaledTouchSlop.toFloat()
        val snapInterpolator = DecelerateInterpolator()

        var isPinching = false
        var justFinishedPinch = false
        var needReanchorDrag = false
        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f

        var pinchBaseWidthPx = 0
        var pinchScaleFactor = 1f
        var pinchMinScale = 0.5f
        var pinchMaxScale = 2.2f
        var pinchCenterX = 0f
        var pinchCenterY = 0f

        // Operate on the host FragmentContainerView so drag & resize move cleanly with zero clipping jitter
        val targetView: View = (view?.parent as? View) ?: binding.cardLocalPreview
        val parentView: View = (targetView.parent as? View) ?: binding.cardLocalPreview

        targetView.addOnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val sizeChanged = (right - left) != (oldRight - oldLeft) || (bottom - top) != (oldBottom - oldTop)
            val boundsChanged = sizeChanged || left != oldLeft || top != oldTop
            if (sizeChanged && !isFullscreen && morphAnimator?.isRunning != true) {
                applyRoundedCorners(currentCornerRadiusPx)
                LocalVideoPreviewLayoutHelper.applySmoothRoundedCorners(v, currentCornerRadiusPx)
            }
            val cx = pendingResizeCenterX
            val cy = pendingResizeCenterY
            if (boundsChanged && cx != null && cy != null) {
                pendingResizeCenterX = null
                pendingResizeCenterY = null
                val pos = LocalVideoPreviewLayoutHelper.calculateCenteredPosition(
                    centerX = cx,
                    centerY = cy,
                    widthPx = v.width,
                    heightPx = v.height,
                    parentWidthPx = parentView.width,
                    parentHeightPx = parentView.height
                )
                v.x = pos.x
                v.y = pos.y
            }
        }

        val scaleDetector = ScaleGestureDetector(
            requireContext(),
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                    if (isFullscreen) return false
                    targetView.animate().cancel()
                    isPinching = true
                    justFinishedPinch = false
                    hasDraggedPreview = false
                    pinchBaseWidthPx = (targetView.width.takeIf { it > 0 } ?: targetView.layoutParams.width).coerceAtLeast(1)
                    val minSize = LocalVideoPreviewLayoutHelper.calculateScaledSize(
                        currentWidthPx = pinchBaseWidthPx,
                        scaleFactor = 0.01f,
                        density = density,
                        parentWidthPx = parentView.width,
                        parentHeightPx = parentView.height
                    )
                    val maxSize = LocalVideoPreviewLayoutHelper.calculateScaledSize(
                        currentWidthPx = pinchBaseWidthPx,
                        scaleFactor = 100f,
                        density = density,
                        parentWidthPx = parentView.width,
                        parentHeightPx = parentView.height
                    )
                    pinchMinScale = (minSize.widthPx.toFloat() / pinchBaseWidthPx).coerceAtMost(1f)
                    pinchMaxScale = (maxSize.widthPx.toFloat() / pinchBaseWidthPx).coerceAtLeast(1f)
                    pinchCenterX = targetView.x + targetView.width / 2f
                    pinchCenterY = targetView.y + targetView.height / 2f
                    pinchScaleFactor = 1f
                    targetView.pivotX = targetView.width / 2f
                    targetView.pivotY = targetView.height / 2f
                    return true
                }

                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val step = detector.scaleFactor
                    if (!step.isFinite() || step <= 0f) return false
                    val nextScale = (pinchScaleFactor * step).coerceIn(pinchMinScale, pinchMaxScale)
                    if (abs(nextScale - pinchScaleFactor) >= 0.001f) {
                        pinchScaleFactor = nextScale
                        targetView.scaleX = nextScale
                        targetView.scaleY = nextScale
                    }
                    return true
                }

                override fun onScaleEnd(detector: ScaleGestureDetector) {
                    val targetSize = LocalVideoPreviewLayoutHelper.calculateScaledSize(
                        currentWidthPx = pinchBaseWidthPx.coerceAtLeast(1),
                        scaleFactor = pinchScaleFactor,
                        density = density,
                        parentWidthPx = parentView.width,
                        parentHeightPx = parentView.height
                    )
                    targetView.scaleX = 1f
                    targetView.scaleY = 1f

                    val lp = targetView.layoutParams
                    if (lp.width != targetSize.widthPx || lp.height != targetSize.heightPx) {
                        pendingResizeCenterX = pinchCenterX
                        pendingResizeCenterY = pinchCenterY
                        lp.width = targetSize.widthPx
                        lp.height = targetSize.heightPx
                        targetView.layoutParams = lp
                    } else if (parentView.width > 0 && parentView.height > 0) {
                        val pos = LocalVideoPreviewLayoutHelper.calculateCenteredPosition(
                            centerX = pinchCenterX,
                            centerY = pinchCenterY,
                            widthPx = targetView.width,
                            heightPx = targetView.height,
                            parentWidthPx = parentView.width,
                            parentHeightPx = parentView.height
                        )
                        targetView.x = pos.x
                        targetView.y = pos.y
                    }
                    isPinching = false
                    justFinishedPinch = true
                    hasDraggedPreview = false
                }
            }
        )

        binding.cardLocalPreview.setOnTouchListener { _, event ->
            if (isFullscreen) return@setOnTouchListener false
            scaleDetector.onTouchEvent(event)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    targetView.animate().cancel()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    hasDraggedPreview = false
                    justFinishedPinch = false
                    needReanchorDrag = false
                    true
                }

                MotionEvent.ACTION_POINTER_DOWN -> {
                    hasDraggedPreview = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (isPinching || scaleDetector.isInProgress || event.pointerCount > 1) {
                        return@setOnTouchListener true
                    }
                    if (justFinishedPinch) {
                        needReanchorDrag = true
                        justFinishedPinch = false
                        return@setOnTouchListener true
                    }
                    if (needReanchorDrag) {
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                        needReanchorDrag = false
                        return@setOnTouchListener true
                    }

                    val dx = event.rawX - lastRawX
                    val dy = event.rawY - lastRawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY

                    if (!hasDraggedPreview && hypot((event.rawX - downRawX).toDouble(), (event.rawY - downRawY).toDouble()) > touchSlop) {
                        hasDraggedPreview = true
                    }
                    if (hasDraggedPreview) {
                        val maxX = (parentView.width - targetView.width).coerceAtLeast(0).toFloat()
                        val maxY = (parentView.height - targetView.height).coerceAtLeast(0).toFloat()
                        targetView.x = (targetView.x + dx).coerceIn(0f, maxX)
                        targetView.y = (targetView.y + dy).coerceIn(0f, maxY)
                    }
                    true
                }

                MotionEvent.ACTION_POINTER_UP -> {
                    if (event.pointerCount <= 2) {
                        needReanchorDrag = true
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val wasCleanTap = event.actionMasked == MotionEvent.ACTION_UP &&
                        !hasDraggedPreview && !isPinching && !justFinishedPinch && !needReanchorDrag
                    if (hasDraggedPreview && !isPinching) {
                        val edgeMargin = 14f * density
                        val topMargin = 88f * density
                        val bottomMargin = 112f * density
                        val maxX = (parentView.width - targetView.width - edgeMargin).coerceAtLeast(edgeMargin)
                        val maxY = (parentView.height - targetView.height - bottomMargin).coerceAtLeast(topMargin)

                        val centerX = targetView.x + targetView.width / 2f
                        val centerY = targetView.y + targetView.height / 2f
                        val snapX = if (centerX < parentView.width / 2f) edgeMargin else maxX
                        val snapY = if (centerY < parentView.height * 0.42f) topMargin else maxY

                        targetView.animate()
                            .x(snapX)
                            .y(snapY)
                            .setDuration(260L)
                            .setInterpolator(snapInterpolator)
                            .start()
                    } else if (wasCleanTap) {
                        binding.cardLocalPreview.performClick()
                        onPreviewTap?.invoke()
                    }
                    hasDraggedPreview = false
                    justFinishedPinch = false
                    needReanchorDrag = false
                    true
                }

                else -> false
            }
        }
    }

    override fun onDestroyView() {
        cancelPendingLayoutMode()
        morphAnimator?.cancel()
        morphAnimator = null
        clearMorphVisualState()
        _binding = null
        super.onDestroyView()
    }
}
