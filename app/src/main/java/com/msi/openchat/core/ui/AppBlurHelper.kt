package com.msi.openchat.core.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RoundRectShape
import android.os.Build
import android.util.LruCache
import android.view.View
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.ImageView
import android.widget.PopupWindow
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import com.example.R
import com.msi.openchat.core.performance.DevicePerformanceTier
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ResolvedTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Hardware-accelerated subtle blur coordinator for wallpapers, modal dialogs, and popup menus.
 * - Wallpapers: GPU RenderEffect on physical API 31+, 1/8th CPU StackBlur fallback elsewhere.
 * - Overflow Popup Menus: Captures and blurs strictly the popup's exact underlying bounds so the
 *   rest of the screen stays 100% sharp (never sets full-screen FLAG_BLUR_BEHIND).
 */
object AppBlurHelper {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val blurBitmapCache = LruCache<String, Bitmap>(6)
    private val chromeBlurCache = LruCache<String, Bitmap>(16)
    private val appliedRenderEffectDp = java.util.WeakHashMap<ImageView, Float>()
    private var isCapturingPopupRegionBlur = false

    private val backgroundViewPairs = listOf(
        R.id.img_main_app_background to R.id.view_main_app_background_scrim,
        R.id.img_home_background to R.id.view_home_background_scrim,
        R.id.img_chat_background to R.id.view_chat_background_scrim,
        R.id.img_customize_theme_background to R.id.view_customize_theme_background_scrim,
        R.id.img_sound_notif_background to R.id.view_sound_notif_background_scrim,
        R.id.img_backup_restore_background to R.id.view_backup_restore_background_scrim,
        R.id.img_ai_settings_background to R.id.view_ai_settings_scrim,
        R.id.img_privacy_background to R.id.view_privacy_background_scrim,
        R.id.img_privacy_auth_background to R.id.view_privacy_auth_background_scrim,
        R.id.img_protected_chats_background to R.id.view_protected_chats_background_scrim,
        R.id.img_private_vault_background to R.id.view_private_vault_background_scrim
    )

