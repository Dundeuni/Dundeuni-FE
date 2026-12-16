package com.dundueni.app.data.auth

import android.util.Base64
import com.google.gson.JsonObject
import com.google.gson.JsonParser

enum class AuthSessionSource { BACKEND, MOCK }

data class AuthSession(
    val accessToken: String,
    val source: AuthSessionSource,
    val serverExpiresAtEpochSeconds: Long? = null,
    val onboardingCompleted: Boolean? = null,
    val email: String? = null,
    val nickname: String? = null,
    val refreshToken: String? = null,
    val refreshExpiresAtEpochMillis: Long? = null,
    val userId: String? = null,
    val userCreatedAt: String? = null,
    internal val localId: String = java.util.UUID.nameUUIDFromBytes(accessToken.toByteArray(Charsets.UTF_8)).toString(),
) {
    init {
        require(
            (refreshToken == null && refreshExpiresAtEpochMillis == null) ||
                (!refreshToken.isNullOrBlank() && refreshExpiresAtEpochMillis != null && refreshExpiresAtEpochMillis > 0),
        ) { "Refresh token and expiry must be stored together" }
    }

    fun expiresAtEpochSeconds(): Long? = JwtAccessToken.expiresAtEpochSeconds(accessToken)?.let {
        minOf(it, serverExpiresAtEpochSeconds ?: it)
    }

    fun canRefresh(nowEpochMillis: Long = System.currentTimeMillis()): Boolean =
        refreshExpiresAtEpochMillis?.let { it > nowEpochMillis } == true

    fun nextCheckAtEpochMillis(): Long? = expiresAtEpochSeconds()?.let { seconds ->
        minOf(seconds * 1_000L, refreshExpiresAtEpochMillis ?: Long.MAX_VALUE)
    }

    override fun toString() = "AuthSession(source=$source, accessToken=[REDACTED])"

    fun isValid(nowEpochSeconds: Long = System.currentTimeMillis() / 1_000L): Boolean =
        expiresAtEpochSeconds()?.let { it > nowEpochSeconds } == true
}

interface AuthSessionStore {
    fun read(): AuthSession?
    fun readForRestore(): AuthSession? = read()
    fun save(session: AuthSession)
    fun clear()

    fun clearIfAccessToken(accessToken: String): Boolean = synchronized(this) {
        if (read()?.accessToken != accessToken) return@synchronized false
        clear()
        true
    }
}

object JwtAccessToken {
    fun expiresAtEpochSeconds(token: String): Long? = runCatching {
        val exp = claims(token).get("exp")
        require(exp != null && exp.isJsonPrimitive && exp.asJsonPrimitive.isNumber)
        val seconds = exp.asBigDecimal
        require(seconds >= java.math.BigDecimal.ONE && seconds <= java.math.BigDecimal.valueOf(Long.MAX_VALUE / 1_000L))
        seconds.toLong()
    }.getOrNull()

    internal fun sessionId(token: String): String? = runCatching {
        val sid = claims(token).get("sid")
        sid?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun claims(token: String): JsonObject {
        val parts = token.split('.')
        require(parts.size == 3)
        val payload = String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)
        return JsonParser.parseString(payload).asJsonObject
    }
}
