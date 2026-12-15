package com.dundueni.app.feature.analysisresult

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.platform.app.InstrumentationRegistry
import com.dundueni.app.data.model.ImageAnalysisSummary
import com.dundueni.app.feature.history.HistoryRecord
import com.dundueni.app.feature.history.HistoryRecordDetail
import com.dundueni.app.feature.history.HistoryResultDetail
import com.dundueni.app.feature.history.HistoryType
import com.dundueni.app.ui.theme.DundueniFETheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class ResultPngRoboVerificationTest {
    @org.junit.Before fun installMediaProvider() {
        val provider = MediaProvider()
        val info = android.content.pm.ProviderInfo().apply { authority = "media" }
        provider.attachInfo(context, info)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("media", provider)
    }

    private inner class MediaProvider : android.content.ContentProvider() {
        val files = java.util.concurrent.ConcurrentHashMap<Long, java.io.File>()
        val published = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
        val ids = java.util.concurrent.atomic.AtomicLong()
        override fun onCreate() = true
        override fun getType(uri: android.net.Uri) = "image/png"
        override fun query(uri: android.net.Uri, projection: Array<String>?, selection: String?,
            selectionArgs: Array<String>?, sortOrder: String?): android.database.Cursor {
            return android.database.MatrixCursor(arrayOf("_id")).apply {
                published.forEach { addRow(arrayOf(it)) }
            }
        }
        override fun insert(uri: android.net.Uri, values: android.content.ContentValues?): android.net.Uri {
            val id = ids.incrementAndGet()
            val file = java.io.File.createTempFile("qa-png-", ".png", this@ResultPngRoboVerificationTest.context.cacheDir)
            files[id] = file
            val item = uri.buildUpon().appendPath(id.toString()).build()
            org.robolectric.Shadows.shadowOf(resolver).registerOutputStreamSupplier(item) { file.outputStream() }
            return item
        }
        override fun update(uri: android.net.Uri, values: android.content.ContentValues?, selection: String?,
            selectionArgs: Array<String>?): Int {
            val id = ContentUris.parseId(uri)
            val file = files.getValue(id)
            org.robolectric.Shadows.shadowOf(resolver).registerInputStream(uri, file.inputStream())
            published.add(id)
            return 1
        }
        override fun delete(uri: android.net.Uri, selection: String?, selectionArgs: Array<String>?): Int {
            val id = ContentUris.parseId(uri)
            files.remove(id)?.delete()
            published.remove(id)
            return 1
        }
    }
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver get() = context.contentResolver
    private val immediateSaveLabel = "검사 결과 이미지 저장하기"
    private val safe = AnalysisResult("synthetic", RiskLevel.DANGER, "", historyType = HistoryType.TEXT,
        textDecision = "phishing", textRiskScore = .91, analyzedAt = "2026-01-01T00:00:00Z")
    private val source = "전체 합성 원문조각"
    private val sensitive = safe.copy(
        summary = "개인정보 요청 감지: 합성 원문조각",
        sourceText = source,
        evidence = listOf(RiskEvidence("발신자 정보", "010-0000-0000, 000000-0000000, synthetic@example.invalid")),
        guidance = listOf("접속 금지: https://example.invalid/path"),
    )
    private val redacted = safe.copy(
        summary = "개인정보 요청 감지: [가림]",
        evidence = listOf(RiskEvidence("발신자 정보", "[가림], [가림], [가림]")),
        guidance = listOf("접속 금지: [가림]"),
    )

    @Test fun immediatePngRendersRedactedDetails() {
        val result = mutableStateOf(redacted)
        compose.setContent { DundueniFETheme { AnalysisResultScreen(result.value, {}) } }
        assertSamePng(immediateSaveLabel) { result.value = sensitive }
    }

    @Test fun historyPngRendersRedactedDetails() {
        val record = HistoryRecord("synthetic", RiskLevel.DANGER, 100, HistoryType.TEXT)
        val detail = mutableStateOf(HistoryRecordDetail(record, redacted))
        compose.setContent { DundueniFETheme { HistoryResultDetail(detail.value, {}, onDelete = {}) } }
        assertSamePng(SaveResultImageLabel) {
            detail.value = HistoryRecordDetail(
                record.copy(preview = source), sensitive.copy(sourceText = null),
            )
        }
    }

    @Test fun immediateAndHistorySaveButtonsAreDisabledWhileCheckingSummary() {
        val image = safe.copy(historyType = HistoryType.IMAGE, imageModelResult = true,
            imageSummary = ImageAnalysisSummary(summaryStatus = "PENDING"))
        val showHistory = mutableStateOf(false)
        compose.setContent {
            DundueniFETheme {
                if (showHistory.value) {
                    HistoryResultDetail(
                        HistoryRecordDetail(HistoryRecord("synthetic", RiskLevel.SAFE, 100, HistoryType.IMAGE), image),
                        {}, refreshingImageSummary = true,
                    )
                } else AnalysisResultScreen(image, {})
            }
        }
        compose.onNodeWithText(immediateSaveLabel).assertIsNotEnabled()
        compose.runOnIdle { showHistory.value = true }
        compose.onNodeWithText(SaveResultImageLabel).assertIsNotEnabled()
    }

    private fun assertSamePng(label: String, injectPrivateText: () -> Unit) {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        fun rows(): Set<Long> = buildSet {
            resolver.query(collection, arrayOf("_id"), "relative_path = ? AND mime_type = ? AND is_pending = 0",
                arrayOf("Pictures/Dundueni/", "image/png"), null)!!.use {
                while (it.moveToNext()) add(it.getLong(0))
            }
        }
        val before = rows()
        fun save(previous: Set<Long>): Long {
            compose.onNodeWithText(label).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.waitUntil(10_000) { rows().size > previous.size }
            return (rows() - previous).single()
        }
        fun decode(id: Long): Bitmap =
            resolver.openInputStream(ContentUris.withAppendedId(collection, id))!!.use {
                checkNotNull(BitmapFactory.decodeStream(it))
            }
        try {
            val baseline = save(before)
            compose.runOnIdle(injectPrivateText)
            val actual = save(before + baseline)
            val baselineBitmap = decode(baseline)
            val actualBitmap = decode(actual)
            try {
                assertEquals(720, actualBitmap.width)
                assertTrue("PNG contains drawn content", (0 until actualBitmap.height).any { y ->
                    (0 until actualBitmap.width).any { x -> actualBitmap.getPixel(x, y) != actualBitmap.getPixel(0, 0) }
                })
                assertTrue("Private fields must leave no pixels in the saved image", baselineBitmap.sameAs(actualBitmap))
            } finally {
                baselineBitmap.recycle()
                actualBitmap.recycle()
            }
        } finally {
            (rows() - before).forEach { resolver.delete(ContentUris.withAppendedId(collection, it), null, null) }
        }
    }
}
