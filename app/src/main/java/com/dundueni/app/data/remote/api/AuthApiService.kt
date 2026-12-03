package com.dundueni.app.data.remote.api

import com.dundueni.app.data.remote.dto.*
import com.google.gson.JsonElement
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST

/** Paths are relative to the server origin. */
object AuthApiPaths {
    // TODO(BE_CONTRACT): detail uses email-codes; the API index uses email/code.
    const val EMAIL_CODES = "api/auth/email-codes"
    const val VERIFY_EMAIL_CODE = "api/auth/email-codes/verify"
    const val SIGNUP = "api/auth/signup"
    const val LOGIN = "api/auth/login"
    const val REFRESH = "api/auth/refresh"
    const val ME = "api/auth/me"
    const val LOGOUT = "api/auth/logout"
    const val TERMS = "api/terms"
}

interface AuthApiService {
    @POST(AuthApiPaths.SIGNUP)
    suspend fun signUpLocal(@Body request: LocalSignUpRequest): Response<PreparedApiEnvelope<LocalAuthTokenResult>>

    @POST(AuthApiPaths.LOGIN)
    suspend fun loginLocal(@Body request: LoginRequest): Response<PreparedApiEnvelope<LocalAuthTokenResult>>

    @POST(AuthApiPaths.REFRESH)
    suspend fun refresh(@Body request: RefreshTokenRequest): Response<PreparedApiEnvelope<LocalAuthTokenResult>>

    @GET(AuthApiPaths.ME)
    suspend fun me(@Header("Authorization") authorization: String): Response<PreparedApiEnvelope<LocalAuthUserDto>>

    @POST(AuthApiPaths.LOGOUT)
    suspend fun logout(@Header("Authorization") authorization: String): Response<PreparedApiEnvelope<JsonElement>>

    // The existing PB-09 screen gateway still uses the draft contract.
    @POST(AuthApiPaths.EMAIL_CODES)
    suspend fun sendEmailCode(@Body request: EmailCodeRequest): Response<AuthEnvelope<EmailCodeResult>>

    @POST(AuthApiPaths.VERIFY_EMAIL_CODE)
    suspend fun verifyEmailCode(@Body request: VerifyEmailCodeRequest): Response<AuthEnvelope<VerifyEmailCodeResult>>

    @POST(AuthApiPaths.SIGNUP)
    suspend fun signUp(@Body request: SignUpRequest): Response<AuthEnvelope<AuthTokenResult>>

    @POST(AuthApiPaths.LOGIN)
    suspend fun login(@Body request: LoginRequest): Response<AuthEnvelope<AuthTokenResult>>

    @GET(AuthApiPaths.TERMS)
    suspend fun terms(): Response<AuthEnvelope<TermsResult>>
}
