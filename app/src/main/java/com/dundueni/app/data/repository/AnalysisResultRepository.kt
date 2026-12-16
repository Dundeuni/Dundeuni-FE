package com.dundueni.app.data.repository

import com.dundueni.app.data.model.AnalysisResult
import com.dundueni.app.data.model.ImageAnalysisSummary
import okhttp3.MultipartBody

/** ViewModel에 실제 Repository 또는 Fake를 주입하기 위한 최소 계약입니다. */
/**
 * 검사 상태 계층이 분석 처리에 요구하는 최소 동작을 정의한다.
 * 입력은 준비된 이미지 Part이고, 출력은 앱 내부의 AnalysisResult다.
 * ViewModel은 HTTP 응답이나 JSON 처리 방법을 알 필요가 없다.
 * 구현체를 전달받는 구조라 테스트에서는 별도의 결과 제공자로 바꿀 수 있다.
 */
fun interface AnalysisResultRepository {
    suspend fun analyzeResult(image: MultipartBody.Part): AnalysisResult

    suspend fun analyzeResult(
        image: MultipartBody.Part,
        historyConsent: String?,
        idempotencyKey: String,
    ): AnalysisResult = analyzeResult(image)

    suspend fun findResult(analysisId: String): AnalysisResult =
        throw UnsupportedOperationException("Analysis lookup is unavailable")

    suspend fun findImageSummary(analysisId: String): ImageSummaryResult = ImageSummaryResult.Unavailable
}

sealed interface ImageSummaryResult {
    data object Pending : ImageSummaryResult
    data class Completed(val details: ImageAnalysisSummary) : ImageSummaryResult {
        constructor(text: String) : this(ImageAnalysisSummary(summaryStatus = "COMPLETED", summary = text))

        val text: String? get() = details.summary
    }
    data object Failed : ImageSummaryResult
    data object Unavailable : ImageSummaryResult
    data object LookupError : ImageSummaryResult
}

internal fun ImageAnalysisSummary?.toImageSummaryResult(): ImageSummaryResult = when (this?.summaryStatus) {
    "COMPLETED" -> ImageSummaryResult.Completed(this)
    "PENDING" -> ImageSummaryResult.Pending
    "FAILED" -> ImageSummaryResult.Failed
    else -> ImageSummaryResult.Unavailable
}

/** Preserve the POST ID even when the first detail lookup fails. */
suspend fun AnalysisResultRepository.findResultForDisplay(
    analysisId: String,
    expectedType: String? = null,
    allowedSources: Set<String?>? = null,
): AnalysisResult = try {
    val detail = findResult(analysisId)
    if (detail.analysisId != analysisId || detail.status != "COMPLETED" ||
        (expectedType != null && detail.type != expectedType) ||
        (allowedSources != null && detail.sourceType !in allowedSources)) {
        throw com.dundueni.app.data.remote.api.AnalysisProtocolException("Unexpected analysis detail")
    }
    detail
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (pending: AnalysisNotCompletedException) {
    throw pending
} catch (error: Exception) {
    throw AnalysisLookupException(analysisId, error)
}

class AnalysisLookupException(val analysisId: String, cause: Exception) :
    java.io.IOException("Analysis detail lookup failed", cause)
