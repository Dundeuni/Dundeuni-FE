package com.dundueni.app.data.auth

import com.dundueni.app.BuildConfig
import com.dundueni.app.data.remote.network.RetrofitClient
import com.dundueni.app.data.repository.AuthRepository
import com.dundueni.app.data.repository.PreparedApiHttpException
import com.dundueni.app.data.repository.PreparedApiProtocolException
import com.dundueni.app.feature.auth.*
import com.google.gson.JsonParseException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

object AuthDependencies {
    private const val LOCAL_AUTH_ORIGIN = "http://10.0.2.2:3000/"

    internal val backendOrigin: String? by lazy {
        val baseUrl = BuildConfig.AUTH_API_BASE_URL.ifEmpty { if (BuildConfig.DEBUG) LOCAL_AUTH_ORIGIN else "" }
        baseUrl.toHttpUrlOrNull()?.takeIf { it.isOrigin() && (it.isHttps || BuildConfig.DEBUG) }?.toString()
    }

    private val authApi by lazy { backendOrigin?.let { RetrofitClient(it).authApiService } }
    internal val authRepository by lazy { authApi?.let { AuthRepository(it) } }

    val http: HttpAuthGateway? by lazy {
        if (isHttpConfiguration(BuildConfig.AUTH_API_MODE, BuildConfig.AUTH_API_BASE_URL)) {
            authApi?.let { HttpAuthGateway(it) }
        } else null
    }

    fun loginSubmitter(): LoginSubmitter = LoginSubmitter { email, password ->
        val repository = authRepository ?: return@LoginSubmitter LoginOutcome.Unavailable
        try {
            LoginOutcome.Success(repository.login(email, password).session)
        } catch (failure: PreparedApiHttpException) {
            when (failure.httpStatus) {
                400 -> LoginOutcome.Rejected(AuthFailure.INVALID_REQUEST)
                401 -> LoginOutcome.InvalidCredentials
                429 -> LoginOutcome.Rejected(AuthFailure.RATE_LIMITED)
                in 500..599 -> LoginOutcome.Rejected(AuthFailure.SERVER)
                else -> LoginOutcome.Rejected(AuthFailure.CONTRACT)
            }
        } catch (_: PreparedApiProtocolException) {
            LoginOutcome.Rejected(AuthFailure.CONTRACT)
        } catch (_: JsonParseException) {
            LoginOutcome.Rejected(AuthFailure.CONTRACT)
        } catch (_: IOException) {
            LoginOutcome.ConnectionError
        }
    }

    internal suspend fun refreshSession(refreshToken: String): AuthSession? =
        authRepository?.refresh(refreshToken)?.session

    fun emailGateway(): EmailVerificationGateway = http ?: UnconnectedEmailGateway
    fun termsGateway(): TermsGateway = http ?: TermsGateway { TermsOutcome.Unavailable }

    fun signUpSubmitter(): SignUpSubmitter = SignUpSubmitter { email, password, nickname, _ ->
        val repository = authRepository ?: return@SignUpSubmitter SignUpOutcome.Unavailable
        try {
            val result = repository.signUp(email, password, nickname)
            SignUpOutcome.Authenticated(result.session.copy(onboardingCompleted = false))
        } catch (failure: PreparedApiHttpException) {
            val reason = when {
                failure.httpStatus == 400 -> AuthFailure.INVALID_REQUEST
                failure.httpStatus == 409 && failure.apiCode == "AUTH409" -> AuthFailure.EMAIL_TAKEN
                failure.httpStatus == 429 && failure.apiCode == "AUTH429" -> AuthFailure.RATE_LIMITED
                failure.httpStatus in 500..599 -> AuthFailure.SERVER
                else -> AuthFailure.CONTRACT
            }
            SignUpOutcome.Rejected(reason)
        } catch (_: PreparedApiProtocolException) {
            SignUpOutcome.Rejected(AuthFailure.CONTRACT)
        } catch (_: JsonParseException) {
            SignUpOutcome.Rejected(AuthFailure.CONTRACT)
        } catch (_: IOException) {
            SignUpOutcome.Rejected(AuthFailure.NETWORK)
        }
    }

    internal fun isHttpConfiguration(mode: String, baseUrl: String): Boolean {
        val url = baseUrl.toHttpUrlOrNull() ?: return false
        return mode == "HTTP" && url.isHttps && url.isOrigin()
    }

    private fun HttpUrl.isOrigin(): Boolean =
        encodedPath == "/" && username.isEmpty() && password.isEmpty() && query == null && fragment == null
}

private object UnconnectedEmailGateway : EmailVerificationGateway {
    override suspend fun sendCode(email: String) = SendCodeOutcome.Unavailable
    override suspend fun verifyCode(challengeId: String, code: String) = VerifyCodeOutcome.Unavailable
}
