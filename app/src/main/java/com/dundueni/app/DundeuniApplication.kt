package com.dundueni.app

import android.app.Application
import com.kakao.sdk.auth.TokenManageable
import com.kakao.sdk.auth.TokenManagerProvider
import com.kakao.sdk.auth.model.OAuthToken
import com.kakao.sdk.common.KakaoSdk

class DundeuniApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val key = BuildConfig.KAKAO_NATIVE_APP_KEY
        if (key.isBlank()) return

        KakaoSdk.init(this, key, loggingEnabled = false)
        // The access token is consumed from the SDK callback for the backend exchange.
        TokenManagerProvider.instance.manager = object : TokenManageable {
            override fun getToken(): OAuthToken? = null
            override fun setToken(token: OAuthToken) = Unit
            override fun clear() = Unit
        }
    }
}
