package com.dundueni.app.data.repository

import com.dundueni.app.data.auth.AuthSession
import com.dundueni.app.data.auth.AuthSessionSource
import com.dundueni.app.data.auth.JwtAccessToken
import com.dundueni.app.data.remote.api.AuthApiService
import com.dundueni.app.data.remote.dto.GoogleLoginRequest
import com.dundueni.app.data.remote.dto.KakaoLoginRequest
import com.dundueni.app.data.remote.dto.LocalAuthTokenResult
import com.dundueni.app.data.remote.dto.LocalAuthUserDto
import com.dundueni.app.data.remote.dto.LocalSignUpRequest
import com.dundueni.app.data.remote.dto.LoginRequest
import com.dundueni.app.data.remote.dto.RefreshTokenRequest
import com.dundueni.app.feature.auth.LoginInputValidator
import java.time.Instant
import java.time.format.DateTimeParseException

data class AuthUser(val id: String, val email: String?, val nickname: String, val createdAt: Instant)

data class AuthTokens(val user: AuthUser, val session: AuthSession, val expiresIn: Int)

/** The caller chooses when to persist the session returned by a token request. */
class AuthRepository(
    private val api: AuthApiService,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    suspend fun signUp(
        email: String,
        password: String,
        nickname: String,
        emailVerificationToken: String,
    ): AuthTokens =
        api.signUpLocal(LocalSignUpRequest(email, password, nickname, emailVerificationToken))
            .requireResult(201, "AUTH201").toAuthTokens(requireEmail = true)

    suspend fun login(email: String, password: String): AuthTokens =
        api.loginLocal(LoginRequest(email, password)).requireResult(200, "AUTH200").toAuthTokens(requireEmail = true)

    suspend fun loginKakao(accessToken: String): AuthTokens =
        api.loginKakao(KakaoLoginRequest(accessToken)).requireResult(200, "AUTH200").toAuthTokens()

    suspend fun loginGoogle(idToken: String): AuthTokens =
        api.loginGoogle(GoogleLoginRequest(idToken)).requireResult(200, "AUTH200").toAuthTokens()

    suspend fun refresh(refreshToken: String): AuthTokens =
        api.refresh(RefreshTokenRequest(refreshToken)).requireResult(200, "AUTH200").toAuthTokens()

    suspend fun me(accessToken: String): AuthUser =
        api.me("Bearer $accessToken").requireResult(200, "AUTH200").toAuthUser()

    suspend fun logout(accessToken: String) {
        // The success envelope confirms revocation. Logout has no result data to consume.
        api.logout("Bearer $accessToken").requireSuccess(200, "AUTH200")
    }

    private fun LocalAuthTokenResult.toAuthTokens(requireEmail: Boolean = false): AuthTokens {
        val publicUser = user?.toAuthUser() ?: throw PreparedApiProtocolException("Missing auth user")
        checked(!requireEmail || publicUser.email != null, "Missing user email")
        val access = requiredText(accessToken, "access token")
        val accessExpiry = JwtAccessToken.expiresAtEpochSeconds(access)
            ?: throw PreparedApiProtocolException("Invalid access token expiry")
        val refresh = requiredText(refreshToken, "refresh token")
        checked(refreshTokenPattern.matches(refresh), "Invalid refresh token")
        val accessLifetime = expiresIn?.takeIf { it > 0 }
            ?: throw PreparedApiProtocolException("Invalid access token lifetime")
        checked(tokenType == "Bearer", "Invalid auth token type")
        val refreshExpiry = parseInstant(refreshExpiresAt, "refresh token expiry").toEpochMilli()
        val now = nowMillis()
        checked(accessExpiry > now / 1_000L, "Expired access token")
        checked(refreshExpiry > now, "Expired refresh token")

        return AuthTokens(
            user = publicUser,
            session = AuthSession(
                accessToken = access,
                source = AuthSessionSource.BACKEND,
                serverExpiresAtEpochSeconds = accessExpiry,
                email = publicUser.email,
                nickname = publicUser.nickname,
                userId = publicUser.id,
                userCreatedAt = publicUser.createdAt.toString(),
                refreshToken = refresh,
                refreshExpiresAtEpochMillis = refreshExpiry,
            ),
            expiresIn = accessLifetime,
        )
    }

    private fun LocalAuthUserDto.toAuthUser() = AuthUser(
        id = requiredText(id, "user ID"),
        email = email?.also {
            checked(LoginInputValidator.emailError(it) == null, "Invalid user email")
        },
        nickname = requiredText(nickname, "user nickname"),
        createdAt = parseInstant(createdAt, "user creation time"),
    )

    private fun requiredText(value: String?, field: String): String =
        value?.takeIf { it.isNotBlank() } ?: throw PreparedApiProtocolException("Missing $field")

    private fun parseInstant(value: String?, field: String): Instant = try {
        Instant.parse(requiredText(value, field))
    } catch (_: DateTimeParseException) {
        throw PreparedApiProtocolException("Invalid $field")
    }

    private companion object {
        val refreshTokenPattern = Regex("[a-f0-9]{64}")
    }
}