    @JvmStatic
    fun canUseGpuRenderEffect(context: Context?): Boolean {
        if (DevicePerformanceTier.isRobolectric()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        if (DevicePerformanceTier.isEmulator()) return false
        if (DevicePerformanceTier.isLowEnd(context)) return false
        return true
    }

    @JvmStatic
    fun canUseCrossWindowBlur(window: Window?): Boolean {
        if (window == null) return false
        if (DevicePerformanceTier.isRobolectric()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        if (DevicePerformanceTier.isEmulator()) return false
        return try {
            window.windowManager?.isCrossWindowBlurEnabled == true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun applyWallpaperBlur(imageView: ImageView?, blurRadiusDp: Float) {
        if (imageView == null) return
        val clampedDp = blurRadiusDp.coerceIn(0f, 18f)
        if (DevicePerformanceTier.isRobolectric()) {
            appliedRenderEffectDp.remove(imageView)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                imageView.setRenderEffect(null)
            }
            return
        }

        if (canUseGpuRenderEffect(imageView.context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (imageView.getTag(R.id.tag_blur_job) as? Job)?.cancel()
            imageView.setTag(R.id.tag_blur_job, null)
            val effectiveDp = if (clampedDp <= 0.25f) 0f else (clampedDp * 10f).roundToInt() / 10f
            if (appliedRenderEffectDp[imageView] == effectiveDp) {
                return
            }
            appliedRenderEffectDp[imageView] = effectiveDp
            if (effectiveDp == 0f) {
                imageView.setRenderEffect(null)
            } else {
                val radiusPx = (effectiveDp * imageView.resources.displayMetrics.density).coerceIn(1f, 36f)
                imageView.setRenderEffect(
                    RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
                )
            }
            return
        }

        // Ensure no stale GPU RenderEffect remains on emulators / low-end devices
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            appliedRenderEffectDp.remove(imageView)
            imageView.setRenderEffect(null)
        }

        // Software fallback for BitmapDrawable wallpapers (< API 31, emulators, low-end devices)
        (imageView.getTag(R.id.tag_blur_job) as? Job)?.cancel()
        if (clampedDp <= 0.25f) {
            appliedRenderEffectDp.remove(imageView)
            imageView.setTag(R.id.tag_blur_job, null)
            return
        }
        val drawable = imageView.drawable as? BitmapDrawable ?: return
        val srcBitmap = drawable.bitmap ?: return
        if (srcBitmap.isRecycled || srcBitmap.width <= 4 || srcBitmap.height <= 4) return

        val radiusBucket = (clampedDp * 2f).roundToInt()
        val key = "${System.identityHashCode(srcBitmap)}:${srcBitmap.width}x${srcBitmap.height}:$radiusBucket"
        val cached = blurBitmapCache.get(key)
        if (cached != null && !cached.isRecycled) {
            imageView.setImageBitmap(cached)
            return
        }

        val job = scope.launch {
            val blurred = withContext(Dispatchers.Default) {
                createFastDownscaledBlur(srcBitmap, radius = (clampedDp * 1.4f).roundToInt().coerceIn(2, 16))
            }
            if (blurred != null && !blurred.isRecycled) {
                blurBitmapCache.put(key, blurred)
                if (imageView.isAttachedToWindow) {
                    imageView.setImageBitmap(blurred)
                }
            }
        }
        imageView.setTag(R.id.tag_blur_job, job)
    }

    @JvmStatic
    fun applyDialogWindowBlur(window: Window?, blurRadiusPx: Int) {
        if (window == null) return
        if (DevicePerformanceTier.isRobolectric()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                if (blurRadiusPx > 0 && canUseCrossWindowBlur(window)) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    val lp = window.attributes
                    lp.blurBehindRadius = blurRadiusPx.coerceIn(4, 48)
                    window.attributes = lp
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    val lp = window.attributes
                    if (lp.blurBehindRadius != 0) {
                        lp.blurBehindRadius = 0
                        window.attributes = lp
                    }
                }
            } catch (_: Throwable) {}
        }
    }

    /**
     * Kept for source compatibility — deliberately does NOT enable FLAG_BLUR_BEHIND so the host
     * screen behind overflow popups stays 100% sharp. Call [applyPopupRegionBlur] for bounded
     * frosted glass behind the popup card only.
     */
    @JvmStatic
    @JvmOverloads
    fun applyPopupWindowBlur(
        popup: PopupWindow?,
        hostWindow: Window?,
        blurRadiusPx: Int = 22
    ) {
        if (popup == null || DevicePerformanceTier.isRobolectric()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val decor = popup.contentView?.rootView ?: return
                val lp = decor.layoutParams as? WindowManager.LayoutParams ?: return
                if ((lp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND) != 0 || lp.blurBehindRadius != 0) {
                    lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
                    lp.blurBehindRadius = 0
                    val wm = decor.context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                    wm?.updateViewLayout(decor, lp)
                }
            } catch (_: Throwable) {}
        }
    }

    /**
     * Captures the full window decorView into a compact downscaled buffer and applies a soft
     * box blur so overlays (such as the message interaction sheet) show a smooth full-screen
     * blurred backdrop across all Android versions and emulators.
     */
    @JvmStatic
    @JvmOverloads
    fun captureFullScreenBlur(
        decorView: View?,
        blurRadius: Int = 10
    ): Bitmap? {
        if (decorView == null || DevicePerformanceTier.isRobolectric()) return null
        if (isCapturingPopupRegionBlur) return null
        if (decorView.width <= 4 || decorView.height <= 4) return null
        isCapturingPopupRegionBlur = true
        return try {
            val scale = 0.16f
            val bmpW = (decorView.width * scale).roundToInt().coerceIn(48, 220)
            val bmpH = (decorView.height * scale).roundToInt().coerceIn(80, 380)
            val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.scale(bmpW.toFloat() / decorView.width.toFloat(), bmpH.toFloat() / decorView.height.toFloat())
            decorView.draw(canvas)
            fastBoxBlurInPlace(bmp, blurRadius.coerceIn(4, 14))
            bmp
        } catch (_: Throwable) {
            null
        } finally {
            isCapturingPopupRegionBlur = false
        }
    }

