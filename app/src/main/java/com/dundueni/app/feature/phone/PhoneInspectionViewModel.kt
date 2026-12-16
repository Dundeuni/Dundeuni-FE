package com.dundueni.app.feature.phone

import android.app.Application
import com.dundueni.app.data.auth.AuthSessionRuntime
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import com.dundueni.app.feature.analysis.InspectionDraftState
import androidx.lifecycle.viewModelScope
import com.dundueni.app.data.remote.api.AnalysisHttpException
import com.dundueni.app.data.remote.api.AnalysisSessionException
import com.dundueni.app.data.remote.api.inspectionAuthMessage
import com.dundueni.app.data.remote.api.hasUnconfirmedAnalysisSubmission
import com.dundueni.app.data.remote.api.AnalysisProtocolException
import com.dundueni.app.data.remote.api.decodeAnalysisResponse
import com.dundueni.app.data.remote.api.PhoneAnalysisApiService
import com.dundueni.app.data.remote.api.PhoneAnalysisRequestDto
import com.dundueni.app.data.remote.api.PhoneAnalysisResponseDto
import com.dundueni.app.data.repository.HistoryApiRepository
import com.dundueni.app.data.repository.PreparedApiHttpException
import com.dundueni.app.data.repository.PreparedApiProtocolException
import com.dundueni.app.feature.analysis.AnalysisFlowDependencies
import com.dundueni.app.feature.analysisresult.AnalysisResult
import com.dundueni.app.feature.analysisresult.RiskLevel
import com.dundueni.app.feature.history.HistoryType
import com.dundueni.app.feature.history.toRecordDetail
import com.dundueni.app.data.remote.api.HistoryEntryDto
import com.dundueni.app.feature.analysisresult.RiskEvidence
import java.io.IOException
import java.io.InterruptedIOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface PhoneInspectionUiState {
    data object Idle : PhoneInspectionUiState
    data object Loading : PhoneInspectionUiState
    data class Success(val response: PhoneAnalysisResponseDto, val result: AnalysisResult = response.toPb05Result()) : PhoneInspectionUiState
    data class Error(val message: String, val canRetry: Boolean = true) : PhoneInspectionUiState
}

