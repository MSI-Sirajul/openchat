package com.msi.openchat.core.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.util.LruCache
import android.view.Window
import android.view.WindowManager
import android.widget.ImageView
import android.widget.PopupWindow
import com.example.R
import com.msi.openchat.core.performance.DevicePerformanceTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Hardware-accelerated subtle blur coordinator for wallpapers and modal backdrops.
 * - Physical API 31+ (Android 12+): GPU RenderEffect blur + checked cross-window blur-behind.
 * - Emulators / API 26–30 / Low-end / Blur disabled: Safe 1/8th-resolution CPU StackBlur & dimmed scrims.
 */
object AppBlurHelper {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val blurBitmapCache = LruCache<String, Bitmap>(6)
    private val appliedRenderEffectDp = java.util.WeakHashMap<ImageView, Float>()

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

    @JvmStatic
    @JvmOverloads
    fun applyPopupWindowBlur(
        popup: PopupWindow?,
        hostWindow: Window?,
        blurRadiusPx: Int = 22
    ) {
        if (popup == null || DevicePerformanceTier.isRobolectric()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (blurRadiusPx <= 0 || !canUseCrossWindowBlur(hostWindow)) return
        try {
            val decor = popup.contentView?.rootView ?: return
            val lp = decor.layoutParams as? WindowManager.LayoutParams ?: return
            val wm = decor.context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            lp.blurBehindRadius = blurRadiusPx.coerceIn(8, 36)
            wm.updateViewLayout(decor, lp)
        } catch (_: Throwable) {}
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
