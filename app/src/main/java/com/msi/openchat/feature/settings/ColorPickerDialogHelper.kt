package com.msi.openchat.feature.settings

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.example.R
import com.example.databinding.DialogColorPickerBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.msi.openchat.core.theme.ThemeResolver

object ColorPickerDialogHelper {

    private val quickSwatches: List<Int> = listOf(
        Color.parseColor("#0088CC"),
        Color.parseColor("#2563EB"),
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
        val binding = DialogColorPickerBinding.inflate(LayoutInflater.from(context))
        var selectedColor = if (supportsAlpha) initialColor else ColorUtils.setAlphaComponent(initialColor, 255)
        var isInternalSync = false

        binding.textColorPickerTitle.text = title
        binding.viewColorBefore.setBackgroundColor(initialColor)
        binding.layoutColorAlphaRow.visibility = if (supportsAlpha) View.VISIBLE else View.GONE

        fun refreshUi(updateHexField: Boolean) {
            isInternalSync = true
            try {
                val r = Color.red(selectedColor)
                val g = Color.green(selectedColor)
                val b = Color.blue(selectedColor)
                val a = Color.alpha(selectedColor)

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
                if (binding.sliderColorGreen.value.toInt() != g) binding.sliderColorGreen.value = g.toFloat()
                if (binding.sliderColorBlue.value.toInt() != b) binding.sliderColorBlue.value = b.toFloat()
                binding.textColorRedVal.text = r.toString()
                binding.textColorGreenVal.text = g.toString()
                binding.textColorBlueVal.text = b.toString()

                if (supportsAlpha) {
                    if (binding.sliderColorAlpha.value.toInt() != a) binding.sliderColorAlpha.value = a.toFloat()
                    binding.textColorAlphaVal.text = a.toString()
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
                    val bgColor = ContextCompat.getColor(
                        context,
                        if (lowContrast) R.color.color_danger_container else R.color.color_surface_variant
                    )
                    val textColor = ContextCompat.getColor(
                        context,
                        if (lowContrast) R.color.color_error else R.color.color_primary_text
                    )
                    binding.textColorContrastStatus.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 10f * context.resources.displayMetrics.density
                        setColor(bgColor)
                    }
                    binding.textColorContrastStatus.setTextColor(textColor)
                } else {
                    binding.textColorContrastStatus.visibility = View.GONE
                }
            } finally {
                isInternalSync = false
            }
        }

        val sliderListener = {
            if (!isInternalSync) {
                val r = binding.sliderColorRed.value.toInt().coerceIn(0, 255)
                val g = binding.sliderColorGreen.value.toInt().coerceIn(0, 255)
                val b = binding.sliderColorBlue.value.toInt().coerceIn(0, 255)
                val a = if (supportsAlpha) binding.sliderColorAlpha.value.toInt().coerceIn(0, 255) else 255
                selectedColor = Color.argb(a, r, g, b)
                refreshUi(updateHexField = true)
            }
        }

        binding.sliderColorRed.addOnChangeListener { _, _, fromUser -> if (fromUser) sliderListener() }
        binding.sliderColorGreen.addOnChangeListener { _, _, fromUser -> if (fromUser) sliderListener() }
        binding.sliderColorBlue.addOnChangeListener { _, _, fromUser -> if (fromUser) sliderListener() }
        binding.sliderColorAlpha.addOnChangeListener { _, _, fromUser -> if (fromUser) sliderListener() }

        binding.etColorHex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (isInternalSync) return
                val raw = s?.toString().orEmpty()
                val parsed = ThemeResolver.parseHexOrNull(raw)
                if (parsed != null) {
                    selectedColor = if (supportsAlpha) parsed else ColorUtils.setAlphaComponent(parsed, 255)
                    binding.tilColorHex.error = null
                    refreshUi(updateHexField = false)
                } else if (raw.isNotBlank()) {
                    binding.tilColorHex.error = context.getString(R.string.color_picker_hex_error)
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        // Populate 2 rows of 7 swatches
        val density = context.resources.displayMetrics.density
        val swatchPx = (34 * density).toInt()
        val dividerColor = ContextCompat.getColor(context, R.color.color_divider)

        fun populateRow(row: LinearLayout, colors: List<Int>) {
            row.removeAllViews()
            colors.forEachIndexed { index, colorInt ->
                val swatch = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(swatchPx, swatchPx).apply {
                        if (index < colors.lastIndex) marginEnd = (6 * density).toInt()
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(colorInt)
                        setStroke((1 * density).toInt().coerceAtLeast(1), dividerColor)
                    }
                    contentDescription = ThemeResolver.formatHex(colorInt)
                    setOnClickListener {
                        selectedColor = if (supportsAlpha) {
                            ColorUtils.setAlphaComponent(colorInt, Color.alpha(selectedColor).coerceAtLeast(255))
                        } else {
                            colorInt
                        }
                        refreshUi(updateHexField = true)
                    }
                }
                row.addView(swatch)
            }
        }
        populateRow(binding.layoutColorSwatchesRow1, quickSwatches.take(7))
        populateRow(binding.layoutColorSwatchesRow2, quickSwatches.drop(7))

        refreshUi(updateHexField = true)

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
        builder.show()
    }
}
