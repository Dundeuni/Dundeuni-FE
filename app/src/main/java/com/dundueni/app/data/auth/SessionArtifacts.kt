package com.dundueni.app.data.auth

import android.content.Context
import java.io.File

/** Cache paths are scoped to one login, including separate tasks and process recreation. */
internal object SessionArtifacts {
    const val CAPTURE_ROOT = "analysis_captures"
    private val roots = listOf(CAPTURE_ROOT, "analysis-result-delivery")

    fun directory(context: Context, root: String, owner: String): File {
        require(root in roots)
        require(java.util.UUID.fromString(owner).toString() == owner)
        return File(File(context.cacheDir, root), owner)
    }

    fun discard(context: Context, owner: String) {
        roots.forEach { root -> runCatching { directory(context, root, owner).deleteRecursively() } }
    }

    fun discardUnowned(context: Context, owner: String?) {
        roots.forEach { root ->
            // Captures belong to the current process; a restored task must request sharing again.
            File(context.cacheDir, root).listFiles()
                ?.filter { root == CAPTURE_ROOT || it.name != owner }
                ?.forEach { it.deleteRecursively() }
        }
        context.getSharedPreferences("dundueni_settings", Context.MODE_PRIVATE)
            .edit().remove("family_contacts").apply()
        context.getSharedPreferences("analysis_result_history", Context.MODE_PRIVATE)
            .edit().remove("results").apply()
    }
}
