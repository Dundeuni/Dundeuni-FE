package com.dundueni.app.data.remote.dto

import com.dundueni.app.feature.auth.EmailVerificationPurpose
import com.dundueni.app.data.repository.PreparedApiProtocolException
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.annotations.JsonAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter

// Nullable response fields deliberately distinguish missing fields from valid defaults.
class AuthEnvelope<T>(val isSuccess: Boolean?, val code: String?, val message: String?, val result: T?)
class EmailCodeRequest(val email: String, val purpose: EmailVerificationPurpose)
class VerifyEmailCodeRequest(val email: String, val code: String, val purpose: EmailVerificationPurpose)
class ResetPasswordRequest(
    val email: String,
    val emailVerificationToken: String,
    val newPassword: String,
    val confirmPassword: String,
)
class LoginRequest(val email: String, val password: String)
class KakaoLoginRequest(val accessToken: String)
class GoogleLoginRequest(val idToken: String)
class LocalSignUpRequest(
    val email: String,
    val password: String,
    val nickname: String,
    val emailVerificationToken: String,
)
class RefreshTokenRequest(val refreshToken: String)

class LocalAuthUserDto(
    @field:JsonAdapter(AuthUserIdAdapter::class) val id: String?,
    val email: String?,
    val nickname: String?,
    val createdAt: String?,
)
class LocalAuthTokenResult(
    val user: LocalAuthUserDto?,
    val tokenType: String?,
    val accessToken: String?,
    val refreshToken: String?,
    @field:JsonAdapter(AuthExpiresInAdapter::class) val expiresIn: Int?,
    val refreshExpiresAt: String?,
)

class EmailCodeResult(
    @field:JsonAdapter(AuthExpiresInAdapter::class) val expiresIn: Int?,
    @field:JsonAdapter(AuthExpiresInAdapter::class) val resendAfter: Int?,
)
class VerifyEmailCodeResult(
    @field:JsonAdapter(EmailVerificationTokenAdapter::class) val emailVerificationToken: String?,
    @field:JsonAdapter(AuthExpiresInAdapter::class) val expiresIn: Int?,
)

private class EmailVerificationTokenAdapter : TypeAdapter<String>() {
    override fun read(reader: JsonReader): String {
        if (reader.peek() != JsonToken.STRING) throw JsonSyntaxException("Invalid verification token type")
        return reader.nextString()
    }

    override fun write(writer: JsonWriter, value: String) {
        writer.value(value)
    }
}
class AuthUserDto(val userId: String?, val email: String?, val nickname: String?)
class AuthTokenResult(
    val user: AuthUserDto?,
    val accessToken: String?,
    val tokenType: String?,
    val accessTokenExpiresAt: String?,
    val onboardingCompleted: Boolean?,
)
class TermsResult(val terms: List<TermDto>?)
class TermDto(
    val termsId: String?, val type: String?, val version: String?,
    val title: String?, val required: Boolean?, val content: String?,
)
// Secret-bearing DTOs are intentionally ordinary classes: no generated toString/copy.

// Gson normally coerces JSON numbers to strings and numeric strings to integers.
private class AuthUserIdAdapter : TypeAdapter<String>() {
    override fun read(reader: JsonReader): String {
        if (reader.peek() != JsonToken.STRING) {
            throw PreparedApiProtocolException("Invalid user ID type")
        }
        return reader.nextString()
    }

    override fun write(writer: JsonWriter, value: String) {
        writer.value(value)
    }
}

private class AuthExpiresInAdapter : TypeAdapter<Int>() {
    override fun read(reader: JsonReader): Int {
        if (reader.peek() != JsonToken.NUMBER) {
            throw PreparedApiProtocolException("Invalid access token lifetime type")
        }
        return try {
            reader.nextInt()
        } catch (failure: NumberFormatException) {
            throw JsonSyntaxException(failure)
        }
    }

    override fun write(writer: JsonWriter, value: Int) {
        writer.value(value)
    }
}
