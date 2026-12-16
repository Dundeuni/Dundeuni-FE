package com.dundueni.app.data.repository

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.dundueni.app.data.remote.api.HistoryImageApiService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl

internal class HistoryImageRepository(
    private val origin: HttpUrl,
    private val api: HistoryImageApiService,
) {
    suspend fun load(analysisId: String, path: String, thumbnail: Boolean): Bitmap? =
        withContext(Dispatchers.IO) {
            val url = historyImageUrl(origin, analysisId, path, thumbnail) ?: return@withContext null
            val response = api.image(url)
            response.errorBody()?.close()
            response.body()?.use { body ->
                if (response.code() != 200 || body.contentType()?.let { it.type == "image" && it.subtype == "webp" } != true) {
                    return@use null
                }
                val bytes = body.bytes()
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val limit = if (thumbnail) 256 else 1600
                if (bounds.outWidth !in 1..limit || bounds.outHeight !in 1..limit) return@use null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        }
}

internal fun historyImageUrl(
    origin: HttpUrl,
    analysisId: String,
    path: String,
    thumbnail: Boolean,
): HttpUrl? {
    if (!path.startsWith("/api/history/")) return null
    val resolved = origin.resolve(path) ?: return null
    if (resolved.scheme != origin.scheme || resolved.host != origin.host || resolved.port != origin.port ||
        resolved.encodedUsername.isNotEmpty() || resolved.encodedPassword.isNotEmpty() || resolved.fragment != null ||
        resolved.pathSegments != listOf("api", "history", analysisId, "image")
    ) return null
    val validSize = if (thumbnail) resolved.encodedQuery == "size=thumbnail"
        else resolved.encodedQuery == null || resolved.encodedQuery == "size=detail"
    return resolved.takeIf { validSize }
}
