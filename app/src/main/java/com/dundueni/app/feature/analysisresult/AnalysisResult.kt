package com.dundueni.app.feature.analysisresult

import java.util.Locale
import com.dundueni.app.data.model.ExtractedPhoneNumber
import com.dundueni.app.data.model.ImageAnalysisSummary
import com.dundueni.app.data.model.ImageModelDetails
import com.dundueni.app.feature.history.HistoryType

/** The overall verdict comes from the analysis service; the UI never derives it from scores. */
enum class RiskLevel(val label: String) {
    SAFE("안전"), CAUTION("주의"), DANGER("위험"), UNKNOWN("판정 미확정");

    companion object {
        fun fromWireValue(value: String): RiskLevel =
            entries.firstOrNull { it != UNKNOWN && it.name == value.trim().uppercase(Locale.ROOT) }
                ?: throw IllegalArgumentException("지원하지 않는 위험 단계입니다: $value")
    }
}

enum class AiLikelihood(val label: String) {
    LOW("낮음"), MEDIUM("보통"), HIGH("높음"), UNKNOWN("정보 없음")
}

data class RiskEvidence(val title: String, val description: String) {
    init {
        require(title.isNotBlank()) { "근거 제목이 필요합니다." }
        require(description.isNotBlank()) { "근거 설명이 필요합니다." }
    }
}

data class AnalysisResult(
    val id: String,
    val riskLevel: RiskLevel,
    val summary: String,
    val keyFinding: String? = null,
    val guidance: List<String> = emptyList(),
    val fraudLevel: RiskLevel? = null,
    val fraudScore: Double? = null,
    val aiLikelihood: AiLikelihood = AiLikelihood.UNKNOWN,
    val aiRiskLabel: String? = null,
    val aiScore: Double? = null,
    val evidence: List<RiskEvidence> = emptyList(),
    val sourceText: String? = null,
    val sourceUrl: String? = null,
    val targetLabel: String = "수신된 문자 메시지 및 첨부 링크",
    val historyType: HistoryType = HistoryType.UNKNOWN,
    val imageModelResult: Boolean = false,
    val imageOverallDecisionLabel: String? = null,
    val imageGenerationDecision: String? = null,
    val imageGenerationDisplayScore: Double? = null,
    val imageManipulationDecision: String? = null,
    val imageManipulationDisplayScore: Double? = null,
    val textDecision: String? = null,
    val textRiskScore: Double? = null,
    val textSourceType: String? = null,
    val textNeedsReview: Boolean? = null,
    val textReasonCodes: List<String>? = null,
    val textOcrUsed: Boolean? = null,
    val textLimitations: List<String> = emptyList(),
    val imageGenerationDetails: ImageModelDetails? = null,
    val imageManipulationDetails: ImageModelDetails? = null,
    val screenTextEvidence: List<RiskEvidence> = emptyList(),
    val imageOverallDecision: String? = null,
    val imageSummary: ImageAnalysisSummary? = null,
    val extractedPhoneNumbers: List<ExtractedPhoneNumber> = emptyList(),
    val analyzedAt: String? = null,
    val textSummary: String? = null,
    val imagePath: String? = null,
    val thumbnailPath: String? = null,
    val maskedText: String? = null,
) {
    init {
        require(id.isNotBlank()) { "결과 ID가 필요합니다." }
        require(fraudScore == null || fraudScore.isFinite() && fraudScore in 0.0..100.0)
        require(aiScore == null || aiScore.isFinite() && aiScore in 0.0..100.0)
        require(imageGenerationDisplayScore == null || imageGenerationDisplayScore.isFinite() && imageGenerationDisplayScore in 0.0..100.0)
        require(imageManipulationDisplayScore == null || imageManipulationDisplayScore.isFinite() && imageManipulationDisplayScore in 0.0..100.0)
        require(textRiskScore == null || textRiskScore.isFinite() && textRiskScore in 0.0..1.0)
    }
}

enum class ResultAction {
    RETURN, HOME, PROFILE, CALL_FAMILY, SHARE, REPORT, PREVIEW_DOMAIN, ASK_FAMILY, SAVE_HISTORY
}
