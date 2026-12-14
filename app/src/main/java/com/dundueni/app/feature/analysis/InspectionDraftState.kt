package com.dundueni.app.feature.analysis

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import com.dundueni.app.data.auth.AndroidAuthKeys
import com.dundueni.app.data.auth.AuthSessionRuntime
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Rotation keeps the in-memory value. Saved state is encrypted and scoped to the original login. */
class InspectionDraftState internal constructor(
    private val handle: SavedStateHandle,
    private val name: String,
    private val owner: String?,
    private val currentOwner: () -> String?,
    private val key: () -> SecretKey,
) {
    private val encryptedKey = "${name}_ciphertext"
    private val mutable = MutableStateFlow(restore())
    val value = mutable.asStateFlow()

    fun update(text: String) {
        mutable.value = text
        handle.remove<String>(encryptedKey)
        if (owner == null || owner != currentOwner() || text.isEmpty()) return
        val plaintext = text.toByteArray(Charsets.UTF_8)
        if (plaintext.size > 16 * 1024) return
        runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD("$name:$owner".toByteArray(Charsets.UTF_8))
            handle[encryptedKey] = Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(plaintext))
        }
    }

    private fun restore(): String {
        handle.remove<String>(name) // Older versions kept the original input.
        val encrypted = handle.get<String>(encryptedKey) ?: return ""
        if (owner != null && owner == currentOwner()) {
            runCatching {
                val bytes = Base64.getDecoder().decode(encrypted)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
                cipher.updateAAD("$name:$owner".toByteArray(Charsets.UTF_8))
                String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
            }.getOrNull()?.let { return it }
        }
        handle.remove<String>(encryptedKey)
        return ""
    }

    companion object {
        internal fun create(context: Context, handle: SavedStateHandle, name: String) =
            InspectionDraftState(handle, name, AuthSessionRuntime.owner(context),
                { AuthSessionRuntime.owner(context) }, { AndroidAuthKeys.getOrCreateKey("dundeuni_inspection_draft") })
    }
}
