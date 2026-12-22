package com.msi.openchat.feature.calls.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import coil.imageLoader
import coil.request.ImageRequest
import coil.target.Target
import com.example.databinding.FragmentCallBackgroundBinding
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.ui.AppBackgroundManager
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-screen heavily blurred peer profile photo backdrop shared by Audio and Video calls.
 * Replaces the old pulse-ring backdrop with a smooth, atmospheric full-bleed blur.
 *
 * - API 31+: Hardware RenderEffect Gaussian blur (instant, 60/120fps).
 * - API 25-30: Fast downscaled multi-pass software blur (zero OOM, instant).
 * - No photo: Gracefully falls back to custom theme wallpaper or themed ambient gradient.
 */
class CallBackgroundFragment : Fragment() {

    private var _binding: FragmentCallBackgroundBinding? = null
    private val binding get() = _binding!!

    private var currentAvatarUrl: String? = null
    private var hasBlurredPhoto: Boolean = false
    private var latestTheme: ResolvedTheme? = null
    private var onBackdropPolarityChanged: ((useLightForegrounds: Boolean) -> Unit)? = null

    fun setBackdropPolarityListener(listener: (useLightForegrounds: Boolean) -> Unit) {
        onBackdropPolarityChanged = listener
    }

    fun isUsingBlurredPhotoOrWallpaper(): Boolean {
        val b = _binding ?: return hasBlurredPhoto
        return hasBlurredPhoto || b.imgAudioCallBackground.visibility == View.VISIBLE
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCallBackgroundBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        latestTheme?.let { applyTheme(it) }
        currentAvatarUrl?.let { setPeerAvatarUrl(it) }
    }

    fun setPeerAvatarUrl(avatarUrl: String?) {
        val clean = avatarUrl?.trim()?.takeIf { it.isNotBlank() }
        if (clean == currentAvatarUrl && hasBlurredPhoto) return
        currentAvatarUrl = clean
        val b = _binding ?: return
        val ctx = context ?: return

        if (clean == null) {
            hasBlurredPhoto = false
            b.imgCallBgBlur.setImageDrawable(null)
            b.imgCallBgBlur.visibility = View.GONE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                b.imgCallBgBlur.setRenderEffect(null)
            }
            latestTheme?.let { applyTheme(it) }
            onBackdropPolarityChanged?.invoke(shouldUseLightForegrounds())
            return
        }

        val request = ImageRequest.Builder(ctx)
            .data(clean)
            .allowHardware(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            .size(360)
            .target(object : Target {
                override fun onSuccess(result: Drawable) {
                    val safeBinding = _binding ?: return
                    if (currentAvatarUrl != clean) return
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        safeBinding.imgCallBgBlur.setImageDrawable(result)
                        safeBinding.imgCallBgBlur.setRenderEffect(
                            RenderEffect.createBlurEffect(
                                90f,
                                90f,
                                Shader.TileMode.CLAMP
                            )
                        )
                    } else {
                        val blurred = createFastBlurredBitmap(result, targetMaxDim = 96, radius = 8)
                        if (blurred != null) {
                            safeBinding.imgCallBgBlur.setImageBitmap(blurred)
                        } else {
                            safeBinding.imgCallBgBlur.setImageDrawable(result)
                        }
                    }
                    safeBinding.imgCallBgBlur.alpha = 0f
                    safeBinding.imgCallBgBlur.visibility = View.VISIBLE
                    safeBinding.imgCallBgBlur.animate().alpha(1f).setDuration(320L).start()

                    safeBinding.viewAudioCallScrim.visibility = View.VISIBLE
                    hasBlurredPhoto = true
                    onBackdropPolarityChanged?.invoke(true)
                }

                override fun onError(error: Drawable?) {
                    val safeBinding = _binding ?: return
                    if (currentAvatarUrl != clean) return
                    hasBlurredPhoto = false
                    safeBinding.imgCallBgBlur.visibility = View.GONE
                    latestTheme?.let { applyTheme(it) }
                    onBackdropPolarityChanged?.invoke(shouldUseLightForegrounds())
                }
            })
            .build()

