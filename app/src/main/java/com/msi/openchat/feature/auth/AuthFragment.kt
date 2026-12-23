package com.msi.openchat.feature.auth

import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.MainActivity
import com.example.R
import com.example.databinding.DialogAuthStatusBinding
import com.example.databinding.DialogConfirmEmailBinding
import com.example.databinding.FragmentAuthBinding
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.theme.ResolvedTheme
import com.msi.openchat.core.ui.AppBlurHelper
import kotlinx.coroutines.launch

class AuthFragment : Fragment() {

    private var _binding: FragmentAuthBinding? = null
    private val binding get() = _binding!!
    private val viewModel: AuthViewModel by activityViewModels()

    private var confirmEmailDialog: AlertDialog? = null
    private var confirmEmailDialogBinding: DialogConfirmEmailBinding? = null
    private var authStatusDialog: AlertDialog? = null
    private var authStatusDialogBinding: DialogAuthStatusBinding? = null
    private var isBackdropBlurred: Boolean = false

    private val backToLoginCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (viewModel.uiState.value.googleAuthStep != GoogleAuthStep.NONE) {
                viewModel.cancelGooglePasswordStep()
            } else {
                switchToMode(isLogin = true)
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAuthBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backToLoginCallback)

        setupInsets()
        setupSwitchLinks()
        setupListeners()
        if (savedInstanceState == null && !viewModel.uiState.value.isAuthenticated && viewModel.uiState.value.email.isEmpty()) {
            clearInputFields()
            binding.viewLogin.checkRememberMe.isChecked = viewModel.uiState.value.rememberMe
        }
        observeState()
    }

    private fun setupInsets() {
        val loginScroll = binding.viewLogin.scrollLogin
        val loginBaseLeft = loginScroll.paddingLeft
        val loginBaseTop = loginScroll.paddingTop
        val loginBaseRight = loginScroll.paddingRight
        val loginBaseBottom = loginScroll.paddingBottom
        loginScroll.clipToPadding = false

        val signupScroll = binding.viewSignup.scrollSignup
        val signupBaseLeft = signupScroll.paddingLeft
        val signupBaseTop = signupScroll.paddingTop
        val signupBaseRight = signupScroll.paddingRight
        val signupBaseBottom = signupScroll.paddingBottom
        signupScroll.clipToPadding = false

        val googleScroll = binding.viewGooglePassword.scrollGooglePassword
        val googleBaseLeft = googleScroll.paddingLeft
        val googleBaseTop = googleScroll.paddingTop
        val googleBaseRight = googleScroll.paddingRight
        val googleBaseBottom = googleScroll.paddingBottom
        googleScroll.clipToPadding = false

        ViewCompat.setOnApplyWindowInsetsListener(binding.authRoot) { _, insets ->
            val topBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottomInset = maxOf(navBars.bottom, ime.bottom)

            loginScroll.setPadding(loginBaseLeft, loginBaseTop + topBars.top, loginBaseRight, loginBaseBottom + bottomInset)
            signupScroll.setPadding(signupBaseLeft, signupBaseTop + topBars.top, signupBaseRight, signupBaseBottom + bottomInset)
            googleScroll.setPadding(googleBaseLeft, googleBaseTop + topBars.top, googleBaseRight, googleBaseBottom + bottomInset)
            insets
        }
        ViewCompat.requestApplyInsets(binding.authRoot)
    }

    private fun setupSwitchLinks() {
        applySwitchHighlight(
            textView = binding.viewLogin.textLoginSwitch,
            fullText = getString(R.string.auth_dont_have_account),
            highlightText = getString(R.string.auth_signup_highlight)
        )
        applySwitchHighlight(
            textView = binding.viewSignup.textSignupSwitch,
            fullText = getString(R.string.auth_already_have_account),
            highlightText = getString(R.string.auth_login_highlight)
        )
    }

    private fun applySwitchHighlight(
        textView: TextView,
        fullText: String,
        highlightText: String
    ) {
        val start = fullText.indexOf(highlightText)
        if (start < 0) {
            textView.text = fullText
            return
        }
        val end = start + highlightText.length
        val highlightColor = ContextCompat.getColor(requireContext(), R.color.openchat_link_blue)
        val spannable = SpannableString(fullText).apply {
            setSpan(
                ForegroundColorSpan(highlightColor),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            setSpan(
                StyleSpan(Typeface.BOLD),
                start,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        textView.text = spannable
    }

    private fun clearInputFields() {
        binding.viewLogin.inputLoginIdentity.setText("")
        binding.viewLogin.inputLoginPassword.setText("")
        binding.viewSignup.inputSignupName.setText("")
        binding.viewSignup.inputSignupUsername.setText("")
        binding.viewSignup.inputSignupEmail.setText("")
        binding.viewSignup.inputSignupPhone.setText("")
        binding.viewSignup.inputSignupPassword.setText("")
        binding.viewSignup.inputSignupConfirmPassword.setText("")
    }

    private fun setupListeners() {
        // Login screen listeners
        binding.viewLogin.buttonLogin.setOnClickListener {
            submitLogin()
        }

        binding.viewLogin.buttonGoogleLogin.setOnClickListener {
            viewModel.launchGoogleSignIn(requireContext())
        }

        binding.viewLogin.buttonPasswordlessLogin.setOnClickListener {
            showPasswordlessEmailDialog(isSignup = false)
        }

        binding.viewLogin.textLoginSwitch.setOnClickListener {
            switchToMode(isLogin = false)
        }

        binding.viewLogin.textForgotPassword.setOnClickListener {
            showForgotPasswordDialog()
        }

        binding.viewLogin.checkRememberMe.setOnCheckedChangeListener { _, isChecked ->
            viewModel.onRememberMeChanged(isChecked)
        }

        binding.viewLogin.inputLoginIdentity.addTextChangedListener(object : SimpleTextWatcher() {
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (viewModel.uiState.value.isLogin) {
                    viewModel.onEmailChanged(s?.toString().orEmpty())
                }
            }
        })

        binding.viewLogin.inputLoginPassword.addTextChangedListener(object : SimpleTextWatcher() {
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (viewModel.uiState.value.isLogin) {
                    viewModel.onPasswordChanged(s?.toString().orEmpty())
                }
            }
        })

        binding.viewLogin.inputLoginPassword.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitLogin()
                true
            } else {
                false
            }
        }

        // Signup screen listeners
        binding.viewSignup.buttonSignupBack.setOnClickListener {
            switchToMode(isLogin = true)
        }

        binding.viewSignup.textSignupSwitch.setOnClickListener {
            switchToMode(isLogin = true)
        }

        binding.viewSignup.buttonCreateAccount.setOnClickListener {
            submitSignup()
        }

        binding.viewSignup.buttonGoogleSignup.setOnClickListener {
            viewModel.launchGoogleSignIn(requireContext())
        }

        binding.viewSignup.buttonPasswordlessSignup.setOnClickListener {
            showPasswordlessEmailDialog(isSignup = true)
        }

        binding.viewSignup.inputSignupName.addTextChangedListener(object : SimpleTextWatcher() {
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                viewModel.onDisplayNameChanged(s?.toString().orEmpty())
            }
        })

        binding.viewSignup.inputSignupUsername.addTextChangedListener(object : SimpleTextWatcher() {
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                viewModel.onUsernameChanged(s?.toString().orEmpty())
            }
        })

        binding.viewSignup.inputSignupEmail.addTextChangedListener(object : SimpleTextWatcher() {
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!viewModel.uiState.value.isLogin) {
                    viewModel.onEmailChanged(s?.toString().orEmpty())
                }
            }
        })

        binding.viewSignup.inputSignupPhone.addTextChangedListener(object : SimpleTextWatcher() {
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                viewModel.onPhoneNumberChanged(s?.toString().orEmpty())
            }
        })

        binding.viewSignup.inputSignupPassword.addTextChangedListener(object : SimpleTextWatcher() {
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!viewModel.uiState.value.isLogin) {
                    viewModel.onPasswordChanged(s?.toString().orEmpty())
                }
            }
        })

        binding.viewSignup.inputSignupConfirmPassword.addTextChangedListener(object : SimpleTextWatcher() {
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                viewModel.onConfirmPasswordChanged(s?.toString().orEmpty())
            }
        })

        binding.viewSignup.inputSignupConfirmPassword.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitSignup()
                true
            } else {
                false
            }
        }

        // Google password setup & new-device verification listeners
        binding.viewGooglePassword.buttonGoogleStepBack.setOnClickListener {
            viewModel.cancelGooglePasswordStep()
        }
        binding.viewGooglePassword.buttonGooglePasswordCancel.setOnClickListener {
            viewModel.cancelGooglePasswordStep()
        }
        binding.viewGooglePassword.buttonGooglePasswordSubmit.setOnClickListener {
            submitGooglePassword()
        }
        binding.viewGooglePassword.inputGooglePassword.addTextChangedListener(object : SimpleTextWatcher() {
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                viewModel.onGooglePasswordChanged(s?.toString().orEmpty())
            }
        })
        binding.viewGooglePassword.inputGoogleConfirmPassword.addTextChangedListener(object : SimpleTextWatcher() {
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                viewModel.onGoogleConfirmPasswordChanged(s?.toString().orEmpty())
            }
        })
        binding.viewGooglePassword.inputGooglePassword.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitGooglePassword()
                true
            } else {
                false
            }
        }
        binding.viewGooglePassword.inputGoogleConfirmPassword.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitGooglePassword()
                true
            } else {
                false
            }
        }
    }

    private fun submitGooglePassword() {
        viewModel.onGooglePasswordChanged(binding.viewGooglePassword.inputGooglePassword.text?.toString().orEmpty())
        viewModel.onGoogleConfirmPasswordChanged(binding.viewGooglePassword.inputGoogleConfirmPassword.text?.toString().orEmpty())
        viewModel.submitGooglePasswordStep()
    }

    private fun switchToMode(isLogin: Boolean) {
        if (viewModel.uiState.value.isLogin == isLogin) return
        viewModel.toggleAuthMode()
        syncActiveInputsToViewModel(isLogin)
    }

    private fun syncActiveInputsToViewModel(isLogin: Boolean) {
        if (isLogin) {
            viewModel.onEmailChanged(binding.viewLogin.inputLoginIdentity.text?.toString().orEmpty())
            viewModel.onPasswordChanged(binding.viewLogin.inputLoginPassword.text?.toString().orEmpty())
        } else {
            viewModel.onDisplayNameChanged(binding.viewSignup.inputSignupName.text?.toString().orEmpty())
            viewModel.onUsernameChanged(binding.viewSignup.inputSignupUsername.text?.toString().orEmpty())
            viewModel.onEmailChanged(binding.viewSignup.inputSignupEmail.text?.toString().orEmpty())
            viewModel.onPhoneNumberChanged(binding.viewSignup.inputSignupPhone.text?.toString().orEmpty())
            viewModel.onPasswordChanged(binding.viewSignup.inputSignupPassword.text?.toString().orEmpty())
            viewModel.onConfirmPasswordChanged(binding.viewSignup.inputSignupConfirmPassword.text?.toString().orEmpty())
        }
    }

    private fun submitLogin() {
        syncActiveInputsToViewModel(isLogin = true)
        viewModel.submit()
    }

    private fun submitSignup() {
        syncActiveInputsToViewModel(isLogin = false)
        viewModel.submit()
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceLocator.themeRuntime.resolvedTheme.collect { resolved ->
                        if (_binding != null) applyAuthTheme(resolved)
                    }
                }
                launch {
                    viewModel.uiState.collect { state ->
                        if (state.isAuthenticated) {
                            dismissAuthStatusDialogIfShowing()
                            dismissConfirmEmailDialogIfShowing()
                            setAuthBackdropBlurred(false)
                            (activity as? MainActivity)?.navigateToPostLoginSync(forceRefresh = true)
                            return@collect
                        }

                        if (state.showEmailConfirmDialog) {
                            dismissAuthStatusDialogIfShowing()
                            showOrUpdateConfirmEmailDialog(state)
                        } else {
                            dismissConfirmEmailDialogIfShowing()
                        }

                        val isGoogleStep = state.googleAuthStep != GoogleAuthStep.NONE
                        backToLoginCallback.isEnabled = !state.isLogin || isGoogleStep

                        binding.viewLogin.root.visibility = if (!isGoogleStep && state.isLogin) View.VISIBLE else View.GONE
                        binding.viewSignup.root.visibility = if (!isGoogleStep && !state.isLogin) View.VISIBLE else View.GONE
                        binding.viewGooglePassword.root.visibility = if (isGoogleStep) View.VISIBLE else View.GONE

                        if (isGoogleStep) {
                            renderGooglePasswordStep(state)
                        }

                        if (binding.viewLogin.checkRememberMe.isChecked != state.rememberMe) {
                            binding.viewLogin.checkRememberMe.isChecked = state.rememberMe
                        }

                        binding.viewLogin.buttonLogin.isEnabled = !state.isLoading
                        binding.viewLogin.buttonGoogleLogin.isEnabled = !state.isLoading
                        binding.viewLogin.buttonPasswordlessLogin.isEnabled = !state.isLoading
                        binding.viewSignup.buttonCreateAccount.isEnabled = !state.isLoading
                        binding.viewSignup.buttonGoogleSignup.isEnabled = !state.isLoading
                        binding.viewSignup.buttonPasswordlessSignup.isEnabled = !state.isLoading
                        binding.viewGooglePassword.buttonGooglePasswordSubmit.isEnabled = !state.isLoading
                        binding.viewGooglePassword.buttonGooglePasswordCancel.isEnabled = !state.isLoading
                        binding.viewGooglePassword.buttonGoogleStepBack.isEnabled = !state.isLoading

                        // Modal Blurred Loading / Error Dialog (instead of inline spinner or form error box)
                        val hasError = !state.errorMessage.isNullOrBlank()
                        if (!state.showEmailConfirmDialog && (state.isLoading || hasError)) {
                            showOrUpdateAuthStatusDialog(state)
                        } else {
                            dismissAuthStatusDialogIfShowing()
                        }
                        setAuthBackdropBlurred(
                            state.showEmailConfirmDialog || state.isLoading || hasError
                        )

                        // Inline Success Banner (e.g., password reset confirmation)
                        val hasSuccess = !state.successMessage.isNullOrBlank()
                        if (state.isLogin) {
                            binding.viewSignup.cardSignupSuccess.visibility = View.GONE
                            binding.viewLogin.cardLoginSuccess.visibility = if (hasSuccess) View.VISIBLE else View.GONE
                            binding.viewLogin.textLoginSuccess.text = state.successMessage.orEmpty()
                        } else {
                            binding.viewLogin.cardLoginSuccess.visibility = View.GONE
                            binding.viewSignup.cardSignupSuccess.visibility = if (hasSuccess) View.VISIBLE else View.GONE
                            binding.viewSignup.textSignupSuccess.text = state.successMessage.orEmpty()
                        }
                    }
                }
            }
        }
    }

    private fun showOrUpdateAuthStatusDialog(state: AuthUiState) {
        if (!isAdded) return
        if (authStatusDialog == null || authStatusDialog?.isShowing != true || authStatusDialogBinding == null) {
            val dlgBinding = DialogAuthStatusBinding.inflate(layoutInflater)
            authStatusDialogBinding = dlgBinding

            dlgBinding.buttonAuthStatusDismiss.setOnClickListener {
                viewModel.clearError()
            }

            val dialog = AlertDialog.Builder(requireContext())
                .setView(dlgBinding.root)
                .setCancelable(false)
                .create()
            dialog.show()
            com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), dialog)
            AppBlurHelper.applyDialogWindowBlur(dialog.window, 24)
            val hasVisualBlur = AppBlurHelper.canUseCrossWindowBlur(dialog.window) ||
                AppBlurHelper.canUseGpuRenderEffect(requireContext())
            dialog.window?.setDimAmount(if (hasVisualBlur) 0.45f else 0.62f)
            authStatusDialog = dialog
        }

        val dialog = authStatusDialog ?: return
        val dlgBinding = authStatusDialogBinding ?: return

        if (state.isLoading) {
            dialog.setCancelable(false)
            dialog.setCanceledOnTouchOutside(false)
            dialog.setOnCancelListener(null)

            dlgBinding.layoutAuthStatusLoading.visibility = View.VISIBLE
            dlgBinding.layoutAuthStatusError.visibility = View.GONE
            dlgBinding.textAuthStatusLoadingTitle.text = getString(
                state.loadingTitleRes ?: if (state.isLogin) {
                    R.string.auth_dialog_signing_in
                } else {
                    R.string.auth_dialog_creating_account
                }
            )
            dlgBinding.textAuthStatusLoadingDesc.text = getString(
                state.loadingDescRes ?: if (state.isLogin) {
                    R.string.auth_dialog_signing_in_desc
                } else {
                    R.string.auth_dialog_creating_account_desc
                }
            )
        } else if (!state.errorMessage.isNullOrBlank()) {
            dialog.setCancelable(true)
            dialog.setCanceledOnTouchOutside(true)
            dialog.setOnCancelListener {
                viewModel.clearError()
            }

            dlgBinding.layoutAuthStatusLoading.visibility = View.GONE
            dlgBinding.layoutAuthStatusError.visibility = View.VISIBLE
            dlgBinding.textAuthStatusErrorTitle.text = getString(
                when (state.googleAuthStep) {
                    GoogleAuthStep.SET_PASSWORD_NEW_USER -> R.string.auth_dialog_signup_failed
                    GoogleAuthStep.VERIFY_PASSWORD_NEW_DEVICE -> R.string.auth_dialog_login_failed
                    GoogleAuthStep.NONE -> if (state.isLogin) R.string.auth_dialog_login_failed else R.string.auth_dialog_signup_failed
                }
            )
            dlgBinding.textAuthStatusErrorMessage.text = state.errorMessage
        }
    }

    private fun renderGooglePasswordStep(state: AuthUiState) {
        val gBinding = binding.viewGooglePassword
        val pending = state.pendingGoogleAuth ?: return
        val isNewSetup = state.googleAuthStep == GoogleAuthStep.SET_PASSWORD_NEW_USER

        gBinding.textGoogleStepTitle.setText(
            if (isNewSetup) R.string.auth_google_setup_title else R.string.auth_google_verify_title
        )
        gBinding.textGoogleStepSubtitle.setText(
            if (isNewSetup) R.string.auth_google_setup_subtitle else R.string.auth_google_verify_subtitle
        )
        gBinding.badgeGoogleNewDevice.visibility = if (isNewSetup) View.GONE else View.VISIBLE
        gBinding.tilGoogleConfirmPassword.visibility = if (isNewSetup) View.VISIBLE else View.GONE
        gBinding.inputGooglePassword.imeOptions = if (isNewSetup) EditorInfo.IME_ACTION_NEXT else EditorInfo.IME_ACTION_DONE
        gBinding.buttonGooglePasswordSubmit.setText(
            if (isNewSetup) R.string.auth_google_setup_create_button else R.string.auth_google_verify_button
        )

        gBinding.textGooglePreviewName.text = pending.displayName
        gBinding.textGooglePreviewEmail.text = pending.email
        gBinding.textGooglePreviewUsername.text = getString(R.string.common_handle_format, pending.username)
        com.msi.openchat.core.ui.AvatarHelper.loadAvatar(
            imageView = gBinding.imgGooglePreviewAvatar,
            letterTextView = gBinding.textGooglePreviewInitial,
            avatarUrl = pending.photoUrl,
            displayName = pending.displayName
        )

        if (state.googlePassword.isEmpty() && !gBinding.inputGooglePassword.text.isNullOrEmpty() && !state.isLoading) {
            gBinding.inputGooglePassword.setText("")
        }
        if (state.googleConfirmPassword.isEmpty() && !gBinding.inputGoogleConfirmPassword.text.isNullOrEmpty() && !state.isLoading) {
            gBinding.inputGoogleConfirmPassword.setText("")
        }
    }

    private fun dismissAuthStatusDialogIfShowing() {
        try {
            authStatusDialog?.setOnCancelListener(null)
            if (authStatusDialog?.isShowing == true) {
                authStatusDialog?.dismiss()
            }
        } catch (_: Exception) {}
        authStatusDialog = null
        authStatusDialogBinding = null
    }

    private fun setAuthBackdropBlurred(blurred: Boolean) {
        if (isBackdropBlurred == blurred) return
        isBackdropBlurred = blurred
        val root = _binding?.authRoot ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (blurred && AppBlurHelper.canUseGpuRenderEffect(root.context)) {
                root.setRenderEffect(
                    RenderEffect.createBlurEffect(22f, 22f, Shader.TileMode.CLAMP)
                )
            } else {
                root.setRenderEffect(null)
            }
        }
    }

    fun getAuthStatusDialogForTesting(): AlertDialog? = authStatusDialog

    private fun showOrUpdateConfirmEmailDialog(state: AuthUiState) {
        if (!isAdded) return
        if (confirmEmailDialog == null || confirmEmailDialog?.isShowing != true || confirmEmailDialogBinding == null) {
            val dlgBinding = DialogConfirmEmailBinding.inflate(layoutInflater)
            confirmEmailDialogBinding = dlgBinding

            dlgBinding.buttonDialogSendEmail.setOnClickListener {
                viewModel.sendSignupVerificationEmail()
            }
            dlgBinding.buttonDialogVerifyNow.setOnClickListener {
                val pasted = confirmEmailDialogBinding?.inputConfirmEmailLink?.text?.toString()
                viewModel.verifySignupNow(pasted)
            }
            dlgBinding.buttonDialogCancel.setOnClickListener {
                viewModel.dismissEmailConfirmDialog()
            }
            dlgBinding.inputConfirmEmailLink.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    viewModel.verifySignupNow(dlgBinding.inputConfirmEmailLink.text?.toString())
                    true
                } else {
                    false
                }
            }

            val dialog = AlertDialog.Builder(requireContext())
                .setView(dlgBinding.root)
                .setCancelable(true)
                .setOnCancelListener {
                    viewModel.dismissEmailConfirmDialog()
                }
                .show()
            com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), dialog)
            confirmEmailDialog = dialog
        }

        val dlgBinding = confirmEmailDialogBinding ?: return
        val defaultMessage = getString(R.string.auth_confirm_email_dialog_desc, state.email.trim())
        dlgBinding.textConfirmEmailMessage.text =
            state.emailConfirmationMessage?.takeIf { it.isNotBlank() } ?: defaultMessage

        dlgBinding.buttonDialogSendEmail.text = getString(
            if (state.verificationEmailSent) R.string.auth_confirm_email_resend_button
            else R.string.auth_confirm_email_send_button
        )

        val hasError = !state.emailConfirmationError.isNullOrBlank()
        dlgBinding.cardConfirmEmailError.visibility = if (hasError) View.VISIBLE else View.GONE
        dlgBinding.textConfirmEmailError.text = state.emailConfirmationError.orEmpty()

        val showStatus = state.verificationEmailSent && !hasError && !state.emailConfirmationMessage.isNullOrBlank()
        dlgBinding.cardConfirmEmailStatus.visibility = if (showStatus) View.VISIBLE else View.GONE
        dlgBinding.textConfirmEmailStatus.text = state.emailConfirmationMessage.orEmpty()

        dlgBinding.progressConfirmEmail.visibility = if (state.isCheckingConfirmation) View.VISIBLE else View.GONE
        dlgBinding.buttonDialogSendEmail.isEnabled = !state.isCheckingConfirmation
        dlgBinding.buttonDialogVerifyNow.isEnabled = !state.isCheckingConfirmation
    }

    private fun dismissConfirmEmailDialogIfShowing() {
        try {
            confirmEmailDialog?.setOnCancelListener(null)
            if (confirmEmailDialog?.isShowing == true) {
                confirmEmailDialog?.dismiss()
            }
        } catch (_: Exception) {}
        confirmEmailDialog = null
        confirmEmailDialogBinding = null
    }

    private fun applyAuthTheme(resolved: ResolvedTheme) {
        val wpCfg = resolved.global.wallpaper.toAppBackgroundConfig()
        val bgColor = if (wpCfg.isCustom) {
            Color.TRANSPARENT
        } else {
            ContextCompat.getColor(requireContext(), R.color.openchat_screen_bg)
        }
        binding.root.setBackgroundColor(bgColor)
        binding.viewLogin.scrollLogin.setBackgroundColor(bgColor)
        binding.viewSignup.scrollSignup.setBackgroundColor(bgColor)
        binding.viewGooglePassword.scrollGooglePassword.setBackgroundColor(bgColor)
    }

    private fun showForgotPasswordDialog() {
        val currentInput = binding.viewLogin.inputLoginIdentity.text?.toString()?.trim().orEmpty()
        val input = EditText(requireContext()).apply {
            hint = getString(R.string.auth_reset_password_dialog_title)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            if (currentInput.contains("@")) {
                setText(currentInput)
                setSelection(currentInput.length)
            }
            setPadding(48, 32, 48, 32)
        }
        val dlg = AlertDialog.Builder(requireContext())
            .setTitle(R.string.auth_forgot_password)
            .setMessage(R.string.auth_reset_password_dialog_message)
            .setView(input)
            .setPositiveButton(R.string.auth_reset_password_send_button) { _, _ ->
                val email = input.text.toString().trim()
                viewModel.sendPasswordReset(email)
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
        com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), dlg)
    }

    private fun showPasswordlessEmailDialog(isSignup: Boolean) {
        val currentInput = if (isSignup) {
            binding.viewSignup.inputSignupEmail.text?.toString()?.trim().orEmpty()
        } else {
            binding.viewLogin.inputLoginIdentity.text?.toString()?.trim().orEmpty()
        }
        val input = EditText(requireContext()).apply {
            hint = getString(R.string.auth_email_address)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            if (currentInput.contains("@")) {
                setText(currentInput)
                setSelection(currentInput.length)
            }
            setPadding(48, 32, 48, 32)
        }
        val dlg = AlertDialog.Builder(requireContext())
            .setTitle(R.string.auth_passwordless_dialog_title)
            .setMessage(R.string.auth_passwordless_dialog_message)
            .setView(input)
            .setPositiveButton(R.string.auth_passwordless_send_button) { _, _ ->
                val email = input.text.toString().trim()
                val displayName = if (isSignup) binding.viewSignup.inputSignupName.text?.toString()?.trim().orEmpty() else ""
                val username = if (isSignup) binding.viewSignup.inputSignupUsername.text?.toString()?.trim().orEmpty() else ""
                viewModel.sendPasswordlessEmailLink(email, displayName, username)
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
        com.msi.openchat.core.theme.GlassEffectStyler.styleDialog(requireContext(), dlg)
    }

    override fun onDestroyView() {
        dismissAuthStatusDialogIfShowing()
        dismissConfirmEmailDialogIfShowing()
        setAuthBackdropBlurred(false)
        super.onDestroyView()
        _binding = null
    }

    companion object {
        fun newInstance(): AuthFragment = AuthFragment()
    }

    open class SimpleTextWatcher : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {}
    }
}
