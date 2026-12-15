package com.dundueni.app.feature.analysisresult

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.dundueni.app.data.repository.ImageSummaryResult
import com.dundueni.app.feature.analysis.ScreenResultType
import com.dundueni.app.feature.analysis.textDisplayRiskLevel
import com.dundueni.app.feature.history.HistoryRecord
import com.dundueni.app.feature.history.HistoryType
import com.dundueni.app.ui.theme.BrandInk
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun AnalysisResult.waitsForImageSummary(
    state: ImageSummaryUiState?,
    screenResultType: ScreenResultType?,
): Boolean {
    val showsImage = historyType == HistoryType.IMAGE ||
        historyType == HistoryType.SCREEN && screenResultType != ScreenResultType.TEXT
    return showsImage && (state?.checking ?: (initialImageSummary() == ImageSummaryResult.Pending))
}

internal data class ResultImageExport(val inspectedAt: Instant?, val lines: List<String>)

// Only fixed labels, verdicts, bounded scores and a parsed timestamp reach the export renderer.
// Free text from any result or history record can quote private inputs, including partial OCR.
internal fun AnalysisResult.toImageExport(
    includeScreenImage: Boolean = true,
    includeScreenText: Boolean = true,
    inspectedAt: Instant? = analyzedAt?.let { runCatching { Instant.parse(it) }.getOrNull() },
): ResultImageExport {
    val lines = buildList {
        if (historyType == HistoryType.IMAGE || historyType == HistoryType.SCREEN && includeScreenImage) {
            val level = when (imageOverallDecision) {
                "GENERATION_OR_MANIPULATION_SUSPECTED" -> RiskLevel.DANGER
                "INCONCLUSIVE" -> RiskLevel.CAUTION
                "NO_CLEAR_SIGNAL" -> RiskLevel.SAFE
                else -> if (historyType == HistoryType.IMAGE) riskLevel else RiskLevel.UNKNOWN
            }
            add("이미지 생성·변조 판정 · ${level.label}")
            imageDecisionLabel(imageGenerationDecision, generation = true)?.let { add(it) }
            imageDecisionLabel(imageManipulationDecision, generation = false)?.let { add(it) }
            addScore("AI 생성 점수", imageGenerationDisplayScore)
            addScore("이미지 변조 점수", imageManipulationDisplayScore)
        }
        if (historyType == HistoryType.TEXT || historyType == HistoryType.SCREEN && includeScreenText) {
            add("텍스트 피싱 판정 · ${textDisplayRiskLevel(textDecision).label}")
            addScore("텍스트 위험 점수", textRiskScore?.times(100))
        }
        if (historyType != HistoryType.IMAGE && historyType != HistoryType.TEXT && historyType != HistoryType.SCREEN) {
            add("${historyType.label} 검사 판정 · ${riskLevel.label}")
            addScore("사기 위험 점수", fraudScore)
            addScore("AI 분석 점수", aiScore)
        }
    }
    return ResultImageExport(inspectedAt, lines)
}

internal fun HistoryRecord.toImageExport() = ResultImageExport(
    Instant.ofEpochMilli(savedAt),
    buildList {
        add("${type.label} 검사 판정 · ${riskLevel.label}")
        addScore("사기 위험 점수", fraudScore)
        addScore("AI 분석 점수", aiScore)
        if (aiLikelihood != AiLikelihood.UNKNOWN) add("AI 분석 단계 · ${aiLikelihood.label}")
    },
)

private fun MutableList<String>.addScore(label: String, value: Double?) {
    value?.takeIf { it in 0.0..100.0 }?.let { add("$label · ${formatScore(it)}/100") }
}

private val inspectionTimeFormat = DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm")

@Composable
internal fun ResultImageExportContent(export: ResultImageExport) {
    export.inspectedAt?.let {
        Text("검사 일시 · ${inspectionTimeFormat.format(it.atZone(ZoneId.systemDefault()))}", color = BrandInk)
    }
    export.lines.forEach { Text(it, color = BrandInk) }
}
