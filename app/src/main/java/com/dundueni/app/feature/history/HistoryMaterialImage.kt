package com.dundueni.app.feature.history

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal data class HistoryMaterialImage(val loading: Boolean = false, val bitmap: Bitmap? = null)

@Composable
internal fun rememberHistoryMaterialImage(
    path: String?,
    expiresAt: Instant?,
    load: (suspend () -> Bitmap?)?,
): HistoryMaterialImage {
    if (path == null || load == null || historyMaterialExpired(expiresAt)) return HistoryMaterialImage()
    var image by remember(path, expiresAt) { mutableStateOf(HistoryMaterialImage(loading = true)) }
    LaunchedEffect(path, expiresAt) {
        image = HistoryMaterialImage(bitmap = try {
            load().takeUnless { historyMaterialExpired(expiresAt) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        })
    }
    return image
}

@Composable
internal fun HistoryThumbnail(
    record: HistoryRecord,
    load: suspend (HistoryRecord) -> Pair<Bitmap, Instant>?,
    fallback: @Composable () -> Unit,
) {
    val path = record.thumbnailPath
    if (path.isNullOrBlank()) {
        fallback()
        return
    }
    val loaded by produceState<Pair<Bitmap, Instant>?>(null, record.id, path) {
        try {
            val image = load(record)
            if (image != null && !historyMaterialExpired(image.second)) {
                value = image
                delay((image.second.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(0))
                value = null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            value = null
        } catch (_: OutOfMemoryError) {
            value = null
        }
    }
    val bitmap = loaded?.takeUnless { historyMaterialExpired(it.second) }?.first
    if (bitmap == null) fallback() else Image(
        bitmap.asImageBitmap(), "검사 이미지 미리보기",
        modifier = Modifier.size(48.dp), contentScale = ContentScale.Fit,
    )
}

internal fun historyMaterialExpired(expiresAt: Instant?): Boolean =
    expiresAt != null && !expiresAt.isAfter(Instant.now())
