package com.msi.openchat.feature.security

import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.MainActivity
import com.example.R
import com.example.databinding.FragmentAppLockBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.shape.RelativeCornerSize
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.permission.PermissionManager
import com.msi.openchat.core.security.BiometricAuthHelper
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.theme.ThemeConfig
import kotlinx.coroutines.launch

class AppLockFragment : Fragment() {

    private var _binding: FragmentAppLockBinding? = null
    private val binding get() = _binding!!
    private val viewModel: AppLockViewModel by activityViewModels()

    private var isBiometricPromptShowing = false
    private var lastFailedAttempts = 0
    private var hasNavigatedAfterUnlock = false

    // Two-step Reset PIN dialog state handles
    private var resetDialog: AlertDialog? = null
    private var resetDialogRefs: ResetDialogRefs? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAppLockBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupEdgeToEdgeInsets()
        setupKeypad()
        applyLockTheme(ServiceLocator.themeRuntime.resolvedTheme.value)
        observeTheme()
        observeState()
        view.post {
            checkBiometricOnLaunch()
        }
    }

    override fun onResume() {
        super.onResume()
        hasNavigatedAfterUnlock = false
        com.msi.openchat.core.privacy.ScreenSecurityManager.applyToActivity(
            activity,
            com.msi.openchat.core.privacy.ScreenSecurityManager.ScreenSurface.LOCKED_SECTION
        )
        context?.let { ctx ->
            if (com.msi.openchat.core.privacy.PrivacyPinManager.handleBiometricInvalidationIfNeeded(ctx)) {
                Toast.makeText(ctx, R.string.privacy_biometric_invalidated_banner, Toast.LENGTH_LONG).show()
            }
        }
        viewModel.reloadSecurityState()
        applyLockTheme(ServiceLocator.themeRuntime.resolvedTheme.value)
    }

    private fun setupEdgeToEdgeInsets() {
        val basePadLeft = binding.layoutAppLockContent.paddingLeft
        val basePadTop = binding.layoutAppLockContent.paddingTop
        val basePadRight = binding.layoutAppLockContent.paddingRight
        val basePadBottom = binding.layoutAppLockContent.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.scrollAppLock) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars()
                    or WindowInsetsCompat.Type.displayCutout()
                    or WindowInsetsCompat.Type.ime()
            )
            binding.layoutAppLockContent.setPadding(
                basePadLeft + bars.left,
                basePadTop + bars.top,
                basePadRight + bars.right,
                basePadBottom + bars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(binding.scrollAppLock)
    }

    private fun observeTheme() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                    applyLockTheme(resolved)
                }
            }
        }
    }

    private fun applyLockTheme(resolved: ResolvedTheme) {
        val g = resolved.global
        val density = resources.displayMetrics.density
        val strokePx = (1f * density).toInt().coerceAtLeast(1)

        val hasWallpaper = g.wallpaper.toAppBackgroundConfig().isCustom
        binding.scrollAppLock.setBackgroundColor(if (hasWallpaper) Color.TRANSPARENT else g.background)
        binding.layoutAppLockContent.setBackgroundColor(Color.TRANSPARENT)

        // Tonal circular badge for top lock icon
        val badgeBg = when {
            resolved.isAmoled -> g.surfaceVariant
            resolved.isDark -> ColorUtils.setAlphaComponent(g.primary, 36)
            else -> ColorUtils.setAlphaComponent(g.primary, 24)
        }
        val badgeStroke = when {
            resolved.isAmoled -> ColorUtils.setAlphaComponent(g.primaryText, 48)
            else -> ColorUtils.setAlphaComponent(g.primary, 68)
        }
        binding.imgLockIcon.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(badgeBg)
            setStroke(strokePx, badgeStroke)
        }
        binding.imgLockIcon.imageTintList = ColorStateList.valueOf(g.primary)

        binding.textLockTitle.setTextColor(g.primaryText)
        binding.textLockSubtitle.setTextColor(g.secondaryText)
        binding.textLockError.setTextColor(g.error)

        // Contrast-safe PIN dots for Light, Dark, and AMOLED
        val unfilledDotBg = when {
            resolved.isAmoled -> g.surfaceVariant
            resolved.isDark -> ColorUtils.setAlphaComponent(g.surfaceVariant, 220)
            else -> ColorUtils.setAlphaComponent(g.surfaceVariant, 235)
        }
        val unfilledDotStroke = when {
            resolved.isAmoled -> ColorUtils.setAlphaComponent(g.primaryText, 110)
            resolved.isDark -> ColorUtils.setAlphaComponent(g.secondaryText, 130)
            else -> ColorUtils.setAlphaComponent(g.secondaryText, 110)
        }
        val dotViews = listOf(binding.dotPin1, binding.dotPin2, binding.dotPin3, binding.dotPin4)
        dotViews.forEach { dot ->
            val selectedDrawable = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(g.primary)
            }
            val unselectedDrawable = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(unfilledDotBg)
                setStroke((1.5f * density).toInt().coerceAtLeast(1), unfilledDotStroke)
            }
            dot.backgroundTintList = null
            dot.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_selected), selectedDrawable)
                addState(intArrayOf(), unselectedDrawable)
            }
        }

        // Strict 1:1 circular Material 3 keypad digit keys with frosted glass + press/hover states
        val hasCustomWallpaper = g.wallpaper.isCustom
        val baseRestKeyBg = when {
            resolved.isAmoled -> g.surfaceVariant
            resolved.isDark -> ColorUtils.blendARGB(g.surfaceVariant, g.surface, 0.25f)
            else -> ColorUtils.blendARGB(g.surface, g.surfaceVariant, 0.45f)
        }
        val restKeyBg = if (hasCustomWallpaper && resolved.glass.enabled) {
            com.msi.openchat.core.theme.GlassEffectStyler.computeGlassPanelColor(baseRestKeyBg, resolved)
        } else {
            baseRestKeyBg
        }
        val activeKeyBg = ColorUtils.blendARGB(
            ColorUtils.setAlphaComponent(baseRestKeyBg, 255),
            g.primary,
            when {
                resolved.isAmoled -> 0.20f
                resolved.isDark -> 0.18f
                else -> 0.12f
            }
        )
        val hoverKeyBg = ColorUtils.blendARGB(ColorUtils.setAlphaComponent(baseRestKeyBg, 255), g.primary, 0.08f)
        val baseKeyStrokeColor = when {
            resolved.isAmoled -> ColorUtils.setAlphaComponent(g.primaryText, 52)
            resolved.isDark -> ColorUtils.setAlphaComponent(g.divider, 210)
            else -> ColorUtils.setAlphaComponent(g.divider, 195)
        }
        val keyStrokeColor = if (hasCustomWallpaper && resolved.glass.enabled) {
            com.msi.openchat.core.theme.GlassEffectStyler.computeGlassBorderColor(baseKeyStrokeColor, resolved)
        } else {
            baseKeyStrokeColor
        }
        val keyRippleColor = ColorStateList.valueOf(
            ColorUtils.setAlphaComponent(g.primary, if (resolved.isDark) 52 else 36)
        )
        val keyBgStates = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_pressed),
                intArrayOf(android.R.attr.state_hovered),
                intArrayOf()
            ),
            intArrayOf(activeKeyBg, hoverKeyBg, restKeyBg)
        )

        val circleShape = { btn: MaterialButton ->
            btn.shapeAppearanceModel = btn.shapeAppearanceModel
                .toBuilder()
                .setAllCornerSizes(RelativeCornerSize(0.5f))
                .build()
        }

        val digitButtons = listOf(
            binding.btnKey0, binding.btnKey1, binding.btnKey2, binding.btnKey3,
            binding.btnKey4, binding.btnKey5, binding.btnKey6, binding.btnKey7,
            binding.btnKey8, binding.btnKey9
        )
        digitButtons.forEach { btn ->
            circleShape(btn)
            btn.backgroundTintList = keyBgStates
            btn.strokeColor = ColorStateList.valueOf(keyStrokeColor)
            btn.strokeWidth = strokePx
            btn.setTextColor(g.primaryText)
            btn.rippleColor = keyRippleColor
        }

        // Action buttons (biometric & backspace): true 1:1 circular touch target with subtle hover/press tonal state
        val actionBgStates = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_pressed),
                intArrayOf(android.R.attr.state_hovered),
                intArrayOf()
            ),
            intArrayOf(
                ColorUtils.setAlphaComponent(g.primary, 32),
                ColorUtils.setAlphaComponent(g.primary, 16),
                Color.TRANSPARENT
            )
        )
        circleShape(binding.btnKeyBiometric)
        binding.btnKeyBiometric.backgroundTintList = actionBgStates
        binding.btnKeyBiometric.strokeWidth = 0
        binding.btnKeyBiometric.iconTint = ColorStateList.valueOf(g.primary)
        binding.btnKeyBiometric.rippleColor = keyRippleColor

        circleShape(binding.btnKeyBackspace)
        binding.btnKeyBackspace.backgroundTintList = actionBgStates
        binding.btnKeyBackspace.strokeWidth = 0
        binding.btnKeyBackspace.iconTint = ColorStateList.valueOf(g.secondaryText)
        binding.btnKeyBackspace.rippleColor = keyRippleColor

        // Forgot PIN pill ripple CTA
        binding.btnForgotPin.setTextColor(g.primary)
        val forgotMask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * density
            setColor(Color.WHITE)
        }
        binding.btnForgotPin.background = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(g.primary, 36)),
            null,
            forgotMask
        )
    }

    private fun checkBiometricOnLaunch() {
        val state = viewModel.uiState.value
        val context = context ?: return
        if (state.isBiometricEnabled && !state.isLockedOut && !state.isUnlocked && BiometricAuthHelper.isBiometricAvailable(context)) {
            triggerBiometricPrompt()
        }
    }

    private fun triggerBiometricPrompt() {
        if (!isAdded || isBiometricPromptShowing) return
        val context = context ?: return
        if (!BiometricAuthHelper.isBiometricAvailable(context)) {
            android.util.Log.d("AppLockFragment", "Biometric not available on device")
            return
        }

        isBiometricPromptShowing = true
        BiometricAuthHelper.promptBiometricAuthentication(
            activity = requireActivity(),
            title = getString(R.string.applock_privacy_lock_title),
            subtitle = getString(R.string.biometric_subtitle),
            negativeButtonText = if (viewModel.hasPinSet()) getString(R.string.applock_use_pin) else getString(R.string.applock_use_password),
            onSuccess = {
                isBiometricPromptShowing = false
                viewModel.onBiometricSuccess()
            },
            onError = { errorCode, errString ->
                isBiometricPromptShowing = false
                if (errorCode == androidx.biometric.BiometricPrompt.ERROR_LOCKOUT ||
                    errorCode == androidx.biometric.BiometricPrompt.ERROR_LOCKOUT_PERMANENT) {
                    Toast.makeText(context, getString(R.string.applock_biometric_locked_out, errString), Toast.LENGTH_SHORT).show()
                }
            },
            onFailed = {
                viewModel.onBiometricFailed()
            }
        )
    }

    private fun setupKeypad() {
        val digitButtons = listOf(
            binding.btnKey0 to '0',
            binding.btnKey1 to '1',
            binding.btnKey2 to '2',
            binding.btnKey3 to '3',
            binding.btnKey4 to '4',
            binding.btnKey5 to '5',
            binding.btnKey6 to '6',
            binding.btnKey7 to '7',
            binding.btnKey8 to '8',
            binding.btnKey9 to '9'
        )

        for ((btn, digit) in digitButtons) {
            btn.setOnClickListener {
                animateButtonPress(it)
                viewModel.onDigitEntered(digit)
            }
        }

        binding.btnKeyBackspace.setOnClickListener {
            animateButtonPress(it)
            viewModel.onBackspace()
        }

        binding.btnKeyBiometric.setOnClickListener {
            animateButtonPress(it)
            triggerBiometricPrompt()
        }

        binding.btnForgotPin.setOnClickListener {
            animateButtonPress(it)
            viewModel.openResetPinModal()
        }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    syncResetPinDialog(state)

                    if (state.isUnlocked) {
                        dismissResetDialogSilently()
                        if (!hasNavigatedAfterUnlock) {
                            hasNavigatedAfterUnlock = true
                            binding.root.animate()
                                .alpha(0f)
                                .scaleX(1.05f)
                                .scaleY(1.05f)
                                .setDuration(250)
                                .withEndAction {
                                    if (!isAdded) return@withEndAction
                                    val uid = ServiceLocator.sessionManager.getUserId()
                                    if (!ServiceLocator.userEnvironmentSyncManager.isEnvironmentReadyFor(uid)) {
                                        (activity as? MainActivity)?.navigateToPostLoginSync(forceRefresh = false)
                                    } else if (PermissionManager.shouldShowOnboarding(requireContext())) {
                                        (activity as? MainActivity)?.navigateToPermissionOnboarding()
                                    } else {
                                        (activity as? MainActivity)?.navigateToHome()
                                    }
                                }
                                .start()
                        }
                        return@collect
                    }

                    // Update 4 dots with fill and pop animation
                    val pinLength = state.enteredPin.length
                    updateDotState(binding.dotPin1, pinLength >= 1)
                    updateDotState(binding.dotPin2, pinLength >= 2)
                    updateDotState(binding.dotPin3, pinLength >= 3)
                    updateDotState(binding.dotPin4, pinLength >= 4)

                    if (state.failedAttempts > lastFailedAttempts && !state.isLockedOut) {
                        shakeDots()
                    }
                    lastFailedAttempts = state.failedAttempts

                    // Lockout / Error state
                    if (state.isLockedOut) {
                        binding.textLockError.text = state.errorMessage ?: getString(R.string.applock_too_many_attempts_short)
                        binding.textLockError.visibility = View.VISIBLE
                        setKeypadEnabled(false)
                    } else if (!state.errorMessage.isNullOrBlank()) {
                        binding.textLockError.text = state.errorMessage
                        binding.textLockError.visibility = View.VISIBLE
                        setKeypadEnabled(true)
                    } else {
                        binding.textLockError.visibility = View.INVISIBLE
                        setKeypadEnabled(true)
                    }

                    binding.btnKeyBiometric.visibility = if (state.isBiometricEnabled && !state.isLockedOut) View.VISIBLE else View.INVISIBLE
                }
            }
        }
    }

    private fun updateDotState(dot: View, isSelected: Boolean) {
        if (dot.isSelected != isSelected) {
            dot.isSelected = isSelected
            dot.animate()
                .scaleX(if (isSelected) 1.35f else 1.0f)
                .scaleY(if (isSelected) 1.35f else 1.0f)
                .setDuration(120)
                .withEndAction {
                    dot.animate()
                        .scaleX(1.0f)
                        .scaleY(1.0f)
                        .setDuration(100)
                        .start()
                }
                .start()
        }
    }

    private fun animateButtonPress(view: View) {
        view.animate()
            .scaleX(0.92f)
            .scaleY(0.92f)
            .setDuration(70)
            .withEndAction {
                view.animate()
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .setDuration(70)
                    .start()
            }
            .start()
    }

    private fun shakeDots() {
        val animator = android.animation.ObjectAnimator.ofFloat(
            binding.layoutPinDots,
            "translationX",
            0f, 25f, -25f, 20f, -20f, 10f, -10f, 0f
        )
        animator.duration = 400
        animator.start()
    }

    private fun setKeypadEnabled(enabled: Boolean) {
        binding.tableKeypad.isEnabled = enabled
        binding.tableKeypad.alpha = if (enabled) 1f else 0.45f
        setKeypadChildrenEnabled(binding.tableKeypad, enabled)
    }

    private fun setKeypadChildrenEnabled(group: ViewGroup, enabled: Boolean) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            child.isEnabled = enabled
            if (child is ViewGroup) {
                setKeypadChildrenEnabled(child, enabled)
            }
        }
    }

    private fun syncResetPinDialog(state: AppLockUiState) {
        if (!state.showResetModal) {
            dismissResetDialogSilently()
            return
        }

        if (resetDialog?.isShowing != true) {
            createAndShowResetDialog(state)
        }

        val dialog = resetDialog ?: return
        val refs = resetDialogRefs ?: return
        val resolved = ServiceLocator.themeRuntime.resolvedTheme.value
        val g = resolved.global
        val dialogTheme = resolved.component(ThemeConfig.COMPONENT_DIALOG)

        if (state.resetStep == 2) {
            refs.titleView.text = getString(R.string.applock_reset_new_pin_title)
            refs.messageView.text = getString(R.string.applock_reset_new_pin_message)
            refs.step1Group.visibility = View.GONE
            refs.step2Group.visibility = View.VISIBLE
            refs.positiveButton.text = if (state.isResetting) {
                getString(R.string.applock_verifying)
            } else {
                getString(R.string.applock_save_pin_unlock)
            }
        } else {
            refs.titleView.text = getString(R.string.applock_reset_passcode_title)
            refs.messageView.text = getString(R.string.applock_reset_passcode_verify_message)
            refs.step1Group.visibility = View.VISIBLE
            refs.step2Group.visibility = View.GONE
            if (refs.accountEditText.text.isNullOrBlank() && state.resetEmail.isNotBlank()) {
                refs.accountEditText.setText(state.resetEmail)
            }
            refs.positiveButton.text = if (state.isResetting) {
                getString(R.string.applock_verifying)
            } else {
                getString(R.string.applock_verify_password)
            }
        }

        refs.progressBar.visibility = if (state.isResetting) View.VISIBLE else View.GONE
        refs.positiveButton.isEnabled = !state.isResetting
        refs.negativeButton.isEnabled = !state.isResetting

        if (!state.resetError.isNullOrBlank()) {
            refs.errorView.text = state.resetError
            refs.errorView.visibility = View.VISIBLE
        } else {
            refs.errorView.visibility = View.GONE
        }

        refs.titleView.setTextColor(dialogTheme.textColor)
        refs.messageView.setTextColor(dialogTheme.secondaryTextColor)
        refs.errorView.setTextColor(g.error)
        refs.positiveButton.setTextColor(g.primary)
        refs.negativeButton.setTextColor(dialogTheme.secondaryTextColor)
    }

    private fun createAndShowResetDialog(initialState: AppLockUiState) {
        val ctx = requireContext()
        val resolved = ServiceLocator.themeRuntime.resolvedTheme.value
        val g = resolved.global
        val dialogTheme = resolved.component(ThemeConfig.COMPONENT_DIALOG)
        val density = resources.displayMetrics.density
        val padH = (22f * density).toInt()
        val padV = (18f * density).toInt()

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, (8f * density).toInt())
        }

        val titleView = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(dialogTheme.textColor)
        }
        val messageView = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(dialogTheme.secondaryTextColor)
            setPadding(0, (6f * density).toInt(), 0, (14f * density).toInt())
        }
        root.addView(titleView)
        root.addView(messageView)

        // Step 1: Account Identifier + Password
        val step1Group = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        val accountTil = TextInputLayout(
            ctx,
            null,
            com.google.android.material.R.attr.textInputOutlinedStyle
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10f * density).toInt() }
            hint = getString(R.string.applock_reset_account_label)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            setBoxCornerRadii(14f * density, 14f * density, 14f * density, 14f * density)
            boxStrokeColor = g.primary
            defaultHintTextColor = ColorStateList.valueOf(dialogTheme.secondaryTextColor)
        }
        val accountEditText = TextInputEditText(accountTil.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setText(initialState.resetEmail)
            setTextColor(dialogTheme.textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 1
        }
        accountTil.addView(accountEditText)
        step1Group.addView(accountTil)

        val passwordTil = TextInputLayout(
            ctx,
            null,
            com.google.android.material.R.attr.textInputOutlinedStyle
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            hint = getString(R.string.applock_enter_account_password)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
            setBoxCornerRadii(14f * density, 14f * density, 14f * density, 14f * density)
            boxStrokeColor = g.primary
            defaultHintTextColor = ColorStateList.valueOf(dialogTheme.secondaryTextColor)
        }
        val passwordEditText = TextInputEditText(passwordTil.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(dialogTheme.textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 1
        }
        passwordTil.addView(passwordEditText)
        step1Group.addView(passwordTil)
        root.addView(step1Group)

        // Step 2: Enter & Confirm New 4-Digit PIN
        val step2Group = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val pinFilter = arrayOf<InputFilter>(InputFilter.LengthFilter(4))

        val newPinTil = TextInputLayout(
            ctx,
            null,
            com.google.android.material.R.attr.textInputOutlinedStyle
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10f * density).toInt() }
            hint = getString(R.string.applock_new_pin_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
            setBoxCornerRadii(14f * density, 14f * density, 14f * density, 14f * density)
            boxStrokeColor = g.primary
            defaultHintTextColor = ColorStateList.valueOf(dialogTheme.secondaryTextColor)
        }
        val newPinEditText = TextInputEditText(newPinTil.context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = pinFilter
            setTextColor(dialogTheme.textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            maxLines = 1
        }
        newPinTil.addView(newPinEditText)
        step2Group.addView(newPinTil)

        val confirmPinTil = TextInputLayout(
            ctx,
            null,
            com.google.android.material.R.attr.textInputOutlinedStyle
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            hint = getString(R.string.applock_confirm_pin_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
            setBoxCornerRadii(14f * density, 14f * density, 14f * density, 14f * density)
            boxStrokeColor = g.primary
            defaultHintTextColor = ColorStateList.valueOf(dialogTheme.secondaryTextColor)
        }
        val confirmPinEditText = TextInputEditText(confirmPinTil.context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = pinFilter
            setTextColor(dialogTheme.textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            maxLines = 1
        }
        confirmPinTil.addView(confirmPinEditText)
        step2Group.addView(confirmPinTil)
        root.addView(step2Group)

        val errorView = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(g.error)
            setPadding(0, (10f * density).toInt(), 0, 0)
            visibility = View.GONE
        }
        val progressBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (8f * density).toInt() }
            indeterminateTintList = ColorStateList.valueOf(g.primary)
        }
        root.addView(errorView)
        root.addView(progressBar)

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setView(root)
            .setPositiveButton(getString(R.string.applock_verify_password), null)
            .setNegativeButton(getString(R.string.common_cancel)) { d, _ ->
                d.dismiss()
                viewModel.dismissResetPinModal()
            }
            .create()

        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnCancelListener {
            viewModel.dismissResetPinModal()
        }
        dialog.show()

        com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(ctx, dialog)

        val positiveBtn = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        val negativeBtn = dialog.getButton(DialogInterface.BUTTON_NEGATIVE)
        positiveBtn.setOnClickListener {
            val currentState = viewModel.uiState.value
            if (currentState.isResetting) return@setOnClickListener
            if (currentState.resetStep == 1) {
                viewModel.onResetEmailChanged(accountEditText.text?.toString().orEmpty())
                viewModel.onResetPasswordChanged(passwordEditText.text?.toString().orEmpty())
                viewModel.verifyCredentialsForReset()
            } else {
                viewModel.onNewPinChanged(newPinEditText.text?.toString().orEmpty())
                viewModel.onConfirmPinChanged(confirmPinEditText.text?.toString().orEmpty())
                viewModel.saveNewPinAndUnlock()
            }
        }

        resetDialog = dialog
        resetDialogRefs = ResetDialogRefs(
            titleView = titleView,
            messageView = messageView,
            step1Group = step1Group,
            accountEditText = accountEditText,
            passwordEditText = passwordEditText,
            step2Group = step2Group,
            newPinEditText = newPinEditText,
            confirmPinEditText = confirmPinEditText,
            errorView = errorView,
            progressBar = progressBar,
            positiveButton = positiveBtn,
            negativeButton = negativeBtn
        )
    }

    private fun dismissResetDialogSilently() {
        try {
            if (resetDialog?.isShowing == true) {
                resetDialog?.dismiss()
            }
        } catch (_: Exception) {}
        resetDialog = null
        resetDialogRefs = null
    }

    override fun onDestroyView() {
        dismissResetDialogSilently()
        super.onDestroyView()
        _binding = null
    }

    private data class ResetDialogRefs(
        val titleView: TextView,
        val messageView: TextView,
        val step1Group: View,
        val accountEditText: TextInputEditText,
        val passwordEditText: TextInputEditText,
        val step2Group: View,
        val newPinEditText: TextInputEditText,
        val confirmPinEditText: TextInputEditText,
        val errorView: TextView,
        val progressBar: ProgressBar,
        val positiveButton: android.widget.Button,
        val negativeButton: android.widget.Button
    )

    companion object {
        fun newInstance(): AppLockFragment = AppLockFragment()
    }
}
