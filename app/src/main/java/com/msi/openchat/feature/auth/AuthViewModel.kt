package com.msi.openchat.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.data.repository.AuthRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AuthUiState(
    val isLogin: Boolean = true,
    val email: String = "",
    val password: String = "",
    val confirmPassword: String = "",
    val username: String = "",
    val displayName: String = "",
    val phoneNumber: String = "",
    val rememberMe: Boolean = true,
    val isLoading: Boolean = false,
    val isCheckingConfirmation: Boolean = false,
    val showEmailConfirmDialog: Boolean = false,
    val verificationEmailSent: Boolean = false,
    val emailConfirmationMessage: String? = null,
    val emailConfirmationError: String? = null,
    val showEmailNotConfirmedAlert: Boolean = false,
    val errorMessage: String? = null,
    val successMessage: String? = null,
    val isAuthenticated: Boolean = false,
    val isForgotPasswordOpen: Boolean = false,
    val hasOfflineCachedSession: Boolean = false,
    val googleAuthStep: GoogleAuthStep = GoogleAuthStep.NONE,
    val pendingGoogleAuth: PendingGoogleAuth? = null,
    val googlePassword: String = "",
    val googleConfirmPassword: String = "",
    val loadingTitleRes: Int? = null,
    val loadingDescRes: Int? = null
)

