package com.dundueni.app.feature.analysis

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import androidx.lifecycle.ViewModelStore
import com.dundueni.app.data.image.ImageUploadPreprocessor
import com.dundueni.app.data.model.ImageInput
import com.dundueni.app.data.remote.api.PhotoBox
import com.dundueni.app.data.remote.api.PhotoImage
import com.dundueni.app.data.remote.network.RetrofitClient
import com.dundueni.app.data.repository.AnalysisResultRepository
import com.dundueni.app.data.repository.PhotoSelectionRepository
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AnalysisInputProcessorTest {
    private val context = RuntimeEnvironment.getApplication()
    private val processor = AnalysisInputProcessor(context.contentResolver, context.cacheDir)

    @Test fun previewsAndSelectedRegionsUseNormalizedExifCoordinatesWithoutChangingUploadBytes() = runBlocking {
        val colors = intArrayOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)
        val expected = listOf(
            "0123", "1032", "3210", "2301", "0213", "2031", "3120", "1302",
        )
        val encodedBoxes = listOf(
            Rect(41, 27, 60, 44), Rect(4, 27, 23, 44), Rect(4, 4, 23, 21), Rect(41, 4, 60, 21),
            Rect(43, 25, 60, 44), Rect(43, 4, 60, 23), Rect(4, 4, 21, 23), Rect(4, 25, 21, 44),
        )
        withImage(64, 48) { x, y -> colors[(if (x < 32) 0 else 1) + (if (y < 24) 0 else 2)] }
            .use { photo ->
                for (orientation in 1..8) {
                    ExifInterface(photo.file.path).apply {
                        setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                        saveAttributes()
                    }
                    val upload = processor.preparePhotoUpload(ImageInput.PhotoPicker(Uri.fromFile(photo.file)))
                    val preview = upload.preview
                    val width = if (orientation >= 5) 48 else 64
                    val height = if (orientation >= 5) 64 else 48
                    try {
                        assertEquals("image/jpeg", upload.part.body.contentType().toString())
                        assertArrayEquals(photo.file.readBytes(), Buffer().also { upload.part.body.writeTo(it) }.readByteArray())
                        assertEquals(width, preview.width)
                        assertEquals(height, preview.height)
                        val corners = intArrayOf(
                            preview.getPixel(4, 4), preview.getPixel(width - 5, 4),
                            preview.getPixel(4, height - 5), preview.getPixel(width - 5, height - 5),
                        )
                        corners.forEachIndexed { index, pixel ->
                            assertColorNear(colors[expected[orientation - 1][index].digitToInt()], pixel)
                        }
                        val image = PhotoImage(width, height)
                        val box = PhotoBox(width - 23, height - 21, 19, 17)
                        assertEquals(encodedBoxes[orientation - 1], encodedImageRegion(
                            64, 48, ImageUploadPreprocessor.orientationMatrix(orientation), image, box,
                        ))
                        // Robolectric's region decoder provides the crop dimensions and a blank bitmap.
                        val crop = requireNotNull(processor.prepareRegionPreview(upload.part, image, box))
                        try {
                            assertEquals(19, crop.width)
                            assertEquals(17, crop.height)
                        } finally {
                            crop.recycle()
                        }
                        assertNull(processor.prepareRegionPreview(
                            upload.part, PhotoImage(width, height), PhotoBox(width - 10, 0, 20, 20),
                        ))
                    } finally {
                        preview.recycle()
                    }
                }
            }
    }

    @Test fun ocrBoxesAreClippedWithoutMutatingSourceAndInvalidBoxesAreDropped() {
        val clipped = Rect(-10, 10, 40, 70)
        assertEquals(RectF(0f, 0.2f, 0.4f, 1f), normalizeScreenTextBounds(clipped, 100, 50))
        assertEquals(Rect(-10, 10, 40, 70), clipped)
        assertNull(normalizeScreenTextBounds(Rect(100, 1, 110, 5), 100, 50))
        assertNull(normalizeScreenTextBounds(Rect(6, 2, 6, 9), 100, 50))
        assertNull(normalizeScreenTextBounds(null, 100, 50))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun ocrFailureKeepsPhotoChoicesWhileUploadFailurePreventsSelection() = runBlocking {
        val invalidCapture = File(context.cacheDir, "missing-ocr-input.png")
        val results = AnalysisResultRepository { error("Unexpected analysis") }
        MockWebServer().use { server ->
            val api = RetrofitClient(server.url("/").toString()).photoSelectionApiService
            val store = ViewModelStore()
            Dispatchers.setMain(UnconfinedTestDispatcher())
            try {
                val success = """{"isSuccess":true,"code":"IMAGE_UPLOAD201","result":{
                    "uploadId":"upload","status":"AWAITING_SELECTION",
                    "original":{"elementId":"original","type":"ORIGINAL"},
                    "image":{"width":48,"height":40,"coordinateSpace":"NORMALIZED_IMAGE"},
                    "elements":[{"elementId":"photo","type":"PHOTO_REGION",
                        "bbox":{"left":0,"top":0,"width":20,"height":20}}]}}"""
                withImage(48, 40) { _, _ -> Color.BLUE }.use { image ->
                    for (valid in listOf(false, true)) {
                        val body = if (valid) success else success.replace(
                            "\"elementId\":\"photo\"", "\"elementId\":\"original\"",
                        )
                        server.enqueue(MockResponse().setResponseCode(201).setBody(body))
                        val viewModel = AnalysisViewModel(
                            results, { PhotoSelectionRepository(api, results) }, processor,
                        )
                        store.put("upload-$valid", viewModel)
                        val input = processor.preparePhotoUpload(ImageInput.PhotoPicker(Uri.fromFile(image.file)))
                            .copy(captureFile = invalidCapture)
                        viewModel.uploadPrepared(screenCrop = true) { input }
                        val state = withTimeout(10_000) {
                            viewModel.uiState.first { it is AnalysisUiState.Selection || it is AnalysisUiState.Error }
                        }
                        if (valid) {
                            state as AnalysisUiState.Selection
                            assertTrue(state.textBounds.isEmpty())
                            assertEquals("original", state.upload.original?.elementId)
                            assertEquals("photo", state.regions.single().elementId)
                            assertFalse(input.preview.isRecycled)
                        } else {
                            assertEquals(AnalysisUiState.Error(AnalysisErrorKind.RESPONSE), state)
                        }
                    }
                }
            } finally {
                store.clear()
                Dispatchers.resetMain()
            }
        }
    }

    private fun assertColorNear(expected: Int, actual: Int) {
        assertEquals(Color.red(expected).toDouble(), Color.red(actual).toDouble(), 15.0)
        assertEquals(Color.green(expected).toDouble(), Color.green(actual).toDouble(), 15.0)
        assertEquals(Color.blue(expected).toDouble(), Color.blue(actual).toDouble(), 15.0)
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
