package com.dundueni.app.feature.auth

import android.app.Activity
import androidx.activity.ComponentActivity
import com.dundueni.app.BuildConfig
import com.dundueni.app.data.auth.GoogleSignIn
import com.dundueni.app.data.auth.KakaoSignIn
import com.kakao.sdk.common.KakaoSdk

internal enum class SocialLoginProvider {
    KAKAO, GOOGLE;

    val isConfigured: Boolean
        get() = when (this) {
            KAKAO -> KakaoSdk.isInitialized
            GOOGLE -> BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()
        }

    suspend fun requestToken(activity: Activity): String? {
        val host = activity as ComponentActivity
        return when (this) {
            KAKAO -> KakaoSignIn.accessToken(host)
            GOOGLE -> GoogleSignIn.idToken(host)
        }
    }
}
