package com.msi.openchat.feature.settings

import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import com.example.R
import com.example.databinding.DialogColorPickerBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.theme.ThemeResolver

object ColorPickerDialogHelper {

    private val quickSwatches: List<Int> = listOf(
        Color.parseColor("#0866F5"),
        Color.parseColor("#0088CC"),
        Color.parseColor("#4F46E5"),
        Color.parseColor("#7C3AED"),
        Color.parseColor("#0D9488"),
        Color.parseColor("#059669"),
        Color.parseColor("#D97706"),
        Color.parseColor("#E11D48"),
        Color.parseColor("#0F172A"),
        Color.parseColor("#111B21"),
        Color.parseColor("#1F2C34"),
        Color.parseColor("#F1F5F9"),
        Color.parseColor("#FFFFFF"),
        Color.parseColor("#000000")
    )

    fun show(
        context: Context,
        title: String,
        @ColorInt initialColor: Int,
        supportsAlpha: Boolean = false,
        @ColorInt contrastPartnerColor: Int? = null,
        showReset: Boolean = true,
        onColorSelected: (Int) -> Unit,
        onReset: (() -> Unit)? = null
    ) {
        val resolvedTheme = try {
            ServiceLocator.themeRuntime.resolvedTheme.value
        } catch (_: Exception) {
            null
        }
        val g = resolvedTheme?.global
        val dialogTheme = resolvedTheme?.component(ThemeConfig.COMPONENT_DIALOG)

        val binding = DialogColorPickerBinding.inflate(LayoutInflater.from(context))
        val density = context.resources.displayMetrics.density

        var selectedColor = if (supportsAlpha) initialColor else ColorUtils.setAlphaComponent(initialColor, 255)
        val hsv = FloatArray(3).also { Color.colorToHSV(selectedColor, it) }
        var preservedHue = hsv[0]
        var isInternalSync = false
        var isSpectrumMode = true

        // Apply active theme chrome to dialog surface & text labels
        val surfaceBg = dialogTheme?.backgroundColor ?: Color.WHITE
        val titleColor = dialogTheme?.textColor ?: Color.parseColor("#17212B")
        val subtitleColor = dialogTheme?.secondaryTextColor ?: Color.parseColor("#64748B")
        val dividerColor = dialogTheme?.borderColor ?: Color.parseColor("#E2E8F0")
        val primaryColor = g?.primary ?: Color.parseColor("#087EBA")
        val onPrimaryColor = g?.onPrimary ?: Color.WHITE
        val surfaceVariant = g?.surfaceVariant ?: Color.parseColor("#F1F5F9")
        val errorColor = g?.error ?: Color.parseColor("#BA1A1A")

        binding.textColorPickerTitle.text = title
        binding.textColorPickerTitle.setTextColor(titleColor)
        binding.textColorPickerHexBadge.setTextColor(subtitleColor)
        binding.labelColorPresets.setTextColor(subtitleColor)
        binding.labelColorRed.setTextColor(titleColor)
        binding.labelColorGreen.setTextColor(titleColor)
        binding.labelColorBlue.setTextColor(titleColor)
        binding.labelColorAlpha.setTextColor(titleColor)
        binding.textColorRedVal.setTextColor(subtitleColor)
        binding.textColorGreenVal.setTextColor(subtitleColor)
        binding.textColorBlueVal.setTextColor(subtitleColor)
        binding.textColorAlphaVal.setTextColor(subtitleColor)
        binding.cardColorComparison.strokeColor = dividerColor
        binding.frameColorCheckerboard.background = CheckerboardDrawable(5.5f * density)
        binding.viewAospColorSpectrum.setBorderColor(dividerColor)

        binding.tilColorHex.boxStrokeColor = primaryColor
        binding.tilColorHex.defaultHintTextColor = ColorStateList.valueOf(subtitleColor)
        binding.etColorHex.setTextColor(titleColor)

        binding.viewColorBefore.setBackgroundColor(initialColor)
        binding.layoutColorAlphaRow.visibility = if (supportsAlpha) View.VISIBLE else View.GONE

        val swatchHolders = mutableListOf<SwatchHolder>()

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
                binding.viewColorAfter.setBackgroundColor(selectedColor)

                val hex = ThemeResolver.formatHex(selectedColor, includeAlpha = supportsAlpha)
                binding.textColorPickerHexBadge.text = hex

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

                val opaqueSelected = ColorUtils.setAlphaComponent(selectedColor, 255)
                swatchHolders.forEach { holder ->
                    val matched = holder.color == opaqueSelected
                    val ringStroke = if (matched) (2.5f * density).toInt().coerceAtLeast(2) else (1f * density).toInt().coerceAtLeast(1)
                    holder.circle.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(holder.color)
                        setStroke(ringStroke, if (matched) primaryColor else dividerColor)
                    }
                    holder.check.visibility = if (matched) View.VISIBLE else View.GONE
                }

