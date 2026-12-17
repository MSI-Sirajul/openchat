package com.msi.openchat.core.theme

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.view.Window
import android.widget.Button
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import com.example.R
import com.google.android.material.card.MaterialCardView
import com.msi.openchat.core.ui.AppBlurHelper
import kotlin.math.roundToInt

/**
 * Global Glassmorphism styler applying translucent frosted surfaces, luminous hairline rims,
 * and API 31+ backdrop blur-behind across cards, panels, and dialogs.
 */
object GlassEffectStyler {

    @JvmStatic
    @ColorInt
    fun computeGlassSurfaceColor(
        @ColorInt baseColor: Int,
        resolved: ResolvedTheme,
        isDialog: Boolean = false,
        preserveExact: Boolean = false
    ): Int {
        if (preserveExact || !resolved.glass.enabled) return baseColor
        if (baseColor == Color.TRANSPARENT) return Color.TRANSPARENT
        val targetAlpha = if (isDialog) resolved.glass.dialogFillAlpha else resolved.glass.cardFillAlpha
        val blendedTint = if (resolved.isDark) {
            ColorUtils.blendARGB(baseColor, Color.WHITE, 0.04f * resolved.glass.strengthFraction)
        } else {
            ColorUtils.blendARGB(baseColor, Color.WHITE, 0.14f * resolved.glass.strengthFraction)
        }
        return ColorUtils.setAlphaComponent(blendedTint, targetAlpha.coerceIn(120, 255))
    }

    @JvmStatic
    @ColorInt
    fun computeGlassPanelColor(
        @ColorInt baseColor: Int,
        resolved: ResolvedTheme,
        preserveExact: Boolean = false
    ): Int {
        if (preserveExact || !resolved.glass.enabled) return baseColor
        if (baseColor == Color.TRANSPARENT) return Color.TRANSPARENT
        val targetAlpha = resolved.glass.panelFillAlpha.coerceIn(120, 255)
        val blendedTint = if (resolved.isDark) {
            ColorUtils.blendARGB(baseColor, Color.WHITE, 0.05f * resolved.glass.strengthFraction)
        } else {
            ColorUtils.blendARGB(baseColor, Color.WHITE, 0.16f * resolved.glass.strengthFraction)
        }
        return ColorUtils.setAlphaComponent(blendedTint, targetAlpha)
    }

    @JvmStatic
    @ColorInt
    fun computeGlassBorderColor(
        @ColorInt baseBorder: Int,
        resolved: ResolvedTheme
    ): Int {
        if (!resolved.glass.enabled) return baseBorder
        val rimHighlight = if (resolved.isDark) {
            ColorUtils.blendARGB(baseBorder, Color.WHITE, 0.24f)
        } else {
            ColorUtils.blendARGB(baseBorder, Color.WHITE, 0.55f)
        }
        return ColorUtils.setAlphaComponent(rimHighlight, resolved.glass.rimStrokeAlpha.coerceIn(60, 200))
    }

    @JvmOverloads
    @JvmStatic
    fun styleCard(
        card: MaterialCardView,
        resolved: ResolvedTheme,
        @ColorInt customBg: Int? = null,
        @ColorInt customBorder: Int? = null,
        cornerRadiusDp: Float? = null,
        preserveExactBg: Boolean = false
    ) {
        val comp = resolved.component(ThemeConfig.COMPONENT_CARD)
        val baseBg = customBg ?: comp.backgroundColor
        val baseBorder = customBorder ?: comp.borderColor
        val fillColor = computeGlassSurfaceColor(
            baseColor = baseBg,
            resolved = resolved,
            isDialog = false,
            preserveExact = preserveExactBg
        )
        val strokeColor = computeGlassBorderColor(baseBorder, resolved)

        card.setCardBackgroundColor(fillColor)
        card.strokeColor = strokeColor
        card.strokeWidth = dpToPx(card.context, if (resolved.glass.enabled) 1.0f else 1.0f)
        if (resolved.glass.enabled) {
            card.cardElevation = 0f
        }
        val radius = cornerRadiusDp ?: comp.cornerRadiusDp
        card.radius = radius * card.resources.displayMetrics.density
    }

