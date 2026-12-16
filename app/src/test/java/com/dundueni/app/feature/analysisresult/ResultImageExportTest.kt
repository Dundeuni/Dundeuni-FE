package com.dundueni.app.feature.analysisresult

import com.dundueni.app.data.model.ImageActionGuide
import com.dundueni.app.data.model.ImageAnalysisSummary
import com.dundueni.app.data.model.ImageDetailedReason
import com.dundueni.app.data.repository.ImageSummaryResult
import com.dundueni.app.data.repository.toImageSummaryResult
import com.dundueni.app.feature.analysis.ScreenResultType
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
        assertEquals(listOf("텍스트 피싱 판정 · 주의", "텍스트 위험 점수 · 0.91", "권장 대응 방법",
            "송금하거나 개인정보를 보내기 전에 발신자를 공식 연락처로 확인해 주세요."),
            screen.toImageExport(includeScreenImage = false).lines)
    }

    @Test fun historyExportIncludesMaskedBodyAndNeverIncludesOriginalInput() {
        val text = AnalysisResult(
            "text-id", RiskLevel.CAUTION, "결제 요청", historyType = HistoryType.TEXT,
            sourceText = "원래 입력한 민감한 본문", maskedText = "연락처 010-****-5678, 추가 확인",
        )
        val lines = text.toImageExport().lines
        assertTrue("연락처 010-****-5678, 추가 확인" in lines)
        assertTrue(lines.none { it.contains(requireNotNull(text.sourceText)) })
        assertTrue(text.copy(maskedText = null).toImageExport().lines.none { it.contains("010-****-5678") })
    }

    @Test fun exportsTextRiskScoreRoundedToTwoDecimalPlaces() {
        val text = AnalysisResult("text-id", RiskLevel.UNKNOWN, "", historyType = HistoryType.TEXT)
        val examples = listOf(
            0.534355353 to "0.53",
            0.876543211 to "0.88",
            0.535 to "0.54",
            0.1 to "0.10",
            0.0 to "0.00",
            1.0 to "1.00",
        )
        examples.forEach { (score, expected) ->
            assertTrue("텍스트 위험 점수 · $expected" in text.copy(textRiskScore = score).toImageExport().lines)
        }
        assertFalse(text.toImageExport().lines.any { it.startsWith("텍스트 위험 점수") })
    }

    @Test fun retainsCompletedImageDetailsAndMasksKnownPrivateValues() {
        val result = image.copy(sourceText = "전체 검사 원문 조각", sourceUrl = "https://example.invalid/private")
        val details = ImageAnalysisSummary(
            summaryStatus = "COMPLETED",
            summary = "개인정보 요청 감지: 원문 조각",
            detailedReasons = listOf(ImageDetailedReason("SIGNAL", "긴급성 강조", "연락처 010-1234-5678")),
            actionGuides = listOf(ImageActionGuide("발신자 확인", "https://example.invalid/private 접속 금지")),
        )
        val state = ImageSummaryUiState(details.toImageSummaryResult(), checking = false)
        val lines = result.toImageExport(summaryState = state).lines
        assertTrue("개인정보 요청 감지: [가림]" in lines)
        assertTrue("긴급성 강조" in lines)
        assertTrue("연락처 [가림]" in lines)
        assertTrue("발신자 확인" in lines)
        assertTrue("[가림] 접속 금지" in lines)
    }

    @Test fun redactsFullResultSummaryAndReassurance() {
        val details = ImageAnalysisSummary(
            summaryStatus = "COMPLETED",
            summary = "문장 일부가 유출됐어요",
            reassurance = "010-1234-5678 또는 abc@example.com은 공유하지 마세요.",
        )
        val result = image.copy(sourceText = "개인정보 문장 일부가 포함됨", imageSummary = details)
        val redaction = ResultImageRedaction(result)
        val expected = details.copy(
            summary = "[가림] 유출됐어요",
            reassurance = "[가림] 또는 [가림]은 공유하지 마세요.",
        )
        assertEquals(expected, redaction.result().imageSummary)
        val state = ImageSummaryUiState(ImageSummaryResult.Completed(details), checking = false)
        assertEquals(state.copy(result = ImageSummaryResult.Completed(expected)), redaction.summaryState(state))
    }

    @Test fun retainsOnlyParseableInspectionTimes() {
        assertEquals(Instant.EPOCH, image.copy(analyzedAt = Instant.EPOCH.toString()).toImageExport().inspectedAt)
        assertNull(image.copy(analyzedAt = "invalid").toImageExport().inspectedAt)
    }
}
