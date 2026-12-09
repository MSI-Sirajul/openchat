package com.msi.openchat.feature.settings

import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import com.example.R
import com.example.databinding.DialogColorPickerBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.theme.ThemeResolver
import com.msi.openchat.core.ui.AppBlurHelper

object ColorPickerDialogHelper {

    fun show(
        context: Context,
        title: String,
        @ColorInt initialColor: Int,
        supportsAlpha: Boolean = false,
        @ColorInt contrastPartnerColor: Int? = null,
        showReset: Boolean = true,
        previewMode: PreviewMode = PreviewMode.HOME_SCREEN,
        previewConfig: ThemeConfig? = null,
        componentId: String? = null,
        previewMutator: ((ThemeConfig, Int) -> ThemeConfig)? = null,
        onColorSelected: (Int) -> Unit,
        onReset: (() -> Unit)? = null
    ) {
        val baseConfig = previewConfig ?: try {
            ServiceLocator.themeRuntime.config.value
        } catch (_: Exception) {
            ThemeConfig()
        }
        val fallbackResolver by lazy { ThemeResolver() }

        fun resolveForConfig(cfg: ThemeConfig): ResolvedTheme {
            return try {
                ServiceLocator.themeRuntime.resolvePreview(cfg, context)
            } catch (_: Exception) {
                fallbackResolver.resolve(context, cfg.normalized())
            }
        }

        val resolvedTheme = resolveForConfig(baseConfig)
        val g = resolvedTheme.global
        val dialogTheme = resolvedTheme.component(ThemeConfig.COMPONENT_DIALOG)

        val binding = DialogColorPickerBinding.inflate(LayoutInflater.from(context))
        val density = context.resources.displayMetrics.density

        var selectedColor = if (supportsAlpha) initialColor else ColorUtils.setAlphaComponent(initialColor, 255)
        val hsv = FloatArray(3).also { Color.colorToHSV(selectedColor, it) }
        var preservedHue = hsv[0]
        var isInternalSync = false
        var isSpectrumMode = true

        val surfaceBg = dialogTheme.backgroundColor
        val titleColor = dialogTheme.textColor
        val subtitleColor = dialogTheme.secondaryTextColor
        val dividerColor = dialogTheme.borderColor
        val primaryColor = g.primary
        val onPrimaryColor = g.onPrimary
        val errorColor = g.error

        binding.textColorPickerTitle.text = title
        binding.textColorPickerTitle.setTextColor(titleColor)
        binding.labelDialogPreview.setTextColor(subtitleColor)
        binding.labelColorRed.setTextColor(titleColor)
        binding.labelColorGreen.setTextColor(titleColor)
        binding.labelColorBlue.setTextColor(titleColor)
        binding.labelColorAlpha.setTextColor(titleColor)
        binding.textColorRedVal.setTextColor(subtitleColor)
        binding.textColorGreenVal.setTextColor(subtitleColor)
        binding.textColorBlueVal.setTextColor(subtitleColor)
        binding.textColorAlphaVal.setTextColor(subtitleColor)
        binding.viewAospColorSpectrum.setBorderColor(dividerColor)

        binding.tilColorHex.boxStrokeColor = primaryColor
        binding.tilColorHex.defaultHintTextColor = ColorStateList.valueOf(subtitleColor)
        binding.etColorHex.setTextColor(titleColor)
        binding.layoutColorAlphaRow.visibility = if (supportsAlpha) View.VISIBLE else View.GONE

        fun updateModeSwitcher() {
            binding.layoutPickerSpectrumPanel.visibility = if (isSpectrumMode) View.VISIBLE else View.GONE
            binding.layoutPickerRgbPanel.visibility = if (isSpectrumMode) View.GONE else View.VISIBLE

            binding.btnPickerModeSpectrum.backgroundTintList = ColorStateList.valueOf(
                if (isSpectrumMode) primaryColor else Color.TRANSPARENT
            )
            binding.btnPickerModeSpectrum.setTextColor(if (isSpectrumMode) onPrimaryColor else titleColor)
            binding.btnPickerModeSpectrum.strokeColor = ColorStateList.valueOf(
                if (isSpectrumMode) primaryColor else dividerColor
            )
            binding.btnPickerModeSpectrum.strokeWidth = if (isSpectrumMode) 0 else (1f * density).toInt().coerceAtLeast(1)

            binding.btnPickerModeRgb.backgroundTintList = ColorStateList.valueOf(
                if (!isSpectrumMode) primaryColor else Color.TRANSPARENT
            )
            binding.btnPickerModeRgb.setTextColor(if (!isSpectrumMode) onPrimaryColor else titleColor)
            binding.btnPickerModeRgb.strokeColor = ColorStateList.valueOf(
                if (!isSpectrumMode) primaryColor else dividerColor
            )
            binding.btnPickerModeRgb.strokeWidth = if (!isSpectrumMode) 0 else (1f * density).toInt().coerceAtLeast(1)
        }

        binding.btnPickerModeSpectrum.setOnClickListener {
            isSpectrumMode = true
            updateModeSwitcher()
        }
        binding.btnPickerModeRgb.setOnClickListener {
            isSpectrumMode = false
            updateModeSwitcher()
        }

        fun updateLivePreview() {
            val draftCfg = previewMutator?.invoke(baseConfig, selectedColor) ?: baseConfig
            val draftResolved = resolveForConfig(draftCfg)
            ThemePreviewRenderer.render(
                binding = binding.includeDialogPreviewStage,
                resolved = draftResolved,
                previewMode = previewMode,
                componentId = componentId
            )
        }

        fun refreshUi(updateHexField: Boolean, updateHsvFromRgb: Boolean) {
            isInternalSync = true
            try {
                val r = Color.red(selectedColor)
                val gChan = Color.green(selectedColor)
                val bChan = Color.blue(selectedColor)
                val a = Color.alpha(selectedColor)

                if (updateHsvFromRgb) {
                    val tempHsv = FloatArray(3)
                    Color.colorToHSV(selectedColor, tempHsv)
                    if (tempHsv[1] > 0.005f && tempHsv[2] > 0.005f) {
                        preservedHue = tempHsv[0]
                    }
                    hsv[0] = preservedHue
                    hsv[1] = tempHsv[1]
                    hsv[2] = tempHsv[2]
                }

                binding.viewAospHueBar.setHue(hsv[0])
                binding.viewAospColorSpectrum.setHsv(hsv[0], hsv[1], hsv[2])
                binding.viewColorAfter.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(selectedColor)
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), dividerColor)
                }