    @JvmOverloads
    @JvmStatic
    fun styleSurface(
        view: View,
        resolved: ResolvedTheme,
        @ColorInt customBg: Int? = null,
        @ColorInt customBorder: Int? = null,
        cornerRadiusDp: Float = 0f,
        strokeWidthDp: Float = 0f,
        preserveExactBg: Boolean = false
    ) {
        val comp = resolved.component(ThemeConfig.COMPONENT_CARD)
        val baseBg = customBg ?: comp.backgroundColor
        val fillColor = computeGlassSurfaceColor(
            baseColor = baseBg,
            resolved = resolved,
            isDialog = false,
            preserveExact = preserveExactBg
        )
        if (cornerRadiusDp <= 0f && strokeWidthDp <= 0f) {
            view.background = android.graphics.drawable.ColorDrawable(fillColor)
            view.clipToOutline = false
            return
        }
        val density = view.resources.displayMetrics.density
        val radiusPx = (cornerRadiusDp.coerceAtLeast(0f)) * density
        val strokePx = if (strokeWidthDp > 0f) dpToPx(view.context, strokeWidthDp) else 0
        val baseBorder = customBorder ?: comp.borderColor
        val strokeColor = if (preserveExactBg) baseBorder else computeGlassBorderColor(baseBorder, resolved)
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
            if (strokePx > 0) {
                setStroke(strokePx, strokeColor)
            }
        }
        view.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        view.clipToOutline = cornerRadiusDp > 0f
    }

    @JvmOverloads
    @JvmStatic
    fun styleContainer(
        view: View,
        resolved: ResolvedTheme,
        @ColorInt baseColor: Int,
        cornerRadiusDp: Float = 16f,
        @ColorInt borderColor: Int = resolved.global.cardStroke
    ) {
        val fillColor = computeGlassPanelColor(baseColor, resolved)
        val strokeColor = computeGlassBorderColor(borderColor, resolved)
        val radiusPx = cornerRadiusDp * view.resources.displayMetrics.density
        val strokePx = dpToPx(view.context, 1.0f)
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
            setStroke(strokePx, strokeColor)
        }
        view.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        view.clipToOutline = cornerRadiusDp > 0f
    }

    @JvmOverloads
    @JvmStatic
    fun styleDialog(
        context: Context,
        dialog: AlertDialog,
        resolved: ResolvedTheme = ThemeRuntime.current(context)
    ) {
        val comp = resolved.component(ThemeConfig.COMPONENT_DIALOG)
        val fill = computeGlassSurfaceColor(comp.backgroundColor, resolved, isDialog = true)
        val border = computeGlassBorderColor(comp.borderColor, resolved)
        val radiusPx = comp.cornerRadiusDp.coerceAtLeast(18f) * context.resources.displayMetrics.density
        val strokePx = dpToPx(context, 1.0f)

        val window = dialog.window
        window?.let { w ->
            w.setBackgroundDrawable(
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radiusPx
                    setColor(fill)
                    setStroke(strokePx, border)
                }
            )
            w.setWindowAnimations(R.style.Style_OpenChat_DialogAnimations)
            AppBlurHelper.applyDialogWindowBlur(w, resolved.glass.dialogBlurPx)
            val blurActive = resolved.glass.dialogBlurPx > 0 && AppBlurHelper.canUseCrossWindowBlur(w)
            w.setDimAmount(
                when {
                    blurActive && resolved.isDark -> 0.56f
                    blurActive -> 0.36f
                    resolved.isDark -> 0.68f
                    else -> 0.48f
                }
            )
        }

        val titleView = dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)
        titleView?.setTextColor(comp.textColor)
        val messageView = dialog.findViewById<TextView>(android.R.id.message)
        messageView?.setTextColor(comp.secondaryTextColor)

        val positive: Button? = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val negative: Button? = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
        val neutral: Button? = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        listOfNotNull(positive, negative, neutral).forEach { btn ->
            btn.isAllCaps = false
            btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            btn.minHeight = dpToPx(context, 42f)
        }
        positive?.setTextColor(comp.accentColor)
        negative?.setTextColor(comp.secondaryTextColor)
        neutral?.setTextColor(comp.iconColor)
    }

    @JvmOverloads
    @JvmStatic
    fun stylePopupMenuContainer(
        view: View,
        resolved: ResolvedTheme,
        hostWindow: Window? = null,
        cornerRadiusDp: Float = 16f
    ) {
        val g = resolved.global
        val blurActive = AppBlurHelper.canUseCrossWindowBlur(hostWindow)
        val fillAlpha = when {
            blurActive && resolved.isDark -> 212
            blurActive -> 220
            resolved.glass.enabled && resolved.isDark -> 236
            resolved.glass.enabled -> 240
            else -> 248
        }
        val blendedBase = if (resolved.isDark) {
            ColorUtils.blendARGB(g.surface, Color.WHITE, 0.05f)
        } else {
            ColorUtils.blendARGB(g.surface, Color.WHITE, 0.16f)
        }
        val fillColor = ColorUtils.setAlphaComponent(blendedBase, fillAlpha)
        val borderColor = computeGlassBorderColor(g.divider, resolved)
        val density = view.resources.displayMetrics.density
        val radiusPx = cornerRadiusDp.coerceAtLeast(10f) * density
        val strokePx = dpToPx(view.context, 1.0f)

        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
            setStroke(strokePx, borderColor)
        }
        view.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        view.clipToOutline = true
    }

    private fun dpToPx(context: Context, dp: Float): Int {
        return (dp * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
    }
}
