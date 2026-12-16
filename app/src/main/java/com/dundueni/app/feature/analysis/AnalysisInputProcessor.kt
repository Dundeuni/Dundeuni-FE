package com.dundueni.app.feature.analysis

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.dundueni.app.data.image.ImageUploadPreprocessor
import com.dundueni.app.data.remote.api.PhotoBox
import com.dundueni.app.data.remote.api.PhotoImage
import com.dundueni.app.data.image.ImageMemoryException
import com.dundueni.app.data.model.PreprocessedImage
import com.dundueni.app.data.image.ImagePreprocessor
import com.dundueni.app.data.model.ImageInput
import com.dundueni.app.data.remote.api.AnalysisApiContract
import com.dundueni.app.data.remote.network.ImageMultipartFactory
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MultipartBody
import okio.Buffer
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

data class PreparedPhotoUpload(
    val part: MultipartBody.Part,
    val preview: Bitmap,
    val captureFile: File? = null,
)

/** 두 입력을 동일한 전처리/Multipart 경로로 연결합니다. Bitmap 소유권은 호출자에게 있습니다. */
/**
 * 사진 URI·캡처 Bitmap·저장된 PNG를 분석 요청에 사용할 이미지로 준비한다.
 * 입력 출처가 달라도 Repository에는 같은 Multipart Part를 넘길 수 있게 한다.
 * 파일 정보 확인과 본문 생성은 전처리기와 Multipart Factory에 맡긴다.
 * 화면이 멈추지 않도록 준비 작업은 파일 작업용 IO 영역에서 수행한다.
 * 준비된 Part는 ViewModel이 받아 Repository에 전달한다.
 */
class AnalysisInputProcessor(contentResolver: ContentResolver, cacheDirectory: File) {
    private val preprocessor = ImagePreprocessor(contentResolver)
    private val multipartFactory = ImageMultipartFactory(contentResolver, cacheDirectory)

    suspend fun prepare(input: ImageInput): MultipartBody.Part = withContext(Dispatchers.IO) {
        multipartFactory.createPart(preprocessor.preprocess(input), AnalysisApiContract.IMAGE_FIELD)
    }

    /** 저장된 캡처 PNG도 같은 크기 검증/변환 정책을 적용합니다. */
    suspend fun prepareCaptureFile(file: File): MultipartBody.Part = withContext(Dispatchers.IO) {
        // 10 MiB 이하면 원본 PNG를 유지하고, 초과하면 JPEG 90/85를 시도한다.
        check(file.isFile) { "Capture file is missing" }
        multipartFactory.createPart(
            PreprocessedImage.PhotoPicker(Uri.fromFile(file), "image/png", "capture.png", file.length()),
            AnalysisApiContract.IMAGE_FIELD
        )
    }

    suspend fun preparePhotoUpload(input: ImageInput): PreparedPhotoUpload = withContext(Dispatchers.IO) {
        recoverImageMemory {
            val part = multipartFactory.createPart(preprocessor.preprocess(input), AnalysisApiContract.IMAGE_FIELD)
            PreparedPhotoUpload(part, preview(part))
        }
    }

    suspend fun prepareCaptureUpload(file: File): PreparedPhotoUpload = withContext(Dispatchers.IO) {
        recoverImageMemory {
            val part = prepareCaptureFile(file)
            PreparedPhotoUpload(part, preview(part), file)
        }
    }

    internal suspend fun detectScreenText(file: File): List<RectF> = withContext(Dispatchers.IO) {
        val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: throw IOException("Cannot read capture")
        val width = bitmap.width
        val height = bitmap.height
        val text = recognizeScreenText(bitmap)
        text.textBlocks.mapNotNull { normalizeScreenTextBounds(it.boundingBox, width, height) }
    }

    private suspend fun recognizeScreenText(bitmap: Bitmap): Text = suspendCancellableCoroutine { continuation ->
        try {
            val input = InputImage.fromBitmap(bitmap, 0)
            val recognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            try {
                recognizer.process(input).addOnCompleteListener { task ->
                    // ML Kit may still read the bitmap after the awaiting coroutine has been cancelled.
                    try {
                        recognizer.close()
                    } finally {
                        bitmap.recycle()
                    }
                    if (task.isSuccessful) {
                        continuation.resume(task.result)
                    } else {
                        continuation.resumeWithException(task.exception ?: IOException("OCR did not complete"))
                    }
                }
            } catch (error: Throwable) {
                recognizer.close()
                throw error
            }
        } catch (error: Throwable) {
            bitmap.recycle()
            continuation.resumeWithException(error)
        }
    }

    internal suspend fun prepareScreenTextRegion(file: File, bounds: RectF): MultipartBody.Part =
        withContext(Dispatchers.IO) { recoverImageMemory { cropScreenText(file, bounds) } }

