package com.msi.openchat.core.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.example.R
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.motion.AppMotion
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ResolvedTheme
import kotlin.math.roundToInt

/**
 * Unified minimal Material 3 overflow popup menu with frosted translucent glass surface,
 * safe API 31+ cross-window backdrop blur, and smooth emphasized entrance/exit animations.
 */
object OverflowMenuPopup {

    data class Item(
        val id: Int,
        val title: CharSequence,
        @param:DrawableRes val iconRes: Int = 0,
        val badgeText: String? = null,
        val isDestructive: Boolean = false,
        val dividerAbove: Boolean = false,
        val onClick: () -> Unit
    )

    @JvmStatic
    @JvmOverloads
    fun show(
        anchor: View,
        items: List<Item>,
        hostWindow: Window? = null,
        resolved: ResolvedTheme = ServiceLocator.themeRuntime.resolvedTheme.value,
        onDismiss: (() -> Unit)? = null
    ): PopupWindow? {
        if (items.isEmpty()) return null
        val ctx = anchor.context
        val density = ctx.resources.displayMetrics.density
        val g = resolved.global

        val outerCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(density, 6f), 0, dp(density, 6f))
        }
        GlassEffectStyler.stylePopupMenuContainer(
            view = outerCard,
            resolved = resolved,
            hostWindow = hostWindow,
            cornerRadiusDp = 16f
        )

        val rowsContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val selectableBgResId = resolveSelectableItemBackground(ctx)
        val dividerColor = ColorUtils.setAlphaComponent(g.divider, 130)
        val iconPx = dp(density, 18f)
        val minTouchPx = ctx.resources.getDimensionPixelSize(R.dimen.oc_min_touch_target)
            .coerceAtLeast(dp(density, 48f))
        val hPadPx = dp(density, 14f)
        val vPadPx = dp(density, 8f)

        var activePopup: PopupWindow? = null

        items.forEachIndexed { index, item ->
            if (item.dividerAbove && index > 0) {
                val divider = View(ctx).apply {
                    setBackgroundColor(dividerColor)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(density, 0.75f).coerceAtLeast(1)
                    ).apply {
                        setMargins(hPadPx, dp(density, 3f), hPadPx, dp(density, 3f))
                    }
                }
                rowsContainer.addView(divider)
            }

            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = minTouchPx
                setPadding(hPadPx, vPadPx, hPadPx, vPadPx)
                isClickable = true
                isFocusable = true
                contentDescription = item.title
                tag = "overflow_menu_item_${item.id}"
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                if (selectableBgResId != 0) {
                    foreground = ContextCompat.getDrawable(ctx, selectableBgResId)
                }
            }

            val tintColor = if (item.isDestructive) g.error else g.primary
            val textColor = if (item.isDestructive) g.error else g.primaryText

            if (item.iconRes != 0) {
                val icon = ImageView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(iconPx, iconPx).apply {
                        marginEnd = dp(density, 12f)
                    }
                    setImageResource(item.iconRes)
                    imageTintList = ColorStateList.valueOf(tintColor)
                    contentDescription = null
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                row.addView(icon)
            }

            val label = TextView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                )
                text = item.title
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            row.addView(label)

            val badgeStr = item.badgeText?.trim()
            if (!badgeStr.isNullOrEmpty()) {
                val badge = TextView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        marginStart = dp(density, 8f)
                    }
                    minWidth = dp(density, 20f)
                    minHeight = dp(density, 20f)
                    gravity = Gravity.CENTER
                    setPadding(dp(density, 6f), dp(density, 1f), dp(density, 6f), dp(density, 1f))
                    text = badgeStr
                    setTextColor(g.onPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(Typeface.DEFAULT_BOLD)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 999f * density
                        setColor(g.primary)
                    }
                }
                row.addView(badge)
            }

            row.setOnClickListener {
                activePopup?.dismiss()
                item.onClick()
            }
            rowsContainer.addView(row)
        }

        val displayMetrics = ctx.resources.displayMetrics
        val minWidth = dp(density, 208f)
        val maxWidth = dp(density, 256f).coerceAtMost((displayMetrics.widthPixels - dp(density, 32f)).coerceAtLeast(minWidth))

        rowsContainer.measure(
            View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popupWidth = rowsContainer.measuredWidth.coerceIn(minWidth, maxWidth)
        val maxMenuHeight = ((displayMetrics.heightPixels * 0.62f).roundToInt()).coerceAtLeast(dp(density, 240f))

        val bodyView: View = if (rowsContainer.measuredHeight > maxMenuHeight) {
            ScrollView(ctx).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    maxMenuHeight
                )
                addView(rowsContainer)
            }
        } else {
            rowsContainer
        }
        outerCard.addView(bodyView)

        outerCard.measure(
            View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val measuredHeight = outerCard.measuredHeight.coerceAtLeast(minTouchPx)

        val popup = PopupWindow(
            outerCard,
            popupWidth,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            elevation = 10f * density
            animationStyle = if (AppMotion.isSystemReducedMotion(ctx)) {
                0
            } else {
                R.style.Style_OpenChat_OverflowPopupAnimations
            }
            setOnDismissListener {
                onDismiss?.invoke()
            }
        }
        activePopup = popup

        val anchorLoc = IntArray(2)
        anchor.getLocationOnScreen(anchorLoc)
        val anchorCenterX = anchorLoc[0] + anchor.width / 2
        val isRightAnchored = anchorCenterX >= displayMetrics.widthPixels / 2 || anchorLoc[0] == 0
        val desiredXOffset = if (isRightAnchored) {
            anchor.width - popupWidth - dp(density, 4f)
        } else {
            0
        }
        val marginPx = dp(density, 12f)
        val clampedXOffset = if (anchorLoc[0] != 0 || anchorLoc[1] != 0) {
            val targetLeft = (anchorLoc[0] + desiredXOffset)
                .coerceIn(marginPx, (displayMetrics.widthPixels - popupWidth - marginPx).coerceAtLeast(marginPx))
            targetLeft - anchorLoc[0]
        } else {
            desiredXOffset
        }

        val spaceBelow = displayMetrics.heightPixels - (anchorLoc[1] + anchor.height)
        val showAbove = anchorLoc[1] > measuredHeight + marginPx && spaceBelow < measuredHeight + dp(density, 16f)
        val yOffset = if (showAbove) {
            -(anchor.height + measuredHeight + dp(density, 6f))
        } else {
            dp(density, 4f)
        }

        AppBlurHelper.applyPopupRegionBlur(
            cardView = outerCard,
            hostWindow = hostWindow,
            anchor = anchor,
            xOffsetPx = clampedXOffset,
            yOffsetPx = yOffset,
            popupWidthPx = popupWidth,
            popupHeightPx = measuredHeight,
            resolved = resolved,
            cornerRadiusDp = 16f
        )

        popup.showAsDropDown(anchor, clampedXOffset, yOffset, Gravity.TOP or Gravity.START)
        AppMotion.animateOverflowPopupContent(rowsContainer)
        return popup
    }

    private fun resolveSelectableItemBackground(ctx: Context): Int {
        val out = TypedValue()
        return if (ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)) {
            out.resourceId
        } else {
            0
        }
    }

    private fun dp(density: Float, dp: Float): Int {
        return (dp * density).roundToInt()
    }
}