class PhoneInspectionViewModel private constructor(
    application: Application,
    private val phoneApi: () -> PhoneAnalysisApiService,
    private val findPhoneResult: suspend (String) -> AnalysisResult,
    draftState: InspectionDraftState? = null,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, SavedStateHandle())

    constructor(application: Application, savedStateHandle: SavedStateHandle) :
        this(application, AuthSessionRuntime.owner(application), savedStateHandle)

    private constructor(application: Application, owner: String?, savedStateHandle: SavedStateHandle) : this(
        application,
        { AnalysisFlowDependencies.createPhoneApiService(application, owner) },
        { id -> AnalysisFlowDependencies.createDemoPhoneResultRepository(application, owner).detail(id).toPhoneResult() },
        InspectionDraftState.create(application, savedStateHandle, "phoneInput"),
        savedStateHandle,
    )

    private val mutableUiState = MutableStateFlow<PhoneInspectionUiState>(
        if (savedStateHandle.get<Boolean>(INSPECTION_OPEN) == true)
            PhoneInspectionUiState.Error("이전 전화번호 검사 상태를 복구하지 못했어요. 검사 기록을 먼저 확인해 주세요.", canRetry = false)
        else PhoneInspectionUiState.Idle,
    )
    val uiState: StateFlow<PhoneInspectionUiState> = mutableUiState.asStateFlow()
    private val inputDraft = draftState ?: InspectionDraftState.create(application, SavedStateHandle(), "phoneInput")
    val draft = inputDraft.value
    fun updateDraft(value: String) = inputDraft.update(value)

    private var submittedPhone: String? = null
    private var completedAnalysisId: String? = null
    private var requestJob: Job? = null

    fun inspect(phone: String) {
        if (mutableUiState.value != PhoneInspectionUiState.Idle) return
        if (PhoneInputValidator.normalize(phone) == null) return
        startInspection(phone)
    }

    private fun startInspection(phone: String) {
        savedStateHandle[INSPECTION_OPEN] = true
        submittedPhone = phone
        completedAnalysisId = null
        mutableUiState.value = PhoneInspectionUiState.Loading
        requestJob = viewModelScope.launch {
            val next = try {
                val response = decodeAnalysisResponse { phoneApi().analyzePhone(PhoneAnalysisRequestDto(phone)) }
                ensureActive()
                val serverCode = if (response.code() != 201) response.errorBody()?.use { body ->
                    runCatching { org.json.JSONObject(body.string()).optString("code") }.getOrNull()
                } else null
                when (response.code()) {
                    201 -> {
                        val body = response.body()
                        if (body?.isCompleted() == true) {
                            completedAnalysisId = body.analysisId
                            PhoneInspectionUiState.Success(body, lookupPhoneResult(requireNotNull(body.analysisId)))
                        }
                        else {
                            completedAnalysisId = body?.analysisId?.takeIf { id ->
                                runCatching { java.util.UUID.fromString(id).toString().equals(id, ignoreCase = true) }
                                    .getOrDefault(false)
                            }
                            if (completedAnalysisId == null) unknownSubmission()
                            else PhoneInspectionUiState.Error("서버 응답의 검사 완료 상태를 확인하지 못했어요.")
                        }
                    }
                    400 -> PhoneInspectionUiState.Error("전화번호 형식을 확인해 주세요.")
                    401, 403 -> PhoneInspectionUiState.Error(requireNotNull(inspectionAuthMessage(response.code())))
                    429 -> if (serverCode == "USAGE429") {
                        PhoneInspectionUiState.Error("오늘의 전화번호 검사 한도를 모두 사용했어요.", canRetry = false)
                    } else PhoneInspectionUiState.Error("검사를 완료하지 못했어요 (HTTP 429).")
                    500 -> if (serverCode == "APICK_CONFIGURATION_ERROR")
                        PhoneInspectionUiState.Error("전화번호 검사 서버 설정을 확인해 주세요.") else unknownSubmission()
                    503 -> when (serverCode) {
                        "APICK_QUOTA_EXCEEDED" ->
                            PhoneInspectionUiState.Error("전화번호 검사 서비스 사용량이 초과되었어요.", canRetry = false)
                        "APICK_AUTHENTICATION_FAILED" -> PhoneInspectionUiState.Error("전화번호 검사 서비스 인증에 실패했어요.")
                        "EXTERNAL_API_UNAVAILABLE" -> PhoneInspectionUiState.Error("전화번호 검사 서비스를 사용할 수 없어요. 잠시 후 다시 시도해 주세요.")
                        else -> unknownSubmission()
                    }
                    else -> if (AnalysisHttpException(response.code(), serverCode, null).hasUnconfirmedAnalysisSubmission())
                        unknownSubmission() else PhoneInspectionUiState.Error("검사를 완료하지 못했어요 (HTTP ${response.code()}).")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: AnalysisSessionException) {
                PhoneInspectionUiState.Error(error.reason.userMessage)
            } catch (error: AnalysisHttpException) {
                detailHttpError(error.httpStatus, error.code)
            } catch (error: PreparedApiHttpException) {
                detailHttpError(error.httpStatus, error.apiCode)
            } catch (error: Exception) {
                requestError(error)
            }
            ensureActive()
            mutableUiState.value = next
        }
    }

    fun retry() {
        if ((mutableUiState.value as? PhoneInspectionUiState.Error)?.canRetry != true ||
            requestJob?.isActive == true) return
        val id = completedAnalysisId
        if (id == null) { submittedPhone?.let(::startInspection); return }
        mutableUiState.value = PhoneInspectionUiState.Loading
        requestJob = viewModelScope.launch {
            val next = try {
                PhoneInspectionUiState.Success(
                    PhoneAnalysisResponseDto(id, "COMPLETED"), lookupPhoneResult(id),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: AnalysisSessionException) {
                PhoneInspectionUiState.Error(error.reason.userMessage)
            } catch (error: AnalysisHttpException) {
                detailHttpError(error.httpStatus, error.code)
            } catch (error: PreparedApiHttpException) {
                detailHttpError(error.httpStatus, error.apiCode)
            } catch (error: Exception) {
                requestError(error)
            }
            ensureActive()
            mutableUiState.value = next
        }
    }

    private suspend fun lookupPhoneResult(id: String): AnalysisResult {
        val result = decodeAnalysisResponse { findPhoneResult(id) }
        if (result.id != id || result.historyType != HistoryType.PHONE) {
            throw PreparedApiProtocolException("Unexpected phone detail")
        }
        return result
    }

    private fun requestError(error: Exception): PhoneInspectionUiState.Error {
        val reason = when (error) {
            is InterruptedIOException -> "서버 응답 시간이 초과되었어요."
            is AnalysisProtocolException, is PreparedApiProtocolException -> "서버 응답 형식을 확인할 수 없어요."
            is IOException -> "서버에 연결하지 못했어요."
            else -> null
        }
        if (completedAnalysisId == null) return unknownSubmission(reason)
        return PhoneInspectionUiState.Error(
            listOfNotNull("검사 결과를 조회하지 못했어요.", reason, "다시 시도해 주세요.").joinToString(" "),
        )
    }

    private fun unknownSubmission(reason: String? = null) = PhoneInspectionUiState.Error(
        listOfNotNull(reason, "검사 접수 여부를 확인하지 못했어요. 검사 기록을 먼저 확인해 주세요.").joinToString(" "),
        canRetry = false,
    )

    private fun detailHttpError(status: Int, code: String?): PhoneInspectionUiState.Error =
        PhoneInspectionUiState.Error(
            inspectionAuthMessage(status)
                ?: "검사 결과를 조회하지 못했어요 (HTTP $status${code?.let { ", $it" }.orEmpty()}). 다시 시도해 주세요.",
        )

    fun onResultOpenFailure() {
        mutableUiState.value = PhoneInspectionUiState.Error("결과를 임시 보관하지 못했어요. 다시 시도해 주세요.")
    }

    fun dismiss() {
        if (mutableUiState.value != PhoneInspectionUiState.Loading) cancel()
    }

    internal fun cancel() {
        requestJob?.cancel()
        requestJob = null
        submittedPhone = null
        completedAnalysisId = null
        savedStateHandle[INSPECTION_OPEN] = false
        mutableUiState.value = PhoneInspectionUiState.Idle
    }

    companion object {
        private const val INSPECTION_OPEN = "phoneInspectionOpen"

        internal fun forExtractedPhones(
            application: Application,
            phoneApi: (() -> PhoneAnalysisApiService)? = null,
            history: (() -> HistoryApiRepository)? = null,
        ): PhoneInspectionViewModel {
            val owner = AuthSessionRuntime.owner(application)
            return PhoneInspectionViewModel(application, phoneApi ?: {
                AnalysisFlowDependencies.createPhoneApiService(application, owner)
            }, findPhoneResult = { id ->
                (history?.invoke() ?: AnalysisFlowDependencies.createHistoryRepository(application, owner)).detail(id).toRecordDetail().result?.takeIf { it.historyType == HistoryType.PHONE }
                ?: throw PreparedApiProtocolException("Unexpected phone detail")
            })
        }
    }
}

/** Phone POST supplies completion metadata only; no fraud verdict can be inferred. */
internal fun PhoneAnalysisResponseDto.toPb05Result(): AnalysisResult {
    require(isCompleted()) { "Phone analysis is not completed" }
    return AnalysisResult(
        id = requireNotNull(analysisId),
        historyType = HistoryType.PHONE,
        riskLevel = RiskLevel.UNKNOWN,
        summary = "전화번호 검사가 완료되었어요. 서버에서 위험도와 판단 근거를 제공하지 않았어요.",
        targetLabel = "입력한 전화번호",
    )
}

/** Phone verdict and evidence come only from the stored BE detail response. */
internal fun HistoryEntryDto.toPhoneResult(): AnalysisResult {
    require(type == "PHONE" && status == "COMPLETED") { "Unexpected phone detail" }
    val phone = requireNotNull(phoneResult) { "Phone result is missing" }
    val risk = when (phone.riskLevel) {
        "SAFE" -> RiskLevel.SAFE
        "CAUTION" -> RiskLevel.CAUTION
        "DANGER" -> RiskLevel.DANGER
        "UNKNOWN" -> RiskLevel.UNKNOWN
        else -> throw IllegalArgumentException("Unknown phone risk level")
    }
    val reasons = phone.reasons.orEmpty().filter { it.isNotBlank() }
    return AnalysisResult(
        id = requireNotNull(id),
        historyType = HistoryType.PHONE,
        riskLevel = risk,
        summary = "",
        keyFinding = listOfNotNull(phone.spamType?.takeIf { it.isNotBlank() }?.let { "스팸 유형: $it" },
            phone.reportCount?.let { "신고 건수: ${it}건" }).joinToString(" · ").ifBlank { null },
        evidence = reasons.map { RiskEvidence("전화번호 분석 근거", it) },
        targetLabel = phone.phoneNumber.orEmpty(),
        analyzedAt = phone.analyzedAt,
    )
}
