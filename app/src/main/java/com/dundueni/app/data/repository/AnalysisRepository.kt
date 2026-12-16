package com.dundueni.app.data.repository

import com.dundueni.app.data.mapper.toDomain
import com.dundueni.app.data.model.AnalysisResult
import com.dundueni.app.data.remote.api.AnalysisApiService
import com.dundueni.app.data.remote.api.AnalysisQueryApiService
import com.dundueni.app.data.remote.api.AnalysisProtocolException
import com.dundueni.app.data.remote.api.analysisHttpFailure
import com.dundueni.app.data.remote.api.decodeAnalysisResponse
import com.dundueni.app.data.remote.dto.AnalysisResponseDto
import com.dundueni.app.data.remote.dto.AnalysisDetailResponseDto
import com.google.gson.Gson
import com.google.gson.JsonParseException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.MultipartBody
import okhttp3.ResponseBody
import retrofit2.Response

/** Executes image analysis and exposes only completed BE results to the presentation flow. */
class AnalysisRepository(
    private val apiService: AnalysisApiService,
    private val queryApiService: AnalysisQueryApiService? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AnalysisResultRepository {
    suspend fun analyzeImage(
        image: MultipartBody.Part,
        historyConsent: String? = null,
        idempotencyKey: String? = null,
    ): Response<ResponseBody> = apiService.analyzeImage(
        image, historyConsent = historyConsent, idempotencyKey = idempotencyKey,
    )

    /** Transport-level response for callers/tests that need to distinguish completion from pending. */
    suspend fun analyzeResponse(
        image: MultipartBody.Part,
        historyConsent: String? = null,
        idempotencyKey: String? = null,
    ): AnalysisRequestOutcome =
        withContext(Dispatchers.IO) {
            val response = analyzeImage(image, historyConsent, idempotencyKey)
            if (response.code() != HTTP_ACCEPTED) {
                response.body()?.close()
                throw response.analysisHttpFailure()
            }

            val body = response.body() ?: run {
                response.errorBody()?.close()
                throw AnalysisProtocolException("Analysis response body is missing")
            }
            val envelope = body.use { parseEnvelope(it.string()) }
            if (envelope.isSuccess != true) {
                throw AnalysisProtocolException("HTTP 202 response is not marked successful")
            }
            if (envelope.code != SUCCESS_CODE) {
                throw AnalysisProtocolException("Unexpected analysis success code: ${envelope.code}")
            }
            val result = envelope.result
                ?: throw AnalysisProtocolException("Analysis response result is missing")
            when (result.status) {
                AnalysisExecutionStatus.COMPLETED.wireValue -> AnalysisRequestOutcome.Completed(envelope)
                AnalysisExecutionStatus.FAILED.wireValue -> AnalysisRequestOutcome.Failed(envelope)
                AnalysisExecutionStatus.QUEUED.wireValue -> AnalysisRequestOutcome.InProgress(
                    envelope, AnalysisExecutionStatus.QUEUED
                )
                AnalysisExecutionStatus.ANALYZING.wireValue -> AnalysisRequestOutcome.InProgress(
                    envelope, AnalysisExecutionStatus.ANALYZING
                )
                else -> throw AnalysisProtocolException(
                    "Unknown analysis status: ${result.status}", serverStatus = result.status
                )
            }
        }

    /** A pending or failed analysis is never exposed to the UI as a completed result. */
    override suspend fun analyzeResult(image: MultipartBody.Part): AnalysisResult =
        completeAnalysis(analyzeResponse(image))

    override suspend fun analyzeResult(
        image: MultipartBody.Part,
        historyConsent: String?,
        idempotencyKey: String,
    ): AnalysisResult = completeAnalysis(analyzeResponse(image, historyConsent, idempotencyKey))

    private suspend fun completeAnalysis(outcome: AnalysisRequestOutcome): AnalysisResult =
        when (outcome) {
            is AnalysisRequestOutcome.Completed -> {
                val id = outcome.response.result?.analysisId?.takeIf { it.isNotBlank() }
                    ?: throw AnalysisProtocolException("Analysis ID is missing")
                findResultForDisplay(id, expectedType = "IMAGE")
            }
            is AnalysisRequestOutcome.Failed -> {
                val result = outcome.response.result
                val failure = AnalysisFailedException(result?.errorCode, outcome.response.message)
                val id = result?.analysisId?.takeIf { it.isNotBlank() }
                throw if (id != null) AnalysisLookupException(id, failure) else failure
            }
            is AnalysisRequestOutcome.InProgress -> {
                val result = outcome.response.result
                throw AnalysisNotCompletedException(outcome.status, result?.analysisId, result?.errorCode)
            }
        }

    override suspend fun findResult(analysisId: String): AnalysisResult = withContext(ioDispatcher) {
        val api = queryApiService ?: throw AnalysisProtocolException("Analysis lookup is unavailable")
        val response = decodeAnalysisResponse { api.getAnalysis(analysisId) }
        if (response.code() != HTTP_OK) throw response.analysisHttpFailure()
        val envelope: AnalysisDetailResponseDto = response.body()
            ?: throw AnalysisProtocolException("Analysis detail response body is missing")
        if (envelope.isSuccess != true || envelope.code != DETAIL_SUCCESS_CODE) {
            throw AnalysisProtocolException("Analysis detail response is not successful")
        }
        val detail = envelope.result
            ?: throw AnalysisProtocolException("Analysis detail result is missing")
        if (detail.analysisId != analysisId) {
            throw AnalysisProtocolException("Analysis detail ID does not match the request")
        }
        when (detail.status) {
            AnalysisExecutionStatus.COMPLETED.wireValue -> detail.toDomain()
            AnalysisExecutionStatus.QUEUED.wireValue ->
                throw AnalysisNotCompletedException(AnalysisExecutionStatus.QUEUED, analysisId, detail.errorCode)
            AnalysisExecutionStatus.ANALYZING.wireValue ->
                throw AnalysisNotCompletedException(AnalysisExecutionStatus.ANALYZING, analysisId, detail.errorCode)
            AnalysisExecutionStatus.FAILED.wireValue ->
                throw AnalysisFailedException(detail.errorCode, envelope.message)
            else -> throw AnalysisProtocolException("Unknown analysis detail status: ${detail.status}")
        }
    }

    /** Refresh the summary from the same detail resource without starting a new analysis. */
    override suspend fun findImageSummary(analysisId: String): ImageSummaryResult = try {
        val detail = findResult(analysisId)
        if (detail.type == "IMAGE") detail.imageSummary.toImageSummaryResult()
        else ImageSummaryResult.Unavailable
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        ImageSummaryResult.LookupError
    }

    private fun parseEnvelope(json: String): AnalysisResponseDto = try {
        Gson().fromJson(json, AnalysisResponseDto::class.java)
            ?: throw AnalysisProtocolException("Analysis response is empty or null")
    } catch (error: JsonParseException) {
        throw AnalysisProtocolException("Analysis response JSON is invalid", error)
    } catch (error: IllegalStateException) {
        throw AnalysisProtocolException("Analysis response JSON has an invalid shape", error)
    }

    private companion object {
        const val HTTP_ACCEPTED = 202
        const val HTTP_OK = 200
        const val SUCCESS_CODE = "ANALYSIS202"
        const val DETAIL_SUCCESS_CODE = "ANALYSIS200"
    }
}

enum class AnalysisExecutionStatus(val wireValue: String) {
    QUEUED("QUEUED"),
    ANALYZING("ANALYZING"),
    COMPLETED("COMPLETED"),
    FAILED("FAILED")
}

sealed interface AnalysisRequestOutcome {
    val response: AnalysisResponseDto

    data class Completed(override val response: AnalysisResponseDto) : AnalysisRequestOutcome
    data class Failed(override val response: AnalysisResponseDto) : AnalysisRequestOutcome
    data class InProgress(
        override val response: AnalysisResponseDto,
        val status: AnalysisExecutionStatus
    ) : AnalysisRequestOutcome
}

class AnalysisFailedException(
    val errorCode: String?,
    serverMessage: String?
) : IOException(serverMessage ?: "Analysis failed")

class AnalysisNotCompletedException(
    val status: AnalysisExecutionStatus,
    val analysisId: String?,
    val errorCode: String?
) : IOException("Analysis is not completed: ${status.wireValue}")