        runCatching { ctx.imageLoader.enqueue(request) }
    }

    fun applyTheme(resolved: ResolvedTheme) {
        latestTheme = resolved
        val b = _binding ?: return

        val topColor = if (resolved.isAmoled) {
            Color.BLACK
        } else if (resolved.isDark) {
            ColorUtils.blendARGB(resolved.global.background, resolved.global.primary, 0.22f)
        } else {
            ColorUtils.blendARGB(resolved.global.background, resolved.global.primary, 0.14f)
        }
        val bottomColor = if (resolved.isAmoled) {
            ColorUtils.blendARGB(Color.BLACK, resolved.global.primary, 0.10f)
        } else if (resolved.isDark) {
            ColorUtils.blendARGB(resolved.global.background, Color.BLACK, 0.30f)
        } else {
            ColorUtils.blendARGB(resolved.global.surface, resolved.global.primary, 0.08f)
        }
        b.rootCallBackground.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(topColor, bottomColor)
        )

        val wpCfg = resolved.global.wallpaper.toAppBackgroundConfig()
        if (wpCfg.isCustom && !hasBlurredPhoto) {
            AppBackgroundManager.applyBackground(
                imageView = b.imgAudioCallBackground,
                scrimView = null,
                config = wpCfg,
                isDark = resolved.isDark,
                forHome = false
            )
            b.viewAudioCallScrim.visibility = if (b.imgAudioCallBackground.visibility == View.VISIBLE) {
                View.VISIBLE
            } else {
                View.GONE
            }
        } else if (!hasBlurredPhoto) {
            b.imgAudioCallBackground.setImageDrawable(null)
            b.imgAudioCallBackground.visibility = View.GONE
            b.viewAudioCallScrim.visibility = View.GONE
        } else {
            b.imgAudioCallBackground.visibility = View.GONE
            b.viewAudioCallScrim.visibility = View.VISIBLE
        }

        // Tint atmospheric scrim slightly toward theme primary for cohesive polish
        val scrimTop = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(0xFF0A101A.toInt(), resolved.global.primary, 0.12f), 145)
        val scrimMid = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(0xFF0B121E.toInt(), resolved.global.primary, 0.08f), 120)
        val scrimBot = ColorUtils.setAlphaComponent(0xFF060B12.toInt(), 198)
        b.viewAudioCallScrim.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(scrimTop, scrimMid, scrimBot)
        )
    }

    private fun shouldUseLightForegrounds(): Boolean {
        val resolved = latestTheme
        return hasBlurredPhoto ||
            (_binding?.imgAudioCallBackground?.visibility == View.VISIBLE) ||
            (resolved?.isDark == true)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        /**
         * Fast downscaled multi-pass box blur for API 25-30 devices where RenderEffect isn't available.
         */
        private fun createFastBlurredBitmap(
            drawable: Drawable,
            targetMaxDim: Int,
            radius: Int
        ): Bitmap? {
            return runCatching {
                val srcW = drawable.intrinsicWidth.takeIf { it > 0 } ?: 128
                val srcH = drawable.intrinsicHeight.takeIf { it > 0 } ?: 128
                val scale = min(1f, targetMaxDim.toFloat() / max(srcW, srcH).toFloat())
                val w = max(12, (srcW * scale).roundToInt())
                val h = max(12, (srcH * scale).roundToInt())
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bitmap)
                drawable.setBounds(0, 0, w, h)
                drawable.draw(canvas)

                val pixels = IntArray(w * h)
                val temp = IntArray(w * h)
                bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

                repeat(3) {
                    boxBlurHorizontal(pixels, temp, w, h, radius)
                    boxBlurVertical(temp, pixels, w, h, radius)
                }
                bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
                bitmap
            }.getOrNull()
        }

        private fun boxBlurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
            val denom = r * 2 + 1
            for (y in 0 until h) {
                val rowOff = y * w
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (i in -r..r) {
                    val c = src[rowOff + i.coerceIn(0, w - 1)]
                    rSum += (c ushr 16) and 0xFF
                    gSum += (c ushr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (x in 0 until w) {
                    dst[rowOff + x] = (0xFF shl 24) or
                        ((rSum / denom) shl 16) or
                        ((gSum / denom) shl 8) or
                        (bSum / denom)
                    val outIdx = rowOff + (x - r).coerceIn(0, w - 1)
                    val inIdx = rowOff + (x + r + 1).coerceIn(0, w - 1)
                    val cOut = src[outIdx]
                    val cIn = src[inIdx]
                    rSum += ((cIn ushr 16) and 0xFF) - ((cOut ushr 16) and 0xFF)
                    gSum += ((cIn ushr 8) and 0xFF) - ((cOut ushr 8) and 0xFF)
                    bSum += (cIn and 0xFF) - (cOut and 0xFF)
                }
            }
        }

        private fun boxBlurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
            val denom = r * 2 + 1
            for (x in 0 until w) {
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (i in -r..r) {
                    val c = src[i.coerceIn(0, h - 1) * w + x]
                    rSum += (c ushr 16) and 0xFF
                    gSum += (c ushr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (y in 0 until h) {
                    dst[y * w + x] = (0xFF shl 24) or
                        ((rSum / denom) shl 16) or
                        ((gSum / denom) shl 8) or
                        (bSum / denom)
                    val outIdx = (y - r).coerceIn(0, h - 1) * w + x
                    val inIdx = (y + r + 1).coerceIn(0, h - 1) * w + x
                    val cOut = src[outIdx]
                    val cIn = src[inIdx]
                    rSum += ((cIn ushr 16) and 0xFF) - ((cOut ushr 16) and 0xFF)
                    gSum += ((cIn ushr 8) and 0xFF) - ((cOut ushr 8) and 0xFF)
                    bSum += (cIn and 0xFF) - (cOut and 0xFF)
                }
            }
        }
    }
}
