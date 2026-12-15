package com.dundueni.app.feature.analysisresult

import com.dundueni.app.data.model.ImageAnalysisSummary
import com.dundueni.app.data.repository.ImageSummaryResult
import com.dundueni.app.feature.analysis.ScreenResultType
import com.dundueni.app.feature.history.HistoryRecord
import com.dundueni.app.feature.history.HistoryType
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResultImageExportTest {
    private val image = AnalysisResult(
        "image-id", RiskLevel.UNKNOWN, "", historyType = HistoryType.IMAGE,
        imageModelResult = true, imageOverallDecision = "INCONCLUSIVE",
        imageGenerationDisplayScore = 76.0,
        imageSummary = ImageAnalysisSummary(summaryStatus = "PENDING"),
    )

    @Test fun blocksExportsWhileCheckingTheVisibleImageSummary() {
        val checking = ImageSummaryUiState(ImageSummaryResult.Pending, checking = true)
        assertTrue(image.waitsForImageSummary(null, null))
        assertTrue(image.waitsForImageSummary(checking, null))
        assertTrue(image.waitsForImageSummary(checking.copy(result = ImageSummaryResult.LookupError), null))
        assertFalse(image.waitsForImageSummary(checking.copy(checking = false), null))
        assertFalse(image.copy(historyType = HistoryType.SCREEN).waitsForImageSummary(checking, ScreenResultType.TEXT))
        assertFalse(image.copy(imageSummary = null).waitsForImageSummary(null, null))
    }

    @Test fun includesOnlyAvailableScreenSections() {
        val screen = image.copy(historyType = HistoryType.SCREEN, textDecision = "phishing", textRiskScore = .91)
        assertEquals(listOf("이미지 생성·변조 판정 · 주의", "AI 생성 점수 · 76/100"),
            screen.toImageExport(includeScreenText = false).lines)
        assertEquals(listOf("텍스트 피싱 판정 · 주의", "텍스트 위험 점수 · 91/100"),
            screen.toImageExport(includeScreenImage = false).lines)
    }

    @Test fun excludesFreeTextEvenWhenItContainsOnlyPartOfTheOriginal() {
        val result = image.copy(
            summary = "part of original", sourceText = "full part of original",
            keyFinding = "000000-0000000", targetLabel = "010-0000-0000",
            imageOverallDecisionLabel = "secret@example.invalid",
            imageSummary = ImageAnalysisSummary("COMPLETED", "https://example.invalid/private"),
        )
        assertEquals(image.toImageExport(), result.toImageExport())
        val record = HistoryRecord("id", RiskLevel.CAUTION, 100, preview = "part of original",
            evidence = listOf("000000-0000000"))
        assertEquals(record.copy(preview = null, evidence = emptyList()).toImageExport(), record.toImageExport())
    }

    @Test fun retainsOnlyParseableInspectionTimes() {
        assertEquals(Instant.EPOCH, image.copy(analyzedAt = Instant.EPOCH.toString()).toImageExport().inspectedAt)
        assertNull(image.copy(analyzedAt = "invalid").toImageExport().inspectedAt)
    }
}
