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
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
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
 * from R.string.default_web_client_id.
 *
 * Uses GetSignInWithGoogleOption as the primary account-chooser flow, with an automatic
 * GetGoogleIdOption fallback on devices where the button flow is unsupported or unconfigured.
 */
object GoogleSignInHelper {

    private const val TAG = "GoogleSignInHelper"
    private const val CREDENTIAL_PICKER_TIMEOUT_MS = 60_000L

    tailrec fun Context?.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    suspend fun requestGoogleIdToken(
        context: Context,
        isSignUp: Boolean = false
    ): GoogleCredentialResult {
        val activity = context.findActivity()
            ?: return GoogleCredentialResult.Error(context.getString(R.string.auth_google_signin_failed))

        val webClientId = runCatching {
            context.getString(R.string.default_web_client_id)
        }.getOrNull()?.trim().orEmpty()

        if (webClientId.isBlank()) {
            return GoogleCredentialResult.Error(context.getString(R.string.auth_google_config_missing))
        }

        val credentialManager = CredentialManager.create(activity)

        // Primary: explicit Google Sign-In sheet (always allows picking/adding any Google account).
        val primaryRequest = GetCredentialRequest.Builder()
            .addCredentialOption(GetSignInWithGoogleOption.Builder(webClientId).build())
            .build()

        val primaryResult = executeCredentialRequest(
            activity = activity,
            credentialManager = credentialManager,
            request = primaryRequest,
            context = context
        )
        if (primaryResult !is CredentialAttempt.FallbackNeeded) {
            return (primaryResult as CredentialAttempt.Completed).result
        }

        // Fallback: standard Google ID option with authorized-account filter disabled
        // so both new sign-ups and existing users can pick any Google account on the device.
        Log.w(TAG, "Falling back to GetGoogleIdOption (isSignUp=$isSignUp): ${primaryResult.reason}")
        val fallbackOption = GetGoogleIdOption.Builder()
            .setServerClientId(webClientId)
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(false)
            .build()

        val fallbackRequest = GetCredentialRequest.Builder()
            .addCredentialOption(fallbackOption)
            .build()

        return when (
            val fallbackResult = executeCredentialRequest(
                activity = activity,
                credentialManager = credentialManager,
                request = fallbackRequest,
                context = context
            )
        ) {
            is CredentialAttempt.Completed -> fallbackResult.result
            is CredentialAttempt.FallbackNeeded -> GoogleCredentialResult.Error(
                context.getString(R.string.auth_google_no_account_available)
            )
        }
    }

    private sealed class CredentialAttempt {
        data class Completed(val result: GoogleCredentialResult) : CredentialAttempt()
        data class FallbackNeeded(val reason: String) : CredentialAttempt()
    }

    private suspend fun executeCredentialRequest(
        activity: Activity,
        credentialManager: CredentialManager,
        request: GetCredentialRequest,
        context: Context
    ): CredentialAttempt {
        return try {
            val result = withTimeoutOrNull(CREDENTIAL_PICKER_TIMEOUT_MS) {
                credentialManager.getCredential(
                    request = request,
                    context = activity
                )
            } ?: return CredentialAttempt.Completed(
                GoogleCredentialResult.Error(context.getString(R.string.auth_google_timeout))
            )

            CredentialAttempt.Completed(parseGoogleCredential(result.credential, context))
        } catch (_: GetCredentialCancellationException) {
            CredentialAttempt.Completed(GoogleCredentialResult.Cancelled)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: GetCredentialUnsupportedException) {
            CredentialAttempt.FallbackNeeded(e.type)
        } catch (e: GetCredentialProviderConfigurationException) {
            CredentialAttempt.FallbackNeeded(e.type)
        } catch (e: GetCredentialInterruptedException) {
            Log.w(TAG, "Google credential request interrupted: ${e.message}")
            CredentialAttempt.Completed(
                GoogleCredentialResult.Error(context.getString(R.string.auth_google_interrupted))
            )
        } catch (e: NoCredentialException) {
            Log.w(TAG, "No Google credential available: ${e.message}")
            CredentialAttempt.Completed(
                GoogleCredentialResult.Error(
                    context.getString(R.string.auth_google_no_account_available)
                )
            )
        } catch (e: GetCredentialException) {
            Log.w(TAG, "CredentialManager error (${e.type}): ${e.message}")
            val detail = e.localizedMessage?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.auth_google_signin_failed)
            CredentialAttempt.Completed(GoogleCredentialResult.Error(detail))
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected Google credential error: ${e.message}", e)
            CredentialAttempt.Completed(
                GoogleCredentialResult.Error(
                    e.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: context.getString(R.string.auth_google_signin_failed)
                )
            )
        }
    }

    private fun parseGoogleCredential(
        credential: androidx.credentials.Credential,
        context: Context
    ): GoogleCredentialResult {
        if (credential !is CustomCredential ||
            credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            return GoogleCredentialResult.Error(context.getString(R.string.auth_google_signin_failed))
        }
        val googleIdTokenCredential = try {
            GoogleIdTokenCredential.createFrom(credential.data)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse GoogleIdTokenCredential: ${e.message}", e)
            return GoogleCredentialResult.Error(context.getString(R.string.auth_google_signin_failed))
        }
        val idToken = googleIdTokenCredential.idToken.trim()
        if (idToken.isBlank()) {
            return GoogleCredentialResult.Error(context.getString(R.string.auth_google_signin_failed))
        }
        return GoogleCredentialResult.Success(
            idToken = idToken,
            email = googleIdTokenCredential.id.trim(),
            displayName = googleIdTokenCredential.displayName?.trim().orEmpty(),
            photoUrl = googleIdTokenCredential.profilePictureUri?.toString()?.takeIf { it.isNotBlank() }
        )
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
