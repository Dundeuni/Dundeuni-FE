package com.dundueni.app.data.auth

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID

internal class AccountPreferences(context: Context, userId: String) {
    private val preferences: SharedPreferences =
        context.getSharedPreferences("account_private", Context.MODE_PRIVATE)
    private val prefix = UUID.nameUUIDFromBytes(userId.toByteArray(Charsets.UTF_8)).toString() + ":"

    fun read(key: String): String? = preferences.getString(prefix + key, null)

    fun isOnboardingCompleted(): Boolean = read(ONBOARDING_COMPLETED) == "true"

    fun completeOnboarding(): Boolean = write(ONBOARDING_COMPLETED, "true")

    fun write(key: String, value: String): Boolean = synchronized(preferences) {
        val storedKey = prefix + key
        val previous = preferences.getString(storedKey, null)
        if (preferences.edit().putString(storedKey, value).commit()) return@synchronized true

        // A failed commit still changes the in-memory preference.
        preferences.edit().putString(storedKey, previous).commit()
        false
    }

    companion object {
        private const val ONBOARDING_COMPLETED = "onboarding_completed"

        fun current(context: Context): AccountPreferences? {
            val id = AuthSessionRuntime.store(context).read()
                ?.takeIf { it.source == AuthSessionSource.BACKEND }?.userId?.takeIf(String::isNotBlank) ?: return null
            return AccountPreferences(context, id)
        }
    }
}