class AuthViewModel(
    private val authRepository: AuthRepository = ServiceLocator.authRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        AuthUiState(
            isAuthenticated = authRepository.isUserLoggedIn(),
            rememberMe = ServiceLocator.sessionManager.secureStorage.isRememberMeEnabled(),
            hasOfflineCachedSession = ServiceLocator.sessionManager.secureStorage.hasCachedCredentials()
        )
    )
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()
    val authState: StateFlow<com.msi.openchat.core.security.AuthState> = authRepository.authState

    private var hadAuthenticatedState = authRepository.isUserLoggedIn()

    init {
        viewModelScope.launch {
            authRepository.authState.collect { state ->
                when (state) {
                    is com.msi.openchat.core.security.AuthState.SessionExpired -> {
                        hadAuthenticatedState = false
                        _uiState.value = _uiState.value.copy(
                            errorMessage = ServiceLocator.getString(R.string.auth_session_expired),
                            isAuthenticated = false,
                            isLogin = true
                        )
                    }
                    is com.msi.openchat.core.security.AuthState.Authenticated -> {
                        hadAuthenticatedState = true
                        val hasPendingEmailVerify = ServiceLocator.sessionManager.secureStorage.getPendingSignup() != null
                        val hasPendingGoogleStep = _uiState.value.googleAuthStep != GoogleAuthStep.NONE
                        if (!_uiState.value.isLoading &&
                            !_uiState.value.showEmailConfirmDialog &&
                            !hasPendingEmailVerify &&
                            !hasPendingGoogleStep
                        ) {
                            _uiState.value = _uiState.value.copy(isAuthenticated = true)
                        }
                    }
                    is com.msi.openchat.core.security.AuthState.LoggedOut -> {
                        val current = _uiState.value
                        if (hadAuthenticatedState || current.isAuthenticated) {
                            hadAuthenticatedState = false
                            _uiState.value = AuthUiState(
                                isLogin = true,
                                email = "",
                                password = "",
                                confirmPassword = "",
                                username = "",
                                displayName = "",
                                phoneNumber = "",
                                rememberMe = false,
                                isAuthenticated = false,
                                hasOfflineCachedSession = false
                            )
                        } else {
                            _uiState.value = current.copy(
                                isAuthenticated = false,
                                hasOfflineCachedSession = false
                            )
                        }
                    }
                    is com.msi.openchat.core.security.AuthState.Unauthenticated -> {
                        hadAuthenticatedState = false
                        _uiState.value = _uiState.value.copy(
                            isAuthenticated = false,
                            isLogin = true
                        )
                    }
                    else -> Unit
                }
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            authRepository.logout()
            resetForm()
        }
    }

    fun resetForm() {
        _uiState.value = AuthUiState(
            isLogin = true,
            email = "",
            password = "",
            confirmPassword = "",
            username = "",
            displayName = "",
            phoneNumber = "",
            rememberMe = false,
            isAuthenticated = false,
            hasOfflineCachedSession = false
        )
    }

    fun toggleAuthMode() {
        _uiState.value = _uiState.value.copy(
            isLogin = !_uiState.value.isLogin,
            showEmailConfirmDialog = false,
            verificationEmailSent = false,
            emailConfirmationMessage = null,
            emailConfirmationError = null,
            errorMessage = null,
            successMessage = null
        )
    }

    fun onEmailChanged(email: String) {
        _uiState.value = _uiState.value.copy(email = email, errorMessage = null)
    }

    fun onPasswordChanged(password: String) {
        _uiState.value = _uiState.value.copy(password = password, errorMessage = null)
    }

    fun onConfirmPasswordChanged(confirmPassword: String) {
        _uiState.value = _uiState.value.copy(confirmPassword = confirmPassword, errorMessage = null)
    }

    fun onUsernameChanged(username: String) {
        _uiState.value = _uiState.value.copy(username = username, errorMessage = null)
    }

    fun onDisplayNameChanged(displayName: String) {
        _uiState.value = _uiState.value.copy(displayName = displayName, errorMessage = null)
    }

    fun onPhoneNumberChanged(phoneNumber: String) {
        _uiState.value = _uiState.value.copy(phoneNumber = phoneNumber, errorMessage = null)
    }

    fun onRememberMeChanged(checked: Boolean) {
        _uiState.value = _uiState.value.copy(rememberMe = checked)
        ServiceLocator.sessionManager.secureStorage.setRememberMeEnabled(checked)
    }

    fun setForgotPasswordOpen(open: Boolean) {
        _uiState.value = _uiState.value.copy(isForgotPasswordOpen = open)
    }

    fun dismissEmailConfirmDialog() {
        _uiState.value = _uiState.value.copy(
            showEmailConfirmDialog = false,
            isCheckingConfirmation = false,
            emailConfirmationError = null
        )
    }

    fun dismissEmailNotConfirmedAlert() {
        _uiState.value = _uiState.value.copy(showEmailNotConfirmedAlert = false)
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(errorMessage = null)
    }

    fun loginOffline() {
        if (ServiceLocator.sessionManager.secureStorage.hasCachedCredentials()) {
            ServiceLocator.sessionManager.secureStorage.setAppUnlocked(true)
            _uiState.value = _uiState.value.copy(isAuthenticated = true)
        } else {
            _uiState.value = _uiState.value.copy(errorMessage = ServiceLocator.getString(R.string.auth_no_offline_credentials))
        }
    }

    fun checkEmailConfirmationRealtime() {
        verifySignupNow(pastedLink = null)
    }

    fun sendSignupVerificationEmail() {
        val state = _uiState.value
        val cleanEmail = state.email.trim()
        val cleanUsername = state.username.trim().removePrefix("@")
        val dName = state.displayName.trim().ifBlank { cleanUsername }
        val cleanPhone = state.phoneNumber.trim().ifBlank { null }

        if (!authRepository.isValidEmailFormat(cleanEmail)) {
            _uiState.value = state.copy(
                emailConfirmationError = ServiceLocator.getString(R.string.auth_error_invalid_email)
            )
            return
        }
        if (state.isCheckingConfirmation) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isCheckingConfirmation = true,
                emailConfirmationError = null
            )
            when (val res = authRepository.sendSignupVerificationEmail(
                email = cleanEmail,
                password = state.password,
                username = cleanUsername,
                displayName = dName,
                phoneNumber = cleanPhone
            )) {
                is Resource.Success -> {
                    _uiState.value = _uiState.value.copy(
                        isCheckingConfirmation = false,
                        verificationEmailSent = true,
                        emailConfirmationMessage = ServiceLocator.getString(
                            R.string.auth_confirm_email_sent_status,
                            cleanEmail
                        ),
                        emailConfirmationError = null,
                        successMessage = ServiceLocator.getString(R.string.auth_account_created_verify)
                    )
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isCheckingConfirmation = false,
                        emailConfirmationError = res.message
                    )
                }
                else -> {
                    _uiState.value = _uiState.value.copy(isCheckingConfirmation = false)
                }
            }
        }
    }

    fun sendPasswordlessEmailLink(rawEmail: String, displayName: String? = null, username: String? = null) {
        val cleanEmail = rawEmail.trim()
        if (!authRepository.isValidEmailFormat(cleanEmail)) {
            _uiState.value = _uiState.value.copy(
                errorMessage = ServiceLocator.getString(R.string.auth_error_invalid_email)
            )
            return
        }
        if (_uiState.value.isLoading) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                email = cleanEmail,
                isLoading = true,
                loadingTitleRes = R.string.auth_dialog_checking_account,
                loadingDescRes = R.string.auth_passwordless_sending_desc,
                errorMessage = null,
                successMessage = null
            )
            when (val res = authRepository.sendPasswordlessEmailLink(cleanEmail, displayName, username)) {
                is Resource.Success -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        loadingTitleRes = null,
                        loadingDescRes = null,
                        showEmailConfirmDialog = true,
                        verificationEmailSent = true,
                        emailConfirmationMessage = ServiceLocator.getString(
                            R.string.auth_passwordless_sent_status,
                            cleanEmail
                        ),
                        emailConfirmationError = null
                    )
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        loadingTitleRes = null,
                        loadingDescRes = null,
                        errorMessage = res.message
                    )
                }
                else -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        loadingTitleRes = null,
                        loadingDescRes = null
                    )
                }
            }
        }
    }

    fun verifySignupNow(pastedLink: String? = null) {
        if (_uiState.value.isCheckingConfirmation) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isCheckingConfirmation = true,
                emailConfirmationError = null,
                errorMessage = null
            )
            when (val res = authRepository.verifyPendingSignupManually(pastedLink)) {
                is Resource.Success -> {
                    ServiceLocator.sessionManager.secureStorage.setAppUnlocked(true)
                    registerFcmDevice()
                    _uiState.value = _uiState.value.copy(
                        isCheckingConfirmation = false,
                        showEmailConfirmDialog = false,
                        verificationEmailSent = false,
                        emailConfirmationError = null,
                        errorMessage = null,
                        successMessage = ServiceLocator.getString(R.string.auth_welcome_toast),
                        isAuthenticated = true
                    )
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isCheckingConfirmation = false,
                        emailConfirmationError = res.message,
                        showEmailNotConfirmedAlert = false
                    )
                }
                else -> {
                    _uiState.value = _uiState.value.copy(isCheckingConfirmation = false)
                }
            }
        }
    }

    fun handleIncomingVerificationLink(rawLink: String) {
        if (!authRepository.isAuthVerificationLink(rawLink)) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = true,
                isCheckingConfirmation = true,
                emailConfirmationError = null,
                errorMessage = null
            )
            when (val res = authRepository.completeSignUpWithIncomingLink(rawLink)) {
                is Resource.Success -> {
                    ServiceLocator.sessionManager.secureStorage.setAppUnlocked(true)
                    registerFcmDevice()
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isCheckingConfirmation = false,
                        showEmailConfirmDialog = false,
                        verificationEmailSent = false,
                        emailConfirmationError = null,
                        errorMessage = null,
                        successMessage = ServiceLocator.getString(R.string.auth_welcome_toast),
                        isAuthenticated = true
                    )
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isCheckingConfirmation = false,
                        emailConfirmationError = res.message,
                        errorMessage = res.message
                    )
                }
                else -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isCheckingConfirmation = false
                    )
                }
            }
        }
    }

    fun submit() {
        val state = _uiState.value
        if (state.isLoading) return
        if (state.isLogin) {
            if (state.email.isBlank()) {
                _uiState.value = state.copy(errorMessage = ServiceLocator.getString(R.string.auth_error_enter_identifier))
                return
            }
            if (state.password.length < 6) {
                _uiState.value = state.copy(errorMessage = ServiceLocator.getString(R.string.auth_error_short_password))
                return
            }
        } else {
            if (state.username.trim().removePrefix("@").isBlank()) {
                _uiState.value = state.copy(errorMessage = ServiceLocator.getString(R.string.auth_error_username_required))
                return
            }
            if (state.email.isBlank() || !authRepository.isValidEmailFormat(state.email)) {
                _uiState.value = state.copy(errorMessage = ServiceLocator.getString(R.string.auth_error_invalid_email))
                return
            }
            if (state.password.length < 6) {
                _uiState.value = state.copy(errorMessage = ServiceLocator.getString(R.string.auth_error_short_password))
                return
            }
            if (state.confirmPassword.isBlank()) {
                _uiState.value = state.copy(errorMessage = ServiceLocator.getString(R.string.auth_error_confirm_password_required))
                return
            }
            if (state.confirmPassword != state.password) {
                _uiState.value = state.copy(errorMessage = ServiceLocator.getString(R.string.auth_error_password_mismatch))
                return
            }
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null, successMessage = null)
            if (state.isLogin) {
                when (val result = authRepository.signIn(state.email.trim(), state.password, state.rememberMe)) {
                    is Resource.Success -> {
                        ServiceLocator.sessionManager.secureStorage.setAppUnlocked(true)
                        registerFcmDevice()
                        _uiState.value = _uiState.value.copy(isLoading = false, isAuthenticated = true)
                    }
                    is Resource.Error -> {
                        _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = result.message)
                    }
                    else -> Unit
                }
            } else {
                val cleanUsername = state.username.trim().removePrefix("@")
                val cleanEmail = state.email.trim()
                when (val availability = authRepository.isUsernameAvailable(cleanUsername)) {
                    is Resource.Success -> {
                        if (!availability.data) {
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                errorMessage = ServiceLocator.getString(R.string.auth_error_username_taken)
                            )
                            return@launch
                        }
                    }
                    is Resource.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            errorMessage = availability.message
                        )
                        return@launch
                    }
                    else -> Unit
                }

                val dName = state.displayName.trim().ifBlank { cleanUsername }
                val cleanPhone = state.phoneNumber.trim().ifBlank { null }
                ServiceLocator.sessionManager.secureStorage.savePendingSignup(
                    com.msi.openchat.core.security.SecureStorageManager.PendingSignupDraft(
                        email = cleanEmail,
                        password = state.password,
                        username = cleanUsername,
                        displayName = dName,
                        phoneNumber = cleanPhone,
                        usedPasswordFallback = false,
                        emailSentAtMs = 0L
                    )
                )

                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    showEmailConfirmDialog = true,
                    verificationEmailSent = false,
                    emailConfirmationMessage = ServiceLocator.getString(
                        R.string.auth_confirm_email_dialog_desc,
                        cleanEmail
                    ),
                    emailConfirmationError = null
                )
            }
        }
    }

    fun resendVerificationEmail() {
        sendSignupVerificationEmail()
    }

    fun onGooglePasswordChanged(password: String) {
        _uiState.value = _uiState.value.copy(googlePassword = password, errorMessage = null)
    }

    fun onGoogleConfirmPasswordChanged(confirmPassword: String) {
        _uiState.value = _uiState.value.copy(googleConfirmPassword = confirmPassword, errorMessage = null)
    }

    fun setPendingGoogleStateForTesting(step: GoogleAuthStep, pending: PendingGoogleAuth?) {
        _uiState.value = _uiState.value.copy(
            googleAuthStep = step,
            pendingGoogleAuth = pending,
            googlePassword = "",
            googleConfirmPassword = "",
            isLoading = false,
            errorMessage = null
        )
    }

    fun cancelGooglePasswordStep() {
        _uiState.value = _uiState.value.copy(
            googleAuthStep = GoogleAuthStep.NONE,
            pendingGoogleAuth = null,
            googlePassword = "",
            googleConfirmPassword = "",
            isLoading = false,
            loadingTitleRes = null,
            loadingDescRes = null,
            errorMessage = null
        )
        viewModelScope.launch {
            authRepository.cancelPendingGoogleAuth()
        }
    }

    fun submitGooglePasswordStep() {
        val state = _uiState.value
        val pending = state.pendingGoogleAuth ?: return
        if (state.isLoading) return

        when (state.googleAuthStep) {
            GoogleAuthStep.SET_PASSWORD_NEW_USER -> {
                val pwd = state.googlePassword
                val confirm = state.googleConfirmPassword
                when {
                    pwd.length < 6 -> {
                        _uiState.value = state.copy(
                            errorMessage = ServiceLocator.getString(R.string.auth_error_short_password)
                        )
                        return
                    }
                    confirm.isBlank() -> {
                        _uiState.value = state.copy(
                            errorMessage = ServiceLocator.getString(R.string.auth_error_confirm_password_required)
                        )
                        return
                    }
                    pwd != confirm -> {
                        _uiState.value = state.copy(
                            errorMessage = ServiceLocator.getString(R.string.auth_error_password_mismatch)
                        )
                        return
                    }
                }
                viewModelScope.launch {
                    _uiState.value = _uiState.value.copy(
                        isLoading = true,
                        loadingTitleRes = R.string.auth_dialog_creating_account,
                        loadingDescRes = R.string.auth_dialog_creating_account_desc,
                        errorMessage = null
                    )
                    when (val res = authRepository.completeGoogleNewAccount(pending, pwd)) {
                        is Resource.Success -> {
                            ServiceLocator.sessionManager.secureStorage.setAppUnlocked(true)
                            registerFcmDevice()
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                loadingTitleRes = null,
                                loadingDescRes = null,
                                googleAuthStep = GoogleAuthStep.NONE,
                                pendingGoogleAuth = null,
                                googlePassword = "",
                                googleConfirmPassword = "",
                                isAuthenticated = true
                            )
                        }
                        is Resource.Error -> {
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                loadingTitleRes = null,
                                loadingDescRes = null,
                                errorMessage = res.message
                            )
                        }
                        else -> {
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                loadingTitleRes = null,
                                loadingDescRes = null
                            )
                        }
                    }
                }
            }
            GoogleAuthStep.VERIFY_PASSWORD_NEW_DEVICE -> {
                val pwd = state.googlePassword
                if (pwd.isBlank()) {
                    _uiState.value = state.copy(
                        errorMessage = ServiceLocator.getString(R.string.auth_google_password_required)
                    )
                    return
                }
                viewModelScope.launch {
                    _uiState.value = _uiState.value.copy(
                        isLoading = true,
                        loadingTitleRes = R.string.auth_dialog_verifying_device,
                        loadingDescRes = R.string.auth_dialog_verifying_device_desc,
                        errorMessage = null
                    )
                    when (val res = authRepository.verifyGoogleNewDevicePassword(pending, pwd)) {
                        is Resource.Success -> {
                            ServiceLocator.sessionManager.secureStorage.setAppUnlocked(true)
                            registerFcmDevice()
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                loadingTitleRes = null,
                                loadingDescRes = null,
                                googleAuthStep = GoogleAuthStep.NONE,
                                pendingGoogleAuth = null,
                                googlePassword = "",
                                googleConfirmPassword = "",
                                isAuthenticated = true
                            )
                        }
                        is Resource.Error -> {
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                loadingTitleRes = null,
                                loadingDescRes = null,
                                errorMessage = res.message
                            )
                        }
                        else -> {
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                loadingTitleRes = null,
                                loadingDescRes = null
                            )
                        }
                    }
                }
            }
            GoogleAuthStep.NONE -> Unit
        }
    }

    fun launchGoogleSignIn(context: android.content.Context) {
        if (_uiState.value.isLoading) return
        val deviceId = DeviceTrustManager.getDeviceId(context)
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = true,
                loadingTitleRes = R.string.auth_dialog_checking_account,
                loadingDescRes = R.string.auth_dialog_signing_in_desc,
                errorMessage = null,
                successMessage = null
            )
            when (val credResult = GoogleSignInHelper.requestGoogleIdToken(context)) {
                is GoogleCredentialResult.Success -> {
                    when (val outcome = authRepository.startGoogleSignInFlow(credResult, deviceId)) {
                        is GoogleSignInOutcome.SignedIn -> {
                            ServiceLocator.sessionManager.secureStorage.setAppUnlocked(true)
                            registerFcmDevice()
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                loadingTitleRes = null,
                                loadingDescRes = null,
                                showEmailConfirmDialog = false,
                                googleAuthStep = GoogleAuthStep.NONE,
                                pendingGoogleAuth = null,
                                isAuthenticated = true
                            )
                        }
                        is GoogleSignInOutcome.NeedsPasswordSetup -> {
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                loadingTitleRes = null,
                                loadingDescRes = null,
                                showEmailConfirmDialog = false,
                                googleAuthStep = GoogleAuthStep.SET_PASSWORD_NEW_USER,
                                pendingGoogleAuth = outcome.pending,
                                googlePassword = "",
                                googleConfirmPassword = "",
                                errorMessage = null
                            )
                        }
                        is GoogleSignInOutcome.NeedsDevicePassword -> {
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                loadingTitleRes = null,
                                loadingDescRes = null,
                                showEmailConfirmDialog = false,
                                googleAuthStep = GoogleAuthStep.VERIFY_PASSWORD_NEW_DEVICE,
                                pendingGoogleAuth = outcome.pending,
                                googlePassword = "",
                                googleConfirmPassword = "",
                                errorMessage = null
                            )
                        }
                        is GoogleSignInOutcome.Error -> {
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                loadingTitleRes = null,
                                loadingDescRes = null,
                                errorMessage = outcome.message
                            )
                        }
                    }
                }
                is GoogleCredentialResult.Cancelled -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        loadingTitleRes = null,
                        loadingDescRes = null
                    )
                }
                is GoogleCredentialResult.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        loadingTitleRes = null,
                        loadingDescRes = null,
                        errorMessage = credResult.message
                    )
                }
            }
        }
    }

    fun signInWithGoogle(idToken: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            when (val res = authRepository.signInWithGoogle(idToken)) {
                is Resource.Success -> {
                    ServiceLocator.sessionManager.secureStorage.setAppUnlocked(true)
                    registerFcmDevice()
                    _uiState.value = _uiState.value.copy(isLoading = false, isAuthenticated = true)
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = res.message)
                }
                else -> Unit
            }
        }
    }

    fun signInWithPhoneCredential(credential: com.google.firebase.auth.PhoneAuthCredential) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            when (val res = authRepository.signInWithPhoneCredential(credential)) {
                is Resource.Success -> {
                    ServiceLocator.sessionManager.secureStorage.setAppUnlocked(true)
                    registerFcmDevice()
                    _uiState.value = _uiState.value.copy(isLoading = false, isAuthenticated = true)
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = res.message)
                }
                else -> Unit
            }
        }
    }

    private fun registerFcmDevice() {
        try {
            com.google.firebase.messaging.FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    val token = task.result
                    val uid = ServiceLocator.sessionManager.getUserId()
                    if (!token.isNullOrBlank() && !uid.isNullOrBlank()) {
                        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            try {
                                ServiceLocator.userRepository.updateFcmToken(uid, token)
                            } catch (_: Exception) {}
                        }
                    }
                }
            }
        } catch (_: Exception) {}
    }

    fun sendPasswordReset(email: String) {
        val cleanEmail = email.trim()
        if (!authRepository.isValidEmailFormat(cleanEmail)) {
            _uiState.value = _uiState.value.copy(
                errorMessage = ServiceLocator.getString(R.string.auth_error_enter_valid_reset_email)
            )
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            when (val res = authRepository.resetPassword(cleanEmail)) {
                is Resource.Success -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isForgotPasswordOpen = false,
                        successMessage = ServiceLocator.getString(R.string.auth_reset_instructions_sent, cleanEmail)
                    )
                }
                is Resource.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        errorMessage = res.message
                    )
                }
                else -> Unit
            }
        }
    }
}
