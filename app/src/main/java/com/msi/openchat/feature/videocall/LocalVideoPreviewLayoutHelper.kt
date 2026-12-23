package com.msi.openchat.feature.videocall

import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import kotlin.math.roundToInt

/**
 * Pure layout & outline helper for the draggable, pinch-resizable local self-view preview.
 */
object LocalVideoPreviewLayoutHelper {

    const val ASPECT_RATIO_WIDTH_TO_HEIGHT = 110f / 160f
    const val DEFAULT_WIDTH_DP = 110f
    const val MIN_WIDTH_DP = 76f
    const val MAX_WIDTH_DP = 240f
    const val CORNER_RADIUS_DP = 18f

    data class PreviewSize(
        val widthPx: Int,
        val heightPx: Int
    )

    data class PreviewPosition(
        val x: Float,
        val y: Float
    )

    fun calculateScaledSize(
        currentWidthPx: Int,
        scaleFactor: Float,
        density: Float,
        parentWidthPx: Int,
        parentHeightPx: Int
    ): PreviewSize {
        val safeDensity = density.coerceAtLeast(1f)
        val safeScale = if (scaleFactor.isFinite() && scaleFactor > 0f) scaleFactor else 1f
        val minWidthPx = (MIN_WIDTH_DP * safeDensity).roundToInt().coerceAtLeast(1)

        val defaultMaxWidthPx = (MAX_WIDTH_DP * safeDensity).roundToInt()
        val maxWidthByParent = if (parentWidthPx > 0) {
            (parentWidthPx * 0.60f).roundToInt().coerceAtLeast(minWidthPx)
        } else {
            defaultMaxWidthPx
        }
        val maxWidthByParentHeight = if (parentHeightPx > 0) {
            val maxHeightPx = (parentHeightPx * 0.50f)
            (maxHeightPx * ASPECT_RATIO_WIDTH_TO_HEIGHT).roundToInt().coerceAtLeast(minWidthPx)
        } else {
            defaultMaxWidthPx
        }

        val effectiveMaxWidthPx = minOf(defaultMaxWidthPx, maxWidthByParent, maxWidthByParentHeight)
            .coerceAtLeast(minWidthPx)

        val rawTargetWidth = (currentWidthPx * safeScale).roundToInt()
        val clampedWidth = rawTargetWidth.coerceIn(minWidthPx, effectiveMaxWidthPx)
        val clampedHeight = (clampedWidth / ASPECT_RATIO_WIDTH_TO_HEIGHT).roundToInt().coerceAtLeast(1)
        return PreviewSize(widthPx = clampedWidth, heightPx = clampedHeight)
    }

    fun calculateCenteredPosition(
        centerX: Float,
        centerY: Float,
        widthPx: Int,
        heightPx: Int,
        parentWidthPx: Int,
        parentHeightPx: Int
    ): PreviewPosition {
        val maxX = (parentWidthPx - widthPx).coerceAtLeast(0).toFloat()
        val maxY = (parentHeightPx - heightPx).coerceAtLeast(0).toFloat()
        val x = (centerX - (widthPx / 2f)).coerceIn(0f, maxX)
        val y = (centerY - (heightPx / 2f)).coerceIn(0f, maxY)
        return PreviewPosition(x = x, y = y)
    }

    fun applySmoothRoundedCorners(view: View, cornerRadiusPx: Float) {
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(target: View, outline: Outline) {
                if (target.width > 0 && target.height > 0) {
                    outline.setRoundRect(0, 0, target.width, target.height, cornerRadiusPx)
                }
            }
        }
        view.clipToOutline = true
        view.invalidateOutline()
    }

    fun applyClippedRoundedRect(
        view: View,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        cornerRadiusPx: Float
    ) {
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(target: View, outline: Outline) {
                if (target.width <= 0 || target.height <= 0) return
                val clampedLeft = left.coerceIn(0, target.width)
                val clampedTop = top.coerceIn(0, target.height)
                val clampedRight = right.coerceIn(clampedLeft, target.width)
                val clampedBottom = bottom.coerceIn(clampedTop, target.height)
                if (clampedRight > clampedLeft && clampedBottom > clampedTop) {
                    outline.setRoundRect(
                        clampedLeft,
                        clampedTop,
                        clampedRight,
                        clampedBottom,
                        cornerRadiusPx.coerceAtLeast(0f)
                    )
                }
            }
        }
        view.clipToOutline = true
        view.invalidateOutline()
    }
}
