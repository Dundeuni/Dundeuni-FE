package com.dundueni.app.feature.auth

import android.app.Activity
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.dundueni.app.BuildConfig
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.kakao.sdk.common.KakaoSdk
import com.kakao.sdk.common.model.AuthError
import com.kakao.sdk.common.model.AuthErrorCause
import com.kakao.sdk.common.model.ClientError
import com.kakao.sdk.common.model.ClientErrorCause
import com.kakao.sdk.user.UserApiClient
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

internal enum class SocialLoginProvider {
    KAKAO,
    GOOGLE;

    val isConfigured: Boolean
        get() = when (this) {
            KAKAO -> KakaoSdk.isInitialized
            GOOGLE -> BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()
        }

    suspend fun requestToken(activity: Activity): String? = when (this) {
        KAKAO -> requestKakaoToken(activity)
        GOOGLE -> requestGoogleToken(activity)
    }

    private suspend fun requestKakaoToken(activity: Activity): String? =
        suspendCancellableCoroutine { continuation ->
            UserApiClient.instance.loginWithKakao(activity) { token, failure ->
                val cancelled = (failure is ClientError && failure.reason == ClientErrorCause.Cancelled) ||
                    (failure is AuthError && failure.reason == AuthErrorCause.AccessDenied)
                val accessToken = token?.accessToken
                when {
                    cancelled -> continuation.resume(null)
                    failure != null -> continuation.resumeWith(Result.failure(failure))
                    !accessToken.isNullOrBlank() -> continuation.resume(accessToken)
                    else -> continuation.resumeWith(Result.failure(IllegalStateException("Missing Kakao access token")))
                }
            }
        }

    private suspend fun requestGoogleToken(activity: Activity): String? {
        val option = GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT_ID).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val credential = try {
            CredentialManager.create(activity).getCredential(activity, request).credential
        } catch (_: GetCredentialCancellationException) {
            return null
        }
        check(credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL)
        return GoogleIdTokenCredential.createFrom(credential.data).idToken.also { check(it.isNotBlank()) }
    }
}
