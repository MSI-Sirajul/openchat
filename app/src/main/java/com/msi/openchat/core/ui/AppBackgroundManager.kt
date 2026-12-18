package com.msi.openchat.core.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.View
import android.widget.ImageView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import coil.load
import com.example.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class AppBackgroundConfig(
    val type: String = TYPE_DEFAULT,
    val value: String = "",
    val applyToHome: Boolean = true,
    val opacityPercent: Float = DEFAULT_OPACITY_PERCENT
) {
    val isCustom: Boolean
        get() = type != TYPE_DEFAULT && (type == TYPE_PRESET || type == TYPE_SOLID || type == TYPE_IMAGE) && value.isNotBlank()

    companion object {
        const val TYPE_DEFAULT = "default"
        const val TYPE_PRESET = "preset"
        const val TYPE_SOLID = "solid"
        const val TYPE_IMAGE = "image"
        const val DEFAULT_OPACITY_PERCENT = 100f
        const val MIN_OPACITY_PERCENT = 0f
        const val MAX_OPACITY_PERCENT = 100f
    }
}

data class BackgroundOption(
    val id: String,
    val type: String,
    val value: String,
    val labelRes: Int,
    val startColor: Int,
    val endColor: Int
)

object AppBackgroundManager {

    private const val BACKGROUNDS_DIR = "backgrounds"
    private const val MAX_IMAGE_DIMENSION_PX = 1920
    private val bitmapCache = android.util.LruCache<String, Bitmap>(4)
    private val appliedSignatures = java.util.WeakHashMap<ImageView, AppliedBgSignature>()

    private data class AppliedBgSignature(
        val config: AppBackgroundConfig,
        val isDark: Boolean,
        val forHome: Boolean,
        val blurRadiusDp: Float,
        val fileLastModified: Long
    )

    val builtInPresets: List<BackgroundOption> = listOf(
        BackgroundOption(
            id = "default",
            type = AppBackgroundConfig.TYPE_DEFAULT,
            value = "",
            labelRes = R.string.settings_bg_option_default,
            startColor = Color.parseColor("#EFEAE2"),
            endColor = Color.parseColor("#E2DDD4")
        ),
        BackgroundOption(
            id = "ocean",
            type = AppBackgroundConfig.TYPE_PRESET,
            value = "ocean",
            labelRes = R.string.settings_bg_option_ocean,
            startColor = Color.parseColor("#1D63B8"),
            endColor = Color.parseColor("#0D2B52")
        ),
        BackgroundOption(
            id = "emerald",
            type = AppBackgroundConfig.TYPE_PRESET,
            value = "emerald",
            labelRes = R.string.settings_bg_option_emerald,
            startColor = Color.parseColor("#0F766E"),
            endColor = Color.parseColor("#082F2C")
        ),
        BackgroundOption(
            id = "sunset",
            type = AppBackgroundConfig.TYPE_PRESET,
            value = "sunset",
            labelRes = R.string.settings_bg_option_sunset,
            startColor = Color.parseColor("#9D3C63"),
            endColor = Color.parseColor("#2E1938")
        ),
        BackgroundOption(
            id = "lavender",
            type = AppBackgroundConfig.TYPE_PRESET,
            value = "lavender",
            labelRes = R.string.settings_bg_option_lavender,
            startColor = Color.parseColor("#6351A6"),
            endColor = Color.parseColor("#241D47")
        ),
        BackgroundOption(
            id = "midnight",
            type = AppBackgroundConfig.TYPE_PRESET,
            value = "midnight",
            labelRes = R.string.settings_bg_option_midnight,
            startColor = Color.parseColor("#1D2D44"),
            endColor = Color.parseColor("#0B1320")
        ),
        BackgroundOption(
            id = "sand",
            type = AppBackgroundConfig.TYPE_PRESET,
            value = "sand",
            labelRes = R.string.settings_bg_option_sand,
            startColor = Color.parseColor("#EAE0CC"),
            endColor = Color.parseColor("#CFC0A3")
        )
    )

