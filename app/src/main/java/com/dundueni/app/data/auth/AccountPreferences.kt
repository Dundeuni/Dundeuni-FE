package com.dundueni.app.data.auth

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID

internal class AccountPreferences(context: Context, userId: String) {
    private val preferences: SharedPreferences =
        context.getSharedPreferences("account_private", Context.MODE_PRIVATE)
    private val prefix = UUID.nameUUIDFromBytes(userId.toByteArray(Charsets.UTF_8)).toString() + ":"

    fun read(key: String): String? = preferences.getString(prefix + key, null)
    fun write(key: String, value: String): Boolean = preferences.edit().putString(prefix + key, value).commit()

    companion object {
        fun current(context: Context): AccountPreferences? {
            val id = AuthSessionRuntime.store(context).read()
                ?.takeIf { it.source == AuthSessionSource.BACKEND }?.userId?.takeIf(String::isNotBlank) ?: return null
            return AccountPreferences(context, id)
        }
    }
}
