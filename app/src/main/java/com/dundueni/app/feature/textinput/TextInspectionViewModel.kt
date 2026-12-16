package com.dundueni.app.feature.textinput

import android.app.Application
import com.dundueni.app.data.auth.AuthSessionRuntime
import androidx.annotation.MainThread
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dundueni.app.data.model.TextAnalysisPhoneNumbers
import com.dundueni.app.data.model.withExtractedPhoneNumbers
import com.dundueni.app.data.remote.api.AnalysisHttpException
import com.dundueni.app.data.remote.api.AnalysisSessionException
import com.dundueni.app.data.remote.api.inspectionAuthMessage
import com.dundueni.app.data.remote.api.AnalysisProtocolException
import com.dundueni.app.data.remote.api.decodeAnalysisResponse
import com.dundueni.app.data.remote.api.hasUnconfirmedAnalysisSubmission
import com.dundueni.app.data.repository.AnalysisLookupException
import com.dundueni.app.data.repository.findResultForDisplay
import kotlinx.coroutines.ensureActive
import com.dundueni.app.data.remote.api.TextAnalysisRequest
import com.dundueni.app.feature.analysis.acceptedTextAnalysis
import com.dundueni.app.feature.analysis.pollPendingInspection
import com.dundueni.app.feature.analysis.toTextResult
import com.dundueni.app.feature.analysis.AnalysisFlowDependencies
import com.dundueni.app.feature.analysis.AnalysisErrorKind
import com.dundueni.app.feature.analysis.AnalysisUiState
import com.dundueni.app.feature.analysis.InspectionDraftState
import com.dundueni.app.data.repository.AnalysisNotCompletedException
import com.dundueni.app.data.repository.AnalysisFailedException
import java.io.IOException
import java.io.InterruptedIOException
import com.dundueni.app.feature.analysisresult.AnalysisResult
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface TextInspectionUiState {
    data object Idle : TextInspectionUiState
    data object InvalidInput : TextInspectionUiState
    data object Loading : TextInspectionUiState
    data class Success(val resultJson: String) : TextInspectionUiState
    data class Pending(val analysisId: String) : TextInspectionUiState
    data object Error : TextInspectionUiState
    data class RequestError(val error: AnalysisUiState.Error) : TextInspectionUiState
    data object Interrupted : TextInspectionUiState
    data class AuthenticationError(val message: String) : TextInspectionUiState
}

