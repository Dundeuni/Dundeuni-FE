package com.dundueni.app.data.auth

import android.util.Log
import androidx.activity.ComponentActivity
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.dundueni.app.BuildConfig
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException

// The provider ID token is exchanged for service tokens, never persisted or logged here.
object GoogleSignIn {
    suspend fun idToken(activity: ComponentActivity): String? {
        check(BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()) { "Google login is not configured" }
        try {
            val option = GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT_ID).build()
            val result = CredentialManager.create(activity).getCredential(
                context = activity,
                request = GetCredentialRequest.Builder().addCredentialOption(option).build(),
            )
            val credential = result.credential
            if (credential !is CustomCredential ||
                credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                throw GoogleAuthenticationException()
            }
            return GoogleIdTokenCredential.createFrom(credential.data).idToken
                .takeIf { it.isNotBlank() } ?: throw GoogleAuthenticationException()
        } catch (_: GetCredentialCancellationException) {
            return null
        } catch (error: GetCredentialException) {
            Log.w("GoogleSignIn", "Provider authentication failed: ${error.javaClass.simpleName}")
            throw GoogleAuthenticationException()
        } catch (_: GoogleIdTokenParsingException) {
            Log.w("GoogleSignIn", "Provider authentication failed: InvalidCredential")
            throw GoogleAuthenticationException()
        }
    }
}

class GoogleAuthenticationException : Exception("Google authentication was not completed")
