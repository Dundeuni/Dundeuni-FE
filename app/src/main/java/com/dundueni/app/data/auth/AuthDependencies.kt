package com.dundueni.app.data.auth

import android.content.Context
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

    private val emailSends = EmailVerificationSends()
    private val backendGateway by lazy { authApi?.let { HttpAuthGateway(it, sends = emailSends) } }
    private val resetGateway by lazy {
        authApi?.let { HttpAuthGateway(it, purpose = EmailVerificationPurpose.PASSWORD_RESET, sends = emailSends) }
    }

    val http: HttpAuthGateway? by lazy {
        if (isHttpConfiguration(BuildConfig.AUTH_API_MODE, BuildConfig.AUTH_API_BASE_URL)) {
            backendGateway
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

    internal val socialBackendAvailable: Boolean
        get() = backendOrigin?.toHttpUrlOrNull()?.let { it.isHttps || BuildConfig.DEBUG } == true

    internal suspend fun loginWithProvider(context: Context, provider: SocialLoginProvider, token: String): LoginOutcome {
        if (!socialBackendAvailable) return LoginOutcome.Rejected(AuthFailure.SOCIAL_UNAVAILABLE)
        val repository = authRepository ?: return LoginOutcome.Rejected(AuthFailure.SOCIAL_UNAVAILABLE)
        return try {
            val result = when (provider) {
                SocialLoginProvider.KAKAO -> repository.loginKakao(token)
                SocialLoginProvider.GOOGLE -> repository.loginGoogle(token)
            }
            val completed = AccountPreferences(context, result.user.id).isOnboardingCompleted()
            LoginOutcome.Success(result.session.copy(onboardingCompleted = completed))
        } catch (failure: PreparedApiHttpException) {
            val reason = when {
                failure.httpStatus == 409 && failure.apiCode == "AUTH409" -> AuthFailure.SOCIAL_ACCOUNT_CONFLICT
                failure.httpStatus == 503 && failure.apiCode == "AUTH503" -> AuthFailure.SOCIAL_UNAVAILABLE
                failure.httpStatus == 400 || failure.httpStatus == 401 -> AuthFailure.SOCIAL_AUTH_FAILED
                failure.httpStatus == 429 -> AuthFailure.RATE_LIMITED
                failure.httpStatus in 500..599 -> AuthFailure.SERVER
                else -> AuthFailure.CONTRACT
            }
            LoginOutcome.Rejected(reason)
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

    fun emailGateway(): EmailVerificationGateway = backendGateway ?: UnconnectedEmailGateway
    fun passwordResetGateway(): PasswordResetGateway = resetGateway ?: UnconnectedPasswordResetGateway
    fun termsGateway(): TermsGateway = http ?: TermsGateway { TermsOutcome.Unavailable }

    fun signUpSubmitter(flowId: String?): SignUpSubmitter = HttpSignUpSubmitter(
        authRepository,
        { SignUpFlowMemory.authorization(flowId) },
        { SignUpFlowMemory.clearVerification(flowId) },
    )

    internal fun isHttpConfiguration(mode: String, baseUrl: String): Boolean {
        val url = baseUrl.toHttpUrlOrNull() ?: return false
        return mode == "HTTP" && url.isHttps && url.isOrigin()
    }

    private fun HttpUrl.isOrigin(): Boolean =
        encodedPath == "/" && username.isEmpty() && password.isEmpty() && query == null && fragment == null
}

private object UnconnectedEmailGateway : EmailVerificationGateway {
    override suspend fun sendCode(email: String) = SendCodeOutcome.Unavailable
    override suspend fun verifyCode(emailOrChallengeId: String, code: String) = VerifyCodeOutcome.Unavailable
}