    @Suppress("DEPRECATION")
    private suspend fun cropScreenText(file: File, bounds: RectF): MultipartBody.Part {
        val decoder = BitmapRegionDecoder.newInstance(file.absolutePath, false)
            ?: throw IOException("Cannot read capture")
        val crop = try {
            val rect = Rect(
                (bounds.left * decoder.width).roundToInt(),
                (bounds.top * decoder.height).roundToInt(),
                (bounds.right * decoder.width).roundToInt(),
                (bounds.bottom * decoder.height).roundToInt(),
            )
            decoder.decodeRegion(rect, null) ?: throw IOException("Cannot crop capture")
        } finally {
            decoder.recycle()
        }
        return try {
            // Pad small text boxes to the upload minimum without including neighboring content.
            val width = crop.width.coerceAtLeast(32)
            val height = crop.height.coerceAtLeast(32)
            if (width == crop.width && height == crop.height) {
                prepare(ImageInput.ScreenCapture(crop))
            } else {
                val padded = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    Canvas(padded).apply {
                        drawColor(Color.WHITE)
                        drawBitmap(
                            crop, ((width - crop.width) / 2).toFloat(),
                            ((height - crop.height) / 2).toFloat(), null,
                        )
                    }
                    prepare(ImageInput.ScreenCapture(padded))
                } finally {
                    padded.recycle()
                }
            }
        } finally {
            crop.recycle()
        }
    }

    private fun preview(part: MultipartBody.Part): Bitmap {
        val bytes = imageBytes(part)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("Unable to display image")
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, previewOptions(bounds.outWidth, bounds.outHeight))
            ?: error("Unable to display image")
        return orient(bitmap, orientation(bytes))
    }

    @Suppress("DEPRECATION")
    internal suspend fun prepareRegionPreview(
        part: MultipartBody.Part,
        image: PhotoImage,
        box: PhotoBox,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val bytes = imageBytes(part)
        val matrix = orientation(bytes)
        val decoder = BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false) ?: return@withContext null
        val bitmap = try {
            val region = encodedImageRegion(decoder.width, decoder.height, matrix, image, box) ?: return@withContext null
            decoder.decodeRegion(region, previewOptions(region.width(), region.height())) ?: return@withContext null
        } finally {
            decoder.recycle()
        }
        orient(bitmap, matrix)
    }

    private fun imageBytes(part: MultipartBody.Part): ByteArray = Buffer().let {
        part.body.writeTo(it)
        it.readByteArray()
    }

    private fun previewOptions(width: Int, height: Int) = BitmapFactory.Options().apply {
        inSampleSize = generateSequence(1) { it * 2 }.first { width / it <= 1200 && height / it <= 1200 }
    }

    private fun orientation(bytes: ByteArray): Matrix {
        val tag = try {
            ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: IOException) {
            ExifInterface.ORIENTATION_NORMAL
        }
        return ImageUploadPreprocessor.orientationMatrix(tag)
    }

    private fun orient(bitmap: Bitmap, matrix: Matrix): Bitmap {
        if (matrix.isIdentity) return bitmap
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, false)
        } finally {
            bitmap.recycle()
        }
    }

    private inline fun <T> recoverImageMemory(block: () -> T): T = try {
        block()
    } catch (error: OutOfMemoryError) {
        throw ImageMemoryException(error)
    }
}

/** Map the server's EXIF-normalized box back to the encoded pixel coordinates. */
internal fun encodedImageRegion(width: Int, height: Int, orientation: Matrix, image: PhotoImage, box: PhotoBox): Rect? {
    val full = RectF(0f, 0f, width.toFloat(), height.toFloat())
    orientation.mapRect(full)
    if (full.width().roundToInt() != image.width || full.height().roundToInt() != image.height ||
        box.left !in 0 until image.width || box.top !in 0 until image.height ||
        box.width !in 1..(image.width - box.left) || box.height !in 1..(image.height - box.top)
    ) return null

    val crop = RectF(
        full.left + box.left, full.top + box.top,
        full.left + box.left + box.width, full.top + box.top + box.height,
    )
    val inverse = Matrix()
    if (!orientation.invert(inverse)) return null
    inverse.mapRect(crop)
    return Rect(crop.left.roundToInt(), crop.top.roundToInt(), crop.right.roundToInt(), crop.bottom.roundToInt())
}

internal fun normalizeScreenTextBounds(bounds: Rect?, width: Int, height: Int): RectF? {
    val box = bounds?.let(::Rect) ?: return null
    if (box.isEmpty || !box.intersect(0, 0, width, height)) return null
    return RectF(
        box.left.toFloat() / width,
        box.top.toFloat() / height,
        box.right.toFloat() / width,
        box.bottom.toFloat() / height,
    )
}