/** Keeps the submitted text and inspection state across Activity recreation. */
class TextInspectionViewModel @JvmOverloads constructor(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
    textApi: (() -> com.dundueni.app.data.remote.api.TextAnalysisApiService)? = null,
    repository: (() -> com.dundueni.app.data.repository.AnalysisResultRepository)? = null,
    draftState: InspectionDraftState? = null,
) : AndroidViewModel(application) {
    private val owner = AuthSessionRuntime.owner(application)
    private val textApi = textApi ?: { AnalysisFlowDependencies.createTextApiService(application, owner) }
    private val repository = repository ?: { AnalysisFlowDependencies.createRepository(application, owner) }
    val completionDelivery = com.dundueni.app.feature.analysis.InspectionCompletionDelivery()
    private val mutableUiState = MutableStateFlow<TextInspectionUiState>(
        if (savedStateHandle.get<Boolean>(INSPECTION_OPEN) == true) TextInspectionUiState.Interrupted
        else TextInspectionUiState.Idle,
    )
    val uiState: StateFlow<TextInspectionUiState> = mutableUiState.asStateFlow()
    private val draft = draftState ?: InspectionDraftState.create(application, savedStateHandle, INPUT_TEXT_KEY)
    val inputText: StateFlow<String> = draft.value
    private var requestJob: Job? = null
    private var submittedText: String? = null
    private var submittedConsent: String? = null
    private var resultPendingOpen: String? = null
    private var pendingAnalysisId: String? = null
    private var postPhoneNumbers: TextAnalysisPhoneNumbers? = null
    val hasResultPendingOpen: Boolean get() = resultPendingOpen != null
    val hasPendingLookup: Boolean get() = pendingAnalysisId != null

    @MainThread
    fun updateInputText(text: String) {
        if (mutableUiState.value != TextInspectionUiState.Loading &&
            mutableUiState.value !is TextInspectionUiState.Pending) {
            draft.update(text)
            if (mutableUiState.value == TextInspectionUiState.InvalidInput)
                mutableUiState.value = TextInspectionUiState.Idle
        }
    }

    @MainThread
    fun inspect(text: String) {
        if (requestJob?.isActive == true ||
            mutableUiState.value != TextInspectionUiState.Idle &&
            mutableUiState.value != TextInspectionUiState.InvalidInput) return
        val normalized = text.trim()
        if (normalized.codePointCount(0, normalized.length) !in 5..3_000) {
            mutableUiState.value = TextInspectionUiState.InvalidInput
            return
        }
        submittedText = normalized
        submittedConsent = com.dundueni.app.data.auth.HistoryMaterialConsent.TEXT.header(getApplication(), owner)
        savedStateHandle[INSPECTION_OPEN] = true
        startInspection(normalized)
    }

    @MainThread
    fun retry() {
        when (val state = mutableUiState.value) {
            TextInspectionUiState.Error, is TextInspectionUiState.AuthenticationError,
            is TextInspectionUiState.Pending -> Unit
            is TextInspectionUiState.RequestError -> if (!state.error.retryAllowed) return
            else -> return
        }
        resultPendingOpen?.let {
            mutableUiState.value = TextInspectionUiState.Success(it)
            return
        }
        pendingAnalysisId?.let { refreshPending(it); return }
        submittedText?.let(::startInspection)
    }

    @MainThread
    fun cancelError() = cancel()

    @MainThread
    fun cancel() {
        requestJob?.cancel()
        requestJob = null
        submittedText = null
        submittedConsent = null
        resultPendingOpen = null
        pendingAnalysisId = null
        postPhoneNumbers = null
        savedStateHandle[INSPECTION_OPEN] = false
        mutableUiState.value = TextInspectionUiState.Idle
    }

    @MainThread
    fun onResultHandled(resultJson: String) {
        if (resultPendingOpen == resultJson) cancel()
    }

    @MainThread
    fun onResultOpenFailure() {
        mutableUiState.value = TextInspectionUiState.Error
    }

    private fun startInspection(text: String) {
        if (requestJob?.isActive == true) return
        pendingAnalysisId = null
        postPhoneNumbers = null
        resultPendingOpen = null
        mutableUiState.value = TextInspectionUiState.Loading
        requestJob = viewModelScope.launch {
            try {
                val result = inspectWithApi(text)
                ensureActive()
                val json = Gson().toJson(result)
                resultPendingOpen = json
                mutableUiState.value = TextInspectionUiState.Success(json)
            } catch (pending: AnalysisNotCompletedException) {
                ensureActive()
                pendingAnalysisId = pending.analysisId
                mutableUiState.value = TextInspectionUiState.Pending(requireNotNull(pending.analysisId))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                if (error is AnalysisLookupException) pendingAnalysisId = error.analysisId
                mutableUiState.value = inspectionError(error)
            }
        }
    }

    private suspend fun inspectWithApi(text: String): AnalysisResult = try {
        val response = decodeAnalysisResponse { textApi().analyzeText(TextAnalysisRequest(text = text), submittedConsent) }
        val accepted = response.acceptedTextAnalysis()
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        postPhoneNumbers = accepted.phones.retaining(postPhoneNumbers)
        pendingAnalysisId = accepted.phones.analysisId
        lookupTextResult(accepted.completedAnalysisId(), text)
    } catch (pending: AnalysisNotCompletedException) {
        pendingAnalysisId = pending.analysisId
        pollPendingInspection(pending) { id -> lookupTextResult(id, text) }
    }

    private suspend fun lookupTextResult(id: String, text: String): AnalysisResult {
        val detail = repository().findResultForDisplay(id, "TEXT", setOf(null, "TEXT", "DIRECT"))
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val result = detail.withExtractedPhoneNumbers(postPhoneNumbers).toTextResult(text)
        pendingAnalysisId = null
        postPhoneNumbers = null
        return result
    }

    private fun refreshPending(id: String) {
        if (requestJob?.isActive == true) return
        mutableUiState.value = TextInspectionUiState.Loading
        requestJob = viewModelScope.launch {
            try {
                val result = lookupTextResult(id, submittedText.orEmpty())
                ensureActive()
                val json = Gson().toJson(result)
                pendingAnalysisId = null
                resultPendingOpen = json
                mutableUiState.value = TextInspectionUiState.Success(json)
            } catch (pending: AnalysisNotCompletedException) {
                ensureActive()
                mutableUiState.value = TextInspectionUiState.Pending(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                mutableUiState.value = inspectionError(error)
            }
        }
    }

    private fun inspectionError(error: Exception): TextInspectionUiState {
        val causes = generateSequence(error as Throwable?) { it.cause }.toList()
        val httpError = causes.filterIsInstance<AnalysisHttpException>().firstOrNull()
        val authMessage = causes.filterIsInstance<AnalysisSessionException>().firstOrNull()?.reason?.userMessage
            ?: httpError?.httpStatus?.let(::inspectionAuthMessage)
        if (authMessage != null) return TextInspectionUiState.AuthenticationError(authMessage)
        val kind = when (val failure = (error as? AnalysisLookupException)?.cause ?: error) {
            is AnalysisHttpException -> AnalysisErrorKind.HTTP
            is AnalysisProtocolException -> AnalysisErrorKind.RESPONSE
            is AnalysisFailedException -> if (failure.errorCode == "ANALYSIS503") AnalysisErrorKind.SERVICE_UNAVAILABLE
                else AnalysisErrorKind.SCREEN_TEXT_SERVER
            is InterruptedIOException -> AnalysisErrorKind.TIMEOUT
            is IOException -> AnalysisErrorKind.CONNECTION
            else -> AnalysisErrorKind.UNKNOWN
        }
        val state = if (pendingAnalysisId == null && error.hasUnconfirmedAnalysisSubmission()) {
            AnalysisUiState.Error(
                AnalysisErrorKind.SUBMISSION_UNCONFIRMED, httpStatus = httpError?.httpStatus,
                retryAllowed = false, submissionFailure = if (httpError?.httpStatus == 503)
                    AnalysisErrorKind.SERVICE_UNAVAILABLE else kind,
            )
        } else {
            AnalysisUiState.Error(kind, httpError?.httpStatus, pendingAnalysisId)
        }
        return TextInspectionUiState.RequestError(state)
    }

    private companion object {
        const val INPUT_TEXT_KEY = "inputText"
        const val INSPECTION_OPEN = "textInspectionOpen"
    }
}
