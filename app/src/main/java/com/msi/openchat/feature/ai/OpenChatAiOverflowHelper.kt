package com.msi.openchat.feature.ai

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupWindow
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import com.example.R
import com.example.databinding.DialogOpenchatAiModelPickerBinding
import com.example.databinding.ItemOpenchatAiModelOptionBinding
import com.example.databinding.PopupOpenchatAiOverflowBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.msi.openchat.core.ai.SelectableAiModel
import com.msi.openchat.core.motion.AppMotion
import com.msi.openchat.core.theme.GlassEffectStyler
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeConfig
import com.msi.openchat.core.ui.AppBlurHelper
import com.msi.openchat.feature.ai.settings.OpenChatAISettingsActivity
import java.util.Locale

internal class OpenChatAiOverflowHelper(
    private val fragment: Fragment,
    private val viewModel: OpenChatAiViewModel,
    private val themeProvider: () -> ResolvedTheme
) {
    private var activePopup: PopupWindow? = null
    private var activePopupBinding: PopupOpenchatAiOverflowBinding? = null
    private var activeModelDialog: AlertDialog? = null
    private var activeModelDialogBinding: DialogOpenchatAiModelPickerBinding? = null
    private var activeClearDialog: AlertDialog? = null
    private var isBindingUi = false

    fun showOverflowMenu(anchor: View) {
        dismissOverflow()
        val ctx = fragment.requireContext()
        val resolved = themeProvider()
        val b = PopupOpenchatAiOverflowBinding.inflate(LayoutInflater.from(ctx))
        activePopupBinding = b

        styleOverflowPopup(b, resolved)
        syncOverflowMenuState(viewModel.screenState.value)

        b.btnOverflowModeFast.setOnClickListener {
            viewModel.setFastMode(true)
        }
        b.btnOverflowModeSmart.setOnClickListener {
            viewModel.setFastMode(false)
        }
        b.rowOverflowMode.setOnClickListener {
            val isCurrentlyFast = viewModel.screenState.value.isFastMode
            viewModel.setFastMode(!isCurrentlyFast)
        }

        b.rowOverflowSelectModel.setOnClickListener {
            dismissOverflow()
            openModelPickerDialog()
        }

        b.switchOverflowWebSearch.setOnCheckedChangeListener { _, isChecked ->
            if (!isBindingUi) {
                viewModel.setWebSearchEnabled(isChecked)
            }
        }
        b.rowOverflowWebSearch.setOnClickListener {
            b.switchOverflowWebSearch.toggle()
        }

        b.switchOverflowGlobalAi.setOnCheckedChangeListener { _, isChecked ->
            if (!isBindingUi) {
                viewModel.setGlobalAiEnabled(isChecked)
            }
        }
        b.rowOverflowGlobalAi.setOnClickListener {
            b.switchOverflowGlobalAi.toggle()
        }

        b.rowOverflowClearConversation.setOnClickListener {
            dismissOverflow()
            showClearConversationDialog()
        }

        b.rowOverflowSettings.setOnClickListener {
            dismissOverflow()
            AppMotion.startActivityAnimated(
                fragment.requireActivity(),
                Intent(ctx, OpenChatAISettingsActivity::class.java)
            )
        }

        val density = ctx.resources.displayMetrics.density
        b.root.measure(
            View.MeasureSpec.makeMeasureSpec((224f * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popupWidth = b.root.measuredWidth.coerceAtLeast((216f * density).toInt())
        val popupHeight = b.root.measuredHeight.coerceAtLeast((180f * density).toInt())
        val popup = PopupWindow(
            b.root,
            popupWidth,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            elevation = 10f * density
            animationStyle = if (AppMotion.isSystemReducedMotion(ctx)) {
                0
            } else {
                R.style.Style_OpenChat_OverflowPopupAnimations
            }
            setOnDismissListener {
                if (activePopup === this) {
                    activePopup = null
                    activePopupBinding = null
                }
            }
        }
        activePopup = popup

        val xOffset = anchor.width - popupWidth - (8f * density).toInt()
        val yOffset = (4f * density).toInt()
        AppBlurHelper.applyPopupRegionBlur(
            cardView = b.cardOpenchatAiOverflow,
            hostWindow = fragment.activity?.window,
            anchor = anchor,
            xOffsetPx = xOffset,
            yOffsetPx = yOffset,
            popupWidthPx = popupWidth,
            popupHeightPx = popupHeight,
            resolved = resolved,
            cornerRadiusDp = 16f
        )
        popup.showAsDropDown(anchor, xOffset, yOffset, Gravity.TOP or Gravity.START)
        AppMotion.animateOverflowPopupContent(b.cardOpenchatAiOverflow)
    }

    fun onStateUpdated(state: OpenChatAiScreenState) {
        if (activePopup?.isShowing == true) {
            syncOverflowMenuState(state)
        }
        if (activeModelDialog?.isShowing == true) {
            renderModelPicker(state)
        }
    }

    private fun syncOverflowMenuState(state: OpenChatAiScreenState) {
        val b = activePopupBinding ?: return
        val resolved = themeProvider()
        val g = resolved.global
        val ctx = b.root.context
        val density = ctx.resources.displayMetrics.density

        isBindingUi = true
        try {
            val isFast = state.isFastMode
            val activePillBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f * density
                setColor(g.primary)
            }
            if (isFast) {
                b.btnOverflowModeFast.background = activePillBg
                b.btnOverflowModeFast.setTextColor(g.onPrimary)
                b.btnOverflowModeSmart.background = null
                b.btnOverflowModeSmart.setTextColor(g.secondaryText)
            } else {
                b.btnOverflowModeFast.background = null
                b.btnOverflowModeFast.setTextColor(g.secondaryText)
                b.btnOverflowModeSmart.background = activePillBg
                b.btnOverflowModeSmart.setTextColor(g.onPrimary)
            }

            b.textOverflowSelectedModel.text = state.modelShortName

            b.switchOverflowWebSearch.isChecked = state.isWebSearchEnabled
            b.textOverflowWebSearchSub.setText(
                if (state.isWebSearchEnabled && !state.isGlobalAiEnabled) {
                    R.string.openchat_ai_menu_web_search_needs_global
                } else {
                    R.string.openchat_ai_menu_web_search_desc
                }
            )

            b.switchOverflowGlobalAi.isChecked = state.isGlobalAiEnabled
            b.textOverflowGlobalAiSub.setText(
                if (state.isGlobalAiEnabled) {
                    R.string.openchat_ai_menu_global_ai_on
                } else {
                    R.string.openchat_ai_menu_global_ai_off
                }
            )
        } finally {
            isBindingUi = false
        }
    }

    private fun styleOverflowPopup(b: PopupOpenchatAiOverflowBinding, resolved: ResolvedTheme) {
        val g = resolved.global
        val density = b.root.resources.displayMetrics.density
        GlassEffectStyler.stylePopupMenuContainer(
            view = b.cardOpenchatAiOverflow,
            resolved = resolved,
            hostWindow = fragment.activity?.window,
            cornerRadiusDp = 16f
        )

        val pillTrackBg = GlassEffectStyler.computeGlassSurfaceColor(g.surfaceVariant, resolved)
        b.groupOverflowModePill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * density
            setColor(pillTrackBg)
            setStroke((1f * density).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(g.divider, 180))
        }

        val dividerColor = ColorUtils.setAlphaComponent(g.divider, 140)
        b.dividerOverflow1.setBackgroundColor(dividerColor)
        b.dividerOverflow2.setBackgroundColor(dividerColor)

        listOf(
            b.labelOverflowMode,
            b.labelOverflowSelectModel,
            b.labelOverflowWebSearch,
            b.labelOverflowGlobalAi,
            b.labelOverflowSettings
        ).forEach { it.setTextColor(g.primaryText) }

        listOf(
            b.textOverflowSelectedModel,
            b.textOverflowWebSearchSub,
            b.textOverflowGlobalAiSub
        ).forEach { it.setTextColor(g.secondaryText) }

        listOf(
            b.iconOverflowMode,
            b.iconOverflowSelectModel,
            b.iconOverflowWebSearch,
            b.iconOverflowGlobalAi,
            b.iconOverflowSettings
        ).forEach { it.imageTintList = ColorStateList.valueOf(g.primary) }

        b.chevronOverflowSelectModel.imageTintList = ColorStateList.valueOf(g.secondaryText)
        b.chevronOverflowSettings.imageTintList = ColorStateList.valueOf(g.secondaryText)

        b.iconOverflowClearConversation.imageTintList = ColorStateList.valueOf(g.error)
        b.labelOverflowClearConversation.setTextColor(g.error)

        styleMaterialSwitch(b.switchOverflowWebSearch, resolved)
        styleMaterialSwitch(b.switchOverflowGlobalAi, resolved)
    }

    private fun styleMaterialSwitch(
        sw: com.google.android.material.materialswitch.MaterialSwitch,
        resolved: ResolvedTheme
    ) {
        val g = resolved.global
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        sw.thumbTintList = ColorStateList(states, intArrayOf(g.onPrimary, g.secondaryText))
        sw.trackTintList = ColorStateList(
            states,
            intArrayOf(g.primary, ColorUtils.setAlphaComponent(g.surfaceVariant, 220))
        )
        sw.trackDecorationTintList = ColorStateList(states, intArrayOf(g.primary, g.divider))
    }

    fun openModelPickerDialog() {
        val ctx = fragment.requireContext()
        activeModelDialog?.dismiss()
        val resolved = themeProvider()
        val g = resolved.global
        val dlgBinding = DialogOpenchatAiModelPickerBinding.inflate(LayoutInflater.from(ctx))
        activeModelDialogBinding = dlgBinding

        dlgBinding.textModelPickerTitle.setTextColor(g.primaryText)
        dlgBinding.textModelPickerTitle.text = ctx.getString(
            R.string.openchat_ai_model_picker_title,
            viewModel.screenState.value.providerTitle
        )
        dlgBinding.btnModelPickerRefresh.imageTintList = ColorStateList.valueOf(g.primary)
        dlgBinding.progressModelPicker.setIndicatorColor(g.primary)
        dlgBinding.progressModelPicker.trackColor = ColorUtils.setAlphaComponent(g.divider, 150)
        dlgBinding.textModelPickerStatus.setTextColor(g.error)
        dlgBinding.textModelPickerEmpty.setTextColor(g.secondaryText)

        GlassEffectStyler.styleContainer(
            view = dlgBinding.etModelPickerSearch,
            resolved = resolved,
            baseColor = g.surfaceVariant,
            cornerRadiusDp = 12f,
            borderColor = g.divider
        )
        dlgBinding.etModelPickerSearch.setTextColor(g.primaryText)
        dlgBinding.etModelPickerSearch.setHintTextColor(g.secondaryText)

        GlassEffectStyler.styleContainer(
            view = dlgBinding.etModelPickerCustomId,
            resolved = resolved,
            baseColor = g.surfaceVariant,
            cornerRadiusDp = 12f,
            borderColor = g.divider
        )
        dlgBinding.etModelPickerCustomId.setTextColor(g.primaryText)
        dlgBinding.etModelPickerCustomId.setHintTextColor(g.secondaryText)

        val tonalBtn = resolved.component(ThemeConfig.COMPONENT_BUTTON_TONAL)
        dlgBinding.btnModelPickerUseCustom.backgroundTintList = ColorStateList.valueOf(tonalBtn.backgroundColor)
        dlgBinding.btnModelPickerUseCustom.setTextColor(tonalBtn.textColor)

        dlgBinding.btnModelPickerRefresh.setOnClickListener {
            viewModel.loadSelectableModels(forceRefresh = true)
        }
        dlgBinding.etModelPickerSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                renderModelPicker(viewModel.screenState.value)
            }
        })
        dlgBinding.btnModelPickerUseCustom.setOnClickListener {
            val customId = dlgBinding.etModelPickerCustomId.text?.toString()?.trim().orEmpty()
            if (customId.isNotEmpty()) {
                applyModelChoice(customId, autoSelectFree = false, toastLabel = customId)
            }
        }

        val dlg = MaterialAlertDialogBuilder(ctx)
            .setView(dlgBinding.root)
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dlg.setOnDismissListener {
            if (activeModelDialog === dlg) {
                activeModelDialog = null
                activeModelDialogBinding = null
            }
        }
        activeModelDialog = dlg
        dlg.show()
        GlassEffectStyler.styleDialog(ctx, dlg)

        renderModelPicker(viewModel.screenState.value)
        viewModel.loadSelectableModels(forceRefresh = false)
    }

    private fun renderModelPicker(state: OpenChatAiScreenState) {
        val dlgBinding = activeModelDialogBinding ?: return
        val ctx = dlgBinding.root.context
        val resolved = themeProvider()
        val g = resolved.global

        dlgBinding.progressModelPicker.visibility = if (state.isModelsLoading) View.VISIBLE else View.GONE
        dlgBinding.btnModelPickerRefresh.isEnabled = !state.isModelsLoading
        dlgBinding.btnModelPickerRefresh.alpha = if (state.isModelsLoading) 0.45f else 1f

        val res = state.selectableModelsResult
        dlgBinding.textModelPickerTitle.text = ctx.getString(
            R.string.openchat_ai_model_picker_title,
            res?.providerShortName ?: state.providerTitle
        )

        val err = res?.errorMessage?.takeIf { it.isNotBlank() }
        if (err != null) {
            dlgBinding.textModelPickerStatus.visibility = View.VISIBLE
            dlgBinding.textModelPickerStatus.text = err
        } else {
            dlgBinding.textModelPickerStatus.visibility = View.GONE
        }

        val query = dlgBinding.etModelPickerSearch.text?.toString()?.trim()?.lowercase(Locale.US).orEmpty()
        val allModels = res?.models.orEmpty()
        val filtered = if (query.isEmpty()) {
            allModels
        } else {
            allModels.filter { item ->
                item.displayName.lowercase(Locale.US).contains(query) ||
                    item.shortName.lowercase(Locale.US).contains(query) ||
                    (item.modelId?.lowercase(Locale.US)?.contains(query) == true)
            }
        }

        dlgBinding.containerModelPickerItems.removeAllViews()
        if (filtered.isEmpty() && !state.isModelsLoading) {
            dlgBinding.textModelPickerEmpty.visibility = View.VISIBLE
            dlgBinding.scrollModelPicker.visibility = View.GONE
            return
        }
        dlgBinding.textModelPickerEmpty.visibility = View.GONE
        dlgBinding.scrollModelPicker.visibility = View.VISIBLE

        val inflater = LayoutInflater.from(ctx)
        val density = ctx.resources.displayMetrics.density
        val activeGreen = ContextCompat.getColor(
            ctx,
            if (resolved.isDark) R.color.oc_ai_active_green_dark else R.color.oc_ai_active_green
        )
        val greenText = if (resolved.isDark) {
            ColorUtils.blendARGB(activeGreen, Color.WHITE, 0.25f)
        } else {
            ColorUtils.blendARGB(activeGreen, Color.BLACK, 0.20f)
        }

        for (item in filtered.take(60)) {
            val row = ItemOpenchatAiModelOptionBinding.inflate(
                inflater,
                dlgBinding.containerModelPickerItems,
                false
            )
            row.textModelOptionName.text = if (item.isAutoOption) item.displayName else item.shortName
            row.textModelOptionName.setTextColor(g.primaryText)

            val subtitleId = item.modelId?.takeIf { it.isNotBlank() }
            if (subtitleId != null && !subtitleId.equals(item.shortName, ignoreCase = true)) {
                row.textModelOptionId.visibility = View.VISIBLE
                row.textModelOptionId.text = subtitleId
                row.textModelOptionId.setTextColor(g.secondaryText)
            } else {
                row.textModelOptionId.visibility = View.GONE
            }

            if (item.isVerifiedFree && !item.isAutoOption) {
                row.badgeModelOptionFree.visibility = View.VISIBLE
                row.badgeModelOptionFree.setTextColor(g.primary)
                row.badgeModelOptionFree.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f * density
                    setColor(ColorUtils.setAlphaComponent(g.primary, if (resolved.isDark) 36 else 22))
                }
            } else {
                row.badgeModelOptionFree.visibility = View.GONE
            }

            if (item.isActive) {
                val activeBorder = ColorUtils.setAlphaComponent(activeGreen, if (resolved.isDark) 195 else 165)
                GlassEffectStyler.styleSurface(
                    view = row.cardModelOption,
                    resolved = resolved,
                    customBg = ColorUtils.setAlphaComponent(activeGreen, if (resolved.isDark) 22 else 14),
                    customBorder = activeBorder,
                    cornerRadiusDp = 12f,
                    strokeWidthDp = 1.5f
                )
                row.dotModelOptionActive.visibility = View.VISIBLE
                row.dotModelOptionActive.backgroundTintList = ColorStateList.valueOf(activeGreen)
                row.badgeModelOptionActive.visibility = View.VISIBLE
                row.badgeModelOptionActive.setTextColor(greenText)
                row.badgeModelOptionActive.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f * density
                    setColor(ColorUtils.setAlphaComponent(activeGreen, if (resolved.isDark) 38 else 24))
                    setStroke((1f * density).toInt().coerceAtLeast(1), activeBorder)
                }
            } else {
                GlassEffectStyler.styleSurface(
                    view = row.cardModelOption,
                    resolved = resolved,
                    customBorder = g.divider,
                    cornerRadiusDp = 0f,
                    strokeWidthDp = 0f
                )
                row.dotModelOptionActive.visibility = View.GONE
                row.badgeModelOptionActive.visibility = View.GONE
            }

            row.cardModelOption.setOnClickListener {
                applyModelChoice(item.modelId, item.isAutoOption, item.shortName)
            }
            dlgBinding.containerModelPickerItems.addView(row.root)
        }
    }

    private fun applyModelChoice(modelId: String?, autoSelectFree: Boolean, toastLabel: String) {
        viewModel.selectProviderModel(modelId, autoSelectFree)
        activeModelDialog?.dismiss()
        val ctx = fragment.context ?: return
        Toast.makeText(
            ctx,
            ctx.getString(R.string.openchat_ai_model_selected_toast, toastLabel),
            Toast.LENGTH_SHORT
        ).show()
    }

    fun showClearConversationDialog() {
        val ctx = fragment.requireContext()
        activeClearDialog?.dismiss()
        val dlg = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.openchat_ai_clear_confirm_title)
            .setMessage(R.string.openchat_ai_clear_confirm_message)
            .setPositiveButton(R.string.openchat_ai_clear_confirm_action) { _, _ ->
                viewModel.resetConversation()
                Toast.makeText(
                    ctx,
                    ctx.getString(R.string.openchat_ai_conversation_cleared),
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dlg.setOnDismissListener {
            if (activeClearDialog === dlg) {
                activeClearDialog = null
            }
        }
        activeClearDialog = dlg
        dlg.show()
        GlassEffectStyler.styleDialog(ctx, dlg)
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(themeProvider().global.error)
    }

    fun dismissOverflow() {
        activePopup?.dismiss()
        activePopup = null
        activePopupBinding = null
    }

    fun dismissAll() {
        dismissOverflow()
        activeModelDialog?.dismiss()
        activeModelDialog = null
        activeModelDialogBinding = null
        activeClearDialog?.dismiss()
        activeClearDialog = null
    }
}
