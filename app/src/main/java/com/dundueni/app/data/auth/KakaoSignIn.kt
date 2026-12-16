package com.dundueni.app.data.auth

import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.dundueni.app.BuildConfig
import com.kakao.sdk.auth.model.OAuthToken
import com.kakao.sdk.common.model.ClientError
import com.kakao.sdk.common.model.ClientErrorCause
import com.kakao.sdk.common.model.AuthError
import com.kakao.sdk.user.UserApiClient
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// Never copy provider tokens into Intent, SavedStateHandle or application logs.
object KakaoSignIn {
    suspend fun accessToken(activity: ComponentActivity): String? {
        check(BuildConfig.KAKAO_NATIVE_APP_KEY.isNotBlank()) { "Kakao SDK is not configured" }
        return suspendCancellableCoroutine { continuation ->
            val observer = object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) { continuation.cancel() }
            }
            activity.lifecycle.addObserver(observer)
            continuation.invokeOnCancellation {
                activity.runOnUiThread { activity.lifecycle.removeObserver(observer) }
            }
            fun complete(token: OAuthToken?, error: Throwable?) {
                if (!continuation.isActive) return
                activity.lifecycle.removeObserver(observer)
                when {
                    error is ClientError && error.reason == ClientErrorCause.Cancelled -> continuation.resume(null)
                    error != null -> {
                        val reason = when (error) {
                            is AuthError -> error.reason.name
                            is ClientError -> error.reason.name
                            else -> error.javaClass.simpleName
                        }
                        Log.w("KakaoSignIn", "Provider authentication failed: $reason")
                        continuation.resumeWithException(KakaoAuthenticationException())
                    }
                    !token?.accessToken.isNullOrBlank() -> continuation.resume(token!!.accessToken)
                    else -> continuation.resumeWithException(KakaoAuthenticationException())
                }
            }
            fun accountLogin() {
                if (!continuation.isActive) return
                try { UserApiClient.instance.loginWithKakaoAccount(activity, callback = ::complete) }
                catch (_: Exception) { complete(null, KakaoAuthenticationException()) }
            }
            try {
                if (UserApiClient.instance.isKakaoTalkLoginAvailable(activity)) {
                    UserApiClient.instance.loginWithKakaoTalk(activity) { token, error ->
                        if (!continuation.isActive) return@loginWithKakaoTalk
                        when {
                            error is ClientError && error.reason == ClientErrorCause.Cancelled -> complete(null, error)
                            error != null -> accountLogin()
                            else -> complete(token, null)
                        }
                    }
                } else accountLogin()
            } catch (_: Exception) { complete(null, KakaoAuthenticationException()) }
        }
    }
}

class KakaoAuthenticationException : Exception("Kakao authentication was not completed")
