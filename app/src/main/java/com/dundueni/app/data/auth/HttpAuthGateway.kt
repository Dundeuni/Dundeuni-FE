package com.dundueni.app.data.auth

import android.os.SystemClock
import com.dundueni.app.data.remote.api.AuthApiService
import com.dundueni.app.data.remote.dto.*
import com.dundueni.app.feature.auth.*
import com.dundueni.app.data.repository.AuthRepository
import com.dundueni.app.data.repository.PreparedApiHttpException
import com.dundueni.app.data.repository.PreparedApiProtocolException
import com.dundueni.app.data.repository.requireSuccess
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import retrofit2.Response
import java.io.IOException
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.ceil

/** No logging, automatic POST retries, sample fallback, or password reset endpoints. */
class HttpAuthGateway(
    private val api: AuthApiService,
    private val epochMillis: () -> Long = System::currentTimeMillis,
    private val elapsedMillis: () -> Long = SystemClock::elapsedRealtime,
    private val purpose: EmailVerificationPurpose = EmailVerificationPurpose.SIGNUP,
    private val sends: EmailVerificationSends = EmailVerificationSends(),
) : LoginSubmitter, PasswordResetGateway, TermsGateway {
    override suspend fun submit(email: String, password: String): LoginOutcome = try {
        val response = api.login(LoginRequest(email, password))
        val result = response.result(200, "AUTH200")
        requireNotNull(result.onboardingCompleted)
        LoginOutcome.Success(result.session(email, result.onboardingCompleted))
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (failure: AuthHttpException) {
        if (failure.status == 401 && failure.apiCode == "AUTH401") LoginOutcome.InvalidCredentials
        else LoginOutcome.Rejected(failure.reason)
    } catch (_: IOException) { LoginOutcome.ConnectionError }
    catch (_: Exception) { LoginOutcome.Rejected(AuthFailure.CONTRACT) }

    override suspend fun sendCode(email: String): SendCodeOutcome {
        val cooldown = sends.resendRemaining(email, elapsedMillis())
        if (cooldown > 0) return SendCodeOutcome.Failed(AuthFailure.RATE_LIMITED.message, cooldown)
        return requestCode(email)
    }

    private suspend fun requestCode(email: String): SendCodeOutcome = try {
        val result = api.sendEmailCode(EmailCodeRequest(email, purpose)).result(200, "AUTH200")
        val expiresIn = requireNotNull(result.expiresIn).also { require(it > 0) }
        val resendAfter = requireNotNull(result.resendAfter).also { require(it >= 0) }
        sends.replace(email, elapsedMillis(), resendAfter)
        SendCodeOutcome.Sent(validForSeconds = expiresIn, resendAfterSeconds = resendAfter)
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (failure: AuthHttpException) {
        SendCodeOutcome.Failed(failure.emailFailure.message, failure.emailRetryAfter)
    } catch (_: PreparedApiProtocolException) { SendCodeOutcome.Failed(AuthFailure.CONTRACT.message) }
    catch (_: IOException) { SendCodeOutcome.Failed(AuthFailure.NETWORK.message) }
    catch (_: Exception) { SendCodeOutcome.Failed(AuthFailure.CONTRACT.message) }

    override suspend fun verifyCode(emailOrChallengeId: String, code: String): VerifyCodeOutcome = try {
        val email = emailOrChallengeId
        val marker = sends.marker(email, elapsedMillis())
        val result = api.verifyEmailCode(VerifyEmailCodeRequest(email, code, purpose)).result(200, "AUTH200")
        val token = requireNotNull(result.emailVerificationToken).also { require(isEmailVerificationToken(it)) }
        val expiresIn = requireNotNull(result.expiresIn).also { require(it > 0) }
        val expiresAt = elapsedMillis() + expiresIn * 1000L
        sends.retain(marker, expiresAt)
        VerifyCodeOutcome.VerifiedGrant(EmailVerificationGrant(email, token, expiresAt, purpose) { marker.current })
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (failure: AuthHttpException) {
        VerifyCodeOutcome.Failed(failure.emailFailure, failure.emailRetryAfter)
    } catch (_: PreparedApiProtocolException) { VerifyCodeOutcome.Failed(AuthFailure.CONTRACT) }
    catch (_: IOException) { VerifyCodeOutcome.Failed(AuthFailure.NETWORK) }
    catch (_: Exception) { VerifyCodeOutcome.Failed(AuthFailure.CONTRACT) }

    override suspend fun resetPassword(
        grant: EmailVerificationGrant,
        password: String,
        confirmation: String,
    ): PasswordResetOutcome {
        if (purpose != EmailVerificationPurpose.PASSWORD_RESET ||
            !grant.isValidFor(grant.email, purpose, elapsedMillis())
        ) return PasswordResetOutcome.VerificationExpired
        return try {
            api.resetPassword(ResetPasswordRequest(grant.email, grant.token, password, confirmation))
                .requireSuccess(200, "AUTH200")
            PasswordResetOutcome.Changed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: PreparedApiHttpException) {
            when {
                failure.httpStatus == 400 && failure.apiCode == "AUTH400" -> PasswordResetOutcome.Rejected
                failure.httpStatus == 400 && failure.apiCode == "COMMON400" ->
                    PasswordResetOutcome.Failed(AuthFailure.INVALID_REQUEST)
                failure.httpStatus == 429 && failure.apiCode == "AUTH429" ->
                    PasswordResetOutcome.Failed(AuthFailure.RATE_LIMITED)
                else -> PasswordResetOutcome.Unconfirmed
            }
        } catch (_: Exception) {
            PasswordResetOutcome.Unconfirmed
        }
    }

    override suspend fun loadTerms(): TermsOutcome = try {
        val terms = requireNotNull(api.terms().result(200, "AUTH200").terms).map {
            SignUpTermsDocument(
                id = requireNotNull(it.termsId).also(::requireUuid),
                type = SignUpTerm.valueOf(requireNotNull(it.type)).also { type ->
                    require(type == SignUpTerm.SERVICE || type == SignUpTerm.PRIVACY)
                },
                version = requireNotNull(it.version).also { value -> require(value.isNotBlank()) },
                title = requireNotNull(it.title).also { value -> require(value.isNotBlank()) },
                content = requireNotNull(it.content).also { value -> require(value.isNotBlank()) },
                required = requireNotNull(it.required),
            )
        }
        require(terms.distinctBy { it.id }.size == terms.size && terms.distinctBy { it.type }.size == terms.size)
        TermsOutcome.Loaded(terms)
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (failure: AuthHttpException) { TermsOutcome.Failed(failure.reason) }
    catch (_: IOException) { TermsOutcome.Failed(AuthFailure.NETWORK) }
    catch (_: Exception) { TermsOutcome.Failed(AuthFailure.CONTRACT) }

    private fun AuthTokenResult.session(expectedEmail: String, onboarding: Boolean): AuthSession {
        require(tokenType == "Bearer")
        val user = requireNotNull(user)
        requireUuid(requireNotNull(user.userId))
        require(user.email == expectedEmail && !user.nickname.isNullOrBlank())
        val token = requireNotNull(accessToken)
        require(Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+").matches(token))
        val expiry = Instant.parse(accessTokenExpiresAt).epochSecond
        return AuthSession(
            accessToken = token,
            source = AuthSessionSource.BACKEND,
            serverExpiresAtEpochSeconds = expiry,
            onboardingCompleted = onboarding,
            email = user.email,
            nickname = user.nickname,
        ).also {
            require(it.isValid(epochMillis() / 1000))
        }
    }

    private fun <T> Response<AuthEnvelope<T>>.result(status: Int, code: String): T {
        val envelope = if (isSuccessful) body() else errorBody()?.use {
            runCatching { Gson().fromJson(it.charStream(), AuthEnvelope::class.java) }.getOrNull()
        }
        if (code() != status || envelope?.isSuccess != true || envelope.code != code || envelope.result == null) {
            throw AuthHttpException(code(), envelope?.code, retryAfterSeconds())
        }
        return requireNotNull(body()?.result)
    }

    // HTTP Date avoids device clock skew. If absent, compare the ISO deadline to local UTC.
    private fun Response<*>.serverTimeMillis(): Long = headers()["Date"]?.let {
        runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
    } ?: epochMillis()

    private fun Response<*>.retryAfterSeconds(): Int? = headers()["Retry-After"]?.let { value ->
        value.toLongOrNull()?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt()
            ?: runCatching {
                ceil((ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - serverTimeMillis()).coerceAtLeast(0) / 1000.0)
                    .coerceAtMost(Int.MAX_VALUE.toDouble()).toInt()
            }.getOrNull()
    }
}

/** Both purposes share the server's single active challenge per email. */
class EmailVerificationSends {
    internal class Marker(var retainUntil: Long, val resendAt: Long = 0L) {
        @Volatile var current = true
    }

    private val active = mutableMapOf<String, Marker>()

    @Synchronized internal fun marker(email: String, now: Long): Marker {
        active.values.removeAll { it.retainUntil <= now }
        return active.getOrPut(email) { Marker(now + 20_000L) }.also { retain(it, now + 20_000L) }
    }

    @Synchronized internal fun replace(email: String, now: Long, resendAfter: Int) {
        active.values.removeAll { it.retainUntil <= now }
        val resendAt = now + resendAfter * 1000L
        active.put(email, Marker(maxOf(resendAt, now + 20_000L), resendAt))?.current = false
    }

    @Synchronized internal fun resendRemaining(email: String, now: Long): Int {
        val remaining = ((active[email]?.resendAt ?: now) - now).coerceAtLeast(0)
        return ((remaining + 999) / 1000L).toInt()
    }

    @Synchronized internal fun retain(marker: Marker, expiresAt: Long) {
        marker.retainUntil = maxOf(marker.retainUntil, expiresAt)
    }
}

private fun requireUuid(value: String) { require(UUID.fromString(value).toString().equals(value, ignoreCase = true)) }

private class AuthHttpException(val status: Int, val apiCode: String?, val retryAfterSeconds: Int?) : Exception() {
    val reason: AuthFailure get() = when (status) {
        400 -> AuthFailure.INVALID_REQUEST
        429 -> AuthFailure.RATE_LIMITED
        503 -> AuthFailure.MAIL_UNAVAILABLE
        in 500..599 -> AuthFailure.SERVER
        else -> AuthFailure.CONTRACT
    }

    val emailFailure: AuthFailure get() = when {
        status == 400 && apiCode == "COMMON400" -> AuthFailure.INVALID_REQUEST
        status == 400 && apiCode == "AUTH400" -> AuthFailure.CODE_INVALID
        status == 429 && apiCode == "AUTH429" -> AuthFailure.RATE_LIMITED
        status == 503 && apiCode == "AUTH503" -> AuthFailure.MAIL_UNAVAILABLE
        status in 500..599 -> AuthFailure.SERVER
        else -> AuthFailure.CONTRACT
    }

    val emailRetryAfter: Int? get() = retryAfterSeconds.takeIf { emailFailure == AuthFailure.RATE_LIMITED }
}

internal class HttpSignUpSubmitter(
    private val repository: AuthRepository?,
    private val authorization: () -> EmailVerificationGrant?,
    private val consumeAuthorization: () -> Unit,
    private val elapsedMillis: () -> Long = SystemClock::elapsedRealtime,
) : SignUpSubmitter {
    override suspend fun submit(email: String, password: String, nickname: String): SignUpOutcome {
        val grant = authorization() ?: return SignUpOutcome.Rejected(AuthFailure.VERIFICATION_INVALID)
        val invalidGrant = when {
            grant.expiresAtElapsedMillis <= elapsedMillis() -> AuthFailure.VERIFICATION_EXPIRED
            !grant.isValidFor(email, EmailVerificationPurpose.SIGNUP, elapsedMillis()) -> AuthFailure.VERIFICATION_INVALID
            else -> null
        }
        if (invalidGrant != null) {
            consumeAuthorization()
            return SignUpOutcome.Rejected(invalidGrant)
        }
        val auth = repository ?: return SignUpOutcome.Unavailable
        val outcome = try {
            val result = auth.signUp(email, password, nickname, grant.token)
            if (result.user.email != email) throw PreparedApiProtocolException("Unexpected signup user")
            SignUpOutcome.Authenticated(result.session.copy(onboardingCompleted = false))
        } catch (failure: PreparedApiHttpException) {
            when {
                failure.httpStatus == 400 && failure.apiCode == "AUTH400" ->
                    SignUpOutcome.Rejected(AuthFailure.VERIFICATION_INVALID)
                failure.httpStatus == 400 && failure.apiCode == "COMMON400" ->
                    SignUpOutcome.Rejected(AuthFailure.INVALID_REQUEST)
                failure.httpStatus == 409 && failure.apiCode == "AUTH409" ->
                    SignUpOutcome.Rejected(AuthFailure.EMAIL_TAKEN)
                failure.httpStatus == 429 && failure.apiCode == "AUTH429" ->
                    SignUpOutcome.Rejected(AuthFailure.RATE_LIMITED)
                else -> SignUpOutcome.Unconfirmed
            }
        } catch (cancelled: CancellationException) {
            consumeAuthorization()
            throw cancelled
        } catch (_: Exception) {
            SignUpOutcome.Unconfirmed
        }
        if (outcome is SignUpOutcome.Authenticated || outcome == SignUpOutcome.Unconfirmed ||
            outcome == SignUpOutcome.Rejected(AuthFailure.VERIFICATION_INVALID) ||
            outcome == SignUpOutcome.Rejected(AuthFailure.EMAIL_TAKEN)
        ) consumeAuthorization()
        return outcome
    }
}
