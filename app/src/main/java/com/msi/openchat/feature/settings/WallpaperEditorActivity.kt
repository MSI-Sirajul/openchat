package com.msi.openchat.feature.settings

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.R
import com.example.databinding.ActivityWallpaperEditorBinding
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.SystemBarsThemeAdapter
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.theme.ThemeDomain
import com.msi.openchat.core.theme.ThemedActivity
import com.msi.openchat.core.ui.AppBackgroundManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Dedicated Coil-powered image editor for adjusting, zooming, panning, rotating (90-deg),
 * and cropping a selected photo before setting it as OpenChat's app or chat background.
 */
class WallpaperEditorActivity : ThemedActivity() {

    private lateinit var binding: ActivityWallpaperEditorBinding
    private var sourceUri: Uri? = null
    private var isGlobalTarget: Boolean = true
    private var isSyncingZoomSlider: Boolean = false
    private var isSaving: Boolean = false

    override val themeDomains: Set<ThemeDomain> = setOf(ThemeDomain.GLOBAL, ThemeDomain.SYSTEM_BARS)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        binding = ActivityWallpaperEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        isGlobalTarget = intent?.getBooleanExtra(EXTRA_IS_GLOBAL, true) ?: true
        sourceUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_IMAGE_URI, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_IMAGE_URI)
        }

        if (sourceUri == null) {
            Toast.makeText(this, getString(R.string.wallpaper_editor_load_failed), Toast.LENGTH_SHORT).show()
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        setupInsets()
        setupControls()
        applyEditorChrome(ServiceLocator.themeRuntime.resolvedTheme.value)
        loadSelectedImage(sourceUri!!)
    }

    override fun onThemeChanged(resolvedTheme: ResolvedTheme, changedDomains: Set<ThemeDomain>) {
        if (::binding.isInitialized) {
            applyEditorChrome(resolvedTheme)
        }
    }

    private fun setupInsets() {
        val basePadH = resources.getDimensionPixelSize(R.dimen.oc_page_padding_h)
        val baseTopControls = (12f * resources.displayMetrics.density).toInt()
        val baseBottomControls = (16f * resources.displayMetrics.density).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(binding.wallpaperEditorRoot) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.layoutEditorHeader.setPadding(bars.left, bars.top, bars.right, 0)
            binding.layoutEditorControls.setPadding(
                basePadH + bars.left,
                baseTopControls,
                basePadH + bars.right,
                baseBottomControls + bars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(binding.wallpaperEditorRoot)
    }

    private fun applyEditorChrome(resolved: ResolvedTheme) {
        val darkBar = 0xFF151C24.toInt()
        SystemBarsThemeAdapter.apply(
            activity = this,
            rootView = binding.wallpaperEditorRoot,
            statusBarColor = darkBar,
            navigationBarColor = darkBar
        )
        val primaryBtn = resolved.component(ThemeConfig.COMPONENT_BUTTON_PRIMARY)
        val primary = resolved.global.primary
        binding.btnEditorApply.backgroundTintList = ColorStateList.valueOf(primaryBtn.backgroundColor)
        binding.btnEditorApply.setTextColor(primaryBtn.textColor)
        binding.sliderWallpaperZoom.thumbTintList = ColorStateList.valueOf(primary)
        binding.sliderWallpaperZoom.trackActiveTintList = ColorStateList.valueOf(primary)
        binding.sliderWallpaperZoom.trackInactiveTintList = ColorStateList.valueOf(0xFF334155.toInt())
        binding.btnEditorReset.setTextColor(primary)
        binding.textEditorZoomValue.setTextColor(primary)

        val chipBg = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(primary, ColorUtils.setAlphaComponent(0xFF334155.toInt(), 180))
        )
        val chipText = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(resolved.global.onPrimary, 0xFFE2E8F0.toInt())
        )
        listOf(
            binding.chipAspectScreen,
            binding.chipAspect916,
            binding.chipAspect34,
            binding.chipAspect11,
            binding.chipAspectFree
        ).forEach { chip ->
            chip.chipBackgroundColor = chipBg
            chip.setTextColor(chipText)
            chip.chipStrokeWidth = 0f
        }
    }

    private fun setupControls() {
        binding.toolbarWallpaperEditor.setNavigationOnClickListener {
            setResult(RESULT_CANCELED)
            finish()
        }
        binding.btnEditorCancel.setOnClickListener {
            setResult(RESULT_CANCELED)
            finish()
        }
        binding.btnEditorReset.setOnClickListener {
            binding.cropViewWallpaper.resetTransform()
            binding.chipAspectScreen.isChecked = true
            binding.cropViewWallpaper.setAspectRatio(computeScreenAspectRatio())
        }

        binding.btnRotateLeft.setOnClickListener {
            binding.cropViewWallpaper.rotateBy(-90)
        }
        binding.btnRotateRight.setOnClickListener {
            binding.cropViewWallpaper.rotateBy(90)
        }

        binding.sliderWallpaperZoom.addOnChangeListener { _, value, fromUser ->
            binding.textEditorZoomValue.text = getString(
                R.string.wallpaper_editor_zoom_value,
                String.format(Locale.US, "%.1f", value)
            )
            if (fromUser && !isSyncingZoomSlider) {
                binding.cropViewWallpaper.setZoom(value, notifyListener = false)
            }
        }

        binding.cropViewWallpaper.onZoomChangedListener = { zoom ->
            isSyncingZoomSlider = true
            val clamped = zoom.coerceIn(WallpaperCropView.MIN_ZOOM, WallpaperCropView.MAX_ZOOM)
            binding.sliderWallpaperZoom.value = clamped
            binding.textEditorZoomValue.text = getString(
                R.string.wallpaper_editor_zoom_value,
                String.format(Locale.US, "%.1f", clamped)
            )
            isSyncingZoomSlider = false
        }

        // Default to Screen aspect ratio so crop matches device proportions nicely
        binding.cropViewWallpaper.setAspectRatio(computeScreenAspectRatio())
        binding.chipGroupAspectRatio.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val ratio = when (id) {
                R.id.chip_aspect_screen -> computeScreenAspectRatio()
                R.id.chip_aspect_9_16 -> 9f / 16f
                R.id.chip_aspect_3_4 -> 3f / 4f
                R.id.chip_aspect_1_1 -> 1f
                R.id.chip_aspect_free -> null
                else -> null
            }
            binding.cropViewWallpaper.setAspectRatio(ratio)
        }

        binding.btnEditorApply.setOnClickListener {
            applyAndSaveCroppedImage()
        }
    }

    private fun computeScreenAspectRatio(): Float {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.coerceAtLeast(1).toFloat()
        val h = dm.heightPixels.coerceAtLeast(1).toFloat()
        return (w / h).coerceIn(0.4f, 1.5f)
    }

    private fun loadSelectedImage(uri: Uri) {
        binding.progressWallpaperEditor.visibility = View.VISIBLE
        binding.btnEditorApply.isEnabled = false
        lifecycleScope.launch {
            val bitmap = decodeImageViaCoilOrResolver(uri)
            binding.progressWallpaperEditor.visibility = View.GONE
            if (bitmap != null && !bitmap.isRecycled) {
                binding.cropViewWallpaper.setBitmap(bitmap)
                binding.btnEditorApply.isEnabled = true
            } else {
                Toast.makeText(
                    this@WallpaperEditorActivity,
                    getString(R.string.wallpaper_editor_load_failed),
                    Toast.LENGTH_SHORT
                ).show()
                setResult(RESULT_CANCELED)
                finish()
            }
        }
    }

    private suspend fun decodeImageViaCoilOrResolver(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val loader = ImageLoader(this@WallpaperEditorActivity)
            val request = ImageRequest.Builder(this@WallpaperEditorActivity)
                .data(uri)
                .size(2048)
                .allowHardware(false)
                .build()
            val result = loader.execute(request)
            if (result is SuccessResult) {
                val bmp = (result.drawable as? BitmapDrawable)?.bitmap
                if (bmp != null && !bmp.isRecycled) return@withContext bmp
            }
        } catch (_: Exception) {}

        try {
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun applyAndSaveCroppedImage() {
        if (isSaving) return
        isSaving = true
        binding.btnEditorApply.isEnabled = false
        binding.progressWallpaperEditor.visibility = View.VISIBLE

        val prefix = if (isGlobalTarget) "app_bg_" else "chat_bg_"
        val cropped = binding.cropViewWallpaper.renderCroppedBitmap(maxOutputPx = 1920)
        if (cropped == null) {
            isSaving = false
            binding.progressWallpaperEditor.visibility = View.GONE
            binding.btnEditorApply.isEnabled = true
            Toast.makeText(this, getString(R.string.settings_app_background_image_failed), Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            val savedPath = AppBackgroundManager.saveBackgroundBitmap(
                context = this@WallpaperEditorActivity,
                bitmap = cropped,
                filePrefix = prefix,
                recycleAfterSave = true
            )
            binding.progressWallpaperEditor.visibility = View.GONE
            isSaving = false
            if (!savedPath.isNullOrBlank()) {
                val resultIntent = Intent().apply {
                    putExtra(EXTRA_SAVED_IMAGE_PATH, savedPath)
                    putExtra(EXTRA_IS_GLOBAL, isGlobalTarget)
                }
                setResult(RESULT_OK, resultIntent)
                finish()
            } else {
                binding.btnEditorApply.isEnabled = true
                Toast.makeText(
                    this@WallpaperEditorActivity,
                    getString(R.string.settings_app_background_image_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    companion object {
        const val EXTRA_IMAGE_URI = "extra_wallpaper_image_uri"
        const val EXTRA_IS_GLOBAL = "extra_wallpaper_is_global"
        const val EXTRA_SAVED_IMAGE_PATH = "extra_saved_wallpaper_image_path"

        fun createIntent(context: Context, imageUri: Uri, isGlobal: Boolean): Intent {
            return Intent(context, WallpaperEditorActivity::class.java).apply {
                putExtra(EXTRA_IMAGE_URI, imageUri)
                putExtra(EXTRA_IS_GLOBAL, isGlobal)
            }
        }
    }
}
