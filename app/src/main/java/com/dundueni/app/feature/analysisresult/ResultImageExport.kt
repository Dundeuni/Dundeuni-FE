package com.dundueni.app.feature.analysisresult

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.dundueni.app.data.model.ImageAnalysisSummary
import com.dundueni.app.data.model.ImageModelDetails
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
    val redaction = ResultImageRedaction(this, sourcePreview)

    fun MutableList<String>.addSection(title: String, values: List<String>) {
        val content = values.filter(String::isNotBlank).map(redaction::text).distinct()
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
            if (!isScreen) maskedText?.takeIf(String::isNotBlank)?.let { savedText ->
                add("보관된 검사 대상 문자 (일부 가림)")
                add(redaction.maskIdentifiers(savedText))
            }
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

internal class ResultImageRedaction(private val source: AnalysisResult, sourcePreview: String? = null) {
    private val originals = buildList {
        addAll(listOfNotNull(source.sourceText, sourcePreview, source.sourceUrl))
        if (source.historyType == HistoryType.PHONE) add(source.targetLabel)
        source.extractedPhoneNumbers.forEach {
            add(it.phoneNumber)
            add(it.displayNumber)
        }
    }.filter(String::isNotBlank).distinct().sortedByDescending(String::length)
    private val sourcePairs = listOfNotNull(source.sourceText, sourcePreview).flatMap { original ->
        words.findAll(original).map { it.value }.zipWithNext().toList()
    }.toSet()

    fun maskIdentifiers(value: String): String =
        phoneNumber.replace(webAddressOrEmail.replace(identifier.replace(value, REDACTED), REDACTED), REDACTED)

    fun text(value: String): String {
        val exact = originals.fold(value) { text, original -> text.replace(original, REDACTED) }
        val masked = maskIdentifiers(exact)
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

    fun result(): AnalysisResult = source.copy(
        summary = text(source.summary),
        keyFinding = source.keyFinding?.let(::text),
        guidance = source.guidance.map(::text),
        evidence = source.evidence.map { it.copy(title = text(it.title), description = text(it.description)) },
        sourceText = source.sourceText?.let { REDACTED },
        imageOverallDecisionLabel = source.imageOverallDecisionLabel?.let(::text),
        imageGenerationDetails = source.imageGenerationDetails?.redacted(),
        imageManipulationDetails = source.imageManipulationDetails?.redacted(),
        imageSummary = source.imageSummary?.redacted(),
        textLimitations = source.textLimitations.map(::text),
        extractedPhoneNumbers = source.extractedPhoneNumbers.map { it.copy(displayNumber = REDACTED) },
        screenTextEvidence = source.screenTextEvidence.map {
            it.copy(title = text(it.title), description = text(it.description))
        },
    )

    fun summaryState(state: ImageSummaryUiState?): ImageSummaryUiState? {
        if (state == null) return null
        val completed = state.result as? ImageSummaryResult.Completed ?: return state
        return state.copy(result = ImageSummaryResult.Completed(completed.details.redacted()))
    }

    private fun ImageModelDetails.redacted() = copy(reasons = reasons.map(::text), limitations = limitations.map(::text))

    private fun ImageAnalysisSummary.redacted() = copy(
        summary = summary?.let(::text),
        detailedReasons = detailedReasons.map { it.copy(title = text(it.title), description = text(it.description)) },
        actionGuides = actionGuides.map { it.copy(title = text(it.title), description = text(it.description)) },
        reassurance = reassurance?.let(::text),
    )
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
