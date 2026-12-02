package com.msi.openchat.feature.settings

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.MainActivity
import com.example.R
import com.example.databinding.DialogEditProfileBinding
import com.example.databinding.DialogSetPinBinding
import com.example.databinding.FragmentSettingsBinding
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.core.theme.AppThemeMode
import com.msi.openchat.core.ui.AppBackgroundConfig
import com.msi.openchat.core.ui.AppBackgroundManager
import com.msi.openchat.data.local.OfflineMediaManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private val settingsViewModel: SettingsViewModel by viewModels()

    private val presetSwatchCards = mutableMapOf<String, Pair<MaterialCardView, ImageView>>()

    private val pickBackgroundImageLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && isAdded) {
            viewLifecycleOwner.lifecycleScope.launch {
                val savedPath = AppBackgroundManager.saveBackgroundImageFromUri(requireContext(), uri)
                if (!isAdded) return@launch
                if (!savedPath.isNullOrBlank()) {
                    settingsViewModel.onCustomBackgroundImageSaved(savedPath)
                } else {
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.settings_app_background_image_failed),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.toolbarSettings.setNavigationOnClickListener {
            parentFragmentManager.popBackStack()
        }

        setupProfileSection()
        setupThemeSection()
        setupBackgroundSection()
        setupChatBubbleSection()
        setupAiSection()
        setupSecuritySection()
        setupStorageSection()
        setupLogoutSection()
        observeViewModel()
    }

    private fun setupProfileSection() {
        binding.btnEditProfile.setOnClickListener {
            val state = settingsViewModel.uiState.value
            val dialogBinding = DialogEditProfileBinding.inflate(layoutInflater)
            dialogBinding.etEditDisplayName.setText(state.displayName)
            dialogBinding.etEditBio.setText(state.bio)

            MaterialAlertDialogBuilder(requireContext())
                .setView(dialogBinding.root)
                .setPositiveButton(getString(R.string.common_save)) { _, _ ->
                    val newName = dialogBinding.etEditDisplayName.text?.toString().orEmpty().trim()
                    val newBio = dialogBinding.etEditBio.text?.toString().orEmpty().trim()
                    if (newName.isNotBlank()) {
                        settingsViewModel.onDisplayNameChanged(newName)
                        settingsViewModel.onBioChanged(newBio)
                        settingsViewModel.saveProfile()
                    }
                }
                .setNegativeButton(getString(R.string.common_cancel), null)
                .show()
        }
    }

    private var isUpdatingThemeRadio = false

    private fun setupThemeSection() {
        binding.radioGroupTheme.setOnCheckedChangeListener { _, checkedId ->
            if (isUpdatingThemeRadio) return@setOnCheckedChangeListener
            val mode = when (checkedId) {
                R.id.radio_theme_light -> AppThemeMode.LIGHT
                R.id.radio_theme_dark -> AppThemeMode.DARK
                else -> AppThemeMode.SYSTEM
            }
            if (settingsViewModel.uiState.value.currentThemeMode != mode) {
                settingsViewModel.selectThemeMode(mode, activity)
            }
        }

        binding.switchShowNavLabels.setOnClickListener {
            settingsViewModel.onToggleShowNavLabels(binding.switchShowNavLabels.isChecked)
        }
    }

    private fun setupBackgroundSection() {
        val density = resources.displayMetrics.density
        val swatchSizePx = (52 * density).toInt()
        val itemMarginEndPx = (10 * density).toInt()
        val checkSizePx = (22 * density).toInt()
        val radiusPx = 14f * density

        binding.layoutBackgroundPresetsRow.removeAllViews()
        presetSwatchCards.clear()

        AppBackgroundManager.builtInPresets.forEach { option ->
            val key = "${option.type}:${option.value}"
            val labelText = getString(option.labelRes)

            val column = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                minimumWidth = (48 * density).toInt()
                minimumHeight = (48 * density).toInt()
                contentDescription = labelText
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = itemMarginEndPx
                }
                setOnClickListener {
                    settingsViewModel.onSelectBackgroundOption(option.type, option.value)
                }
            }

            val card = MaterialCardView(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(swatchSizePx, swatchSizePx)
                radius = radiusPx
                cardElevation = 0f
                strokeWidth = (1 * density).toInt()
                strokeColor = ContextCompat.getColor(requireContext(), R.color.color_divider)
                tag = "swatch_$key"
            }

            val frame = FrameLayout(requireContext()).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }

            val gradientView = View(requireContext()).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(option.startColor, option.endColor)
                )
            }

            val checkIcon = ImageView(requireContext()).apply {
                layoutParams = FrameLayout.LayoutParams(checkSizePx, checkSizePx, Gravity.CENTER)
                setImageResource(R.drawable.ic_check_24)
                val isLightSwatch = ColorUtils.calculateLuminance(option.startColor) > 0.45
                setColorFilter(if (isLightSwatch) Color.parseColor("#0F172A") else Color.WHITE)
                visibility = View.GONE
                contentDescription = null
            }

            frame.addView(gradientView)
            frame.addView(checkIcon)
            card.addView(frame)

            val caption = TextView(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = (4 * density).toInt()
                }
                text = labelText
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(ContextCompat.getColor(requireContext(), R.color.color_secondary_text))
                maxLines = 1
            }

            column.addView(card)
            column.addView(caption)
            binding.layoutBackgroundPresetsRow.addView(column)
            presetSwatchCards[key] = card to checkIcon
        }

        binding.btnPickBackgroundImage.setOnClickListener {
            pickBackgroundImageLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        binding.btnPickBackgroundColor.setOnClickListener {
            showSolidColorPickerDialog()
        }

        binding.btnResetAppBackground.setOnClickListener {
            settingsViewModel.resetAppBackground()
        }

        binding.switchApplyBgHome.setOnClickListener {
            settingsViewModel.onToggleApplyBackgroundToHome(binding.switchApplyBgHome.isChecked)
        }

        binding.sliderAppBackgroundOpacity.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                settingsViewModel.onAppBackgroundOpacityChanged(value)
            }
        }
    }

    private fun showSolidColorPickerDialog() {
        val options = AppBackgroundManager.solidColorOptions
        val density = resources.displayMetrics.density
        val swatchSize = (28 * density).toInt()

        val adapter = object : ArrayAdapter<com.msi.openchat.core.ui.BackgroundOption>(
            requireContext(),
            android.R.layout.select_dialog_item,
            options
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val option = options[position]
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = (48 * density).toInt()
                    setPadding((20 * density).toInt(), (10 * density).toInt(), (20 * density).toInt(), (10 * density).toInt())

                    val swatch = View(context).apply {
                        id = android.R.id.icon
                        layoutParams = LinearLayout.LayoutParams(swatchSize, swatchSize).apply {
                            marginEnd = (14 * density).toInt()
                        }
                    }
                    val label = TextView(context).apply {
                        id = android.R.id.text1
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        setTextColor(ContextCompat.getColor(context, R.color.color_primary_text))
                    }
                    addView(swatch)
                    addView(label)
                }

                val swatchView = row.findViewById<View>(android.R.id.icon)
                val labelView = row.findViewById<TextView>(android.R.id.text1)
                swatchView.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(option.startColor)
                    setStroke((1 * density).toInt(), ContextCompat.getColor(context, R.color.color_divider))
                }
                labelView.text = context.getString(option.labelRes)
                return row
            }
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.settings_app_background_pick_color))
            .setAdapter(adapter) { _, which ->
                val chosen = options[which]
                settingsViewModel.onSelectBackgroundOption(chosen.type, chosen.value)
            }
            .setNegativeButton(getString(R.string.common_cancel), null)
            .show()
    }

    private fun renderAppBackgroundSection(config: AppBackgroundConfig) {
        val currentLabel = AppBackgroundManager.describeCurrentBackground(requireContext(), config)
        binding.textAppBackgroundCurrent.text = getString(R.string.settings_app_background_current, currentLabel)
        binding.switchApplyBgHome.isChecked = config.applyToHome

        val opacityInt = kotlin.math.round(config.opacityPercent).toInt()
        binding.textAppBackgroundOpacityValue.text = getString(
            R.string.settings_app_background_opacity_value,
            opacityInt
        )
        val snappedOpacity = (kotlin.math.round(config.opacityPercent / 5f) * 5f).coerceIn(
            SessionManager.MIN_APP_BG_OPACITY_PERCENT,
            SessionManager.MAX_APP_BG_OPACITY_PERCENT
        )
        if (binding.sliderAppBackgroundOpacity.value != snappedOpacity) {
            binding.sliderAppBackgroundOpacity.value = snappedOpacity
        }

        val density = resources.displayMetrics.density
        val activeStrokeWidth = (2.5f * density).toInt().coerceAtLeast(2)
        val defaultStrokeWidth = (1 * density).toInt().coerceAtLeast(1)
        val activeColor = ContextCompat.getColor(requireContext(), R.color.color_primary)
        val defaultColor = ContextCompat.getColor(requireContext(), R.color.color_divider)

        val activeKey = if (!config.isCustom) {
            "${AppBackgroundConfig.TYPE_DEFAULT}:"
        } else {
            "${config.type}:${config.value}"
        }
        presetSwatchCards.forEach { (key, cardAndCheck) ->
            val (card, checkIcon) = cardAndCheck
            val selected = key == activeKey
            card.strokeWidth = if (selected) activeStrokeWidth else defaultStrokeWidth
            card.strokeColor = if (selected) activeColor else defaultColor
            checkIcon.visibility = if (selected) View.VISIBLE else View.GONE
        }

        val isDark = ServiceLocator.themeManager.isDarkMode(requireContext())
        AppBackgroundManager.applyBackground(
            imageView = binding.imgPreviewBackground,
            scrimView = binding.viewPreviewBackgroundScrim,
            config = config,
            isDark = isDark,
            forHome = false
        )
    }

    private fun setupChatBubbleSection() {
        binding.sliderBubbleCornerRadius.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                settingsViewModel.onBubbleCornerRadiusChanged(value)
            }
        }
        binding.sliderBubbleSize.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                settingsViewModel.onBubbleSizeScaleChanged(value / 100f)
            }
        }
        binding.sliderBubbleTransparency.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                settingsViewModel.onBubbleTransparencyChanged(value)
            }
        }
        binding.btnResetBubbleStyle.setOnClickListener {
            settingsViewModel.resetBubblePreferences()
        }
    }

    private fun renderChatBubblePreview(
        cornerRadiusDp: Float,
        sizeScale: Float,
        transparencyPercent: Float
    ) {
        val radiusInt = kotlin.math.round(cornerRadiusDp).toInt()
        val sizePctInt = kotlin.math.round(sizeScale * 100f).toInt()
        val transparencyInt = kotlin.math.round(transparencyPercent).toInt()
        binding.textBubbleCornerRadiusValue.text = getString(R.string.settings_bubble_radius_value, radiusInt)
        binding.textBubbleSizeValue.text = getString(R.string.settings_bubble_size_value, sizePctInt)
        binding.textBubbleTransparencyValue.text = getString(R.string.settings_bubble_transparency_value, transparencyInt)

        val snappedRadius = radiusInt.toFloat().coerceIn(
            SessionManager.MIN_BUBBLE_CORNER_RADIUS_DP,
            SessionManager.MAX_BUBBLE_CORNER_RADIUS_DP
        )
        if (binding.sliderBubbleCornerRadius.value != snappedRadius) {
            binding.sliderBubbleCornerRadius.value = snappedRadius
        }
        val snappedSizePct = (kotlin.math.round(sizeScale * 20f) * 5f).coerceIn(80f, 135f)
        if (binding.sliderBubbleSize.value != snappedSizePct) {
            binding.sliderBubbleSize.value = snappedSizePct
        }
        val snappedTransparency = (kotlin.math.round(transparencyPercent / 5f) * 5f).coerceIn(
            SessionManager.MIN_BUBBLE_TRANSPARENCY_PERCENT,
            SessionManager.MAX_BUBBLE_TRANSPARENCY_PERCENT
        )
        if (binding.sliderBubbleTransparency.value != snappedTransparency) {
            binding.sliderBubbleTransparency.value = snappedTransparency
        }

        val density = resources.displayMetrics.density
        val radiusPx = cornerRadiusDp * density
        val tailPx = (cornerRadiusDp * 0.25f).coerceIn(2f, 8f) * density
        val padH = (12f * sizeScale * density).toInt()
        val padV = (8f * sizeScale * density).toInt()
        val textSp = 14f * sizeScale

        val bubbleBgAlpha = AppBackgroundManager.computeBubbleBackgroundAlpha(transparencyPercent)
        val incomingColor = ColorUtils.setAlphaComponent(
            ContextCompat.getColor(requireContext(), R.color.color_bubble_incoming),
            bubbleBgAlpha
        )
        val outgoingColor = ColorUtils.setAlphaComponent(
            ContextCompat.getColor(requireContext(), R.color.color_bubble_outgoing),
            bubbleBgAlpha
        )

        val incomingBg = (binding.textPreviewBubbleIncoming.background?.mutate() as? GradientDrawable)
            ?: GradientDrawable()
        incomingBg.shape = GradientDrawable.RECTANGLE
        incomingBg.setColor(incomingColor)
        incomingBg.cornerRadii = floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, tailPx, tailPx)
        binding.textPreviewBubbleIncoming.background = incomingBg
        binding.textPreviewBubbleIncoming.setPaddingRelative(padH, padV, padH, padV)
        binding.textPreviewBubbleIncoming.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)

        val outgoingBg = (binding.textPreviewBubbleOutgoing.background?.mutate() as? GradientDrawable)
            ?: GradientDrawable()
        outgoingBg.shape = GradientDrawable.RECTANGLE
        outgoingBg.setColor(outgoingColor)
        outgoingBg.cornerRadii = floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, tailPx, tailPx, radiusPx, radiusPx)
        binding.textPreviewBubbleOutgoing.background = outgoingBg
        binding.textPreviewBubbleOutgoing.setPaddingRelative(padH, padV, padH, padV)
        binding.textPreviewBubbleOutgoing.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
    }

    private fun setupAiSection() {
        binding.switchOpenchatAiEnabled.setOnClickListener {
            settingsViewModel.onToggleOpenChatAi(binding.switchOpenchatAiEnabled.isChecked)
        }
    }

    private fun setupSecuritySection() {
        binding.switchAppLock.setOnClickListener {
            val isChecked = binding.switchAppLock.isChecked
            if (isChecked) {
                showSetPinDialog()
            } else {
                settingsViewModel.onToggleAppLock(false)
            }
        }

        binding.btnChangePin.setOnClickListener {
            showSetPinDialog()
        }

        binding.switchBiometric.setOnClickListener {
            val isChecked = binding.switchBiometric.isChecked
            if (isChecked) {
                val status = com.msi.openchat.core.security.BiometricAuthHelper.getBiometricStatus(requireContext())
                if (status != com.msi.openchat.core.security.BiometricAuthHelper.BiometricStatus.AVAILABLE) {
                    binding.switchBiometric.isChecked = false
                    Toast.makeText(
                        requireContext(),
                        com.msi.openchat.core.security.BiometricAuthHelper.getBiometricStatusMessage(status),
                        Toast.LENGTH_LONG
                    ).show()
                    return@setOnClickListener
                }

                if (!settingsViewModel.uiState.value.isAppLockEnabled) {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(getString(R.string.settings_backup_pin_title))
                        .setMessage(getString(R.string.settings_backup_pin_message))
                        .setPositiveButton(getString(R.string.settings_set_pin_button)) { _, _ ->
                            showSetPinDialog(onSuccess = {
                                verifyAndEnableBiometric()
                            })
                        }
                        .setNegativeButton(getString(R.string.common_cancel)) { _, _ ->
                            binding.switchBiometric.isChecked = false
                        }
                        .show()
                } else {
                    verifyAndEnableBiometric()
                }
            } else {
                settingsViewModel.onToggleBiometric(false)
            }
        }
    }

    private fun verifyAndEnableBiometric() {
        com.msi.openchat.core.security.BiometricAuthHelper.promptBiometricAuthentication(
            activity = requireActivity(),
            title = getString(R.string.settings_verify_fingerprint_title),
            subtitle = getString(R.string.settings_verify_fingerprint_subtitle),
            negativeButtonText = getString(R.string.common_cancel),
            onSuccess = {
                settingsViewModel.onToggleBiometric(true)
                Toast.makeText(requireContext(), getString(R.string.settings_fingerprint_enabled_toast), Toast.LENGTH_SHORT).show()
            },
            onError = { _, errString ->
                binding.switchBiometric.isChecked = false
                Toast.makeText(requireContext(), getString(R.string.settings_biometric_verification_error, errString), Toast.LENGTH_SHORT).show()
            },
            onFailed = {
                binding.switchBiometric.isChecked = false
                Toast.makeText(requireContext(), getString(R.string.settings_fingerprint_not_recognized), Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun showSetPinDialog(onSuccess: (() -> Unit)? = null) {
        val dialogBinding = DialogSetPinBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(dialogBinding.root)
            .setPositiveButton(getString(R.string.settings_set_pin_button), null)
            .setNegativeButton(getString(R.string.common_cancel)) { _, _ ->
                binding.switchAppLock.isChecked = settingsViewModel.uiState.value.isAppLockEnabled
            }
            .create()

        dialog.setOnShowListener {
            val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            button.setOnClickListener {
                val pin = dialogBinding.etNewPin.text?.toString().orEmpty()
                val confirmPin = dialogBinding.etConfirmPin.text?.toString().orEmpty()

                if (pin.length != 4) {
                    dialogBinding.tilNewPin.error = getString(R.string.settings_pin_length_short_error)
                    return@setOnClickListener
                }
                if (pin != confirmPin) {
                    dialogBinding.tilConfirmPin.error = getString(R.string.settings_pin_mismatch_error)
                    return@setOnClickListener
                }

                settingsViewModel.onPinInputChanged(pin)
                settingsViewModel.onConfirmPinInputChanged(confirmPin)
                settingsViewModel.savePin()
                dialog.dismiss()
                onSuccess?.invoke()
            }
        }
        dialog.show()
    }

    private fun setupStorageSection() {
        updateCacheSizeDisplay()

        binding.btnClearCache.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    requireContext().cacheDir?.deleteRecursively()
                    val mediaDir = OfflineMediaManager.getMediaDirectory(requireContext())
                    mediaDir.listFiles()?.forEach { file -> file.delete() }
                } catch (_: Exception) {}
                withContext(Dispatchers.Main) {
                    Toast.makeText(requireContext(), getString(R.string.settings_cache_cleared), Toast.LENGTH_SHORT).show()
                    updateCacheSizeDisplay()
                }
            }
        }
    }

    private fun updateCacheSizeDisplay() {
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            var totalBytes = 0L
            try {
                fun getDirSize(dir: File?): Long {
                    if (dir == null || !dir.exists()) return 0L
                    var size = 0L
                    dir.listFiles()?.forEach { file ->
                        size += if (file.isDirectory) getDirSize(file) else file.length()
                    }
                    return size
                }
                totalBytes += getDirSize(requireContext().cacheDir)
                totalBytes += getDirSize(OfflineMediaManager.getMediaDirectory(requireContext()))
            } catch (_: Exception) {}

            val mb = totalBytes / (1024.0 * 1024.0)
            withContext(Dispatchers.Main) {
                _binding?.textCacheSize?.text = getString(R.string.common_storage_used_mb, mb)
            }
        }
    }

    private fun setupLogoutSection() {
        binding.btnSettingsLogout.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.settings_logout))
                .setMessage(getString(R.string.settings_logout_confirm))
                .setPositiveButton(getString(R.string.settings_logout)) { _, _ ->
                    settingsViewModel.logout()
                }
                .setNegativeButton(getString(R.string.common_cancel), null)
                .show()
        }
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    settingsViewModel.uiState.collect { state ->
                        renderState(state)
                    }
                }
            }
        }
    }

    private fun renderState(state: SettingsUiState) {
        val displayName = state.displayName.ifBlank { state.username.ifBlank { getString(R.string.common_user) } }
        binding.textSettingsName.text = displayName
        com.msi.openchat.core.ui.AvatarHelper.loadAvatar(
            imageView = binding.imgSettingsAvatar,
            letterTextView = binding.textSettingsAvatar,
            avatarUrl = state.avatarUrl,
            displayName = displayName
        )
        binding.textSettingsUsername.text = if (state.username.isNotBlank()) getString(R.string.common_handle_format, state.username) else ""

        // Theme selection radio
        isUpdatingThemeRadio = true
        when (state.currentThemeMode) {
            AppThemeMode.LIGHT -> binding.radioThemeLight.isChecked = true
            AppThemeMode.DARK -> binding.radioThemeDark.isChecked = true
            AppThemeMode.SYSTEM -> binding.radioThemeSystem.isChecked = true
        }
        isUpdatingThemeRadio = false

        // Show navigation text switch state
        binding.switchShowNavLabels.isChecked = state.showNavLabels

        // OpenChat Background customization & preview
        renderAppBackgroundSection(state.appBackgroundConfig)

        // Chat bubble sliders & live preview
        renderChatBubblePreview(
            cornerRadiusDp = state.bubbleCornerRadiusDp,
            sizeScale = state.bubbleSizeScale,
            transparencyPercent = state.bubbleTransparencyPercent
        )

        // OpenChat AI switch state
        binding.switchOpenchatAiEnabled.isChecked = state.isOpenChatAiEnabled

        // App Lock switch state
        binding.switchAppLock.isChecked = state.isAppLockEnabled
        binding.btnChangePin.visibility = if (state.isAppLockEnabled) View.VISIBLE else View.GONE
        binding.layoutBiometricToggle.visibility = View.VISIBLE
        binding.switchBiometric.isChecked = state.isBiometricEnabled

        state.message?.let { msg ->
            Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
            settingsViewModel.clearMessage()
        }

        if (state.isLoggedOut) {
            (activity as? MainActivity)?.navigateToAuth()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        presetSwatchCards.clear()
        _binding = null
    }

    companion object {
        fun newInstance(): SettingsFragment = SettingsFragment()
    }
}
