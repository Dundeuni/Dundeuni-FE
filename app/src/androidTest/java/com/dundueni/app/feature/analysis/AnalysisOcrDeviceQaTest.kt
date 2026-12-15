package com.dundueni.app.feature.analysis

import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MultipartBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisOcrDeviceQaTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val processor get() = AnalysisInputProcessor(context.contentResolver, context.cacheDir)

    @Test fun bundledKoreanOcrReturnsNormalizedBoundsForSyntheticHangul() = runBlocking {
        val capture = File.createTempFile("ocr-qa-", ".png", context.cacheDir)
        val bitmap = Bitmap.createBitmap(960, 360, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bitmap).apply {
                drawColor(Color.WHITE)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK
                    textSize = 64f
                }
                drawText("한글 인식 화면 검사", 70f, 130f, paint)
                drawText("합성 이미지 검증", 70f, 235f, paint)
            }
            capture.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        try {
            val bounds = withTimeout(25_000) { processor.detectScreenText(capture) }
            assertTrue(bounds.isNotEmpty())
            assertTrue(bounds.all {
                it.left >= 0f && it.top >= 0f && it.right <= 1f && it.bottom <= 1f &&
                    it.width() > 0f && it.height() > 0f
            })
        } finally {
            capture.delete()
        }
    }

    @Test fun cropIncludesOnlyRoundedPixelRegionAndPadsEachSmallAxisWithWhite() = runBlocking {
        val width = 61
        val height = 53
        val selected = listOf(Rect(0, 0, 17, 35), Rect(24, 40, 61, 53), Rect(7, 6, 45, 46))
        for (rect in selected) {
            withImage(width, height, Bitmap.CompressFormat.PNG) { x, y ->
                if (rect.contains(x, y)) Color.rgb(x, y, 45) else Color.MAGENTA
            }.use { capture ->
                val bounds = RectF(
                    (rect.left + 0.2f) / width, (rect.top + 0.2f) / height,
                    (rect.right - 0.2f) / width, (rect.bottom - 0.2f) / height,
                )
                val part = processor.prepareScreenTextRegion(capture.file, bounds)
                val decoded = decode(part)
                try {
                    assertEquals("image/png", part.body.contentType().toString())
                    assertEquals(maxOf(32, rect.width()), decoded.width)
                    assertEquals(maxOf(32, rect.height()), decoded.height)
                    val left = (decoded.width - rect.width()) / 2
                    val top = (decoded.height - rect.height()) / 2
                    for (y in 0 until decoded.height) for (x in 0 until decoded.width) {
                        val sourceX = x - left + rect.left
                        val sourceY = y - top + rect.top
                        val expected = if (rect.contains(sourceX, sourceY)) Color.rgb(sourceX, sourceY, 45)
                            else Color.WHITE
                        assertEquals("pixel ($x, $y) for $rect", expected, decoded.getPixel(x, y))
                    }
                } finally {
                    decoded.recycle()
                }
            }
        }
    }

    private fun decode(part: MultipartBody.Part): Bitmap {
        val bytes = Buffer().also { part.body.writeTo(it) }.readByteArray()
        return checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    }

    private fun withImage(
        width: Int, height: Int, format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG,
        pixel: (Int, Int) -> Int,
    ): ImageFile {
        val file = File.createTempFile("qa-image-", ".tmp", context.cacheDir)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until height) for (x in 0 until width) bitmap.setPixel(x, y, pixel(x, y))
            file.outputStream().use { check(bitmap.compress(format, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        return ImageFile(file)
    }

    private class ImageFile(val file: File) : AutoCloseable {
        override fun close() { file.delete() }
    }
}
