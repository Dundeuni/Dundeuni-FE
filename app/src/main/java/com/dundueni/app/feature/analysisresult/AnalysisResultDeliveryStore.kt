package com.dundueni.app.feature.analysisresult

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.dundueni.app.feature.analysis.AnalysisUiState
import com.google.gson.Gson
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID
import java.util.concurrent.TimeUnit

internal data class AnalysisResultDelivery(
    val resultJson: String? = null,
    val screen: AnalysisUiState.ScreenSuccess? = null,
)

/** Result delivery survives recreation while the app's temporary cache entry is available. */
internal class AnalysisResultDeliveryStore(cacheDir: File, owner: String? = null) {
    private val directory = File(cacheDir, "analysis-result-delivery").let { root ->
        if (owner == null) root else File(root, UUID.fromString(owner).toString())
    }
    private val gson = Gson()

    fun write(delivery: AnalysisResultDelivery, key: String = UUID.randomUUID().toString()): String {
        val target = file(key)
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Cannot prepare the result cache")
        }
        directory.listFiles()?.filter(::expired)?.forEach { it.delete() }
        writeAtomically(target) { temporary ->
            temporary.bufferedWriter().use { gson.toJson(delivery, it) }
        }
        return key
    }

    fun writeImage(key: String, image: Bitmap) {
        writeAtomically(file(key, "png")) { temporary ->
            temporary.outputStream().use {
                if (!image.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("Cannot cache result image")
            }
        }
    }

    fun readImage(key: String): Bitmap? {
        val source = file(key, "png")
        if (!source.isFile) return null
        if (expired(source)) {
            source.delete()
            return null
        }
        return BitmapFactory.decodeFile(source.path)
    }

    fun discardImage(key: String) {
        file(key, "png").delete()
    }

    private fun writeAtomically(target: File, write: (File) -> Unit) {
        val temporary = File.createTempFile("delivery-", ".tmp", directory)
        try {
            write(temporary)
            Files.move(temporary.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
    }

    fun read(key: String): AnalysisResultDelivery? {
        val source = file(key)
        if (!source.isFile) return null
        if (expired(source)) {
            source.delete()
            return null
        }
        return source.bufferedReader().use { gson.fromJson(it, AnalysisResultDelivery::class.java) }
    }

    private fun file(key: String, extension: String = "json"): File {
        require(UUID.fromString(key).toString() == key)
        return File(directory, "$key.$extension")
    }

    private fun expired(file: File): Boolean =
        System.currentTimeMillis() - file.lastModified() >= TimeUnit.HOURS.toMillis(24)
}