    /**
     * Captures ONLY the screen rectangle directly beneath the overflow menu card, runs a light
     * CPU StackBlur on a compact downscaled buffer, and renders it clipped inside the menu card's
     * rounded outline underneath a translucent glass tint + hairline border.
     * The rest of the activity screen remains completely untouched and sharp.
     */
    @JvmStatic
    @JvmOverloads
    fun applyPopupRegionBlur(
        cardView: View?,
        hostWindow: Window?,
        anchor: View?,
        xOffsetPx: Int,
        yOffsetPx: Int,
        popupWidthPx: Int,
        popupHeightPx: Int,
        resolved: ResolvedTheme,
        cornerRadiusDp: Float = 16f
    ) {
        if (cardView == null) return
        GlassEffectStyler.stylePopupMenuContainer(
            view = cardView,
            resolved = resolved,
            hostWindow = null,
            cornerRadiusDp = cornerRadiusDp
        )
        if (DevicePerformanceTier.isRobolectric()) return
        if (!resolved.glass.enabled || resolved.glass.dialogBlurPx <= 0) return
        if (isCapturingPopupRegionBlur) return
        val decorView = hostWindow?.decorView ?: return
        if (anchor == null || !anchor.isAttachedToWindow) return
        if (decorView.width <= 0 || decorView.height <= 0 || popupWidthPx <= 0 || popupHeightPx <= 0) return

        val density = cardView.resources.displayMetrics.density
        val radiusPx = cornerRadiusDp.coerceAtLeast(10f) * density
        val anchorLoc = IntArray(2)
        val decorLoc = IntArray(2)
        anchor.getLocationOnScreen(anchorLoc)
        decorView.getLocationOnScreen(decorLoc)

        val localLeft = anchorLoc[0] + xOffsetPx - decorLoc[0]
        val localTop = anchorLoc[1] + anchor.height + yOffsetPx - decorLoc[1]
        if (localLeft >= decorView.width || localTop >= decorView.height ||
            localLeft + popupWidthPx <= 0 || localTop + popupHeightPx <= 0
        ) {
            return
        }

        val blurredBmp = captureAndBlurPopupRect(
            decorView = decorView,
            localLeft = localLeft,
            localTop = localTop,
            widthPx = popupWidthPx,
            heightPx = popupHeightPx,
            blurRadius = (4 + 6 * resolved.glass.strengthFraction).roundToInt().coerceIn(4, 10)
        ) ?: return

        val radii = FloatArray(8) { radiusPx }
        val blurLayer = ShapeDrawable(RoundRectShape(radii, null, null)).apply {
            val scaleMatrix = Matrix().apply {
                setScale(
                    popupWidthPx.toFloat() / blurredBmp.width.coerceAtLeast(1).toFloat(),
                    popupHeightPx.toFloat() / blurredBmp.height.coerceAtLeast(1).toFloat()
                )
            }
            paint.isAntiAlias = true
            paint.isFilterBitmap = true
            paint.shader = BitmapShader(blurredBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(scaleMatrix)
            }
        }

        val g = resolved.global
        val blendedBase = if (resolved.isDark) {
            ColorUtils.blendARGB(g.surface, Color.WHITE, 0.06f)
        } else {
            ColorUtils.blendARGB(g.surface, Color.WHITE, 0.18f)
        }
        val tintAlpha = if (resolved.isDark) {
            (158 + (28 * (1f - resolved.glass.strengthFraction))).roundToInt().coerceIn(145, 200)
        } else {
            (168 + (32 * (1f - resolved.glass.strengthFraction))).roundToInt().coerceIn(155, 212)
        }
        val tintColor = ColorUtils.setAlphaComponent(blendedBase, tintAlpha)
        val borderColor = GlassEffectStyler.computeGlassBorderColor(g.divider, resolved)
        val strokePx = (1f * density).roundToInt().coerceAtLeast(1)

        val overlayTintLayer = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(tintColor)
            setStroke(strokePx, borderColor)
        }

