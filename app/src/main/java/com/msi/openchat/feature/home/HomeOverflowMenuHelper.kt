package com.msi.openchat.feature.home

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupWindow
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import com.example.R
import com.example.databinding.PopupHomeOverflowBinding
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ResolvedTheme

internal class HomeOverflowMenuHelper(
    private val fragment: Fragment,
    private val themeProvider: () -> ResolvedTheme,
    private val onFriendRequestsClick: () -> Unit,
    private val onSettingsClick: () -> Unit
) {
    private var activePopup: PopupWindow? = null
    private var activeBinding: PopupHomeOverflowBinding? = null

    fun showOverflowMenu(anchor: View, pendingRequestCount: Int) {
        dismiss()
        val ctx = fragment.requireContext()
        val resolved = themeProvider()
        val b = PopupHomeOverflowBinding.inflate(LayoutInflater.from(ctx))
        activeBinding = b

        stylePopup(b, resolved)
        bindPendingCount(b, pendingRequestCount)

        b.rowHomeOverflowFriendRequests.setOnClickListener {
            dismiss()
            onFriendRequestsClick()
        }

        b.rowHomeOverflowSettings.setOnClickListener {
            dismiss()
            onSettingsClick()
        }

        val density = ctx.resources.displayMetrics.density
        val targetWidthPx = (272f * density).toInt()
        b.root.measure(
            View.MeasureSpec.makeMeasureSpec(targetWidthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popupWidth = b.root.measuredWidth.coerceAtLeast((256f * density).toInt())
        val popup = PopupWindow(
            b.root,
            popupWidth,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            elevation = 12f * density
            setOnDismissListener {
                if (activePopup === this) {
                    activePopup = null
                    activeBinding = null
                }
            }
        }
        activePopup = popup

        val xOffset = anchor.width - popupWidth - (8f * density).toInt()
        val yOffset = (4f * density).toInt()
        popup.showAsDropDown(anchor, xOffset, yOffset, Gravity.TOP or Gravity.START)
    }

    fun updatePendingCount(pendingRequestCount: Int) {
        val b = activeBinding ?: return
        if (activePopup?.isShowing == true) {
            bindPendingCount(b, pendingRequestCount)
        }
    }

    fun isShowing(): Boolean = activePopup?.isShowing == true

    fun dismiss() {
        activePopup?.dismiss()
        activePopup = null
        activeBinding = null
    }

    private fun bindPendingCount(b: PopupHomeOverflowBinding, pendingRequestCount: Int) {
        val ctx = b.root.context
        if (pendingRequestCount > 0) {
            b.badgeHomeOverflowRequestCount.visibility = View.VISIBLE
            b.badgeHomeOverflowRequestCount.text = pendingRequestCount.toString()
            b.textHomeOverflowRequestsSub.text =
                ctx.getString(R.string.home_overflow_requests_pending_count, pendingRequestCount)
        } else {
            b.badgeHomeOverflowRequestCount.visibility = View.GONE
            b.textHomeOverflowRequestsSub.setText(R.string.home_overflow_requests_desc)
        }
    }

    private fun stylePopup(b: PopupHomeOverflowBinding, resolved: ResolvedTheme) {
        val g = resolved.global
        val h = resolved.home
        val cardBg = ColorUtils.setAlphaComponent(g.surface, if (resolved.glass.enabled) 244 else 255)
        GlassEffectStyler.styleCard(
            card = b.cardHomeOverflow,
            resolved = resolved,
            customBg = cardBg,
            customBorder = g.divider,
            cornerRadiusDp = 20f,
            preserveExactBg = true
        )

        b.dividerHomeOverflow.setBackgroundColor(ColorUtils.setAlphaComponent(g.divider, 140))

        b.labelHomeOverflowRequests.setTextColor(g.primaryText)
        b.labelHomeOverflowSettings.setTextColor(g.primaryText)
        b.textHomeOverflowRequestsSub.setTextColor(g.secondaryText)
        b.textHomeOverflowSettingsSub.setTextColor(g.secondaryText)

        b.iconHomeOverflowRequests.imageTintList = ColorStateList.valueOf(g.primary)
        b.iconHomeOverflowSettings.imageTintList = ColorStateList.valueOf(g.primary)
        b.chevronHomeOverflowRequests.imageTintList = ColorStateList.valueOf(g.secondaryText)
        b.chevronHomeOverflowSettings.imageTintList = ColorStateList.valueOf(g.secondaryText)

        b.badgeHomeOverflowRequestCount.backgroundTintList = ColorStateList.valueOf(h.badgeBg)
        b.badgeHomeOverflowRequestCount.setTextColor(h.badgeText)
    }
}
