package com.dundueni.app.feature.textinput

import android.app.Application
import com.dundueni.app.data.auth.AuthSessionRuntime
import android.util.Log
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
import com.dundueni.app.data.remote.api.TextAnalysisRequest
import com.dundueni.app.feature.analysis.acceptedTextAnalysis
import com.dundueni.app.feature.analysis.pollPendingInspection
import com.dundueni.app.feature.analysis.toTextResult
import com.dundueni.app.feature.analysis.AnalysisFlowDependencies
import com.dundueni.app.feature.analysis.InspectionDraftState
import com.dundueni.app.data.repository.AnalysisNotCompletedException
import com.dundueni.app.data.repository.AnalysisFailedException
import java.io.IOException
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
    private val mutableUiState = MutableStateFlow<TextInspectionUiState>(TextInspectionUiState.Idle)
    val uiState: StateFlow<TextInspectionUiState> = mutableUiState.asStateFlow()
    private val draft = draftState ?: InspectionDraftState.create(application, savedStateHandle, INPUT_TEXT_KEY)
    val inputText: StateFlow<String> = draft.value
    private var requestJob: Job? = null
    private var submittedText: String? = null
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
            mutableUiState.value is TextInspectionUiState.Pending) return
        val normalized = text.trim()
        if (normalized.codePointCount(0, normalized.length) !in 5..3_000) {
            mutableUiState.value = TextInspectionUiState.InvalidInput
            return
        }
        submittedText = normalized
        startInspection(normalized)
    }

    @MainThread
    fun retry() {
        when (mutableUiState.value) {
            TextInspectionUiState.Error, is TextInspectionUiState.AuthenticationError,
            is TextInspectionUiState.Pending -> Unit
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
    fun cancelError() {
        if (mutableUiState.value == TextInspectionUiState.Error ||
            mutableUiState.value is TextInspectionUiState.AuthenticationError) {
            pendingAnalysisId = null
            postPhoneNumbers = null
            mutableUiState.value = TextInspectionUiState.Idle
        }
    }

    @MainThread
    fun onResultHandled(resultJson: String) {
        if (resultPendingOpen != resultJson) return
        resultPendingOpen = null
        mutableUiState.value = TextInspectionUiState.Idle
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
                val json = Gson().toJson(result)
                resultPendingOpen = json
                mutableUiState.value = TextInspectionUiState.Success(json)
            } catch (pending: AnalysisNotCompletedException) {
                pendingAnalysisId = pending.analysisId
                mutableUiState.value = TextInspectionUiState.Pending(requireNotNull(pending.analysisId))
            } catch (cancelled: CancellationException) {
                mutableUiState.value = TextInspectionUiState.Idle
                throw cancelled
            } catch (error: Exception) {
                mutableUiState.value = inspectionError(error)
            }
        }
    }

    private suspend fun inspectWithApi(text: String): AnalysisResult = try {
        val accepted = textApi().analyzeText(TextAnalysisRequest(text = text)).acceptedTextAnalysis()
        postPhoneNumbers = accepted.phones.retaining(postPhoneNumbers)
        pendingAnalysisId = accepted.phones.analysisId
        lookupTextResult(accepted.completedAnalysisId(), text)
    } catch (pending: AnalysisNotCompletedException) {
        pendingAnalysisId = pending.analysisId
        pollPendingInspection(pending) { id -> lookupTextResult(id, text) }
    }

    private suspend fun lookupTextResult(id: String, text: String): AnalysisResult {
        val detail = repository().findResult(id)
        if (detail.type != "TEXT" || detail.sourceType !in setOf(null, "TEXT", "DIRECT")) {
            error("Unexpected text analysis type")
        }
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
                val json = Gson().toJson(result)
                pendingAnalysisId = null
                resultPendingOpen = json
                mutableUiState.value = TextInspectionUiState.Success(json)
            } catch (pending: AnalysisNotCompletedException) {
                mutableUiState.value = TextInspectionUiState.Pending(id)
            } catch (cancelled: CancellationException) {
                mutableUiState.value = TextInspectionUiState.Idle
                throw cancelled
            } catch (error: Exception) {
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
        val protocolError = causes.filterIsInstance<AnalysisProtocolException>().firstOrNull()
        val analysisError = causes.filterIsInstance<AnalysisFailedException>().firstOrNull()
        val ioError = causes.filterIsInstance<IOException>().firstOrNull()
        val detail = when {
            httpError != null -> "HTTP ${httpError.httpStatus}"
            protocolError != null -> "API protocol error"
            analysisError != null -> "Analysis status=FAILED"
            ioError != null -> "I/O or network error (${ioError.javaClass.simpleName})"
            else -> "Unexpected error (${error.javaClass.simpleName})"
        }
        Log.e(TAG, "Text inspection failed: $detail")
        return TextInspectionUiState.Error
    }

    private companion object {
        const val TAG = "TextInspection"
        const val INPUT_TEXT_KEY = "inputText"
    }
}