        cardView.background = LayerDrawable(arrayOf(blurLayer, overlayTintLayer))
        cardView.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }
        cardView.clipToOutline = true
    }

    /**
     * Styles a card surface with frosted glass and, when a backdrop/wallpaper is visible beneath
     * the card on a real device, captures and blurs strictly the card's exact underlying bounds.
     */
    @JvmStatic
    @JvmOverloads
    fun applyCardRegionBlur(
        cardView: View?,
        hostWindow: Window?,
        resolved: ResolvedTheme,
        cornerRadiusDp: Float = 16f
    ) {
        if (cardView == null) return
        val g = resolved.global
        val cardTheme = resolved.component(com.msi.openchat.core.theme.ThemeConfig.COMPONENT_CARD)
        val density = cardView.resources.displayMetrics.density
        val radiusPx = cornerRadiusDp * density
        val borderColor = GlassEffectStyler.computeGlassBorderColor(cardTheme.borderColor, resolved)
        val strokePx = (1f * density).roundToInt().coerceAtLeast(1)

        val applyGlassFallback: () -> Unit = {
            val baseBg = GlassEffectStyler.computeGlassSurfaceColor(cardTheme.backgroundColor, resolved)
            val tintTop = ColorUtils.blendARGB(baseBg, Color.WHITE, if (resolved.isDark) 0.07f else 0.20f)
            val tintBottom = ColorUtils.blendARGB(baseBg, g.surface, if (resolved.isDark) 0.14f else 0.08f)
            val alphaTop = if (resolved.isDark) 172 else 196
            val alphaBottom = if (resolved.isDark) 152 else 176
            cardView.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    ColorUtils.setAlphaComponent(tintTop, alphaTop),
                    ColorUtils.setAlphaComponent(tintBottom, alphaBottom)
                )
            ).apply {
                cornerRadius = radiusPx
                setStroke(strokePx, borderColor)
            }
            cardView.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                }
            }
            cardView.clipToOutline = true
        }

        applyGlassFallback()
        if (DevicePerformanceTier.isRobolectric()) return
        if (!resolved.glass.enabled || resolved.glass.dialogBlurPx <= 0) return

        val captureCardBackdrop = {
            val decorView = hostWindow?.decorView
            val wpView = decorView?.findViewById<View>(R.id.img_main_app_background)
            val wpScrim = decorView?.findViewById<View>(R.id.view_main_app_background_scrim)
            if (decorView != null &&
                cardView.isAttachedToWindow &&
                cardView.width > 0 &&
                cardView.height > 0 &&
                wpView != null &&
                wpView.visibility == View.VISIBLE &&
                wpView.width > 0 &&
                wpView.height > 0 &&
                !isCapturingPopupRegionBlur
            ) {
                val cardLoc = IntArray(2)
                val wpLoc = IntArray(2)
                cardView.getLocationOnScreen(cardLoc)
                wpView.getLocationOnScreen(wpLoc)
                val localLeft = cardLoc[0] - wpLoc[0]
                val localTop = cardLoc[1] - wpLoc[1]
                val blurredBmp = captureViewsAndBlurRect(
                    rootWidth = wpView.width,
                    rootHeight = wpView.height,
                    views = listOfNotNull(wpView, wpScrim?.takeIf { it.visibility == View.VISIBLE }),
                    localLeft = localLeft,
                    localTop = localTop,
                    widthPx = cardView.width,
                    heightPx = cardView.height,
                    blurRadius = (5 + 6 * resolved.glass.strengthFraction).roundToInt().coerceIn(5, 11)
                )
                if (blurredBmp != null) {
                    val radii = FloatArray(8) { radiusPx }
                    val blurLayer = createBlurredShaderDrawable(
                        blurredBmp = blurredBmp,
                        targetWidthPx = cardView.width,
                        targetHeightPx = cardView.height,
                        radii = radii
                    )
                    val blendedBase = ColorUtils.blendARGB(
                        cardTheme.backgroundColor,
                        Color.WHITE,
                        if (resolved.isDark) 0.06f else 0.16f
                    )
                    val tintAlpha = if (resolved.isDark) 144 else 168
                    val tintLayer = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = radiusPx
                        setColor(ColorUtils.setAlphaComponent(blendedBase, tintAlpha))
                        setStroke(strokePx, borderColor)
                    }
                    cardView.background = LayerDrawable(arrayOf(blurLayer, tintLayer))
                }
            }
        }

        if (cardView.width > 0 && cardView.height > 0) {
            captureCardBackdrop()
        } else {
            cardView.post { captureCardBackdrop() }
        }
    }

    /**
     * Applies a seamless, flat, zero-radius, borderless, blur-free surface to the AI history drawer
     * so it blends continuously with the AI title bar and composer.
     */
    @JvmStatic
    @JvmOverloads
    fun applyDrawerRegionBlur(
        drawerView: View?,
        hostWindow: Window?,
        resolved: ResolvedTheme,
        drawerWidthPx: Int,
        rightCornerRadiusDp: Float = 0f
    ) {
        if (drawerView == null) return
        drawerView.background = ColorDrawable(resolved.global.surface)
        drawerView.outlineProvider = null
        drawerView.clipToOutline = false
        drawerView.elevation = 0f
    }

    /**
     * Applies a subtle frosted blur to title bars and bottom navigation bars.
     * When a custom wallpaper/color background is active, captures strictly the background layer
     * directly beneath the bar (never the bar's own text/icons), applies a soft CPU box blur,
     * caches the blurred slice, and overlays a translucent surface tint with an optional hairline
     * divider so icons and titles stay crisp.
     */
    @JvmStatic
    @JvmOverloads
    fun applyChromeBarBlur(
        barView: View?,
        hostWindow: Window?,
        resolved: ResolvedTheme,
        @ColorInt baseColor: Int = resolved.global.surface,
        isBottomBar: Boolean = false,
        @ColorInt dividerColor: Int? = null,
        backgroundImageView: View? = null,
        backgroundScrimView: View? = null
    ) {
        if (barView == null) return
        val g = resolved.global
        val wpCfg = g.wallpaper.toAppBackgroundConfig()
        val hasCustomWallpaper = wpCfg.isCustom
        val density = barView.resources.displayMetrics.density
        val dividerPx = density.toInt().coerceAtLeast(1)

        val effectiveAlpha = if (hasCustomWallpaper) {
            val opacityFrac = AppBackgroundManager.computeBackgroundAlpha(wpCfg.opacityPercent)
            if (resolved.glass.enabled) {
                (238f - (86f * opacityFrac)).roundToInt().coerceIn(138, 240)
            } else {
                AppBackgroundManager.computeBarAlpha(wpCfg).coerceIn(136, 240)
            }
        } else {
            255
        }

        val blendedBase = if (hasCustomWallpaper && resolved.glass.enabled) {
            ColorUtils.blendARGB(baseColor, Color.WHITE, if (resolved.isDark) 0.04f else 0.14f)
        } else {
            baseColor
        }
        val tintColor = ColorUtils.setAlphaComponent(blendedBase, effectiveAlpha)

        fun buildBarDrawable(blurLayer: ShapeDrawable?): android.graphics.drawable.Drawable {
            val layers = mutableListOf<android.graphics.drawable.Drawable>()
            if (dividerColor != null) {
                layers.add(ColorDrawable(dividerColor))
            }
            if (blurLayer != null) {
                layers.add(blurLayer)
            }
            layers.add(ColorDrawable(tintColor))
            val drawable = if (layers.size == 1) {
                layers[0]
            } else {
                LayerDrawable(layers.toTypedArray()).apply {
                    if (dividerColor != null) {
                        val insetTop = if (isBottomBar) dividerPx else 0
                        val insetBottom = if (isBottomBar) 0 else dividerPx
                        for (idx in 1 until numberOfLayers) {
                            setLayerInset(idx, 0, insetTop, 0, insetBottom)
                        }
                    }
                }
            }
            return drawable
        }

        // Apply crisp immediate fill (preserves LayerDrawable contract for bars with dividers)
        barView.background = buildBarDrawable(null)

        if (!hasCustomWallpaper || !resolved.glass.enabled) return
        if (DevicePerformanceTier.isRobolectric()) return
        if (isCapturingPopupRegionBlur) return

        val captureAndApply = {
            if (barView.isAttachedToWindow && barView.width > 0 && barView.height > 0 && !isCapturingPopupRegionBlur) {
                val searchRoot = hostWindow?.decorView ?: barView.rootView
                val resolvedPair: Pair<View, View?>? = resolveVisibleBackgroundPair(
                    searchRoot = searchRoot,
                    explicitBg = backgroundImageView,
                    explicitScrim = backgroundScrimView
                )
                if (resolvedPair != null) {
                    val (bgView, scrimView) = resolvedPair
                    if (bgView.width > 0 && bgView.height > 0) {
                        val barLoc = IntArray(2)
                        val bgLoc = IntArray(2)
                        barView.getLocationOnScreen(barLoc)
                        bgView.getLocationOnScreen(bgLoc)
                        val localLeft = barLoc[0] - bgLoc[0]
                        val localTop = barLoc[1] - bgLoc[1]
                        val barW = barView.width
                        val barH = barView.height
                        val blurRadius = (6 + 5 * resolved.glass.strengthFraction).roundToInt().coerceIn(5, 12)
                        val bgImage = bgView as? ImageView
                        val drawableId = bgImage?.drawable?.let { System.identityHashCode(it) } ?: System.identityHashCode(bgView)
                        val cacheKey = "${bgView.id}:$drawableId:${bgView.width}x${bgView.height}:$localLeft,$localTop:${barW}x${barH}:$blurRadius:${wpCfg.type}:${wpCfg.value}:${wpCfg.opacityPercent}:${resolved.isDark}"

                        val blurredBmp = chromeBlurCache.get(cacheKey)?.takeIf { !it.isRecycled }
                            ?: captureViewsAndBlurRect(
                                rootWidth = bgView.width,
                                rootHeight = bgView.height,
                                views = listOfNotNull(bgView, scrimView?.takeIf { it.visibility == View.VISIBLE }),
                                localLeft = localLeft,
                                localTop = localTop,
                                widthPx = barW,
                                heightPx = barH,
                                blurRadius = blurRadius
                            )?.also { chromeBlurCache.put(cacheKey, it) }

                        if (blurredBmp != null && !blurredBmp.isRecycled) {
                            val zeroRadii = FloatArray(8) { 0f }
                            val blurLayer = createBlurredShaderDrawable(
                                blurredBmp = blurredBmp,
                                targetWidthPx = barW,
                                targetHeightPx = barH,
                                radii = zeroRadii
                            )
                            barView.background = buildBarDrawable(blurLayer)
                        }
                    }
                }
            }
        }

        if (barView.width > 0 && barView.height > 0 && barView.isAttachedToWindow) {
            captureAndApply()
        } else {
            barView.post { captureAndApply() }
        }
    }

    private fun resolveVisibleBackgroundPair(
        searchRoot: View?,
        explicitBg: View?,
        explicitScrim: View?
    ): Pair<View, View?>? {
        if (explicitBg != null && explicitBg.visibility == View.VISIBLE && explicitBg.width > 0 && explicitBg.height > 0) {
            return explicitBg to explicitScrim
        }
        if (searchRoot == null) return null
        for ((bgId, scrimId) in backgroundViewPairs) {
            val bg = searchRoot.findViewById<View>(bgId)
            if (bg != null && bg.visibility == View.VISIBLE && bg.width > 0 && bg.height > 0) {
                val scrim = searchRoot.findViewById<View>(scrimId)
                return bg to scrim
            }
        }
        return null
    }

    private fun createBlurredShaderDrawable(
        blurredBmp: Bitmap,
        targetWidthPx: Int,
        targetHeightPx: Int,
        radii: FloatArray
    ): ShapeDrawable {
        return ShapeDrawable(RoundRectShape(radii, null, null)).apply {
            val scaleMatrix = Matrix().apply {
                setScale(
                    targetWidthPx.toFloat() / blurredBmp.width.coerceAtLeast(1).toFloat(),
                    targetHeightPx.toFloat() / blurredBmp.height.coerceAtLeast(1).toFloat()
                )
            }
            paint.isAntiAlias = true
            paint.isFilterBitmap = true
            paint.shader = BitmapShader(blurredBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(scaleMatrix)
            }
        }
    }

    private fun captureViewsAndBlurRect(
        rootWidth: Int,
        rootHeight: Int,
        views: List<View>,
        localLeft: Int,
        localTop: Int,
        widthPx: Int,
        heightPx: Int,
        blurRadius: Int
    ): Bitmap? {
        isCapturingPopupRegionBlur = true
        return try {
            val scale = 0.20f
            val bmpW = (widthPx * scale).roundToInt().coerceIn(24, 160)
            val bmpH = (heightPx * scale).roundToInt().coerceIn(24, 220)
            val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.save()
            canvas.scale(bmpW.toFloat() / widthPx.toFloat(), bmpH.toFloat() / heightPx.toFloat())
            canvas.translate(-localLeft.toFloat(), -localTop.toFloat())
            canvas.clipRect(
                localLeft.coerceAtLeast(0),
                localTop.coerceAtLeast(0),
                (localLeft + widthPx).coerceAtMost(rootWidth),
                (localTop + heightPx).coerceAtMost(rootHeight)
            )
            views.forEach { it.draw(canvas) }
            canvas.restore()
            fastBoxBlurInPlace(bmp, blurRadius.coerceIn(2, 11))
            bmp
        } catch (_: Throwable) {
            null
        } finally {
            isCapturingPopupRegionBlur = false
        }
    }

    private fun captureAndBlurPopupRect(
        decorView: View,
        localLeft: Int,
        localTop: Int,
        widthPx: Int,
        heightPx: Int,
        blurRadius: Int
    ): Bitmap? {
        isCapturingPopupRegionBlur = true
        return try {
            val scale = 0.20f
            val bmpW = (widthPx * scale).roundToInt().coerceIn(24, 160)
            val bmpH = (heightPx * scale).roundToInt().coerceIn(24, 220)
            val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.save()
            canvas.scale(bmpW.toFloat() / widthPx.toFloat(), bmpH.toFloat() / heightPx.toFloat())
            canvas.translate(-localLeft.toFloat(), -localTop.toFloat())
            canvas.clipRect(
                localLeft.coerceAtLeast(0),
                localTop.coerceAtLeast(0),
                (localLeft + widthPx).coerceAtMost(decorView.width),
                (localTop + heightPx).coerceAtMost(decorView.height)
            )
            decorView.draw(canvas)
            canvas.restore()
            fastBoxBlurInPlace(bmp, blurRadius.coerceIn(2, 11))
            bmp
        } catch (_: Throwable) {
            null
        } finally {
            isCapturingPopupRegionBlur = false
        }
    }

    private fun createFastDownscaledBlur(source: Bitmap, radius: Int): Bitmap? {
        return try {
            val targetW = (source.width / 8).coerceIn(24, 240)
            val targetH = (source.height / 8).coerceIn(24, 240)
            val scaled = Bitmap.createScaledBitmap(source, targetW, targetH, true)
            fastBoxBlurInPlace(scaled, radius.coerceIn(1, 12))
            scaled
        } catch (_: Throwable) {
            null
        }
    }

    private fun fastBoxBlurInPlace(bitmap: Bitmap, radius: Int) {
        val w = bitmap.width
        val h = bitmap.height
        val pix = IntArray(w * h)
        bitmap.getPixels(pix, 0, w, 0, 0, w, h)

        val wm = w - 1
        val hm = h - 1
        val div = radius + radius + 1
        val r = IntArray(w * h)
        val g = IntArray(w * h)
        val b = IntArray(w * h)
        val vmin = IntArray(maxOf(w, h))

        var divsum = (div + 1) shr 1
        divsum *= divsum
        val dv = IntArray(256 * divsum)
        for (i in dv.indices) {
            dv[i] = i / divsum
        }

        var yw = 0
        var yi = 0
        val stack = Array(div) { IntArray(3) }
        val r1 = radius + 1

        for (y in 0 until h) {
            var rinsum = 0
            var ginsum = 0
            var binsum = 0
            var routsum = 0
            var goutsum = 0
            var boutsum = 0
            var rsum = 0
            var gsum = 0
            var bsum = 0

            for (i in -radius..radius) {
                val p = pix[yi + i.coerceIn(0, wm)]
                val sir = stack[i + radius]
                sir[0] = (p and 0xff0000) shr 16
                sir[1] = (p and 0x00ff00) shr 8
                sir[2] = p and 0x0000ff
                val rbs = r1 - abs(i)
                rsum += sir[0] * rbs
                gsum += sir[1] * rbs
                bsum += sir[2] * rbs
                if (i > 0) {
                    rinsum += sir[0]
                    ginsum += sir[1]
                    binsum += sir[2]
                } else {
                    routsum += sir[0]
                    goutsum += sir[1]
                    boutsum += sir[2]
                }
            }
            var stackpointer = radius
            for (x in 0 until w) {
                r[yi] = dv[rsum]
                g[yi] = dv[gsum]
                b[yi] = dv[bsum]
                rsum -= routsum
                gsum -= goutsum
                bsum -= boutsum
                val stackstart = stackpointer - radius + div
                val sir = stack[stackstart % div]
                routsum -= sir[0]
                goutsum -= sir[1]
                boutsum -= sir[2]
                if (y == 0) {
                    vmin[x] = minOf(x + radius + 1, wm)
                }
                val p = pix[yw + vmin[x]]
                sir[0] = (p and 0xff0000) shr 16
                sir[1] = (p and 0x00ff00) shr 8
                sir[2] = p and 0x0000ff
                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]
                rsum += rinsum
                gsum += ginsum
                bsum += binsum
                stackpointer = (stackpointer + 1) % div
                val sirNext = stack[stackpointer % div]
                routsum += sirNext[0]
                goutsum += sirNext[1]
                boutsum += sirNext[2]
                rinsum -= sirNext[0]
                ginsum -= sirNext[1]
                binsum -= sirNext[2]
                yi++
            }
            yw += w
        }

        for (x in 0 until w) {
            var rinsum = 0
            var ginsum = 0
            var binsum = 0
            var routsum = 0
            var goutsum = 0
            var boutsum = 0
            var rsum = 0
            var gsum = 0
            var bsum = 0
            var yp = -radius * w
            for (i in -radius..radius) {
                yi = maxOf(0, yp) + x
                val sir = stack[i + radius]
                sir[0] = r[yi]
                sir[1] = g[yi]
                sir[2] = b[yi]
                val rbs = r1 - abs(i)
                rsum += r[yi] * rbs
                gsum += g[yi] * rbs
                bsum += b[yi] * rbs
                if (i > 0) {
                    rinsum += sir[0]
                    ginsum += sir[1]
                    binsum += sir[2]
                } else {
                    routsum += sir[0]
                    goutsum += sir[1]
                    boutsum += sir[2]
                }
                if (i < hm) {
                    yp += w
                }
            }
            yi = x
            var stackpointer = radius
            for (y in 0 until h) {
                pix[yi] = (-0x1000000 and pix[yi]) or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum]
                rsum -= routsum
                gsum -= goutsum
                bsum -= boutsum
                val stackstart = stackpointer - radius + div
                val sir = stack[stackstart % div]
                routsum -= sir[0]
                goutsum -= sir[1]
                boutsum -= sir[2]
                if (x == 0) {
                    vmin[y] = minOf(y + r1, hm) * w
                }
                val p = x + vmin[y]
                sir[0] = r[p]
                sir[1] = g[p]
                sir[2] = b[p]
                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]
                rsum += rinsum
                gsum += ginsum
                bsum += binsum
                stackpointer = (stackpointer + 1) % div
                val sirNext = stack[stackpointer]
                routsum += sirNext[0]
                goutsum += sirNext[1]
                boutsum += sirNext[2]
                rinsum -= sirNext[0]
                ginsum -= sirNext[1]
                binsum -= sirNext[2]
                yi += w
            }
        }
        bitmap.setPixels(pix, 0, w, 0, 0, w, h)
    }
}
