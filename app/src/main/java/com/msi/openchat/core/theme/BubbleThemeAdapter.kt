package com.msi.openchat.core.theme

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.util.LruCache
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import com.example.databinding.FragmentChatBinding
import com.msi.openchat.core.ui.AppBackgroundManager

object BubbleThemeAdapter {

    private data class RadiiCacheKey(
        val cornerStyle: BubbleCornerStyle,
        val radiusBits: Int,
        val densityBits: Int,
        val isOutgoing: Boolean
    )

    private val radiiCache = object : LruCache<RadiiCacheKey, FloatArray>(16) {}

    fun buildCornerRadii(
        cornerStyle: BubbleCornerStyle,
        cornerRadiusDp: Float,
        density: Float,
        isOutgoing: Boolean
    ): FloatArray {
        val key = RadiiCacheKey(
            cornerStyle = cornerStyle,
            radiusBits = cornerRadiusDp.toRawBits(),
            densityBits = density.toRawBits(),
            isOutgoing = isOutgoing
        )
        radiiCache.get(key)?.let { return it }

        val radiusPx = cornerRadiusDp * density
        val built = when (cornerStyle) {
            BubbleCornerStyle.ROUNDED_TAIL -> {
                val tailPx = (cornerRadiusDp * 0.25f).coerceIn(2f, 8f) * density
                if (isOutgoing) {
                    floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, tailPx, tailPx, radiusPx, radiusPx)
                } else {
                    floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, tailPx, tailPx)
                }
            }
            BubbleCornerStyle.UNIFORM -> {
                floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, radiusPx)
            }
            BubbleCornerStyle.PILL -> {
                val pillPx = cornerRadiusDp.coerceAtLeast(22f) * density
                floatArrayOf(pillPx, pillPx, pillPx, pillPx, pillPx, pillPx, pillPx, pillPx)
            }
            BubbleCornerStyle.SHARP -> {
                val sharpPx = (cornerRadiusDp * 0.35f).coerceAtMost(6f) * density
                floatArrayOf(sharpPx, sharpPx, sharpPx, sharpPx, sharpPx, sharpPx, sharpPx, sharpPx)
            }
        }
        radiiCache.put(key, built)
        return built
    }

    fun applyBubbleDrawable(
        target: View,
        @ColorInt baseColor: Int,
        bubbleTheme: ResolvedBubbleTheme,
        isOutgoing: Boolean
    ) {
        val density = target.resources.displayMetrics.density
        val alpha = AppBackgroundManager.computeBubbleBackgroundAlpha(bubbleTheme.transparencyPercent)
        val effectiveColor = ColorUtils.setAlphaComponent(baseColor, alpha)
        val bg = (target.background?.mutate() as? GradientDrawable) ?: GradientDrawable()
        bg.shape = GradientDrawable.RECTANGLE
        bg.setColor(effectiveColor)
        bg.cornerRadii = buildCornerRadii(
            cornerStyle = bubbleTheme.cornerStyle,
            cornerRadiusDp = bubbleTheme.cornerRadiusDp,
            density = density,
            isOutgoing = isOutgoing
        )
        if (target.background !== bg) {
            target.background = bg
        }
    }

    fun applyPreviewBubbleTextView(
        textView: TextView,
        bubbleTheme: ResolvedBubbleTheme,
        isOutgoing: Boolean
    ) {
        val density = textView.resources.displayMetrics.density
        val bgColor = if (isOutgoing) bubbleTheme.outgoingBg else bubbleTheme.incomingBg
        val textColor = if (isOutgoing) bubbleTheme.outgoingText else bubbleTheme.incomingText

        applyBubbleDrawable(textView, bgColor, bubbleTheme, isOutgoing)
        textView.setTextColor(textColor)
        textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * bubbleTheme.sizeScale)

        val padH = (bubbleTheme.horizontalPaddingDp * bubbleTheme.sizeScale * density).toInt()
        val padV = (bubbleTheme.verticalPaddingDp * bubbleTheme.sizeScale * density).toInt()
        textView.setPaddingRelative(padH, padV, padH, padV)
    }

    fun applyTypingIndicator(binding: FragmentChatBinding, resolved: ResolvedTheme) {
        val bubbles = resolved.bubbles
        applyBubbleDrawable(
            target = binding.layoutTypingIndicator,
            baseColor = bubbles.incomingBg,
            bubbleTheme = bubbles,
            isOutgoing = false
        )
        binding.textTypingLabel.setTextColor(bubbles.timestampIncoming)
        binding.textTypingLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f * bubbles.sizeScale)

        val dotTint = ColorStateList.valueOf(bubbles.voiceAccent)
        binding.dotTyping1.backgroundTintList = dotTint
        binding.dotTyping2.backgroundTintList = dotTint
        binding.dotTyping3.backgroundTintList = dotTint
    }
}
