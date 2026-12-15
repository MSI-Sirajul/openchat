package com.msi.openchat.core.theme

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.annotation.ColorInt
import androidx.core.view.WindowInsetsControllerCompat

object SystemBarsThemeAdapter {

    private data class AppliedBarsState(
        val statusBarColor: Int,
        val navigationBarColor: Int,
        val transparentSystemBars: Boolean,
        val hadRootView: Boolean
    )

    private val appliedStates = java.util.WeakHashMap<View, AppliedBarsState>()

    @JvmOverloads
    fun apply(
        activity: Activity,
        rootView: View?,
        @ColorInt statusBarColor: Int,
        @ColorInt navigationBarColor: Int,
        transparentSystemBars: Boolean = false
    ) {
        val window = activity.window
        val decorView = window.decorView
        val expectedWindowStatus = if (transparentSystemBars) Color.TRANSPARENT else statusBarColor
        val expectedWindowNav = if (transparentSystemBars) Color.TRANSPARENT else navigationBarColor
        val nextState = AppliedBarsState(
            statusBarColor = statusBarColor,
            navigationBarColor = navigationBarColor,
            transparentSystemBars = transparentSystemBars,
            hadRootView = rootView != null
        )

        @Suppress("DEPRECATION")
        if (appliedStates[decorView] == nextState &&
            window.statusBarColor == expectedWindowStatus &&
            window.navigationBarColor == expectedWindowNav &&
            (rootView == null || rootView.background != null)
        ) {
            return
        }
        appliedStates[decorView] = nextState

        if (transparentSystemBars) {
            rootView?.background = ColorDrawable(Color.TRANSPARENT)
        } else {
            rootView?.background = SplitSystemBarsDrawable(statusBarColor, navigationBarColor)
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        @Suppress("DEPRECATION")
        window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
        @Suppress("DEPRECATION")
        window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)

        if (transparentSystemBars) {
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.TRANSPARENT
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isStatusBarContrastEnforced = false
                window.isNavigationBarContrastEnforced = false
            }
        } else {
            @Suppress("DEPRECATION")
            window.statusBarColor = statusBarColor
            @Suppress("DEPRECATION")
            window.navigationBarColor = navigationBarColor
        }

        val lightStatusBars = ThemeResolver.isLightColor(statusBarColor)
        val lightNavBars = ThemeResolver.isLightColor(navigationBarColor)
        WindowInsetsControllerCompat(window, decorView).apply {
            isAppearanceLightStatusBars = lightStatusBars
            isAppearanceLightNavigationBars = lightNavBars
        }
    }

    private class SplitSystemBarsDrawable(
        @ColorInt private val topColor: Int,
        @ColorInt private val bottomColor: Int
    ) : Drawable() {
        private val topPaint = Paint().apply { color = topColor }
        private val bottomPaint = Paint().apply { color = bottomColor }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val midY = b.top + (b.height() / 2f)
            canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), midY, topPaint)
            canvas.drawRect(b.left.toFloat(), midY, b.right.toFloat(), b.bottom.toFloat(), bottomPaint)
        }

        override fun setAlpha(alpha: Int) {
            topPaint.alpha = alpha
            bottomPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            topPaint.colorFilter = colorFilter
            bottomPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }
}
