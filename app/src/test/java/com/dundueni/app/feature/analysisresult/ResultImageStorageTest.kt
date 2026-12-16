package com.dundueni.app.feature.analysisresult

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.MediaStore.Images.Media
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.dundueni.app.data.model.ImageActionGuide
import com.dundueni.app.data.model.ImageAnalysisSummary
import com.dundueni.app.data.model.ImageDetailedReason
import com.dundueni.app.feature.history.HistoryType
import com.dundueni.app.ui.theme.DundueniFETheme
import com.dundueni.app.ui.theme.LocalEasyMode
import com.dundueni.app.ui.theme.SoftBlue
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35])
class ResultImageStorageTest {
    @get:Rule val compose = createComposeRule()

    @Test
    @Config(sdk = [35])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun imageResultSaveRendersInspectedImageAndContentBelowTheViewport() {
        val context = RuntimeEnvironment.getApplication()
        val provider = StorageProvider(context.cacheDir, context.contentResolver, false)
        provider.attachInfo(context, ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", provider)
        val inspected = Bitmap.createBitmap(40, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        val result = AnalysisResult(
            "image-id", RiskLevel.SAFE, "", historyType = HistoryType.IMAGE,
            imageModelResult = true, imageOverallDecision = "NO_CLEAR_SIGNAL", imageGenerationDisplayScore = 71.0,
            imageSummary = ImageAnalysisSummary(
                summaryStatus = "COMPLETED", summary = "분석 요약 본문",
                detailedReasons = List(8) { ImageDetailedReason("GENERATION", "분석 근거 ${it + 1}", "판단 내용") },
                actionGuides = listOf(ImageActionGuide("대응 수칙 제목", "대응 수칙 본문")),
                reassurance = "안심 조언 본문",
            ),
        )
        compose.setContent {
            DundueniFETheme {
                CompositionLocalProvider(LocalEasyMode provides true) {
                    AnalysisResultScreen(result, onAction = {}, inspectedImage = inspected)
                }
            }
        }
        val viewport = compose.onRoot().fetchSemanticsNode().boundsInRoot
        compose.onNodeWithContentDescription("검사 대상 이미지").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("안심 조언 본문").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("검사 결과 이미지 저장하기").performScrollTo().performClick()
        compose.waitUntil(10_000) { provider.published }
        val exported = requireNotNull(BitmapFactory.decodeFile(provider.file.path))
        try {
            assertEquals(720, exported.width)
            assertTrue(exported.height > viewport.height * exported.width / viewport.width)
            val center = exported.width / 2
            assertTrue((0 until exported.height / 2).any { exported.getPixel(center, it) == Color.MAGENTA })
            assertTrue((exported.height * 4 / 5 until exported.height).any { exported.getPixel(center, it) == SoftBlue.toArgb() })
            assertFalse((0 until exported.height).any { exported.getPixel(center, it) == SaveResultImageColor.toArgb() })
        } finally {
            exported.recycle()
        }
    }

    @Test fun savesPngToTheDundueniAlbumAndPublishesItOnScopedStorage() {
        val provider = saveWithProvider()
        assertEquals("image/png", provider.inserted.getAsString(Media.MIME_TYPE))
        assertTrue(provider.inserted.getAsString(Media.DISPLAY_NAME).endsWith(".png"))
        if (Build.VERSION.SDK_INT >= 29) {
            assertEquals("Pictures/Dundueni/", provider.inserted.getAsString(Media.RELATIVE_PATH))
            assertEquals(1, provider.inserted.getAsInteger(Media.IS_PENDING).toInt())
            assertEquals(0, provider.updated?.getAsInteger(Media.IS_PENDING)?.toInt())
        } else {
            assertTrue(provider.file.parentFile?.path.orEmpty().replace(File.separatorChar, '/').endsWith("/Pictures/Dundueni"))
        }
        assertTrue(provider.file.length() > 0)
        assertFalse(provider.deleted)
    }

    @Test fun clearsIncompleteMediaStoreEntryAndFileWhenWritingFails() {
        val provider = saveWithProvider(failWrite = true)
        assertTrue(provider.deleted)
        assertFalse(provider.file.exists())
    }

    private fun saveWithProvider(failWrite: Boolean = false): StorageProvider {
        val context = RuntimeEnvironment.getApplication()
        val provider = StorageProvider(context.cacheDir, context.contentResolver, failWrite)
        provider.attachInfo(context, ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", provider)
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        try {
            if (failWrite) {
                assertThrows(IOException::class.java) { saveResultPng(context, bitmap) }
            } else {
                saveResultPng(context, bitmap)
            }
        } finally {
            bitmap.recycle()
        }
        return provider
    }

    @Suppress("DEPRECATION")
    private class StorageProvider(
        private val cacheDir: File,
        private val resolver: ContentResolver,
        private val failWrite: Boolean,
    ) : ContentProvider() {
        lateinit var inserted: ContentValues
        lateinit var file: File
        @Volatile var published = false
        var updated: ContentValues? = null
        var deleted = false

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            inserted = ContentValues(requireNotNull(values))
            file = inserted.getAsString(Media.DATA)?.let(::File) ?: File.createTempFile("result", ".png", cacheDir)
            val row = uri.buildUpon().appendPath("1").build()
            shadowOf(resolver).registerOutputStreamSupplier(row) {
                if (failWrite) {
                    object : FileOutputStream(file) {
                        override fun close() {
                            super.close()
                            throw IOException("Simulated write error")
                        }
                    }
                } else {
                    FileOutputStream(file)
                }
            }
            return row
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int {
            updated = ContentValues(requireNotNull(values))
            published = true
            return 1
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int {
            deleted = true
            if (Build.VERSION.SDK_INT >= 29) file.delete()
            return 1
        }

        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun query(
            uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?,
        ): Cursor? = null
    }
}
