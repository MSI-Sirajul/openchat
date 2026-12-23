package com.msi.openchat.data.repository

import android.net.Uri
import android.util.Log
import com.google.firebase.auth.ActionCodeSettings
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ValueEventListener
import com.example.R
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.security.FirebaseAuthManager
import com.msi.openchat.core.security.SecureStorageManager
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.data.model.AuthSession
import com.msi.openchat.data.model.AuthUser
import com.msi.openchat.data.model.Profile
import com.msi.openchat.data.remote.firebase.FirebaseManager
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.msi.openchat.feature.auth.GoogleCredentialResult
import com.msi.openchat.feature.auth.GoogleSignInHelper
import com.msi.openchat.feature.auth.GoogleSignInOutcome
import com.msi.openchat.feature.auth.PendingGoogleAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

sealed class DeleteAccountResult {
    data object Success : DeleteAccountResult()
    data object RequiresReauthentication : DeleteAccountResult()
    data class Error(val message: String) : DeleteAccountResult()
}

/**
 * AuthRepository
 * Orchestrates user authentication (Email/Password, Phone/SMS, and Google Sign-In)
 * using Firebase Auth, combined with Realtime Database profile indexing.
 */
class AuthRepository(
    private val sessionManager: SessionManager,
    private val authManager: FirebaseAuthManager,
    private val userRepository: UserRepository
) {
    private val tag = "OpenChat_AuthRepo"
    private val auth: FirebaseAuth get() = FirebaseManager.getAuth()

    val authState: StateFlow<com.msi.openchat.core.security.AuthState> get() = authManager.authState

    fun isUserLoggedIn(): Boolean {
        return auth.currentUser != null || sessionManager.isAuthenticated()
    }

    internal fun isValidEmailFormat(value: String): Boolean {
        val candidate = value.trim()
        if (candidate.isEmpty() || candidate.any { it.isWhitespace() }) return false
        return EMAIL_REGEX.matches(candidate)
    }

    internal fun isSafeRtdbKey(key: String): Boolean {
        if (key.isBlank()) return false
        return key.none { it == '.' || it == '#' || it == '$' || it == '[' || it == ']' || it == '/' }
    }

    internal fun escapeLookupSegment(raw: String): String {
        return raw.trim()
            .removePrefix("@")
            .lowercase()
            .replace(".", "_dot_")
            .replace("#", "_h_")
            .replace("$", "_d_")
            .replace("[", "_lb_")
            .replace("]", "_rb_")
            .replace("/", "_sl_")
    }

    fun buildEmailLinkActionCodeSettings(): ActionCodeSettings {
        return ActionCodeSettings.newBuilder()
            .setUrl(EMAIL_VERIFY_REDIRECT_URL)
            .setHandleCodeInApp(true)
            .setAndroidPackageName(
                sessionManager.context.packageName,
                true,
                null
            )
            .build()
    }

    fun isAuthVerificationLink(rawLink: String?): Boolean {
        val candidate = rawLink?.trim().orEmpty()
        if (candidate.isBlank()) return false
        val firebaseDetected = try {
            auth.isSignInWithEmailLink(candidate)
        } catch (_: Exception) {
            false
        }
        if (firebaseDetected) return true

        val uri = try {
            Uri.parse(candidate)
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase().orEmpty()
        val path = uri.path.orEmpty()
        val mode = uri.getQueryParameter("mode")?.lowercase().orEmpty()
        val oobCode = uri.getQueryParameter("oobCode").orEmpty()

        val hasActionQuery = oobCode.isNotBlank() && (mode == "signin" || mode == "verifyemail")
        val isRedirectTarget = (scheme == "https" &&
            (host == "msi-dev-2705a.firebaseapp.com" || host == "msi-dev-2705a.web.app") &&
            (path.startsWith("/auth/verify") || path.startsWith("/__/auth/action"))) ||
            (scheme == "openchat" && host == "auth" && path.startsWith("/verify"))

        return hasActionQuery || isRedirectTarget
    }

    suspend fun isUsernameAvailable(username: String): Resource<Boolean> = withContext(Dispatchers.IO) {
        val clean = username.trim().removePrefix("@").lowercase()
        if (clean.isBlank()) {
            return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_error_username_required))
        }
        val escapedKey = "uname_${escapeLookupSegment(clean)}"
        val existsInLookup = try {
            val snap = kotlinx.coroutines.withTimeoutOrNull(3500L) {
                getSingleSnapshotAwait(FirebaseManager.getLoginLookupRef().child(escapedKey))
            }
            snap?.exists() == true && snap.value != null
        } catch (_: Exception) {
            false
        }
        if (existsInLookup) {
            return@withContext Resource.Success(false)
        }

        if (isSafeRtdbKey(clean)) {
            val existsInUsernames = try {
                val snap = kotlinx.coroutines.withTimeoutOrNull(3500L) {
                    getSingleSnapshotAwait(FirebaseManager.getUsernamesRef().child(clean))
                }
                snap?.exists() == true && snap.value != null
            } catch (_: Exception) {
                false
            }
            if (existsInUsernames) {
                return@withContext Resource.Success(false)
            }
        }
        Resource.Success(true)
    }

    suspend fun sendSignupVerificationEmail(
        email: String,
        password: String,
        username: String,
        displayName: String,
        phoneNumber: String? = null
    ): Resource<Boolean> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim()
        if (!isValidEmailFormat(cleanEmail)) {
            return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_error_invalid_email))
        }
        val cleanUsername = username.trim().removePrefix("@")
        val cleanDisplayName = displayName.trim().ifBlank { cleanUsername }
        val cleanPhone = phoneNumber?.trim()?.takeIf { it.isNotBlank() }

        val draft = SecureStorageManager.PendingSignupDraft(
            email = cleanEmail,
            password = password,
            username = cleanUsername,
            displayName = cleanDisplayName,
            phoneNumber = cleanPhone,
            usedPasswordFallback = false,
            emailSentAtMs = 0L
        )
        sessionManager.secureStorage.savePendingSignup(draft)

        return@withContext try {
            val actionCodeSettings = buildEmailLinkActionCodeSettings()
            var linkException: Exception? = null
            val sent = suspendCancellableCoroutine<Boolean> { cont ->
                auth.sendSignInLinkToEmail(cleanEmail, actionCodeSettings)
                    .addOnCompleteListener { task ->
                        if (task.isSuccessful) {
                            cont.resume(true)
                        } else {
                            linkException = task.exception
                            cont.resume(false)
                        }
                    }
            }

            if (sent) {
                sessionManager.secureStorage.savePendingSignup(
                    draft.copy(usedPasswordFallback = false, emailSentAtMs = System.currentTimeMillis())
                )
                Resource.Success(false)
            } else {
                val errMsg = linkException?.message.orEmpty()
                val isEmailLinkDisabled = errMsg.contains("OPERATION_NOT_ALLOWED", ignoreCase = true) ||
                    errMsg.contains("operation is not allowed", ignoreCase = true) ||
                    errMsg.contains("sign-in method is disabled", ignoreCase = true)

                if (!isEmailLinkDisabled) {
                    Resource.Error(mapSignupException(linkException), linkException)
                } else {
                    // Fallback when Email Link passwordless option is not yet toggled on in Firebase Console
                    sendFallbackPasswordVerificationEmail(draft, actionCodeSettings)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(tag, "sendSignupVerificationEmail error: ${e.message}", e)
            Resource.Error(mapSignupException(e), e)
        }
    }

    /**
     * Passwordless email-link sign-in / sign-up entry point.
     * Works for both new and existing accounts without requiring a password.
     */
    suspend fun sendPasswordlessEmailLink(
        email: String,
        displayName: String? = null,
        username: String? = null
    ): Resource<Boolean> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim()
        if (!isValidEmailFormat(cleanEmail)) {
            return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_error_invalid_email))
        }
        val cleanUsername = username?.trim()?.removePrefix("@")?.takeIf { it.isNotBlank() }
            ?: deriveCleanUsername(cleanEmail, "user")
        val cleanDisplayName = displayName?.trim()?.takeIf { it.isNotBlank() }
            ?: cleanEmail.substringBefore("@").replaceFirstChar { it.uppercase() }

        val draft = SecureStorageManager.PendingSignupDraft(
            email = cleanEmail,
            password = "",
            username = cleanUsername,
            displayName = cleanDisplayName,
            phoneNumber = null,
            usedPasswordFallback = false,
            emailSentAtMs = 0L
        )
        sessionManager.secureStorage.savePendingSignup(draft)

        return@withContext try {
            val actionCodeSettings = buildEmailLinkActionCodeSettings()
            var linkException: Exception? = null
            val sent = withTimeoutOrNull(AUTH_TIMEOUT_MS) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    auth.sendSignInLinkToEmail(cleanEmail, actionCodeSettings)
                        .addOnCompleteListener { task ->
                            if (!cont.isActive) return@addOnCompleteListener
                            if (task.isSuccessful) {
                                cont.resume(true)
                            } else {
                                linkException = task.exception
                                cont.resume(false)
                            }
                        }
                }
            } ?: false

            if (sent) {
                sessionManager.secureStorage.savePendingSignup(
                    draft.copy(usedPasswordFallback = false, emailSentAtMs = System.currentTimeMillis())
                )
                Resource.Success(true)
            } else {
                val msg = if (linkException != null) {
                    mapSignupException(linkException)
                } else {
                    ServiceLocator.getString(R.string.auth_google_timeout)
                }
                Resource.Error(msg, linkException)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(tag, "sendPasswordlessEmailLink error: ${e.message}", e)
            Resource.Error(mapSignupException(e), e)
        }
    }

    private suspend fun sendFallbackPasswordVerificationEmail(
        draft: SecureStorageManager.PendingSignupDraft,
        actionCodeSettings: ActionCodeSettings
    ): Resource<Boolean> {
        var existingOrNewUser = auth.currentUser?.takeIf {
            it.email.equals(draft.email, ignoreCase = true)
        }
        var signupException: Exception? = null

        if (existingOrNewUser == null) {
            existingOrNewUser = suspendCancellableCoroutine<FirebaseUser?> { cont ->
                auth.createUserWithEmailAndPassword(draft.email, draft.password)
                    .addOnCompleteListener { task ->
                        if (task.isSuccessful) {
                            cont.resume(task.result?.user)
                        } else {
                            signupException = task.exception
                            cont.resume(null)
                        }
                    }
            }
        }

        if (existingOrNewUser == null && signupException is com.google.firebase.auth.FirebaseAuthUserCollisionException) {
            existingOrNewUser = suspendCancellableCoroutine<FirebaseUser?> { cont ->
                auth.signInWithEmailAndPassword(draft.email, draft.password)
                    .addOnCompleteListener { task ->
                        if (task.isSuccessful) cont.resume(task.result?.user) else cont.resume(null)
                    }
            }
        }

        val user = existingOrNewUser ?: return Resource.Error(
            mapSignupException(signupException),
            signupException
        )

        var verifyException: Exception? = null
        val sentWithSettings = suspendCancellableCoroutine<Boolean> { cont ->
            user.sendEmailVerification(actionCodeSettings).addOnCompleteListener { task ->
                if (task.isSuccessful) cont.resume(true)
                else {
                    verifyException = task.exception
                    cont.resume(false)
                }
            }
        }

        val finalSent = if (sentWithSettings) {
            true
        } else {
            suspendCancellableCoroutine<Boolean> { cont ->
                user.sendEmailVerification().addOnCompleteListener { task ->
                    if (task.isSuccessful) cont.resume(true)
                    else {
                        verifyException = task.exception
                        cont.resume(false)
                    }
                }
            }
        }

        return if (finalSent) {
            sessionManager.secureStorage.savePendingSignup(
                draft.copy(usedPasswordFallback = true, emailSentAtMs = System.currentTimeMillis())
            )
            Resource.Success(true)
        } else {
            Resource.Error(
                verifyException?.localizedMessage ?: ServiceLocator.getString(R.string.auth_resend_failed),
                verifyException
            )
        }
    }

    suspend fun completeSignUpWithIncomingLink(rawLink: String): Resource<AuthSession> = withContext(Dispatchers.IO) {
        val link = rawLink.trim()
        if (!isAuthVerificationLink(link)) {
            return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_verify_invalid_link))
        }

        val draft = sessionManager.secureStorage.getPendingSignup()
        val isEmailLinkSignIn = try {
            auth.isSignInWithEmailLink(link)
        } catch (_: Exception) {
            val uri = runCatching { Uri.parse(link) }.getOrNull()
            uri?.getQueryParameter("mode").equals("signIn", ignoreCase = true) &&
                !uri?.getQueryParameter("oobCode").isNullOrBlank()
        }

        if (isEmailLinkSignIn) {
            val emailToVerify = draft?.email?.trim()
                ?: sessionManager.getUserEmail()?.trim()
                ?: runCatching { Uri.parse(link).getQueryParameter("email")?.trim() }.getOrNull()

            if (emailToVerify.isNullOrBlank() || !isValidEmailFormat(emailToVerify)) {
                return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_verify_missing_email))
            }

            var linkError: Exception? = null
            val user = suspendCancellableCoroutine<FirebaseUser?> { cont ->
                auth.signInWithEmailLink(emailToVerify, link)
                    .addOnCompleteListener { task ->
                        if (task.isSuccessful) cont.resume(task.result?.user)
                        else {
                            linkError = task.exception
                            cont.resume(null)
                        }
                    }
            } ?: return@withContext Resource.Error(
                mapSignInException(linkError),
                linkError
            )

            // Attach the user's chosen password so @username / phone / email + password login works immediately
            val desiredPassword = draft?.password?.takeIf { it.length >= 6 }
            if (desiredPassword != null) {
                attachOrUpdatePassword(user, emailToVerify, desiredPassword)
            }

            return@withContext finalizeVerifiedAccount(user, emailToVerify, draft)
        }

        // Fallback verification link (mode=verifyEmail&oobCode=...)
        val oobCode = runCatching { Uri.parse(link).getQueryParameter("oobCode")?.trim() }.getOrNull()
        if (oobCode.isNullOrBlank()) {
            return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_verify_invalid_link))
        }

        val applyErr = suspendCancellableCoroutine<Exception?> { cont ->
            auth.applyActionCode(oobCode).addOnCompleteListener { task ->
                if (task.isSuccessful) cont.resume(null)
                else cont.resume(task.exception ?: Exception("Verification failed"))
            }
        }
        if (applyErr != null) {
            return@withContext Resource.Error(
                applyErr.localizedMessage ?: ServiceLocator.getString(R.string.auth_verification_failed),
                applyErr
            )
        }

        var user = auth.currentUser
        if (user == null && draft != null && draft.password.length >= 6) {
            user = suspendCancellableCoroutine { cont ->
                auth.signInWithEmailAndPassword(draft.email, draft.password)
                    .addOnCompleteListener { task ->
                        if (task.isSuccessful) cont.resume(task.result?.user) else cont.resume(null)
                    }
            }
        }

        if (user == null) {
            return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_verify_missing_email))
        }

        suspendCancellableCoroutine<Unit> { cont ->
            user.reload().addOnCompleteListener { cont.resume(Unit) }
        }

        val verifiedEmail = user.email ?: draft?.email
        return@withContext finalizeVerifiedAccount(user, verifiedEmail, draft)
    }

    suspend fun verifyPendingSignupManually(pastedLink: String? = null): Resource<AuthSession> = withContext(Dispatchers.IO) {
        val cleanPasted = pastedLink?.trim().orEmpty()
        if (cleanPasted.isNotBlank()) {
            return@withContext completeSignUpWithIncomingLink(cleanPasted)
        }

        val draft = sessionManager.secureStorage.getPendingSignup()
        var currentUser = auth.currentUser

        if (currentUser == null && draft?.usedPasswordFallback == true && draft.password.length >= 6) {
            currentUser = suspendCancellableCoroutine { cont ->
                auth.signInWithEmailAndPassword(draft.email, draft.password)
                    .addOnCompleteListener { task ->
                        if (task.isSuccessful) cont.resume(task.result?.user) else cont.resume(null)
                    }
            }
        }

        if (currentUser != null) {
            suspendCancellableCoroutine<Unit> { cont ->
                currentUser.reload().addOnCompleteListener { cont.resume(Unit) }
            }
            if (currentUser.isEmailVerified) {
                return@withContext finalizeVerifiedAccount(
                    user = currentUser,
                    emailOverride = currentUser.email ?: draft?.email,
                    draft = draft
                )
            }
        }

        Resource.Error(ServiceLocator.getString(R.string.auth_verify_check_inbox_prompt))
    }

    private suspend fun attachOrUpdatePassword(
        user: FirebaseUser,
        email: String,
        password: String
    ) {
        val hasPasswordProvider = try {
            user.providerData.any { it.providerId == EmailAuthProvider.PROVIDER_ID }
        } catch (_: Exception) {
            false
        }
        try {
            if (!hasPasswordProvider) {
                val linked = suspendCancellableCoroutine<Boolean> { cont ->
                    user.linkWithCredential(EmailAuthProvider.getCredential(email, password))
                        .addOnCompleteListener { cont.resume(it.isSuccessful) }
                }
                if (linked) return
            }
            suspendCancellableCoroutine<Boolean> { cont ->
                user.updatePassword(password)
                    .addOnCompleteListener { cont.resume(it.isSuccessful) }
            }
        } catch (e: Exception) {
            Log.w(tag, "Unable to attach/update signup password cleanly: ${e.message}")
        }
    }

    private suspend fun finalizeVerifiedAccount(
        user: FirebaseUser,
        emailOverride: String?,
        draft: SecureStorageManager.PendingSignupDraft?
    ): Resource<AuthSession> {
        val userId = user.uid
        val resolvedEmail = (emailOverride ?: user.email)?.trim()
        val existingProfile = userRepository.fetchExistingProfileOrNull(userId)

        val cleanUsername = existingProfile?.username?.takeIf { it.isNotBlank() }
            ?: draft?.username?.trim()?.removePrefix("@")?.takeIf { it.isNotBlank() }
            ?: resolvedEmail?.substringBefore("@")
            ?: "user_${userId.take(6)}"
        val dName = existingProfile?.displayName?.takeIf { it.isNotBlank() }
            ?: draft?.displayName?.trim()?.takeIf { it.isNotBlank() }
            ?: user.displayName?.takeIf { it.isNotBlank() }
            ?: cleanUsername
        val cleanPhone = existingProfile?.phoneNumber
            ?: draft?.phoneNumber?.trim()?.takeIf { it.isNotBlank() }
            ?: user.phoneNumber

        val profileToSave = existingProfile?.copy(
            username = cleanUsername,
            displayName = dName,
            name = existingProfile.name ?: dName,
            email = resolvedEmail ?: existingProfile.email,
            phoneNumber = cleanPhone,
            onlineStatus = "online"
        ) ?: Profile(
            id = userId,
            username = cleanUsername,
            displayName = dName,
            name = dName,
            email = resolvedEmail,
            phoneNumber = cleanPhone,
            avatarUrl = user.photoUrl?.toString(),
            statusMessage = "Available",
            onlineStatus = "online"
        )

        return withContext(NonCancellable) {
            try {
                if (user.displayName.isNullOrBlank() && dName.isNotBlank()) {
                    user.updateProfile(
                        UserProfileChangeRequest.Builder().setDisplayName(dName).build()
                    )
                }
            } catch (_: Exception) {}

            userRepository.saveProfileToFirebase(profileToSave)

            sessionManager.saveSession(
                accessToken = userId,
                refreshToken = null,
                userId = userId,
                email = resolvedEmail
            )
            ServiceLocator.onUserLoggedIn(userId)

            val passwordToCache = draft?.password.orEmpty()
            sessionManager.saveFullCredentials(
                identifier = cleanUsername,
                password = passwordToCache,
                email = resolvedEmail,
                userId = userId,
                username = cleanUsername,
                phoneNumber = cleanPhone
            )
            sessionManager.secureStorage.setCachedDisplayName(dName)
            sessionManager.secureStorage.clearPendingSignup()

            Resource.Success(
                AuthSession(
                    accessToken = userId,
                    user = AuthUser(id = userId, email = resolvedEmail)
                )
            )
        }
    }

    suspend fun signUp(
        email: String,
        password: String,
        username: String,
        displayName: String,
        phoneNumber: String? = null
    ): Resource<AuthUser> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim()
        if (!isValidEmailFormat(cleanEmail)) {
            return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_error_invalid_email))
        }
        try {
            var signupException: Exception? = null
            val authResult = suspendCancellableCoroutine<FirebaseUser?> { continuation ->
                auth.createUserWithEmailAndPassword(cleanEmail, password)
                    .addOnCompleteListener { task ->
                        if (task.isSuccessful) {
                            continuation.resume(task.result?.user)
                        } else {
                            signupException = task.exception
                            continuation.resume(null)
                        }
                    }
            }

            val user = authResult ?: return@withContext Resource.Error(
                mapSignupException(signupException),
                signupException
            )
            val userId = user.uid

            val cleanUsername = username.trim().removePrefix("@")
            val dName = displayName.trim().ifBlank { cleanUsername }
            val cleanPhone = phoneNumber?.trim()?.ifBlank { null }

            val profile = Profile(
                id = userId,
                username = cleanUsername,
                displayName = dName,
                name = dName,
                email = cleanEmail,
                phoneNumber = cleanPhone,
                statusMessage = "Available",
                onlineStatus = "online"
            )

            // Execute database profile creation and credential storage in NonCancellable
            // to ensure completion even if ViewModel coroutine scope is cancelled on navigation
            withContext(NonCancellable) {
                userRepository.saveProfileToFirebase(profile)

                sessionManager.saveSession(
                    accessToken = userId,
                    refreshToken = null,
                    userId = userId,
                    email = cleanEmail
                )

                ServiceLocator.onUserLoggedIn(userId)

                sessionManager.saveFullCredentials(
                    identifier = cleanUsername,
                    password = password,
                    email = cleanEmail,
                    userId = userId,
                    username = cleanUsername,
                    phoneNumber = cleanPhone
                )
            }

            Resource.Success(AuthUser(id = userId, email = cleanEmail))
        } catch (ce: CancellationException) {
            // Rethrow cancellation so standard coroutine cancellation semantics are respected
            throw ce
        } catch (e: Exception) {
            Log.e(tag, "Sign up error: ${e.message}", e)
            Resource.Error(mapSignupException(e), e)
        }
    }

    private fun mapSignupException(exception: Exception?): String {
        return when (exception) {
            is com.google.firebase.auth.FirebaseAuthUserCollisionException ->
                ServiceLocator.getString(R.string.auth_error_email_already_in_use)
            is com.google.firebase.auth.FirebaseAuthWeakPasswordException ->
                ServiceLocator.getString(R.string.auth_error_weak_password)
            is com.google.firebase.auth.FirebaseAuthInvalidCredentialsException ->
                ServiceLocator.getString(R.string.auth_error_invalid_email)
            is com.google.firebase.FirebaseTooManyRequestsException ->
                ServiceLocator.getString(R.string.auth_too_many_attempts)
            is com.google.firebase.FirebaseNetworkException ->
                ServiceLocator.getString(R.string.auth_network_error)
            else -> {
                val msg = exception?.localizedMessage.orEmpty()
                when {
                    msg.contains("already in use", ignoreCase = true) ->
                        ServiceLocator.getString(R.string.auth_error_email_already_in_use)
                    msg.contains("weak", ignoreCase = true) ->
                        ServiceLocator.getString(R.string.auth_error_weak_password)
                    msg.contains("malformed", ignoreCase = true) || msg.contains("badly formatted", ignoreCase = true) ->
                        ServiceLocator.getString(R.string.auth_error_invalid_email)
                    msg.isNotBlank() -> msg
                    else -> ServiceLocator.getString(R.string.auth_signup_failed_detail)
                }
            }
        }
    }

    suspend fun signIn(
        identifier: String,
        password: String,
        rememberMe: Boolean = true
    ): Resource<AuthSession> = withContext(Dispatchers.IO) {
        val trimmed = identifier.trim()
        if (trimmed.isEmpty()) {
            return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_error_enter_identifier))
        }
        try {
            val cleanInput = if (trimmed.startsWith("@")) trimmed.substring(1).trim() else trimmed
            val containsAt = cleanInput.contains("@")
            if (containsAt && !isValidEmailFormat(cleanInput)) {
                return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_error_invalid_email))
            }

            val emailToUse = if (containsAt) {
                cleanInput
            } else {
                val resolved = kotlinx.coroutines.withTimeoutOrNull(5000L) {
                    resolveEmailFromIdentifier(cleanInput)
                }?.trim()
                if (resolved.isNullOrBlank() || !isValidEmailFormat(resolved)) {
                    // Check if offline cached credentials match when offline or index unavailable
                    val cachedIdentifier = sessionManager.secureStorage.getCachedIdentifier()
                    val cachedUsername = sessionManager.secureStorage.getCachedUsername()
                    val cachedPhone = sessionManager.secureStorage.getCachedPhoneNumber()
                    val cachedPass = sessionManager.secureStorage.getCachedPassword()
                    val cachedUid = sessionManager.secureStorage.getCachedUserId()
                    if (!cachedUid.isNullOrBlank() &&
                        !cachedPass.isNullOrEmpty() &&
                        matchesOfflineIdentifier(trimmed, cleanInput, cachedIdentifier, cachedUsername, cachedPhone, sessionManager.getUserEmail()) &&
                        cachedPass == password &&
                        !ServiceLocator.networkMonitor.status.value.isConnected
                    ) {
                        sessionManager.markSessionValid()
                        ServiceLocator.onUserLoggedIn(cachedUid)
                        return@withContext Resource.Success(
                            AuthSession(
                                accessToken = cachedUid,
                                user = AuthUser(id = cachedUid, email = sessionManager.getUserEmail())
                            )
                        )
                    }
                    return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_no_account_identifier, trimmed))
                }
                resolved
            }

            var taskException: Exception? = null
            val authResult = suspendCancellableCoroutine<FirebaseUser?> { continuation ->
                auth.signInWithEmailAndPassword(emailToUse, password)
                    .addOnCompleteListener { task ->
                        if (task.isSuccessful) {
                            continuation.resume(task.result?.user)
                        } else {
                            taskException = task.exception
                            continuation.resume(null)
                        }
                    }
            }

            val user = authResult
            if (user == null) {
                val isNetworkFailure = taskException is com.google.firebase.FirebaseNetworkException ||
                    !ServiceLocator.networkMonitor.status.value.isConnected
                if (isNetworkFailure) {
                    val cachedIdentifier = sessionManager.secureStorage.getCachedIdentifier()
                    val cachedUsername = sessionManager.secureStorage.getCachedUsername()
                    val cachedPhone = sessionManager.secureStorage.getCachedPhoneNumber()
                    val cachedPass = sessionManager.secureStorage.getCachedPassword()
                    val cachedUid = sessionManager.secureStorage.getCachedUserId()
                    if (!cachedUid.isNullOrBlank() &&
                        !cachedPass.isNullOrEmpty() &&
                        (matchesOfflineIdentifier(trimmed, cleanInput, cachedIdentifier, cachedUsername, cachedPhone, sessionManager.getUserEmail()) ||
                         sessionManager.getUserEmail().equals(emailToUse, ignoreCase = true)) &&
                        cachedPass == password
                    ) {
                        sessionManager.markSessionValid()
                        ServiceLocator.onUserLoggedIn(cachedUid)
                        return@withContext Resource.Success(
                            AuthSession(
                                accessToken = cachedUid,
                                user = AuthUser(id = cachedUid, email = sessionManager.getUserEmail())
                            )
                        )
                    }
                }

                val friendlyMessage = mapSignInException(taskException)
                return@withContext Resource.Error(friendlyMessage, taskException)
            }

            val userId = user.uid
            val userEmail = user.email ?: emailToUse

            sessionManager.saveSession(
                accessToken = userId,
                refreshToken = null,
                userId = userId,
                email = userEmail
            )

            ServiceLocator.onUserLoggedIn(userId)

            // Ensure profile exists & load accurate username/phone for lookup/caching
            val loadedProfile = (userRepository.getUserProfile(userId) as? Resource.Success)?.data
            val resolvedUsername = loadedProfile?.username?.takeIf { it.isNotBlank() } ?: cleanInput
            val resolvedPhone = loadedProfile?.phoneNumber?.takeIf { it.isNotBlank() }

            sessionManager.secureStorage.clearPendingSignup()
            sessionManager.secureStorage.setCachedUsername(resolvedUsername)
            if (!resolvedPhone.isNullOrBlank()) {
                sessionManager.secureStorage.setCachedPhoneNumber(resolvedPhone)
            }
            loadedProfile?.displayName?.takeIf { it.isNotBlank() }?.let {
                sessionManager.secureStorage.setCachedDisplayName(it)
            }

            if (rememberMe) {
                sessionManager.saveFullCredentials(
                    identifier = trimmed,
                    password = password,
                    email = userEmail,
                    userId = userId,
                    username = resolvedUsername,
                    phoneNumber = resolvedPhone
                )
            }

            Resource.Success(
                AuthSession(
                    accessToken = userId,
                    user = AuthUser(id = userId, email = userEmail)
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(tag, "Sign in error: ${e.message}", e)
            Resource.Error(e.message ?: ServiceLocator.getString(R.string.auth_signin_failed), e)
        }
    }

    private fun matchesOfflineIdentifier(
        rawTrimmed: String,
        cleanInput: String,
        cachedIdentifier: String?,
        cachedUsername: String?,
        cachedPhone: String?,
        cachedEmail: String?
    ): Boolean {
        if (cachedIdentifier.equals(rawTrimmed, ignoreCase = true) ||
            cachedIdentifier.equals(cleanInput, ignoreCase = true) ||
            cachedUsername.equals(cleanInput, ignoreCase = true) ||
            cachedEmail.equals(cleanInput, ignoreCase = true)
        ) {
            return true
        }
        val inputDigits = cleanInput.replace(Regex("[^0-9]"), "")
        val cachedPhoneDigits = cachedPhone?.replace(Regex("[^0-9]"), "").orEmpty()
        return inputDigits.length >= 7 && cachedPhoneDigits.isNotEmpty() &&
            (cachedPhoneDigits == inputDigits || cachedPhoneDigits.endsWith(inputDigits) || inputDigits.endsWith(cachedPhoneDigits))
    }

    suspend fun startGoogleSignInFlow(
        googleCred: GoogleCredentialResult.Success,
        deviceId: String
    ): GoogleSignInOutcome = withContext(Dispatchers.IO) {
        try {
            val credential = GoogleAuthProvider.getCredential(googleCred.idToken, null)
            var authException: Exception? = null
            var isAuthNewUser = false
            val authResult = withTimeoutOrNull(AUTH_TIMEOUT_MS) {
                suspendCancellableCoroutine<AuthResult?> { continuation ->
                    auth.signInWithCredential(credential)
                        .addOnCompleteListener { task ->
                            if (!continuation.isActive) return@addOnCompleteListener
                            if (task.isSuccessful) {
                                continuation.resume(task.result)
                            } else {
                                authException = task.exception
                                continuation.resume(null)
                            }
                        }
                }
            }
            if (authResult == null) {
                val msg = if (authException != null) {
                    mapSignInException(authException)
                } else {
                    ServiceLocator.getString(R.string.auth_google_timeout)
                }
                return@withContext GoogleSignInOutcome.Error(msg)
            }

            val user = authResult.user
                ?: return@withContext GoogleSignInOutcome.Error(
                    ServiceLocator.getString(R.string.auth_google_signin_failed)
                )
            isAuthNewUser = authResult.additionalUserInfo?.isNewUser == true

            val email = (user.email?.takeIf { it.isNotBlank() } ?: googleCred.email).trim()
            if (email.isBlank()) {
                runCatching { auth.signOut() }
                return@withContext GoogleSignInOutcome.Error(
                    ServiceLocator.getString(R.string.auth_google_email_missing)
                )
            }

            val displayName = user.displayName?.takeIf { it.isNotBlank() }
                ?: googleCred.displayName.takeIf { it.isNotBlank() }
                ?: email.substringBefore("@")
            val photoUrl = user.photoUrl?.toString()?.takeIf { it.isNotBlank() }
                ?: googleCred.photoUrl?.takeIf { it.isNotBlank() }
            val userId = user.uid

            val existingProfile = withTimeoutOrNull(RTDB_TIMEOUT_MS) {
                userRepository.fetchExistingProfileOrNull(userId)
            }

            // Build or merge profile seamlessly so Google users never hang or get trapped
            // on a forced password screen when signing in or creating an account.
            val targetProfile = if (existingProfile != null) {
                existingProfile.copy(
                    displayName = existingProfile.displayName.ifBlank { displayName },
                    name = existingProfile.name?.takeIf { it.isNotBlank() }
                        ?: existingProfile.displayName.ifBlank { displayName },
                    email = existingProfile.email?.takeIf { it.isNotBlank() } ?: email,
                    phoneNumber = existingProfile.phoneNumber ?: user.phoneNumber,
                    avatarUrl = existingProfile.avatarUrl?.takeIf { it.isNotBlank() } ?: photoUrl,
                    onlineStatus = "online"
                )
            } else {
                val baseUsername = deriveCleanUsername(email, userId)
                val available = withTimeoutOrNull(3_000L) {
                    (isUsernameAvailable(baseUsername) as? Resource.Success)?.data
                } ?: true
                val finalUsername = if (available) baseUsername else "${baseUsername}_${userId.take(4)}"
                Profile(
                    id = userId,
                    username = finalUsername,
                    displayName = displayName,
                    name = displayName,
                    email = email,
                    phoneNumber = user.phoneNumber,
                    avatarUrl = photoUrl,
                    statusMessage = "Available",
                    onlineStatus = "online",
                    showLastSeen = true,
                    showReadReceipts = true
                )
            }

            Log.i(tag, "Finalizing Google session for uid=$userId (new=${isAuthNewUser || existingProfile == null})")
            val session = finalizeGoogleSession(
                user = user,
                profile = targetProfile,
                deviceId = deviceId,
                markPasswordSet = if (existingProfile == null) false else null
            )
            return@withContext GoogleSignInOutcome.SignedIn(session)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(tag, "Google sign in flow error: ${e.message}", e)
            GoogleSignInOutcome.Error(
                e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: ServiceLocator.getString(R.string.auth_google_signin_failed)
            )
        }
    }

    suspend fun completeGoogleNewAccount(
        pending: PendingGoogleAuth,
        password: String
    ): Resource<AuthSession> = withContext(Dispatchers.IO) {
        try {
            if (password.length < 6) {
                return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_error_short_password))
            }
            val user = auth.currentUser
            if (user == null || user.uid != pending.uid) {
                return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_google_signin_failed))
            }

            val emailCredential = EmailAuthProvider.getCredential(pending.email, password)
            var linkException: Exception? = null
            val alreadyLinked = user.providerData.any { it.providerId == EmailAuthProvider.PROVIDER_ID }

            val linked = if (alreadyLinked) {
                updatePasswordWithTimeout(user, password) { linkException = it }
            } else {
                val ok = withTimeoutOrNull(AUTH_TIMEOUT_MS) {
                    suspendCancellableCoroutine<Boolean> { continuation ->
                        user.linkWithCredential(emailCredential).addOnCompleteListener { task ->
                            if (!continuation.isActive) return@addOnCompleteListener
                            if (task.isSuccessful) {
                                continuation.resume(true)
                            } else {
                                linkException = task.exception
                                continuation.resume(false)
                            }
                        }
                    }
                } ?: false
                if (!ok && linkException is FirebaseAuthUserCollisionException) {
                    updatePasswordWithTimeout(user, password) { linkException = it }
                } else {
                    ok
                }
            }

            if (!linked) {
                val errMsg = when (linkException) {
                    is com.google.firebase.auth.FirebaseAuthWeakPasswordException ->
                        ServiceLocator.getString(R.string.auth_error_weak_password)
                    is FirebaseAuthInvalidCredentialsException ->
                        ServiceLocator.getString(R.string.auth_incorrect_credentials)
                    is com.google.firebase.FirebaseNetworkException ->
                        ServiceLocator.getString(R.string.auth_network_error)
                    null -> ServiceLocator.getString(R.string.auth_google_timeout)
                    else -> linkException?.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: ServiceLocator.getString(R.string.auth_google_setup_failed)
                }
                return@withContext Resource.Error(errMsg, linkException)
            }

            val profile = pending.existingProfile?.copy(
                displayName = pending.existingProfile.displayName.ifBlank { pending.displayName },
                name = pending.existingProfile.name?.takeIf { it.isNotBlank() } ?: pending.displayName,
                email = pending.email,
                avatarUrl = pending.existingProfile.avatarUrl?.takeIf { it.isNotBlank() } ?: pending.photoUrl,
                onlineStatus = "online"
            ) ?: Profile(
                id = pending.uid,
                username = pending.username,
                displayName = pending.displayName,
                name = pending.displayName,
                email = pending.email,
                phoneNumber = user.phoneNumber,
                avatarUrl = pending.photoUrl,
                statusMessage = "Available",
                onlineStatus = "online"
            )

            val session = finalizeGoogleSession(
                user = user,
                profile = profile,
                deviceId = pending.deviceId,
                markPasswordSet = true
            )
            Resource.Success(session)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(tag, "Complete Google account error: ${e.message}", e)
            Resource.Error(
                e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: ServiceLocator.getString(R.string.auth_google_setup_failed),
                e
            )
        }
    }

    suspend fun verifyGoogleNewDevicePassword(
        pending: PendingGoogleAuth,
        password: String
    ): Resource<AuthSession> = withContext(Dispatchers.IO) {
        try {
            if (password.isBlank()) {
                return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_google_password_required))
            }
            val user = auth.currentUser
            if (user == null || user.uid != pending.uid) {
                return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_google_signin_failed))
            }

            val emailCredential = EmailAuthProvider.getCredential(pending.email, password)
            var reauthException: Exception? = null
            val verified = withTimeoutOrNull(AUTH_TIMEOUT_MS) {
                suspendCancellableCoroutine<Boolean> { continuation ->
                    user.reauthenticate(emailCredential).addOnCompleteListener { task ->
                        if (!continuation.isActive) return@addOnCompleteListener
                        if (task.isSuccessful) {
                            continuation.resume(true)
                        } else {
                            reauthException = task.exception
                            continuation.resume(false)
                        }
                    }
                }
            } ?: return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_google_timeout))

            if (!verified) {
                val msg = when (reauthException) {
                    is FirebaseAuthInvalidCredentialsException ->
                        ServiceLocator.getString(R.string.auth_google_wrong_password)
                    is com.google.firebase.FirebaseTooManyRequestsException ->
                        ServiceLocator.getString(R.string.auth_too_many_attempts)
                    is com.google.firebase.FirebaseNetworkException ->
                        ServiceLocator.getString(R.string.auth_network_error)
                    else -> {
                        val raw = reauthException?.localizedMessage.orEmpty()
                        if (raw.contains("password", ignoreCase = true) ||
                            raw.contains("credential", ignoreCase = true) ||
                            raw.contains("INVALID_LOGIN_CREDENTIALS", ignoreCase = true)
                        ) {
                            ServiceLocator.getString(R.string.auth_google_wrong_password)
                        } else {
                            raw.takeIf { it.isNotBlank() }
                                ?: ServiceLocator.getString(R.string.auth_google_wrong_password)
                        }
                    }
                }
                return@withContext Resource.Error(msg, reauthException)
            }

            val baseProfile = pending.existingProfile ?: Profile(
                id = pending.uid,
                username = pending.username,
                displayName = pending.displayName,
                name = pending.displayName,
                email = pending.email,
                phoneNumber = user.phoneNumber,
                avatarUrl = pending.photoUrl,
                statusMessage = "Available",
                onlineStatus = "online"
            )
            val session = finalizeGoogleSession(
                user = user,
                profile = baseProfile.copy(onlineStatus = "online"),
                deviceId = pending.deviceId,
                markPasswordSet = true
            )
            Resource.Success(session)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(tag, "Google new device password verification error: ${e.message}", e)
            Resource.Error(
                e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: ServiceLocator.getString(R.string.auth_google_wrong_password),
                e
            )
        }
    }

    suspend fun cancelPendingGoogleAuth() = withContext(Dispatchers.IO) {
        runCatching { auth.signOut() }
    }

    private suspend fun updatePasswordWithTimeout(
        user: FirebaseUser,
        password: String,
        onError: (Exception?) -> Unit
    ): Boolean {
        return withTimeoutOrNull(AUTH_TIMEOUT_MS) {
            suspendCancellableCoroutine<Boolean> { continuation ->
                user.updatePassword(password).addOnCompleteListener { task ->
                    if (!continuation.isActive) return@addOnCompleteListener
                    if (task.isSuccessful) {
                        continuation.resume(true)
                    } else {
                        onError(task.exception)
                        continuation.resume(false)
                    }
                }
            }
        } ?: false
    }

    private data class DeviceTrustState(
        val isCurrentDeviceTrusted: Boolean,
        val hasAnyTrustedDevice: Boolean,
        val hasPasswordSet: Boolean
    )

    private suspend fun fetchDeviceTrustState(userId: String, deviceId: String): DeviceTrustState {
        return withTimeoutOrNull(RTDB_TIMEOUT_MS) {
            suspendCancellableCoroutine<DeviceTrustState> { continuation ->
                val ref = FirebaseManager.getUsersRef().child(userId)
                val listener = object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        if (!continuation.isActive) return
                        val devicesSnap = snapshot.child("trustedDevices")
                        val legacyDeviceId = snapshot.child("trustedDeviceId").getValue(String::class.java)?.trim()
                        val isTrustedInMap = devicesSnap.child(deviceId).getValue(Boolean::class.java) == true
                        val isTrustedLegacy = !legacyDeviceId.isNullOrBlank() && legacyDeviceId == deviceId
                        val hasAny = devicesSnap.hasChildren() || !legacyDeviceId.isNullOrBlank()
                        val hasPasswordSet = snapshot.child("has_password_set").getValue(Boolean::class.java) == true
                        continuation.resume(
                            DeviceTrustState(
                                isCurrentDeviceTrusted = isTrustedInMap || isTrustedLegacy,
                                hasAnyTrustedDevice = hasAny,
                                hasPasswordSet = hasPasswordSet
                            )
                        )
                    }

                    override fun onCancelled(error: DatabaseError) {
                        if (continuation.isActive) {
                            continuation.resume(
                                DeviceTrustState(
                                    isCurrentDeviceTrusted = false,
                                    hasAnyTrustedDevice = false,
                                    hasPasswordSet = false
                                )
                            )
                        }
                    }
                }
                continuation.invokeOnCancellation {
                    runCatching { ref.removeEventListener(listener) }
                }
                ref.addListenerForSingleValueEvent(listener)
            }
        } ?: DeviceTrustState(
            isCurrentDeviceTrusted = false,
            hasAnyTrustedDevice = false,
            hasPasswordSet = false
        )
    }

    private suspend fun recordTrustedDevice(
        userId: String,
        deviceId: String,
        markPasswordSet: Boolean?
    ) {
        if (userId.isBlank() || deviceId.isBlank()) return
        withTimeoutOrNull(RTDB_TIMEOUT_MS) {
            suspendCancellableCoroutine<Unit> { continuation ->
                val updates = HashMap<String, Any>()
                updates["trustedDevices/$deviceId"] = true
                updates["trustedDeviceId"] = deviceId
                if (markPasswordSet != null) {
                    updates["has_password_set"] = markPasswordSet
                }
                FirebaseManager.getUsersRef().child(userId)
                    .updateChildren(updates)
                    .addOnCompleteListener {
                        if (continuation.isActive) continuation.resume(Unit)
                    }
            }
        }
    }

    private suspend fun finalizeGoogleSession(
        user: FirebaseUser,
        profile: Profile,
        deviceId: String,
        markPasswordSet: Boolean?
    ): AuthSession {
        val userId = user.uid
        val userEmail = profile.email ?: user.email
        sessionManager.saveSession(
            accessToken = userId,
            refreshToken = null,
            userId = userId,
            email = userEmail
        )
        ServiceLocator.onUserLoggedIn(userId)

        withContext(NonCancellable) {
            withTimeoutOrNull(RTDB_TIMEOUT_MS) {
                userRepository.saveProfileToFirebase(profile)
            }
            recordTrustedDevice(userId, deviceId, markPasswordSet)
            sessionManager.secureStorage.clearPendingSignup()
            profile.username?.let { sessionManager.secureStorage.setCachedUsername(it) }
            sessionManager.secureStorage.setCachedDisplayName(profile.displayName)
            profile.phoneNumber?.let { sessionManager.secureStorage.setCachedPhoneNumber(it) }
        }

        return AuthSession(
            accessToken = userId,
            user = AuthUser(id = userId, email = userEmail)
        )
    }

    internal fun deriveCleanUsername(email: String, userId: String): String {
        return email.substringBefore("@")
            .lowercase()
            .replace(Regex("[^a-z0-9_.]"), "")
            .takeIf { it.isNotBlank() }
            ?: "user_${userId.take(6)}"
    }

    suspend fun signInWithGoogle(idToken: String): Resource<AuthSession> = withContext(Dispatchers.IO) {
        try {
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            signInWithCredentialInternal(credential)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(tag, "Google sign in error: ${e.message}", e)
            Resource.Error(e.message ?: ServiceLocator.getString(R.string.auth_google_signin_failed), e)
        }
    }

    suspend fun signInWithPhoneCredential(credential: PhoneAuthCredential): Resource<AuthSession> = withContext(Dispatchers.IO) {
        try {
            signInWithCredentialInternal(credential)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(tag, "Phone sign in error: ${e.message}", e)
            Resource.Error(e.message ?: ServiceLocator.getString(R.string.auth_phone_verification_failed), e)
        }
    }

    private suspend fun signInWithCredentialInternal(credential: AuthCredential): Resource<AuthSession> {
        var authException: Exception? = null
        val user = withTimeoutOrNull(AUTH_TIMEOUT_MS) {
            suspendCancellableCoroutine<FirebaseUser?> { continuation ->
                auth.signInWithCredential(credential)
                    .addOnCompleteListener { task ->
                        if (!continuation.isActive) return@addOnCompleteListener
                        if (task.isSuccessful) continuation.resume(task.result?.user)
                        else {
                            authException = task.exception
                            continuation.resume(null)
                        }
                    }
            }
        } ?: return Resource.Error(
            authException?.localizedMessage?.takeIf { it.isNotBlank() }
                ?: ServiceLocator.getString(R.string.auth_google_timeout),
            authException
        )

        val userId = user.uid
        val userEmail = user.email
        val userName = user.displayName?.takeIf { it.isNotBlank() }
            ?: userEmail?.substringBefore("@")
            ?: ServiceLocator.getString(R.string.common_user)

        sessionManager.saveSession(
            accessToken = userId,
            refreshToken = null,
            userId = userId,
            email = userEmail
        )
        ServiceLocator.onUserLoggedIn(userId)

        val existingProfile = withTimeoutOrNull(RTDB_TIMEOUT_MS) {
            userRepository.fetchExistingProfileOrNull(userId)
        }
        val profileToSave = if (existingProfile != null) {
            existingProfile.copy(
                displayName = existingProfile.displayName.ifBlank { userName },
                name = existingProfile.name ?: existingProfile.displayName.ifBlank { userName },
                email = existingProfile.email ?: userEmail,
                phoneNumber = existingProfile.phoneNumber ?: user.phoneNumber,
                avatarUrl = existingProfile.avatarUrl ?: user.photoUrl?.toString(),
                onlineStatus = "online"
            )
        } else {
            val baseUsername = deriveCleanUsername(userEmail.orEmpty(), userId)
            val available = withTimeoutOrNull(4_000L) {
                (isUsernameAvailable(baseUsername) as? Resource.Success)?.data
            } ?: true
            val finalUsername = if (available) baseUsername else "${baseUsername}_${userId.take(4)}"

            Profile(
                id = userId,
                username = finalUsername,
                displayName = userName,
                name = userName,
                email = userEmail,
                phoneNumber = user.phoneNumber,
                avatarUrl = user.photoUrl?.toString(),
                statusMessage = "Available",
                onlineStatus = "online"
            )
        }

        withContext(NonCancellable) {
            withTimeoutOrNull(RTDB_TIMEOUT_MS) {
                userRepository.saveProfileToFirebase(profileToSave)
            }
            sessionManager.secureStorage.clearPendingSignup()
            sessionManager.secureStorage.setCachedUsername(profileToSave.username)
            sessionManager.secureStorage.setCachedDisplayName(profileToSave.displayName)
            profileToSave.phoneNumber?.let { sessionManager.secureStorage.setCachedPhoneNumber(it) }
        }

        return Resource.Success(
            AuthSession(
                accessToken = userId,
                user = AuthUser(id = userId, email = userEmail)
            )
        )
    }

    private fun mapSignInException(taskException: Exception?): String {
        return when (taskException) {
            is com.google.firebase.auth.FirebaseAuthInvalidUserException ->
                ServiceLocator.getString(R.string.auth_no_account_email)
            is com.google.firebase.auth.FirebaseAuthInvalidCredentialsException ->
                ServiceLocator.getString(R.string.auth_incorrect_credentials)
            is com.google.firebase.FirebaseTooManyRequestsException ->
                ServiceLocator.getString(R.string.auth_too_many_attempts)
            is com.google.firebase.FirebaseNetworkException ->
                ServiceLocator.getString(R.string.auth_network_error)
            else -> {
                val msg = taskException?.localizedMessage.orEmpty()
                when {
                    msg.contains("credential is incorrect", ignoreCase = true) ||
                        msg.contains("INVALID_LOGIN_CREDENTIALS", ignoreCase = true) ||
                        msg.contains("malformed", ignoreCase = true) ||
                        msg.contains("expired", ignoreCase = true) ->
                        ServiceLocator.getString(R.string.auth_incorrect_credentials)
                    msg.contains("network", ignoreCase = true) ->
                        ServiceLocator.getString(R.string.auth_network_error)
                    msg.isNotBlank() -> msg
                    else -> ServiceLocator.getString(R.string.auth_invalid_login_credentials)
                }
            }
        }
    }

    private suspend fun lookupEmailInLoginIndex(lookupKey: String): String? {
        if (!isSafeRtdbKey(lookupKey)) return null
        return try {
            suspendCancellableCoroutine<String?> { cont ->
                FirebaseManager.getLoginLookupRef().child(lookupKey)
                    .addListenerForSingleValueEvent(object : ValueEventListener {
                        override fun onDataChange(snapshot: DataSnapshot) {
                            val email = snapshot.child("email").getValue(String::class.java)?.trim()
                            if (cont.isActive) cont.resume(email?.takeIf { it.isNotBlank() })
                        }

                        override fun onCancelled(error: DatabaseError) {
                            if (cont.isActive) cont.resume(null)
                        }
                    })
            }
        } catch (e: Exception) {
            Log.w(tag, "login_lookup skipped for '$lookupKey': ${e.message}")
            null
        }
    }

    internal suspend fun resolveEmailFromIdentifier(identifier: String): String? = withContext(Dispatchers.IO) {
        val trimmed = identifier.trim()
        if (trimmed.isBlank()) return@withContext null
        val cleanUsername = trimmed.removePrefix("@").trim().lowercase()

        // 0. Pre-auth non-enumerable lookup index (/login_lookup/uname_{username} & /login_lookup/phone_{phone})
        if (cleanUsername.isNotBlank()) {
            val escapedUsername = escapeLookupSegment(cleanUsername)
            lookupEmailInLoginIndex("uname_$escapedUsername")?.let { return@withContext it }
            if (isSafeRtdbKey(cleanUsername) && escapedUsername != cleanUsername) {
                lookupEmailInLoginIndex("uname_$cleanUsername")?.let { return@withContext it }
            }
        }

        val cleanPhone = trimmed.replace(Regex("[^0-9+]"), "").replace("+", "p_")
        if (cleanPhone.isNotBlank()) {
            lookupEmailInLoginIndex("phone_$cleanPhone")?.let { return@withContext it }
            val digitsOnlyPhone = trimmed.replace(Regex("[^0-9]"), "")
            if (digitsOnlyPhone.isNotBlank()) {
                if (digitsOnlyPhone != cleanPhone) {
                    lookupEmailInLoginIndex("phone_$digitsOnlyPhone")?.let { return@withContext it }
                }
                lookupEmailInLoginIndex("phone_p_$digitsOnlyPhone")?.let { return@withContext it }
                if (digitsOnlyPhone.length >= 10) {
                    lookupEmailInLoginIndex("phone_tail_${digitsOnlyPhone.takeLast(10)}")?.let {
                        return@withContext it
                    }
                }
            }
        }

        // Remaining fallbacks require authenticated access to /users
        if (auth.currentUser == null) {
            return@withContext null
        }

        // 1. Check usernames index (/usernames/{username}) when key is valid for RTDB
        if (isSafeRtdbKey(cleanUsername)) {
            val fromUsername = try {
                suspendCancellableCoroutine<String?> { cont ->
                    FirebaseManager.getUsernamesRef().child(cleanUsername)
                        .addListenerForSingleValueEvent(object : ValueEventListener {
                            override fun onDataChange(snapshot: DataSnapshot) {
                                val resolvedUid = snapshot.getValue(String::class.java)
                                if (!resolvedUid.isNullOrBlank()) {
                                    FirebaseManager.getUsersRef().child(resolvedUid).child("email")
                                        .addListenerForSingleValueEvent(object : ValueEventListener {
                                            override fun onDataChange(emailSnap: DataSnapshot) {
                                                if (cont.isActive) {
                                                    cont.resume(emailSnap.getValue(String::class.java)?.trim())
                                                }
                                            }
                                            override fun onCancelled(error: DatabaseError) {
                                                if (cont.isActive) cont.resume(null)
                                            }
                                        })
                                } else {
                                    if (cont.isActive) cont.resume(null)
                                }
                            }

                            override fun onCancelled(error: DatabaseError) {
                                if (cont.isActive) cont.resume(null)
                            }
                        })
                }
            } catch (e: Exception) {
                Log.w(tag, "Username lookup skipped for '$cleanUsername': ${e.message}")
                null
            }
            if (!fromUsername.isNullOrBlank()) return@withContext fromUsername
        }

        // 2. Check phone_numbers index (/phone_numbers/{phone})
        if (isSafeRtdbKey(cleanPhone)) {
            val fromPhone = try {
                suspendCancellableCoroutine<String?> { cont ->
                    FirebaseManager.getPhoneNumbersRef().child(cleanPhone)
                        .addListenerForSingleValueEvent(object : ValueEventListener {
                            override fun onDataChange(snapshot: DataSnapshot) {
                                val resolvedUid = snapshot.getValue(String::class.java)
                                if (!resolvedUid.isNullOrBlank()) {
                                    FirebaseManager.getUsersRef().child(resolvedUid).child("email")
                                        .addListenerForSingleValueEvent(object : ValueEventListener {
                                            override fun onDataChange(emailSnap: DataSnapshot) {
                                                if (cont.isActive) {
                                                    cont.resume(emailSnap.getValue(String::class.java)?.trim())
                                                }
                                            }
                                            override fun onCancelled(error: DatabaseError) {
                                                if (cont.isActive) cont.resume(null)
                                            }
                                        })
                                } else {
                                    if (cont.isActive) cont.resume(null)
                                }
                            }

                            override fun onCancelled(error: DatabaseError) {
                                if (cont.isActive) cont.resume(null)
                            }
                        })
                }
            } catch (e: Exception) {
                Log.w(tag, "Phone lookup skipped for '$cleanPhone': ${e.message}")
                null
            }
            if (!fromPhone.isNullOrBlank()) return@withContext fromPhone
        }

        // 3. Fallback scan on /users to match phone_number or username (only when authenticated)
        try {
            suspendCancellableCoroutine<String?> { cont ->
                FirebaseManager.getUsersRef().addListenerForSingleValueEvent(object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        val digitsOnly = trimmed.replace(Regex("[^0-9]"), "")
                        for (child in snapshot.children) {
                            val uName = child.child("username").getValue(String::class.java)
                            val pNum = child.child("phone_number").getValue(String::class.java)
                            val email = child.child("email").getValue(String::class.java)?.trim()

                            if (!email.isNullOrBlank()) {
                                if (uName.equals(trimmed, ignoreCase = true)) {
                                    if (cont.isActive) cont.resume(email)
                                    return
                                }
                                if (!pNum.isNullOrBlank()) {
                                    if (pNum == trimmed || (digitsOnly.length >= 7 && pNum.replace(Regex("[^0-9]"), "").endsWith(digitsOnly))) {
                                        if (cont.isActive) cont.resume(email)
                                        return
                                    }
                                }
                            }
                        }
                        if (cont.isActive) cont.resume(null)
                    }

                    override fun onCancelled(error: DatabaseError) {
                        if (cont.isActive) cont.resume(null)
                    }
                })
            }
        } catch (e: Exception) {
            Log.w(tag, "Fallback user scan failed: ${e.message}")
            null
        }
    }

    suspend fun resetPassword(email: String): Resource<Unit> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim()
        if (!isValidEmailFormat(cleanEmail)) {
            return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_error_enter_valid_reset_email))
        }
        suspendCancellableCoroutine<Resource<Unit>> { continuation ->
            auth.sendPasswordResetEmail(cleanEmail).addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    continuation.resume(Resource.Success(Unit))
                } else {
                    val message = when (val err = task.exception) {
                        is com.google.firebase.auth.FirebaseAuthInvalidUserException ->
                            ServiceLocator.getString(R.string.auth_no_account_email)
                        is com.google.firebase.auth.FirebaseAuthInvalidCredentialsException ->
                            ServiceLocator.getString(R.string.auth_error_invalid_email)
                        is com.google.firebase.FirebaseNetworkException ->
                            ServiceLocator.getString(R.string.auth_network_error)
                        else -> err?.localizedMessage ?: ServiceLocator.getString(R.string.auth_reset_email_failed)
                    }
                    continuation.resume(Resource.Error(message))
                }
            }
        }
    }

    suspend fun checkEmailConfirmed(email: String): Resource<Boolean> = withContext(Dispatchers.IO) {
        val user = auth.currentUser
        if (user != null) {
            suspendCancellableCoroutine { continuation ->
                user.reload().addOnCompleteListener {
                    continuation.resume(Resource.Success(user.isEmailVerified))
                }
            }
        } else {
            Resource.Success(true)
        }
    }

    suspend fun resendVerificationEmail(email: String): Resource<Unit> = withContext(Dispatchers.IO) {
        val user = auth.currentUser
        if (user != null) {
            suspendCancellableCoroutine<Resource<Unit>> { continuation ->
                user.sendEmailVerification().addOnCompleteListener { task ->
                    if (task.isSuccessful) continuation.resume(Resource.Success(Unit))
                    else continuation.resume(Resource.Error(task.exception?.message ?: ServiceLocator.getString(R.string.auth_resend_failed)))
                }
            }
        } else {
            Resource.Success(Unit)
        }
    }

    suspend fun verifyCredentials(identifier: String, password: String): Resource<Boolean> = withContext(Dispatchers.IO) {
        if (password.isBlank()) {
            return@withContext Resource.Error(ServiceLocator.getString(R.string.applock_enter_password))
        }

        val activeUser = try {
            auth.currentUser
        } catch (_: Exception) {
            null
        }
        val trimmed = identifier.trim()
        val cachedEmail = sessionManager.secureStorage.getCachedEmail()?.trim()
        val cachedIdentifier = sessionManager.secureStorage.getCachedIdentifier()?.trim()
        val cachedUsername = sessionManager.secureStorage.getCachedUsername()?.trim()
        val cachedPassword = sessionManager.secureStorage.getCachedPassword()
        val sessionEmail = sessionManager.getUserEmail()?.trim()

        val resolvedEmail: String? = when {
            isValidEmailFormat(trimmed) -> trimmed
            trimmed.isNotBlank() -> {
                val cleanInput = if (trimmed.startsWith("@")) trimmed.substring(1).trim() else trimmed
                val lookedUp = kotlinx.coroutines.withTimeoutOrNull(4500L) {
                    resolveEmailFromIdentifier(cleanInput)
                }?.trim()?.takeIf { isValidEmailFormat(it) }
                lookedUp ?: when {
                    !activeUser?.email.isNullOrBlank() &&
                        (cleanInput.equals(cachedIdentifier, ignoreCase = true) ||
                            cleanInput.equals(cachedUsername, ignoreCase = true) ||
                            cleanInput.equals(activeUser?.email, ignoreCase = true)) -> activeUser?.email
                    !sessionEmail.isNullOrBlank() &&
                        (cleanInput.equals(cachedIdentifier, ignoreCase = true) ||
                            cleanInput.equals(cachedUsername, ignoreCase = true) ||
                            cleanInput.equals(sessionEmail, ignoreCase = true)) -> sessionEmail
                    !cachedEmail.isNullOrBlank() &&
                        (cleanInput.equals(cachedIdentifier, ignoreCase = true) ||
                            cleanInput.equals(cachedUsername, ignoreCase = true)) -> cachedEmail
                    else -> null
                }
            }
            else -> activeUser?.email?.takeIf { isValidEmailFormat(it) }
                ?: sessionEmail?.takeIf { isValidEmailFormat(it) }
                ?: cachedEmail?.takeIf { isValidEmailFormat(it) }
        }

        val matchesOfflineCache = !cachedPassword.isNullOrEmpty() &&
            cachedPassword == password &&
            (trimmed.isBlank() ||
                trimmed.equals(cachedEmail, ignoreCase = true) ||
                trimmed.equals(cachedIdentifier, ignoreCase = true) ||
                trimmed.equals(cachedUsername, ignoreCase = true) ||
                trimmed.equals(sessionEmail, ignoreCase = true) ||
                (!resolvedEmail.isNullOrBlank() &&
                    (resolvedEmail.equals(cachedEmail, ignoreCase = true) ||
                        resolvedEmail.equals(sessionEmail, ignoreCase = true))))

        if (!ServiceLocator.networkMonitor.status.value.isConnected && matchesOfflineCache) {
            return@withContext Resource.Success(true)
        }

        if (activeUser != null) {
            val providers = try {
                activeUser.providerData.map { it.providerId }
            } catch (_: Exception) {
                emptyList()
            }
            val hasPasswordProvider = providers.isEmpty() || providers.contains(EmailAuthProvider.PROVIDER_ID)
            if (!hasPasswordProvider && cachedPassword.isNullOrEmpty()) {
                return@withContext Resource.Error(ServiceLocator.getString(R.string.applock_google_only_reset_hint))
            }

            val emailToVerify = resolvedEmail ?: activeUser.email?.trim()
            if (!emailToVerify.isNullOrBlank() && isValidEmailFormat(emailToVerify)) {
                val reauthErr = try {
                    reauthenticateSuspend(activeUser, EmailAuthProvider.getCredential(emailToVerify, password))
                } catch (e: Exception) {
                    e
                }
                if (reauthErr == null) {
                    return@withContext Resource.Success(true)
                }
                if (reauthErr is FirebaseAuthInvalidCredentialsException) {
                    return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_incorrect_credentials))
                }
                val isNetworkFailure = reauthErr is com.google.firebase.FirebaseNetworkException ||
                    !ServiceLocator.networkMonitor.status.value.isConnected ||
                    reauthErr.localizedMessage?.contains("network", ignoreCase = true) == true
                if (isNetworkFailure && matchesOfflineCache) {
                    return@withContext Resource.Success(true)
                }
                // Fall through to signIn only if reauth used a stale/mismatched email vs trimmed identifier
                if (trimmed.isNotBlank() && !trimmed.equals(emailToVerify, ignoreCase = true)) {
                    // Try standard signIn below
                } else {
                    return@withContext Resource.Error(mapSignInException(reauthErr))
                }
            }
        }

        val fallbackIdentifier = when {
            !resolvedEmail.isNullOrBlank() -> resolvedEmail
            trimmed.isNotBlank() -> trimmed
            else -> sessionEmail ?: cachedEmail ?: cachedIdentifier.orEmpty()
        }
        if (fallbackIdentifier.isBlank()) {
            return@withContext if (matchesOfflineCache) {
                Resource.Success(true)
            } else {
                Resource.Error(ServiceLocator.getString(R.string.applock_enter_email_or_username))
            }
        }

        when (val res = signIn(fallbackIdentifier, password, rememberMe = false)) {
            is Resource.Success -> Resource.Success(true)
            is Resource.Error -> {
                if (matchesOfflineCache && !ServiceLocator.networkMonitor.status.value.isConnected) {
                    Resource.Success(true)
                } else {
                    Resource.Error(res.message, res.cause)
                }
            }
            else -> Resource.Error(ServiceLocator.getString(R.string.auth_verification_failed))
        }
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        val currentUserId = sessionManager.getUserId()
        try {
            // 1. Mark presence offline on remote if possible
            if (!currentUserId.isNullOrBlank()) {
                try {
                    userRepository.updateOnlineStatus("offline")
                } catch (e: Exception) {
                    Log.w(tag, "Failed to update offline status on logout: ${e.message}")
                }
            }

            // 2. Stop keep alive background service & cancel outbox/sync jobs
            try {
                com.msi.openchat.service.call.OpenChatKeepAliveService.stop(sessionManager.context)
                com.msi.openchat.core.backend.BackendManager.cancelAllSync()
                androidx.work.WorkManager.getInstance(sessionManager.context).cancelAllWork()
            } catch (_: Exception) {}

            // 3. Clear Firebase Auth & Credential Manager sessions
            try {
                GoogleSignInHelper.clearCredentialState(sessionManager.context)
            } catch (_: Exception) {}
            try {
                auth.signOut()
            } catch (e: Exception) {
                Log.w(tag, "Firebase signOut error: ${e.message}")
            }

            // 4. Delete that user's temp/media cache files
            if (!currentUserId.isNullOrBlank()) {
                try {
                    com.msi.openchat.data.local.OfflineMediaManager.deleteUserMedia(sessionManager.context, currentUserId)
                } catch (_: Exception) {}
            }

            // 5. Clear session, tokens, cached login email & password, remember-me flags from SharedPreferences & SecureStorage
            sessionManager.clearSession()

            // 6. Reset Room database and ServiceLocator user state, clear memory cache & Coil image cache
            com.msi.openchat.core.di.ServiceLocator.onUserLoggedOut()

        } catch (e: Exception) {
            Log.e(tag, "Logout error: ${e.message}", e)
        } finally {
            // 7. Always drive immediate navigation by setting AuthState.LoggedOut
            authManager.setLoggedOut()
        }
    }

    suspend fun signOut() = logout()

    suspend fun deleteCurrentAccount(password: String? = null): DeleteAccountResult = withContext(Dispatchers.IO) {
        try {
            var fbUser = auth.currentUser
            val emailForReauth = fbUser?.email ?: sessionManager.getUserEmail()
            val uid = fbUser?.uid ?: sessionManager.getUserId()

            if (uid.isNullOrBlank()) {
                return@withContext DeleteAccountResult.Error(ServiceLocator.getString(R.string.common_not_authenticated))
            }

            if (fbUser == null) {
                if (password.isNullOrBlank() || emailForReauth.isNullOrBlank()) {
                    return@withContext DeleteAccountResult.RequiresReauthentication
                }
                when (val signInRes = signIn(emailForReauth, password, rememberMe = false)) {
                    is Resource.Success -> {
                        fbUser = auth.currentUser
                        if (fbUser == null) {
                            return@withContext DeleteAccountResult.Error(
                                ServiceLocator.getString(R.string.profile_delete_account_failed)
                            )
                        }
                    }
                    is Resource.Error -> {
                        return@withContext DeleteAccountResult.Error(signInRes.message)
                    }
                    else -> {
                        return@withContext DeleteAccountResult.Error(
                            ServiceLocator.getString(R.string.profile_delete_account_failed)
                        )
                    }
                }
            }

            val activeUser = fbUser!!

            // Verify recent authentication BEFORE modifying RTDB so aborted/failed reauth leaves account intact
            val explicitPassword = password?.takeIf { it.isNotBlank() }
            if (explicitPassword != null) {
                if (emailForReauth.isNullOrBlank()) {
                    return@withContext DeleteAccountResult.Error(ServiceLocator.getString(R.string.profile_delete_account_failed))
                }
                val reauthErr = reauthenticateSuspend(
                    activeUser,
                    EmailAuthProvider.getCredential(emailForReauth, explicitPassword)
                )
                if (reauthErr != null) {
                    val msg = if (reauthErr is FirebaseAuthInvalidCredentialsException) {
                        ServiceLocator.getString(R.string.auth_incorrect_credentials)
                    } else {
                        reauthErr.localizedMessage ?: ServiceLocator.getString(R.string.profile_delete_account_failed)
                    }
                    return@withContext DeleteAccountResult.Error(msg)
                }
            } else {
                val cachedPass = sessionManager.secureStorage.getCachedPassword()?.takeIf { it.isNotBlank() }
                if (cachedPass != null && !emailForReauth.isNullOrBlank()) {
                    val reauthErr = reauthenticateSuspend(
                        activeUser,
                        EmailAuthProvider.getCredential(emailForReauth, cachedPass)
                    )
                    if (reauthErr != null) {
                        return@withContext DeleteAccountResult.RequiresReauthentication
                    }
                } else {
                    val lastSignInMs = activeUser.metadata?.lastSignInTimestamp ?: 0L
                    val sessionAgeMs = System.currentTimeMillis() - lastSignInMs
                    val usesPasswordProvider = activeUser.providerData.any { it.providerId == "password" }
                    if (usesPasswordProvider && (lastSignInMs == 0L || sessionAgeMs > 4 * 60 * 1000L)) {
                        return@withContext DeleteAccountResult.RequiresReauthentication
                    }
                }
            }

            withContext(NonCancellable) {
                // 1. Stop services & presence updates first
                try {
                    com.msi.openchat.service.call.OpenChatKeepAliveService.stop(sessionManager.context)
                    com.msi.openchat.core.backend.BackendManager.cancelAllSync()
                    androidx.work.WorkManager.getInstance(sessionManager.context).cancelAllWork()
                } catch (_: Exception) {}

                // 2. Wipe user-owned Firebase RTDB nodes while auth.uid is still valid
                val userSnap = getSingleSnapshotAwait(FirebaseManager.usersRef.child(uid))
                val username = userSnap?.child("username")?.value?.toString()?.trim()?.removePrefix("@")
                val phone = userSnap?.child("phone_number")?.value?.toString()?.trim()
                val cleanPhone = phone?.replace(Regex("[^0-9+]"), "")?.replace("+", "p_")
                val phoneDigits = phone?.replace(Regex("[^0-9]"), "").orEmpty()
                val phoneLookupKeys = LinkedHashSet<String>().apply {
                    if (!cleanPhone.isNullOrBlank() && isSafeRtdbKey("phone_$cleanPhone")) {
                        add("phone_$cleanPhone")
                    }
                    if (phoneDigits.length >= 6 && isSafeRtdbKey(phoneDigits)) {
                        add("phone_$phoneDigits")
                        add("phone_p_$phoneDigits")
                        if (phoneDigits.length >= 10) {
                            add("phone_tail_${phoneDigits.takeLast(10)}")
                        }
                    }
                }
                val usernameLookupKeys = LinkedHashSet<String>().apply {
                    if (!username.isNullOrBlank()) {
                        val lower = username.lowercase()
                        val escaped = escapeLookupSegment(lower)
                        if (isSafeRtdbKey("uname_$escaped")) add("uname_$escaped")
                        if (isSafeRtdbKey("uname_$lower")) add("uname_$lower")
                    }
                }

                val updates = HashMap<String, Any?>()
                updates["/users/$uid"] = null
                if (!username.isNullOrBlank() && isSafeRtdbKey(username.lowercase())) {
                    updates["/usernames/${username.lowercase()}"] = null
                }
                usernameLookupKeys.forEach { key ->
                    updates["/login_lookup/$key"] = null
                }
                if (!cleanPhone.isNullOrBlank() && isSafeRtdbKey(cleanPhone)) {
                    updates["/phone_numbers/$cleanPhone"] = null
                }
                phoneLookupKeys.forEach { key ->
                    updates["/login_lookup/$key"] = null
                }
                updates["/friends/$uid"] = null
                updates["/friend_requests/$uid"] = null
                updates["/conversations/$uid"] = null
                updates["/user_chat_states/$uid"] = null
                updates["/notifications/$uid"] = null
                updates["/media_metadata/$uid"] = null

                val multiDeleteOk = updateChildrenAwait(FirebaseManager.database.reference, updates)
                if (!multiDeleteOk) {
                    // Fallback per-node deletion in case strict rules disallow root multi-path updates
                    removeValueAwait(FirebaseManager.usersRef.child(uid))
                    if (!username.isNullOrBlank() && isSafeRtdbKey(username.lowercase())) {
                        removeValueAwait(FirebaseManager.usernamesRef.child(username.lowercase()))
                    }
                    usernameLookupKeys.forEach { key ->
                        removeValueAwait(FirebaseManager.getLoginLookupRef().child(key))
                    }
                    if (!cleanPhone.isNullOrBlank() && isSafeRtdbKey(cleanPhone)) {
                        removeValueAwait(FirebaseManager.phoneNumbersRef.child(cleanPhone))
                    }
                    phoneLookupKeys.forEach { key ->
                        removeValueAwait(FirebaseManager.getLoginLookupRef().child(key))
                    }
                    removeValueAwait(FirebaseManager.friendsRef.child(uid))
                    removeValueAwait(FirebaseManager.friendRequestsRef.child(uid))
                    removeValueAwait(FirebaseManager.conversationsRef.child(uid))
                    removeValueAwait(FirebaseManager.userChatStatesRef.child(uid))
                    removeValueAwait(FirebaseManager.database.getReference("notifications").child(uid))
                    removeValueAwait(FirebaseManager.mediaMetadataRef.child(uid))
                }

                // 3. Delete Firebase Auth account
                val deleteException = deleteFirebaseUserAwait(activeUser)
                if (deleteException != null) {
                    if (deleteException is FirebaseAuthRecentLoginRequiredException) {
                        return@withContext DeleteAccountResult.RequiresReauthentication
                    }
                    return@withContext DeleteAccountResult.Error(
                        deleteException.localizedMessage ?: ServiceLocator.getString(R.string.profile_delete_account_failed)
                    )
                }

                // 4. Wipe local media, session, secure credentials, JSON store, and route to Auth
                try {
                    com.msi.openchat.data.local.OfflineMediaManager.deleteUserMedia(sessionManager.context, uid)
                } catch (_: Exception) {}
                sessionManager.clearSession()
                ServiceLocator.onUserLoggedOut()
                authManager.setLoggedOut()

                DeleteAccountResult.Success
            }
        } catch (e: Exception) {
            Log.e(tag, "deleteCurrentAccount error: ${e.message}", e)
            DeleteAccountResult.Error(e.message ?: ServiceLocator.getString(R.string.profile_delete_account_failed))
        }
    }

    private suspend fun reauthenticateSuspend(user: FirebaseUser, credential: AuthCredential): Exception? =
        suspendCancellableCoroutine { cont ->
            user.reauthenticate(credential).addOnCompleteListener { task ->
                if (cont.isActive) {
                    cont.resume(if (task.isSuccessful) null else (task.exception ?: Exception("Reauthentication failed")))
                }
            }
        }

    private suspend fun deleteFirebaseUserAwait(user: FirebaseUser): Exception? =
        suspendCancellableCoroutine { cont ->
            user.delete().addOnCompleteListener { task ->
                if (cont.isActive) {
                    cont.resume(if (task.isSuccessful) null else (task.exception ?: Exception("Account deletion failed")))
                }
            }
        }

    private suspend fun getSingleSnapshotAwait(ref: DatabaseReference): DataSnapshot? =
        suspendCancellableCoroutine { cont ->
            ref.addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (cont.isActive) cont.resume(snapshot)
                }
                override fun onCancelled(error: DatabaseError) {
                    if (cont.isActive) cont.resume(null)
                }
            })
        }

    private suspend fun updateChildrenAwait(ref: DatabaseReference, updates: Map<String, Any?>): Boolean =
        suspendCancellableCoroutine { cont ->
            ref.updateChildren(updates) { error, _ ->
                if (cont.isActive) cont.resume(error == null)
            }
        }

    private suspend fun removeValueAwait(ref: DatabaseReference): Boolean =
        suspendCancellableCoroutine { cont ->
            ref.removeValue { error, _ ->
                if (cont.isActive) cont.resume(error == null)
            }
        }

    fun updateAppPin(pin: String): Resource<Unit> {
        sessionManager.secureStorage.setAppPin(pin)
        sessionManager.secureStorage.setAppLockEnabled(true)
        return Resource.Success(Unit)
    }

    fun updateBiometricEnabled(enabled: Boolean): Resource<Unit> {
        sessionManager.secureStorage.setBiometricEnabled(enabled)
        return Resource.Success(Unit)
    }

    fun disableAppLock(): Resource<Unit> {
        sessionManager.secureStorage.setAppLockEnabled(false)
        sessionManager.secureStorage.setBiometricEnabled(false)
        return Resource.Success(Unit)
    }

    fun syncAppLockFromRemote(userId: String) {
        // App lock settings are securely device-bound in SecureStorageManager
    }

    companion object {
        const val EMAIL_VERIFY_REDIRECT_URL = "https://msi-dev-2705a.firebaseapp.com/auth/verify"
        const val EMAIL_VERIFY_ALT_REDIRECT_URL = "https://msi-dev-2705a.web.app/auth/verify"
        const val EMAIL_VERIFY_APP_LINK = "openchat://auth/verify"
        private val EMAIL_REGEX = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
        private const val AUTH_TIMEOUT_MS = 15_000L
        private const val RTDB_TIMEOUT_MS = 6_000L
    }
}
