package com.msi.openchat.feature.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

sealed class GoogleCredentialResult {
    data class Success(
        val idToken: String,
        val email: String = "",
        val displayName: String = "",
        val photoUrl: String? = null
    ) : GoogleCredentialResult()

    data object Cancelled : GoogleCredentialResult()
    data class Error(val message: String) : GoogleCredentialResult()
}

/**
 * GoogleSignInHelper
 * Uses Jetpack Credential Manager with the Firebase Web Client ID
 * generated from app/google-services.json (R.string.default_web_client_id).
 */
object GoogleSignInHelper {

    private const val TAG = "GoogleSignInHelper"
    private const val CREDENTIAL_PICKER_TIMEOUT_MS = 60_000L

    tailrec fun Context?.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    suspend fun requestGoogleIdToken(context: Context): GoogleCredentialResult {
        val activity = context.findActivity()
            ?: return GoogleCredentialResult.Error(context.getString(R.string.auth_google_signin_failed))

        val webClientId = runCatching {
            context.getString(R.string.default_web_client_id)
        }.getOrNull()?.trim().orEmpty()

        if (webClientId.isBlank()) {
            return GoogleCredentialResult.Error(context.getString(R.string.auth_google_config_missing))
        }

        return try {
            val googleOption = GetSignInWithGoogleOption.Builder(webClientId)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleOption)
                .build()

            val credentialManager = CredentialManager.create(activity)
            val result = withTimeoutOrNull(CREDENTIAL_PICKER_TIMEOUT_MS) {
                credentialManager.getCredential(
                    request = request,
                    context = activity
                )
            } ?: return GoogleCredentialResult.Error(context.getString(R.string.auth_google_timeout))

            val credential = result.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                val idToken = googleIdTokenCredential.idToken.trim()
                val email = googleIdTokenCredential.id.trim()
                val displayName = googleIdTokenCredential.displayName?.trim().orEmpty()
                val photoUrl = googleIdTokenCredential.profilePictureUri?.toString()?.takeIf { it.isNotBlank() }
                if (idToken.isNotBlank()) {
                    GoogleCredentialResult.Success(
                        idToken = idToken,
                        email = email,
                        displayName = displayName,
                        photoUrl = photoUrl
                    )
                } else {
                    GoogleCredentialResult.Error(context.getString(R.string.auth_google_signin_failed))
                }
            } else {
                GoogleCredentialResult.Error(context.getString(R.string.auth_google_signin_failed))
            }
        } catch (_: GetCredentialCancellationException) {
            GoogleCredentialResult.Cancelled
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: NoCredentialException) {
            Log.w(TAG, "No Google credential available: ${e.message}")
            GoogleCredentialResult.Error(
                e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.auth_google_no_account_available)
            )
        } catch (e: GetCredentialException) {
            Log.w(TAG, "CredentialManager error (${e.type}): ${e.message}")
            val detail = e.localizedMessage?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.auth_google_signin_failed)
            GoogleCredentialResult.Error(detail)
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected Google credential error: ${e.message}", e)
            GoogleCredentialResult.Error(
                e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.auth_google_signin_failed)
            )
        }
    }

    suspend fun clearCredentialState(context: Context) {
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return
        try {
            val credentialManager = CredentialManager.create(context.applicationContext)
            withTimeoutOrNull(1500L) {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
    }
}
