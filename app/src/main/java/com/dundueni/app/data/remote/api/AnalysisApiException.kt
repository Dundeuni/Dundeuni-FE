package com.dundueni.app.data.remote.api

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.stream.MalformedJsonException
import com.dundueni.app.data.remote.dto.AnalysisErrorResponseDto
import java.io.EOFException
import java.io.IOException
import retrofit2.Response

internal enum class AnalysisSessionFailure(val userMessage: String) {
    SIGN_IN_REQUIRED("로그인이 필요합니다."),
    CHECK_FAILED("로그인 상태를 확인하지 못했어요. 잠시 후 다시 시도해 주세요."),
    RESUBMIT_REQUIRED("로그인 상태를 갱신했어요. 검사를 다시 요청해 주세요."),
}

internal class AnalysisSessionException(val reason: AnalysisSessionFailure) : IOException(reason.userMessage)

internal fun inspectionAuthMessage(status: Int): String? = when (status) {
    401 -> AnalysisSessionFailure.SIGN_IN_REQUIRED.userMessage
    403 -> "검사에 접근할 권한이 없습니다."
    else -> null
}

/** HTTP failure with the HTTP status and any structured BE error fields preserved. */
class AnalysisHttpException(
    val httpStatus: Int,
    val code: String?,
    val serverMessage: String?
) : IOException(serverMessage ?: "Analysis request failed with HTTP $httpStatus")

/** A successful HTTP response that does not satisfy the documented Analysis envelope. */
class AnalysisProtocolException(
    message: String,
    cause: Throwable? = null,
    val serverStatus: String? = null
) : IOException(message, cause)

internal inline fun <T> decodeAnalysisResponse(request: () -> T): T = try {
    request()
} catch (error: JsonParseException) {
    throw AnalysisProtocolException("Invalid analysis response JSON", error)
} catch (error: MalformedJsonException) {
    throw AnalysisProtocolException("Malformed analysis response JSON", error)
} catch (error: EOFException) {
    throw AnalysisProtocolException("Incomplete analysis response JSON", error)
}

internal fun Response<*>.analysisHttpFailure(): AnalysisHttpException {
    val error = errorBody()?.use { body ->
        val json = body.string()
        try {
            Gson().fromJson(json, AnalysisErrorResponseDto::class.java)
        } catch (_: JsonParseException) {
            null
        }
    }
    return AnalysisHttpException(code(), error?.code, error?.message)
}

/** The client cannot infer acceptance when a create response is missing or inconclusive. */
internal fun Exception.hasUnconfirmedAnalysisSubmission(): Boolean = when (this) {
    is AnalysisSessionException -> false
    is AnalysisHttpException -> when {
        httpStatus in 400..499 -> httpStatus == 408 || httpStatus == 409
        else -> httpStatus != 503 || code != "ANALYSIS503"
    }
    is IOException -> true
    else -> false
}
