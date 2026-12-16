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

internal fun AnalysisResult.toImageExport(
    summaryState: ImageSummaryUiState? = null,
    sourcePreview: String? = null,
    includeScreenImage: Boolean = true,
    includeScreenText: Boolean = true,
    inspectedAt: Instant? = analyzedAt?.let { runCatching { Instant.parse(it) }.getOrNull() },
): ResultImageExport {
    val showsImage = historyType == HistoryType.IMAGE || historyType == HistoryType.SCREEN && includeScreenImage
    val showsText = historyType == HistoryType.TEXT || historyType == HistoryType.SCREEN && includeScreenText
    val originals = buildList {
        addAll(listOfNotNull(sourceText, sourcePreview, sourceUrl))
        if (historyType == HistoryType.PHONE) add(targetLabel)
        extractedPhoneNumbers.forEach {
            add(it.phoneNumber)
            add(it.displayNumber)
        }
    }.filter(String::isNotBlank).distinct().sortedByDescending(String::length)
    val sourcePairs = listOfNotNull(sourceText, sourcePreview).flatMap { source ->
        words.findAll(source).map { it.value }.zipWithNext().toList()
    }.toSet()

    fun redact(value: String): String {
        val exact = originals.fold(value) { text, original -> text.replace(original, REDACTED) }
        val masked = phoneNumber.replace(webAddressOrEmail.replace(identifier.replace(exact, REDACTED), REDACTED), REDACTED)
        val matches = words.findAll(masked).toList()
        val excerpts = mutableListOf<IntRange>()
        matches.zipWithNext().forEach { (first, second) ->
            if ((first.value to second.value) in sourcePairs) {
                val previous = excerpts.lastOrNull()
                if (previous != null && first.range.first <= previous.last) {
                    excerpts[excerpts.lastIndex] = previous.first..second.range.last
                } else {
                    excerpts.add(first.range.first..second.range.last)
                }
            }
        }
        return excerpts.asReversed().fold(masked) { text, range -> text.replaceRange(range, REDACTED) }
    }

    fun MutableList<String>.addSection(title: String, values: List<String>) {
        val content = values.filter(String::isNotBlank).map(::redact).distinct()
        if (content.isNotEmpty()) {
            add(title)
            addAll(content)
        }
    }

    val lines = buildList {
        if (showsImage) {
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
            val completed = (if (summaryState == null) initialImageSummary() else summaryState.result)
                as? ImageSummaryResult.Completed
            val details = completed?.details
            addSection("분석 요약", listOfNotNull(completed?.text?.takeIf(String::isNotBlank) ?: summary))
            addSection("판단 근거", buildList {
                addAll(details?.detailedReasons.orEmpty().flatMap { listOf(it.title, it.description) })
                addAll(imageGenerationDetails?.reasons.orEmpty())
                addAll(imageManipulationDetails?.reasons.orEmpty())
                addAll(evidence.flatMap { listOf(it.title, it.description) })
            })
            addSection("권장 대응 방법", details?.actionGuides.orEmpty().flatMap {
                listOf(it.title, it.description)
            } + guidance)
        }
        if (showsText) {
            add("텍스트 피싱 판정 · ${textDisplayRiskLevel(textDecision).label}")
            textRiskScore?.let { add("텍스트 위험 점수 · ${formatTextRiskScore(it)}") }
            val isScreen = historyType == HistoryType.SCREEN
            val textEvidence = if (isScreen) screenTextEvidence else evidence
            addSection("분석 요약", listOfNotNull(textSummary ?: summary.takeUnless { isScreen }, keyFinding))
            addSection("판단 근거", textEvidence.flatMap { listOf(it.title, it.description) })
            addSection("권장 대응 방법", guidance.takeUnless { isScreen }.orEmpty() + listOfNotNull(textResponseAdvice()))
        }
        if (historyType != HistoryType.IMAGE && historyType != HistoryType.TEXT && historyType != HistoryType.SCREEN) {
            add("${historyType.label} 검사 판정 · ${riskLevel.label}")
            addScore("사기 위험 점수", fraudScore)
            addScore("AI 분석 점수", aiScore)
            addSection("분석 요약", listOfNotNull(summary, keyFinding))
            addSection("판단 근거", evidence.flatMap { listOf(it.title, it.description) })
            addSection("권장 대응 방법", guidance)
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

private const val REDACTED = "[가림]"
private val words = Regex("""[\p{L}\p{N}]+""")
private val identifier = Regex("""(?<!\d)\d{6}-\d{7}(?!\d)""")
private val phoneNumber = Regex(
    """(?<!\d)(?:(?:\+82[ .-]?(?:0[ .-]?)?|\(?0)(?:1[016-9]|2|[3-6][1-5]|50\d?|60|70|80)\)?[ .-]?\d{3,4}[ .-]?\d{4}|1[568]\d{2}[ .-]?\d{4})(?!\d)""",
)
private val webAddressOrEmail = Regex(
    """(?i)(?:https?://|www\.)[^\s<>"]+|[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}""",
)

private val inspectionTimeFormat = DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm")

@Composable
internal fun ResultImageExportContent(export: ResultImageExport) {
    export.inspectedAt?.let {
        Text("검사 일시 · ${inspectionTimeFormat.format(it.atZone(ZoneId.systemDefault()))}", color = BrandInk)
    }
    export.lines.forEach { Text(it, color = BrandInk) }
}
