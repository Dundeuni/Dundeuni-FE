package com.dundueni.app.data.auth

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/** AES-GCM protected SharedPreferences; the encryption key remains in Android Keystore. */
class AndroidEncryptedAuthSessionStore(context: Context) : AuthSessionStore {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    override fun read(): AuthSession? = try {
        readForRestore()
    } catch (_: AuthStorageException) {
        null
    }

    @Synchronized
    override fun readForRestore(): AuthSession? {
        return try {
            val encrypted = preferences.getString(SESSION_KEY, null) ?: return null
            val pieces = encrypted.split(':', limit = 2)
            require(pieces.size == 2)
            val iv = Base64.decode(pieces[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(pieces[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, AndroidAuthKeys.getOrCreateKey(KEY_ALIAS), GCMParameterSpec(TAG_BITS, iv))
            val json = JSONObject(String(cipher.doFinal(ciphertext), Charsets.UTF_8))
            val source = AuthSessionSource.valueOf(json.getString("source"))
            val token = json.getString("accessToken")
            require(source == AuthSessionSource.BACKEND)
            AuthSession(token, source,
                if (json.has("serverExpiresAt")) json.getLong("serverExpiresAt") else null,
                if (json.has("onboardingCompleted")) json.getBoolean("onboardingCompleted") else null,
                email = if (json.isNull("email")) null else json.getString("email").takeIf { it.isNotBlank() },
                nickname = json.optString("nickname", "").takeIf { it.isNotBlank() },
                refreshToken = json.optString("refreshToken", "").takeIf { it.isNotBlank() },
                refreshExpiresAtEpochMillis = if (json.has("refreshExpiresAtEpochMillis")) {
                    json.getLong("refreshExpiresAtEpochMillis")
                } else null,
                userId = json.optString("userId", "").takeIf { it.isNotBlank() },
                userCreatedAt = json.optString("userCreatedAt", "").takeIf { it.isNotBlank() },
                localId = json.optString("localId").takeIf { it.isNotBlank() }
                    ?: java.util.UUID.nameUUIDFromBytes(token.toByteArray(Charsets.UTF_8)).toString(),
            ).also { require(it.expiresAtEpochSeconds() != null) }
        } catch (failure: Exception) {
            throw AuthStorageException(failure)
        }
    }

    @Synchronized
    override fun save(session: AuthSession) {
        require(session.accessToken.isNotBlank() && session.isValid()) { "A non-expired JWT access token is required" }
        require(session.source == AuthSessionSource.BACKEND) { "A backend session is required" }
        val plaintext = JSONObject()
            .put("accessToken", session.accessToken)
            .put("source", session.source.name)
            .put("localId", session.localId)
            .put("serverExpiresAt", session.serverExpiresAtEpochSeconds)
            .put("onboardingCompleted", session.onboardingCompleted)
            .put("email", session.email)
            .put("nickname", session.nickname)
            .put("refreshToken", session.refreshToken)
            .put("refreshExpiresAtEpochMillis", session.refreshExpiresAtEpochMillis)
            .put("userId", session.userId)
            .put("userCreatedAt", session.userCreatedAt)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, AndroidAuthKeys.getOrCreateKey(KEY_ALIAS))
        val ciphertext = cipher.doFinal(plaintext)
        val value = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        val previous = preferences.getString(SESSION_KEY, null)
        if (!preferences.edit().putString(SESSION_KEY, value).commit()) {
            // SharedPreferences updates the in-memory value before attempting the disk write.
            preferences.edit().putString(SESSION_KEY, previous).commit()
            error("Unable to persist auth session")
        }
    }

    @Synchronized
    override fun clear() {
        val previous = preferences.getString(SESSION_KEY, null)
        if (!preferences.edit().remove(SESSION_KEY).commit()) {
            preferences.edit().putString(SESSION_KEY, previous).commit()
            throw AuthStorageException()
        }
    }

    private companion object {
        const val PREFERENCES = "auth_session"
        const val SESSION_KEY = "encrypted_session"
        const val KEY_ALIAS = "dundeuni_auth_session_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
    }
}