                if (contrastPartnerColor != null) {
                    val ratio = ThemeResolver.computeContrastRatio(selectedColor, contrastPartnerColor)
                    val lowContrast = ratio < 4.5
                    binding.textColorContrastStatus.visibility = View.VISIBLE
                    binding.textColorContrastStatus.text = if (lowContrast) {
                        context.getString(R.string.color_picker_contrast_warn, ratio)
                    } else {
                        context.getString(R.string.color_picker_contrast_ok, ratio)
                    }
                    val statusBg = if (lowContrast) {
                        ColorUtils.setAlphaComponent(errorColor, 34)
                    } else {
                        surfaceVariant
                    }
                    val statusText = if (lowContrast) errorColor else titleColor
                    binding.textColorContrastStatus.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 10f * density
                        setColor(statusBg)
                    }
                    binding.textColorContrastStatus.setTextColor(statusText)
                } else {
                    binding.textColorContrastStatus.visibility = View.GONE
                }
            } finally {
                isInternalSync = false
            }
        }

        // Spectrum & Hue touch callbacks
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

        // RGB / Alpha Slider listeners (with ScrollView touch lock)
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

        // Populate 2 compact rows of 7 AOSP/Material swatches with check indicator
        val swatchPx = (29 * density).toInt()
        fun populateRow(row: LinearLayout, colors: List<Int>) {
            row.removeAllViews()
            colors.forEachIndexed { index, colorInt ->
                val container = FrameLayout(context).apply {
                    layoutParams = LinearLayout.LayoutParams(swatchPx, swatchPx).apply {
                        if (index < colors.lastIndex) marginEnd = (5 * density).toInt()
                    }
                    contentDescription = ThemeResolver.formatHex(colorInt)
                    setOnClickListener {
                        selectedColor = if (supportsAlpha) {
                            ColorUtils.setAlphaComponent(colorInt, Color.alpha(selectedColor).coerceAtLeast(255))
                        } else {
                            colorInt
                        }
                        refreshUi(updateHexField = true, updateHsvFromRgb = true)
                    }
                }
                val circle = View(context).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
                val check = ImageView(context).apply {
                    val iconSize = (14 * density).toInt()
                    layoutParams = FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER)
                    setImageResource(R.drawable.ic_check_24)
                    val isLight = ColorUtils.calculateLuminance(colorInt) > 0.45
                    setColorFilter(if (isLight) Color.BLACK else Color.WHITE)
                    visibility = View.GONE
                }
                container.addView(circle)
                container.addView(check)
                row.addView(container)
                swatchHolders.add(SwatchHolder(colorInt, circle, check))
            }
        }
        populateRow(binding.layoutColorSwatchesRow1, quickSwatches.take(7))
        populateRow(binding.layoutColorSwatchesRow2, quickSwatches.drop(7))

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
        dialog.show()
        dialog.window?.setBackgroundDrawable(GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = (dialogTheme?.cornerRadiusDp ?: 18f).coerceAtMost(18f) * density
            setColor(surfaceBg)
            setStroke((1 * density).toInt().coerceAtLeast(1), dividerColor)
        })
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

    private data class SwatchHolder(
        @ColorInt val color: Int,
        val circle: View,
        val check: ImageView
    )
}