                val hex = ThemeResolver.formatHex(selectedColor, includeAlpha = supportsAlpha)
                if (updateHexField) {
                    val currentText = binding.etColorHex.text?.toString().orEmpty()
                    if (!currentText.equals(hex, ignoreCase = true)) {
                        binding.etColorHex.setText(hex)
                        binding.etColorHex.setSelection(hex.length)
                    }
                    binding.tilColorHex.error = null
                }

                if (binding.sliderColorRed.value.toInt() != r) binding.sliderColorRed.value = r.toFloat()
                if (binding.sliderColorGreen.value.toInt() != gChan) binding.sliderColorGreen.value = gChan.toFloat()
                if (binding.sliderColorBlue.value.toInt() != bChan) binding.sliderColorBlue.value = bChan.toFloat()
                binding.textColorRedVal.text = r.toString()
                binding.textColorGreenVal.text = gChan.toString()
                binding.textColorBlueVal.text = bChan.toString()

                if (supportsAlpha) {
                    if (binding.sliderColorAlpha.value.toInt() != a) binding.sliderColorAlpha.value = a.toFloat()
                    binding.textColorAlphaVal.text = a.toString()
                    val opaqueBase = ColorUtils.setAlphaComponent(selectedColor, 255)
                    binding.sliderColorAlpha.thumbTintList = ColorStateList.valueOf(primaryColor)
                    binding.sliderColorAlpha.trackActiveTintList = ColorStateList.valueOf(opaqueBase)
                    binding.sliderColorAlpha.trackInactiveTintList = ColorStateList.valueOf(dividerColor)
                }

