package com.msi.openchat.data.repository

import android.util.Log
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ValueEventListener
import com.example.R
import com.msi.openchat.core.common.Resource
import com.msi.openchat.core.di.ServiceLocator
import com.msi.openchat.core.security.FirebaseAuthManager
import com.msi.openchat.core.security.SessionManager
import com.msi.openchat.data.model.AuthSession
import com.msi.openchat.data.model.AuthUser
import com.msi.openchat.data.model.Profile
import com.msi.openchat.data.remote.firebase.FirebaseManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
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
    private val auth: FirebaseAuth get() = FirebaseManager.auth

    val authState: StateFlow<com.msi.openchat.core.security.AuthState> get() = authManager.authState

    fun isUserLoggedIn(): Boolean {
        return auth.currentUser != null || sessionManager.isAuthenticated()
    }

    suspend fun signUp(
        email: String,
        password: String,
        username: String,
        displayName: String,
        phoneNumber: String? = null
    ): Resource<AuthUser> = withContext(Dispatchers.IO) {
        try {
            val authResult = suspendCancellableCoroutine { continuation ->
                auth.createUserWithEmailAndPassword(email.trim(), password)
                    .addOnCompleteListener { task ->
                        if (task.isSuccessful) {
                            continuation.resume(task.result?.user)
                        } else {
                            continuation.resume(null)
                        }
                    }
            }

            val user = authResult ?: return@withContext Resource.Error(ServiceLocator.getString(R.string.auth_signup_failed_detail))
            val userId = user.uid

            val cleanUsername = username.trim()
            val dName = displayName.trim().ifBlank { cleanUsername }

            val profile = Profile(
                id = userId,
                username = cleanUsername,
                displayName = dName,
                name = dName,
                email = email.trim(),
                phoneNumber = phoneNumber?.trim(),
                statusMessage = "Available",
                onlineStatus = "online"
            )

            // Execute database profile creation and credential storage in NonCancellable
            // to ensure completion even if ViewModel coroutine scope is cancelled on navigation
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                userRepository.saveProfileToFirebase(profile)

                sessionManager.saveSession(
                    accessToken = userId,
                    refreshToken = null,
                    userId = userId,
                    email = email.trim()
                )

                com.msi.openchat.core.di.ServiceLocator.onUserLoggedIn(userId)

                sessionManager.saveFullCredentials(
                    identifier = cleanUsername,
                    password = password,
                    email = email.trim(),
                    userId = userId,
                    username = cleanUsername
                )
            }

            Resource.Success(AuthUser(id = userId, email = email.trim()))
        } catch (ce: kotlinx.coroutines.CancellationException) {
            // Rethrow cancellation so standard coroutine cancellation semantics are respected
            throw ce
        } catch (e: Exception) {
            Log.e(tag, "Sign up error: ${e.message}", e)
            Resource.Error(e.message ?: ServiceLocator.getString(R.string.auth_signup_failed), e)
        }
    }

    suspend fun signIn(
        identifier: String,
        password: String,
        rememberMe: Boolean = true
    ): Resource<AuthSession> = withContext(Dispatchers.IO) {
        val trimmed = identifier.trim()
        try {
            val cleanInput = if (trimmed.startsWith("@")) trimmed.substring(1).trim() else trimmed
            val isEmail = cleanInput.contains("@") &&
                    cleanInput.substringBefore("@").isNotBlank() &&
                    cleanInput.substringAfter("@").contains(".")

            val emailToUse = if (isEmail) {
                cleanInput
            } else {
                val resolved = kotlinx.coroutines.withTimeoutOrNull(5000L) {
                    resolveEmailFromIdentifier(cleanInput)
                }
                if (resolved.isNullOrBlank() || !resolved.contains("@")) {
                    // Check if offline cached credentials match
                    val cachedIdentifier = sessionManager.secureStorage.getCachedIdentifier()
                    val cachedPass = sessionManager.secureStorage.getCachedPassword()
                    val cachedUid = sessionManager.secureStorage.getCachedUserId()
                    if (!cachedUid.isNullOrBlank() &&
                        (cachedIdentifier.equals(cleanInput, ignoreCase = true) ||
                         cachedIdentifier.equals(trimmed, ignoreCase = true)) &&
                        cachedPass == password
                    ) {
                        sessionManager.markSessionValid()
                        com.msi.openchat.core.di.ServiceLocator.onUserLoggedIn(cachedUid)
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
                // Check if offline cached credentials match
                val cachedIdentifier = sessionManager.secureStorage.getCachedIdentifier()
                val cachedPass = sessionManager.secureStorage.getCachedPassword()
                val cachedUid = sessionManager.secureStorage.getCachedUserId()
                if (!cachedUid.isNullOrBlank() &&
                    (cachedIdentifier.equals(trimmed, ignoreCase = true) ||
                     cachedIdentifier.equals(emailToUse, ignoreCase = true) ||
                     sessionManager.getUserEmail().equals(emailToUse, ignoreCase = true)) &&
                    cachedPass == password
                ) {
                    sessionManager.markSessionValid()
                    com.msi.openchat.core.di.ServiceLocator.onUserLoggedIn(cachedUid)
                    return@withContext Resource.Success(
                        AuthSession(
                            accessToken = cachedUid,
                            user = AuthUser(id = cachedUid, email = sessionManager.getUserEmail())
                        )
                    )
                }

                val friendlyMessage = when (taskException) {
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
                        if (msg.contains("credential is incorrect", ignoreCase = true) ||
                            msg.contains("malformed", ignoreCase = true) ||
                            msg.contains("expired", ignoreCase = true)
                        ) {
                            ServiceLocator.getString(R.string.auth_incorrect_credentials)
                        } else if (msg.isNotBlank()) {
                            msg
                        } else {
                            ServiceLocator.getString(R.string.auth_invalid_login_credentials)
                        }
                    }
                }
                return@withContext Resource.Error(friendlyMessage)
            }

            val userId = user.uid
            val userEmail = user.email ?: emailToUse

            sessionManager.saveSession(
                accessToken = userId,
                refreshToken = null,
                userId = userId,
                email = userEmail
            )

            com.msi.openchat.core.di.ServiceLocator.onUserLoggedIn(userId)

            if (rememberMe) {
                sessionManager.saveFullCredentials(
                    identifier = trimmed,
                    password = password,
                    email = userEmail,
                    userId = userId,
                    username = trimmed
                )
            }

            // Ensure profile exists in Realtime Database
            userRepository.getUserProfile(userId)

            Resource.Success(
                AuthSession(
                    accessToken = userId,
                    user = AuthUser(id = userId, email = userEmail)
                )
            )
        } catch (e: Exception) {
            Log.e(tag, "Sign in error: ${e.message}", e)
            Resource.Error(e.message ?: ServiceLocator.getString(R.string.auth_signin_failed), e)
        }
    }

    suspend fun signInWithGoogle(idToken: String): Resource<AuthSession> = withContext(Dispatchers.IO) {
        try {
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            signInWithCredentialInternal(credential)
        } catch (e: Exception) {
            Log.e(tag, "Google sign in error: ${e.message}", e)
            Resource.Error(e.message ?: ServiceLocator.getString(R.string.auth_google_signin_failed), e)
        }
    }

    suspend fun signInWithPhoneCredential(credential: PhoneAuthCredential): Resource<AuthSession> = withContext(Dispatchers.IO) {
        try {
            signInWithCredentialInternal(credential)
        } catch (e: Exception) {
            Log.e(tag, "Phone sign in error: ${e.message}", e)
            Resource.Error(e.message ?: ServiceLocator.getString(R.string.auth_phone_verification_failed), e)
        }
    }

    private suspend fun signInWithCredentialInternal(credential: AuthCredential): Resource<AuthSession> {
        val user = suspendCancellableCoroutine<FirebaseUser?> { continuation ->
            auth.signInWithCredential(credential)
                .addOnCompleteListener { task ->
                    if (task.isSuccessful) continuation.resume(task.result?.user)
                    else continuation.resume(null)
                }
        } ?: return Resource.Error(ServiceLocator.getString(R.string.auth_failed))

        val userId = user.uid
        val userEmail = user.email
        val userName = user.displayName ?: userEmail?.substringBefore("@") ?: ServiceLocator.getString(R.string.common_user)

        sessionManager.saveSession(
            accessToken = userId,
            refreshToken = null,
            userId = userId,
            email = userEmail
        )

        com.msi.openchat.core.di.ServiceLocator.onUserLoggedIn(userId)

        val profile = Profile(
            id = userId,
            username = userEmail?.substringBefore("@") ?: "user_${userId.take(6)}",
            displayName = userName,
            name = userName,
            email = userEmail,
            phoneNumber = user.phoneNumber,
            onlineStatus = "online"
        )
        userRepository.saveProfileToFirebase(profile)

        return Resource.Success(
            AuthSession(
                accessToken = userId,
                user = AuthUser(id = userId, email = userEmail)
            )
        )
    }

    private suspend fun resolveEmailFromIdentifier(identifier: String): String? = withContext(Dispatchers.IO) {
        val trimmed = identifier.trim()
        val cleanUsername = trimmed.lowercase()

        // 1. Check usernames index (/usernames/{username})
        val fromUsername = suspendCancellableCoroutine<String?> { cont ->
            FirebaseManager.usernamesRef.child(cleanUsername).addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val resolvedUid = snapshot.getValue(String::class.java)
                    if (!resolvedUid.isNullOrBlank()) {
                        FirebaseManager.usersRef.child(resolvedUid).child("email")
                            .addListenerForSingleValueEvent(object : ValueEventListener {
                                override fun onDataChange(emailSnap: DataSnapshot) {
                                    if (cont.isActive) cont.resume(emailSnap.getValue(String::class.java))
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
        if (!fromUsername.isNullOrBlank()) return@withContext fromUsername

        // 2. Check phone_numbers index (/phone_numbers/{phone})
        val cleanPhone = trimmed.replace(Regex("[^0-9+]"), "").replace("+", "p_")
        if (cleanPhone.isNotBlank()) {
            val fromPhone = suspendCancellableCoroutine<String?> { cont ->
                FirebaseManager.phoneNumbersRef.child(cleanPhone).addListenerForSingleValueEvent(object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        val resolvedUid = snapshot.getValue(String::class.java)
                        if (!resolvedUid.isNullOrBlank()) {
                            FirebaseManager.usersRef.child(resolvedUid).child("email")
                                .addListenerForSingleValueEvent(object : ValueEventListener {
                                    override fun onDataChange(emailSnap: DataSnapshot) {
                                        if (cont.isActive) cont.resume(emailSnap.getValue(String::class.java))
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
            if (!fromPhone.isNullOrBlank()) return@withContext fromPhone
        }

        // 3. Fallback scan on /users to match phone_number or username
        suspendCancellableCoroutine<String?> { cont ->
            FirebaseManager.usersRef.addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val digitsOnly = trimmed.replace(Regex("[^0-9]"), "")
                    for (child in snapshot.children) {
                        val uName = child.child("username").getValue(String::class.java)
                        val pNum = child.child("phone_number").getValue(String::class.java)
                        val email = child.child("email").getValue(String::class.java)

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
    }

    suspend fun resetPassword(email: String): Resource<Unit> = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            auth.sendPasswordResetEmail(email.trim()).addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    continuation.resume(Resource.Success(Unit))
                } else {
                    continuation.resume(Resource.Error(task.exception?.message ?: ServiceLocator.getString(R.string.auth_reset_email_failed)))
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
        when (val res = signIn(identifier, password, rememberMe = false)) {
            is Resource.Success -> Resource.Success(true)
            is Resource.Error -> Resource.Error(res.message, res.cause)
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

            // 3. Clear Firebase Auth session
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
                val username = userSnap?.child("username")?.value?.toString()?.trim()
                val phone = userSnap?.child("phone_number")?.value?.toString()?.trim()
                val cleanPhone = phone?.replace(Regex("[^0-9+]"), "")?.replace("+", "p_")

                val friendsSnap = getSingleSnapshotAwait(FirebaseManager.friendsRef.child(uid))
                val updates = HashMap<String, Any?>()
                updates["/users/$uid"] = null
                if (!username.isNullOrBlank()) {
                    updates["/usernames/${username.lowercase()}"] = null
                }
                if (!cleanPhone.isNullOrBlank()) {
                    updates["/phone_numbers/$cleanPhone"] = null
                }
                friendsSnap?.children?.forEach { child ->
                    val fid = child.key
                    if (!fid.isNullOrBlank()) {
                        updates["/friends/$fid/$uid"] = null
                    }
                }
                updates["/friends/$uid"] = null
                updates["/friend_requests/$uid"] = null
                updates["/conversations/$uid"] = null
                updates["/user_chat_states/$uid"] = null
                updates["/notifications/$uid"] = null

                val multiDeleteOk = updateChildrenAwait(FirebaseManager.database.reference, updates)
                if (!multiDeleteOk) {
                    // Fallback per-node deletion in case strict rules disallow cross-user /friends/$fid/$uid writes
                    removeValueAwait(FirebaseManager.usersRef.child(uid))
                    if (!username.isNullOrBlank()) {
                        removeValueAwait(FirebaseManager.usernamesRef.child(username.lowercase()))
                    }
                    if (!cleanPhone.isNullOrBlank()) {
                        removeValueAwait(FirebaseManager.phoneNumbersRef.child(cleanPhone))
                    }
                    removeValueAwait(FirebaseManager.friendsRef.child(uid))
                    removeValueAwait(FirebaseManager.friendRequestsRef.child(uid))
                    removeValueAwait(FirebaseManager.conversationsRef.child(uid))
                    removeValueAwait(FirebaseManager.userChatStatesRef.child(uid))
                    removeValueAwait(FirebaseManager.database.getReference("notifications").child(uid))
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
}
