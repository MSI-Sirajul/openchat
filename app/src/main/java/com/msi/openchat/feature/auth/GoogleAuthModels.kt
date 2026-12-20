package com.msi.openchat.feature.auth

import com.msi.openchat.data.model.AuthSession
import com.msi.openchat.data.model.Profile

enum class GoogleAuthStep {
    NONE,
    SET_PASSWORD_NEW_USER,
    VERIFY_PASSWORD_NEW_DEVICE
}

data class PendingGoogleAuth(
    val uid: String,
    val email: String,
    val displayName: String,
    val username: String,
    val photoUrl: String? = null,
    val deviceId: String,
    val isNewUser: Boolean = true,
    val existingProfile: Profile? = null
)

sealed class GoogleSignInOutcome {
    data class SignedIn(val session: AuthSession) : GoogleSignInOutcome()
    data class NeedsPasswordSetup(val pending: PendingGoogleAuth) : GoogleSignInOutcome()
    data class NeedsDevicePassword(val pending: PendingGoogleAuth) : GoogleSignInOutcome()
    data class Error(val message: String) : GoogleSignInOutcome()
}