                if (contrastPartnerColor != null) {
                    val ratio = ThemeResolver.computeContrastRatio(selectedColor, contrastPartnerColor)
                    if (ratio < 4.5) {
                        binding.textColorContrastStatus.visibility = View.VISIBLE
                        binding.textColorContrastStatus.text = context.getString(R.string.color_picker_contrast_warn, ratio)
                        binding.textColorContrastStatus.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 8f * density
                            setColor(ColorUtils.setAlphaComponent(errorColor, 30))
                        }
                        binding.textColorContrastStatus.setTextColor(errorColor)
                    } else {
                        binding.textColorContrastStatus.visibility = View.GONE
                    }
                } else {
                    binding.textColorContrastStatus.visibility = View.GONE
                }

                updateLivePreview()
            } finally {
                isInternalSync = false
            }
        }

        binding.viewAospHueBar.onHueChanged = { newHue ->
            if (!isInternalSync) {
                preservedHue = newHue
                hsv[0] = newHue
                val alpha = if (supportsAlpha) Color.alpha(selectedColor) else 255
                selectedColor = Color.HSVToColor(alpha, hsv)
                refreshUi(updateHexField = true, updateHsvFromRgb = false)
            }
        }
        binding.viewAospColorSpectrum.onSatValChanged = { newSat, newVal ->
            if (!isInternalSync) {
                hsv[0] = preservedHue
                hsv[1] = newSat
                hsv[2] = newVal
                val alpha = if (supportsAlpha) Color.alpha(selectedColor) else 255
                selectedColor = Color.HSVToColor(alpha, hsv)
                refreshUi(updateHexField = true, updateHsvFromRgb = false)
            }
        }

        val sliderListener = {
            if (!isInternalSync) {
                val r = binding.sliderColorRed.value.toInt().coerceIn(0, 255)
                val gr = binding.sliderColorGreen.value.toInt().coerceIn(0, 255)
                val bl = binding.sliderColorBlue.value.toInt().coerceIn(0, 255)
                val a = if (supportsAlpha) binding.sliderColorAlpha.value.toInt().coerceIn(0, 255) else 255
                selectedColor = Color.argb(a, r, gr, bl)
                refreshUi(updateHexField = true, updateHsvFromRgb = true)
            }
        }

        listOf(
            binding.sliderColorRed,
            binding.sliderColorGreen,
            binding.sliderColorBlue,
            binding.sliderColorAlpha
        ).forEach { slider ->
            slider.addOnSliderTouchListener(object : com.google.android.material.slider.Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(s: com.google.android.material.slider.Slider) {
                    s.parent?.requestDisallowInterceptTouchEvent(true)
                }

                override fun onStopTrackingTouch(s: com.google.android.material.slider.Slider) {
                    s.parent?.requestDisallowInterceptTouchEvent(false)
                }
            })
            slider.addOnChangeListener { _, _, fromUser -> if (fromUser) sliderListener() }
        }

        binding.etColorHex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (isInternalSync) return
                val raw = s?.toString().orEmpty()
                val parsed = ThemeResolver.parseHexOrNull(raw)
                if (parsed != null) {
                    selectedColor = if (supportsAlpha) parsed else ColorUtils.setAlphaComponent(parsed, 255)
                    binding.tilColorHex.error = null
                    refreshUi(updateHexField = false, updateHsvFromRgb = true)
                } else if (raw.isNotBlank()) {
                    binding.tilColorHex.error = context.getString(R.string.color_picker_hex_error)
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        updateModeSwitcher()
        refreshUi(updateHexField = true, updateHsvFromRgb = true)

        val builder = MaterialAlertDialogBuilder(context)
            .setView(binding.root)
            .setPositiveButton(context.getString(R.string.color_picker_apply)) { _, _ ->
                onColorSelected(selectedColor)
            }
            .setNegativeButton(context.getString(R.string.common_cancel), null)

        if (showReset && onReset != null) {
            builder.setNeutralButton(context.getString(R.string.color_picker_reset)) { _, _ ->
                onReset()
            }
        }

        val dialog = builder.create()
        dialog.window?.attributes?.windowAnimations = R.style.Style_OpenChat_DialogAnimations
        dialog.show()
        val glassBg = GlassEffectStyler.computeGlassSurfaceColor(surfaceBg, resolvedTheme, isDialog = true)
        val glassBorder = GlassEffectStyler.computeGlassBorderColor(dividerColor, resolvedTheme)
        dialog.window?.let { w ->
            w.setBackgroundDrawable(GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dialogTheme.cornerRadiusDp.coerceIn(18f, 28f) * density
                setColor(glassBg)
                setStroke((1 * density).toInt().coerceAtLeast(1), glassBorder)
            })
            AppBlurHelper.applyDialogWindowBlur(w, resolvedTheme.glass.dialogBlurPx)
            w.setDimAmount(if (resolvedTheme.isDark) 0.56f else 0.36f)
        }
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.apply {
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.apply {
            setTextColor(subtitleColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.apply {
            setTextColor(errorColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
    }
}