    val solidColorOptions: List<BackgroundOption> = listOf(
        BackgroundOption(
            id = "solid_sky",
            type = AppBackgroundConfig.TYPE_SOLID,
            value = "#DCEBFB",
            labelRes = R.string.settings_bg_color_sky,
            startColor = Color.parseColor("#DCEBFB"),
            endColor = Color.parseColor("#DCEBFB")
        ),
        BackgroundOption(
            id = "solid_mint",
            type = AppBackgroundConfig.TYPE_SOLID,
            value = "#DCF2EA",
            labelRes = R.string.settings_bg_color_mint,
            startColor = Color.parseColor("#DCF2EA"),
            endColor = Color.parseColor("#DCF2EA")
        ),
        BackgroundOption(
            id = "solid_ivory",
            type = AppBackgroundConfig.TYPE_SOLID,
            value = "#F5EFE6",
            labelRes = R.string.settings_bg_color_ivory,
            startColor = Color.parseColor("#F5EFE6"),
            endColor = Color.parseColor("#F5EFE6")
        ),
        BackgroundOption(
            id = "solid_blush",
            type = AppBackgroundConfig.TYPE_SOLID,
            value = "#F5E1E8",
            labelRes = R.string.settings_bg_color_blush,
            startColor = Color.parseColor("#F5E1E8"),
            endColor = Color.parseColor("#F5E1E8")
        ),
        BackgroundOption(
            id = "solid_slate",
            type = AppBackgroundConfig.TYPE_SOLID,
            value = "#1B2635",
            labelRes = R.string.settings_bg_color_slate,
            startColor = Color.parseColor("#1B2635"),
            endColor = Color.parseColor("#1B2635")
        ),
        BackgroundOption(
            id = "solid_plum",
            type = AppBackgroundConfig.TYPE_SOLID,
            value = "#2A1B33",
            labelRes = R.string.settings_bg_color_plum,
            startColor = Color.parseColor("#2A1B33"),
            endColor = Color.parseColor("#2A1B33")
        ),
        BackgroundOption(
            id = "solid_forest",
            type = AppBackgroundConfig.TYPE_SOLID,
            value = "#122B24",
            labelRes = R.string.settings_bg_color_forest,
            startColor = Color.parseColor("#122B24"),
            endColor = Color.parseColor("#122B24")
        )
    )

    fun createDrawableForConfig(context: Context, config: AppBackgroundConfig): Drawable? {
        if (!config.isCustom) return null
        return when (config.type) {
            AppBackgroundConfig.TYPE_PRESET -> {
                val preset = builtInPresets.firstOrNull { it.value == config.value }
                    ?: return null
                GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(preset.startColor, preset.endColor)
                )
            }
            AppBackgroundConfig.TYPE_SOLID -> {
                val parsed = parseColorOrNull(config.value) ?: return null
                ColorDrawable(parsed)
            }
            else -> null
        }
    }

    @JvmStatic
    fun clearBackground(imageView: ImageView?, scrimView: View?) {
        if (imageView == null) return
        appliedSignatures.remove(imageView)
        AppBlurHelper.applyWallpaperBlur(imageView, 0f)
        if (imageView.drawable != null) {
            imageView.setImageDrawable(null)
        }
        if (imageView.alpha != 1f) {
            imageView.alpha = 1f
        }
        if (imageView.visibility != View.GONE) {
            imageView.visibility = View.GONE
        }
        if (scrimView != null && scrimView.visibility != View.GONE) {
            scrimView.visibility = View.GONE
        }
    }

    @JvmOverloads
    fun applyBackground(
        imageView: ImageView,
        scrimView: View?,
        config: AppBackgroundConfig,
        isDark: Boolean,
        forHome: Boolean,
        blurRadiusDp: Float = 0f
    ) {
        val context = imageView.context
        if (!config.isCustom || (forHome && !config.applyToHome)) {
            val inactiveSig = AppliedBgSignature(config, isDark, forHome, 0f, 0L)
            if (appliedSignatures[imageView] == inactiveSig &&
                imageView.visibility == View.GONE &&
                imageView.drawable == null &&
                (scrimView == null || scrimView.visibility == View.GONE)
            ) {
                return
            }
            clearBackground(imageView, scrimView)
            appliedSignatures[imageView] = inactiveSig
            return
        }

        val fileLastModified = resolveLocalFileModified(config)
        val sig = AppliedBgSignature(config, isDark, forHome, blurRadiusDp, fileLastModified)
        if (appliedSignatures[imageView] == sig &&
            imageView.visibility == View.VISIBLE &&
            imageView.drawable != null
        ) {
            return
        }

        val alphaFraction = computeBackgroundAlpha(config.opacityPercent)
        if (imageView.scaleType != ImageView.ScaleType.CENTER_CROP) {
            imageView.scaleType = ImageView.ScaleType.CENTER_CROP
        }
        if (imageView.alpha != alphaFraction) {
            imageView.alpha = alphaFraction
        }
        if (imageView.visibility != View.VISIBLE) {
            imageView.visibility = View.VISIBLE
        }
        when (config.type) {
            AppBackgroundConfig.TYPE_PRESET, AppBackgroundConfig.TYPE_SOLID -> {
                val drawable = createDrawableForConfig(context, config)
                if (drawable == null) {
                    clearBackground(imageView, scrimView)
                    return
                }
                imageView.setImageDrawable(drawable)
                AppBlurHelper.applyWallpaperBlur(imageView, blurRadiusDp)
                applyScrim(scrimView, context, isDark, forHome, isImage = false, opacityFraction = alphaFraction)
                appliedSignatures[imageView] = sig
            }
            AppBackgroundConfig.TYPE_IMAGE -> {
                val loaded = loadImageIntoView(imageView, config.value)
                if (!loaded) {
                    clearBackground(imageView, scrimView)
                    return
                }
                AppBlurHelper.applyWallpaperBlur(imageView, blurRadiusDp)
                applyScrim(scrimView, context, isDark, forHome, isImage = true, opacityFraction = alphaFraction)
                appliedSignatures[imageView] = sig
            }
            else -> {
                clearBackground(imageView, scrimView)
            }
        }
    }

    private fun resolveLocalFileModified(config: AppBackgroundConfig): Long {
        if (config.type != AppBackgroundConfig.TYPE_IMAGE) return 0L
        val v = config.value
        if (v.startsWith("https://", ignoreCase = true) || v.startsWith("content://", ignoreCase = true)) {
            return 0L
        }
        return try {
            File(v.removePrefix("file://")).lastModified()
        } catch (_: Exception) {
            0L
        }
    }

    fun computeBackgroundAlpha(opacityPercent: Float): Float {
        return (opacityPercent.coerceIn(
            AppBackgroundConfig.MIN_OPACITY_PERCENT,
            AppBackgroundConfig.MAX_OPACITY_PERCENT
        ) / 100f).coerceIn(0f, 1f)
    }

    fun resolveThemeColor(context: Context, attrRes: Int, fallbackColorRes: Int): Int {
        val typedValue = android.util.TypedValue()
        if (context.theme.resolveAttribute(attrRes, typedValue, true)) {
            if (typedValue.type in android.util.TypedValue.TYPE_FIRST_COLOR_INT..android.util.TypedValue.TYPE_LAST_COLOR_INT) {
                return typedValue.data
            }
            if (typedValue.resourceId != 0) {
                return ContextCompat.getColor(context, typedValue.resourceId)
            }
        }
        return ContextCompat.getColor(context, fallbackColorRes)
    }

    private fun applyScrim(
        scrimView: View?,
        context: Context,
        isDark: Boolean,
        forHome: Boolean,
        isImage: Boolean,
        opacityFraction: Float
    ) {
        if (scrimView == null) return
        if (opacityFraction <= 0.01f) {
            scrimView.visibility = View.GONE
            return
        }
        if (forHome) {
            val surface = resolveThemeColor(context, R.attr.ocSurface, R.color.oc_surface)
            val baseAlpha = if (isImage) 76f else 56f
            val scrimAlpha = kotlin.math.round(baseAlpha * opacityFraction).toInt().coerceIn(0, 255)
            scrimView.setBackgroundColor(ColorUtils.setAlphaComponent(surface, scrimAlpha))
            scrimView.visibility = if (scrimAlpha > 0) View.VISIBLE else View.GONE
        } else if (isImage) {
            val baseAlpha = if (isDark) 52f else 28f
            val scrimAlpha = kotlin.math.round(baseAlpha * opacityFraction).toInt().coerceIn(0, 255)
            val scrimColor = if (isDark) Color.argb(scrimAlpha, 0, 0, 0) else Color.argb(scrimAlpha, 255, 255, 255)
            scrimView.setBackgroundColor(scrimColor)
            scrimView.visibility = if (scrimAlpha > 0) View.VISIBLE else View.GONE
        } else {
            scrimView.visibility = View.GONE
        }
    }

    fun computeBarAlpha(config: AppBackgroundConfig): Int {
        if (!config.isCustom) return 255
        val opacityFraction = computeBackgroundAlpha(config.opacityPercent)
        return kotlin.math.round(255f - (140f * opacityFraction)).toInt().coerceIn(96, 255)
    }

    internal fun isAllowedLocalBackgroundFile(context: Context, file: File): Boolean {
        return try {
            val canonicalTarget = file.canonicalPath
            val allowedRoots = listOf(
                File(context.filesDir, BACKGROUNDS_DIR).canonicalPath,
                context.filesDir.canonicalPath,
                context.cacheDir.canonicalPath
            )
            allowedRoots.any { root ->
                canonicalTarget == root || canonicalTarget.startsWith(root + File.separator)
            }
        } catch (_: Exception) {
            false
        }
    }

    internal fun isAllowedBackgroundSource(rawValue: String): Boolean {
        val trimmed = rawValue.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.startsWith("http://", ignoreCase = true)) return false
        return trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("content://", ignoreCase = true) ||
            trimmed.startsWith("file://", ignoreCase = true) ||
            trimmed.startsWith("/")
    }

    private fun loadImageIntoView(imageView: ImageView, rawValue: String): Boolean {
        if (!isAllowedBackgroundSource(rawValue)) return false
        val context = imageView.context
        if (rawValue.startsWith("https://", ignoreCase = true) || rawValue.startsWith("content://", ignoreCase = true)) {
            imageView.load(Uri.parse(rawValue)) { crossfade(false) }
            return true
        }
        val file = File(rawValue.removePrefix("file://"))
        if (!isAllowedLocalBackgroundFile(context, file)) return false
        if (file.exists() && file.length() > 0L) {
            val cacheKey = "${file.absolutePath}:${file.lastModified()}"
            val cached = bitmapCache.get(cacheKey)
            if (cached != null && !cached.isRecycled) {
                imageView.setImageBitmap(cached)
                return true
            }
            val bitmap = decodeSampledBitmap(file.absolutePath, MAX_IMAGE_DIMENSION_PX, MAX_IMAGE_DIMENSION_PX)
            if (bitmap != null) {
                bitmapCache.put(cacheKey, bitmap)
                imageView.setImageBitmap(bitmap)
                return true
            }
            imageView.load(file) { crossfade(false) }
            return true
        }
        return false
    }

    suspend fun saveBackgroundImageFromUri(
        context: Context,
        uri: Uri,
        filePrefix: String = "openchat_bg_"
    ): String? = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, BACKGROUNDS_DIR).apply { mkdirs() }
        val normalizedPrefix = filePrefix.ifBlank { "openchat_bg_" }
        val targetFile = File(dir, "${normalizedPrefix}${System.currentTimeMillis()}.jpg")

        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }

            val sampleSize = calculateInSampleSize(bounds, MAX_IMAGE_DIMENSION_PX, MAX_IMAGE_DIMENSION_PX)
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decodedBitmap: Bitmap? = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }

            if (decodedBitmap != null) {
                FileOutputStream(targetFile).use { out ->
                    decodedBitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                }
                decodedBitmap.recycle()
                bitmapCache.evictAll()
                cleanupOldBackgroundFiles(dir, keep = targetFile, filePrefix = normalizedPrefix)
                return@withContext targetFile.absolutePath
            }

            // Fallback raw stream copy if Bitmap decode is unavailable
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(targetFile).use { output ->
                    input.copyTo(output)
                }
            }
            if (targetFile.exists() && targetFile.length() > 0L) {
                bitmapCache.evictAll()
                cleanupOldBackgroundFiles(dir, keep = targetFile, filePrefix = normalizedPrefix)
                return@withContext targetFile.absolutePath
            }
        } catch (_: Exception) {
            try {
                if (targetFile.exists()) targetFile.delete()
            } catch (_: Exception) {}
        }
        null
    }

    suspend fun saveBackgroundBitmap(
        context: Context,
        bitmap: Bitmap,
        filePrefix: String = "openchat_bg_",
        recycleAfterSave: Boolean = false
    ): String? = withContext(Dispatchers.IO) {
        saveBackgroundBitmapSync(context, bitmap, filePrefix, recycleAfterSave)
    }

    fun saveBackgroundBitmapSync(
        context: Context,
        bitmap: Bitmap,
        filePrefix: String = "openchat_bg_",
        recycleAfterSave: Boolean = false
    ): String? {
        val dir = File(context.filesDir, BACKGROUNDS_DIR).apply { mkdirs() }
        val normalizedPrefix = filePrefix.ifBlank { "openchat_bg_" }
        val targetFile = File(dir, "${normalizedPrefix}${System.currentTimeMillis()}.jpg")
        return try {
            FileOutputStream(targetFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            if (recycleAfterSave && !bitmap.isRecycled) {
                bitmap.recycle()
            }
            bitmapCache.evictAll()
            cleanupOldBackgroundFiles(dir, keep = targetFile, filePrefix = normalizedPrefix)
            if (targetFile.exists() && targetFile.length() > 0L) targetFile.absolutePath else null
        } catch (_: Exception) {
            try {
                if (targetFile.exists()) targetFile.delete()
            } catch (_: Exception) {}
            null
        }
    }

    fun findSavedBackgroundImagePath(context: Context, filePrefix: String): String? {
        return try {
            val dir = File(context.filesDir, BACKGROUNDS_DIR)
            if (!dir.exists()) return null
            dir.listFiles()
                ?.filter { it.isFile && it.length() > 0L && (filePrefix.isBlank() || it.name.startsWith(filePrefix)) }
                ?.maxByOrNull { it.lastModified() }
                ?.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    fun loadThumbnailBitmap(context: Context, rawValue: String, reqSizePx: Int = 160): Bitmap? {
        if (!isAllowedBackgroundSource(rawValue)) return null
        val file = File(rawValue.removePrefix("file://"))
        if (!isAllowedLocalBackgroundFile(context, file)) return null
        if (!file.exists() || file.length() <= 0L) return null
        return decodeSampledBitmap(file.absolutePath, reqSizePx, reqSizePx)
    }

    fun clearSavedBackgroundFiles(context: Context, filePrefix: String? = null) {
        try {
            bitmapCache.evictAll()
            val dir = File(context.filesDir, BACKGROUNDS_DIR)
            if (dir.exists()) {
                dir.listFiles()?.forEach { file ->
                    if (filePrefix.isNullOrBlank() || file.name.startsWith(filePrefix)) {
                        file.delete()
                    }
                }
            }
        } catch (_: Exception) {}
    }

    private fun cleanupOldBackgroundFiles(dir: File, keep: File, filePrefix: String) {
        try {
            dir.listFiles()?.forEach { file ->
                if (file.isFile &&
                    file.name.startsWith(filePrefix) &&
                    file.absolutePath != keep.absolutePath
                ) {
                    file.delete()
                }
            }
        } catch (_: Exception) {}
    }

    private fun decodeSampledBitmap(path: String, reqWidth: Int, reqHeight: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            val sample = calculateInSampleSize(opts, reqWidth, reqHeight)
            val loadOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(path, loadOpts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val height = options.outHeight
        val width = options.outWidth
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize.coerceAtLeast(1)
    }

    private fun parseColorOrNull(hex: String): Int? {
        return try {
            Color.parseColor(hex)
        } catch (_: Exception) {
            null
        }
    }

    fun computeBubbleBackgroundAlpha(transparencyPercent: Float): Int {
        val clamped = transparencyPercent.coerceIn(0f, 80f)
        return (((100f - clamped) / 100f) * 255f).toInt().coerceIn(51, 255)
    }

    fun describeCurrentBackground(context: Context, config: AppBackgroundConfig): String {
        if (!config.isCustom) return context.getString(R.string.settings_bg_option_default)
        return when (config.type) {
            AppBackgroundConfig.TYPE_IMAGE -> context.getString(R.string.settings_bg_option_custom_image)
            AppBackgroundConfig.TYPE_PRESET -> {
                val match = builtInPresets.firstOrNull { it.value == config.value }
                if (match != null) context.getString(match.labelRes) else context.getString(R.string.settings_bg_option_custom_preset)
            }
            AppBackgroundConfig.TYPE_SOLID -> {
                val match = solidColorOptions.firstOrNull { it.value.equals(config.value, ignoreCase = true) }
                if (match != null) context.getString(match.labelRes) else config.value
            }
            else -> context.getString(R.string.settings_bg_option_default)
        }
    }
}
