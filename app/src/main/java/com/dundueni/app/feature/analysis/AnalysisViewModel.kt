package com.dundueni.app.feature.analysis

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.annotation.MainThread
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dundueni.app.data.repository.AnalysisResultRepository
import com.dundueni.app.data.remote.api.AnalysisHttpException
import com.dundueni.app.data.remote.api.AnalysisProtocolException
import com.dundueni.app.data.remote.api.AnalysisSessionException
import com.dundueni.app.data.remote.api.AnalysisSessionFailure
import com.dundueni.app.data.remote.api.TextAnalysisApiService
import com.dundueni.app.data.repository.AnalysisLookupException
import com.dundueni.app.data.repository.findResultForDisplay
import com.dundueni.app.data.model.AnalysisResult
import com.dundueni.app.data.model.TextAnalysisPhoneNumbers
import com.dundueni.app.data.repository.AnalysisFailedException
import com.dundueni.app.data.repository.AnalysisNotCompletedException
import com.dundueni.app.data.repository.PhotoSelectionRepository
import com.dundueni.app.data.image.ImageMemoryException
import com.dundueni.app.data.image.ImageResolutionException
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.MultipartBody

/**
 * 이미지 준비부터 분석 결과 수신까지 검사 실행과 상태를 관리한다.
 * Activity는 입력 준비 동작을 넘기고, ViewModel은 Repository에 분석을 요청한다.
 * 준비와 요청을 하나의 Loading으로 묶어 완료 전까지 진행 중임을 알린다.
 * 결과나 실패를 StateFlow로 전달해 화면이 현재 상태에 맞춰 표시하게 한다.
 * 요청은 ViewModel 수명에 묶여 화면이 회전해도 유지되고, ViewModel 종료 시 취소된다.
 * 화면 구성과 파일 삭제는 Activity에 맡겨 검사 처리와 분리한다.
 */
class AnalysisViewModel(
    private val repository: AnalysisResultRepository,
    photoSelectionProvider: (() -> PhotoSelectionRepository)? = null,
    private val inputProcessor: AnalysisInputProcessor? = null,
    private val screenCropApi: (() -> TextAnalysisApiService)? = null,
) : ViewModel() {
    private val photoSelection by lazy { photoSelectionProvider?.invoke() }
    val completionDelivery = com.dundueni.app.feature.analysis.InspectionCompletionDelivery()
    private val mutableUiState = MutableStateFlow<AnalysisUiState>(AnalysisUiState.Idle)
    val uiState: StateFlow<AnalysisUiState> = mutableUiState.asStateFlow()
    private var requestJob: Job? = null
    private var screenImage: Result<AnalysisResult>? = null
    private var screenText: Result<ScreenCropAnalysis>? = null
    private var screenTextPhoneNumbers: TextAnalysisPhoneNumbers? = null
    private var screenResultType: ScreenResultType? = null
    private var selectionPart: MultipartBody.Part? = null
    private var selectionCaptureFile: File? = null
    private var selectionScreenCrop = false
    private var pendingUploadId: String? = null
    var attemptId: String = UUID.randomUUID().toString()
        private set

    /** UI 메인 스레드에서 호출합니다. 진행 중 재요청은 무시하며 완료 후 재시도할 수 있습니다. */
    @MainThread
    fun analyze(image: MultipartBody.Part) {
        analyzePrepared { image }
    }

    @MainThread
    fun uploadPrepared(screenCrop: Boolean, prepare: suspend () -> PreparedPhotoUpload) {
        if (requestJob?.isActive == true) return
        requestJob = viewModelScope.launch {
            mutableUiState.value = AnalysisUiState.Loading
            var prepared = false
            var unpublishedPreview: Bitmap? = null
            try {
                cancelUpload()
                val input = prepare()
                unpublishedPreview = input.preview
                prepared = true
                val (upload, textBounds) = coroutineScope {
                    val text = async {
                        if (screenCrop) detectScreenText(input.captureFile) else emptyList()
                    }
                    val uploaded = checkNotNull(photoSelection).upload(input.part)
                    pendingUploadId = uploaded.uploadId
                    uploaded to text.await()
                }
                ensureActive()
                selectionPart = input.part
                selectionCaptureFile = input.captureFile
                selectionScreenCrop = screenCrop
                mutableUiState.value = AnalysisUiState.Selection(upload, input.preview, textBounds)
                unpublishedPreview = null
            } catch (cancelled: CancellationException) {
                mutableUiState.value = AnalysisUiState.Idle
                throw cancelled
            } catch (exception: Exception) {
                mutableUiState.value = if (exception is ImageResolutionException)
                    AnalysisUiState.Error(AnalysisErrorKind.RESOLUTION)
                    else if (prepared) exception.toUiState()
                    else AnalysisUiState.Error(AnalysisErrorKind.INPUT)
            } finally {
                unpublishedPreview?.recycle()
            }
        }
    }

    private suspend fun detectScreenText(file: File?): List<RectF> = try {
        if (file == null) emptyList() else inputProcessor?.detectScreenText(file).orEmpty()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        emptyList()
    } catch (_: OutOfMemoryError) {
        emptyList()
    }

    @MainThread
    fun choosePhoto(elementId: String, resultType: ScreenResultType? = null) {
        val selection = mutableUiState.value as? AnalysisUiState.Selection ?: return
        if (requestJob?.isActive == true) return
        val uploadId = selection.upload.uploadId ?: return
        val screenType = if (selectionScreenCrop) resultType ?: ScreenResultType.IMAGE else null
        val isOriginal = selection.upload.original?.elementId == elementId
        val regionType = screenType ?: ScreenResultType.IMAGE
        val region = selection.regions.firstOrNull { it.resultType == regionType && it.elementId == elementId }
        if (!isOriginal && region == null) return
        screenResultType = screenType
        screenImage = null
        screenText = null
        screenTextPhoneNumbers = null
        attemptId = UUID.randomUUID().toString()
        requestJob = viewModelScope.launch {
            mutableUiState.value = AnalysisUiState.Loading
            try {
                when (screenType) {
                    ScreenResultType.IMAGE -> {
                        val image = attempt { selectPhotoResult(uploadId, elementId) }
                        ensureActive()
                        screenImage = image
                        if (image.isSuccess || image.exceptionOrNull() is AnalysisLookupException ||
                            image.exceptionOrNull() is AnalysisNotCompletedException) pendingUploadId = null
                        publishScreenResult()
                    }
                    ScreenResultType.TEXT -> {
                        val text = attempt { analyzeSelectedScreenText(region?.bounds) }
                        ensureActive()
                        screenText = text
                        publishScreenResult()
                    }
                    null -> {
                        val result = selectPhotoResult(uploadId, elementId)
                        ensureActive()
                        pendingUploadId = null
                        mutableUiState.value = AnalysisUiState.Success(result)
                    }
                }
            } catch (cancelled: CancellationException) {
                mutableUiState.value = AnalysisUiState.Idle
                throw cancelled
            } catch (exception: Exception) {
                if (!isActive) ensureActive()
                if (exception is AnalysisLookupException || exception is AnalysisNotCompletedException)
                    pendingUploadId = null
                mutableUiState.value = exception.toUiState()
            }
        }
    }

    private suspend fun selectPhotoResult(uploadId: String, elementId: String): AnalysisResult = try {
        checkNotNull(photoSelection).select(uploadId, elementId)
    } catch (pending: AnalysisNotCompletedException) {
        pendingUploadId = null
        pollPendingInspection(pending, repository::findResultForDisplay)
    }

    private suspend fun analyzeSelectedScreenText(bounds: RectF?): ScreenCropAnalysis = try {
        val part = if (bounds == null) checkNotNull(selectionPart)
        else checkNotNull(inputProcessor).prepareScreenTextRegion(checkNotNull(selectionCaptureFile), bounds)
        analyzeScreenText(part)
    } catch (pending: AnalysisNotCompletedException) {
        pollPendingInspection(pending, ::findScreenText)
    }

    private suspend fun analyzeScreenText(image: MultipartBody.Part): ScreenCropAnalysis {
        val api = checkNotNull(screenCropApi) { "Screen crop API is unavailable" }.invoke()
        return api.analyzeScreenCrop(image).toCompletedScreenCrop(repository, screenTextPhoneNumbers) {
            screenTextPhoneNumbers = it
        }
    }

    private suspend fun findScreenText(id: String): ScreenCropAnalysis =
        repository.findResultForDisplay(id).toScreenCropAnalysis(screenTextPhoneNumbers)

    suspend fun cancelUpload(): Boolean {
        val id = pendingUploadId ?: return true
        return try {
            checkNotNull(photoSelection).cancel(id)
            pendingUploadId = null
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            android.util.Log.w("AnalysisViewModel", "Image upload cancellation failed: ${exception.javaClass.simpleName}")
            false
        }
    }

    /** Rechecks the ID from POST without uploading the image or creating another analysis. */
    @MainThread
    fun refreshPending() {
        if (screenImage != null || screenText != null) { refreshScreen(); return }
        val id = when (val state = mutableUiState.value) {
            is AnalysisUiState.Pending -> state.analysisId
            is AnalysisUiState.Error -> state.pendingAnalysisId
            else -> null
        } ?: return
        if (requestJob?.isActive == true) return
        requestJob = viewModelScope.launch {
            mutableUiState.value = AnalysisUiState.Loading
            try {
                val result = repository.findResult(id)
                ensureActive()
                mutableUiState.value = AnalysisUiState.Success(result)
            } catch (cancelled: CancellationException) {
                mutableUiState.value = AnalysisUiState.Idle
                throw cancelled
            } catch (exception: Exception) {
                if (!isActive) {
                    mutableUiState.value = AnalysisUiState.Idle
                    ensureActive()
                }
                mutableUiState.value = when (val next = exception.toUiState()) {
                    is AnalysisUiState.Error -> next.copy(pendingAnalysisId = id)
                    else -> next
                }
            }
        }
    }

    /** 준비 단계도 Loading/Error에 포함합니다. 블로킹 변환은 전달 함수에서 IO로 전환합니다. */
    @MainThread
    fun analyzePrepared(prepare: suspend () -> MultipartBody.Part) = analyzePrepared(false, prepare)

    @MainThread
    fun analyzePrepared(screenCrop: Boolean, prepare: suspend () -> MultipartBody.Part) {
        if (screenCrop && screenImage != null && screenHasLookup()) { refreshScreen(); return }
        // Ignore duplicate requests before touching the saved independent outcomes.
        if (requestJob?.isActive == true || mutableUiState.value is AnalysisUiState.Pending) return
        screenImage = null
        screenText = null
        screenTextPhoneNumbers = null
        screenResultType = null
        attemptId = UUID.randomUUID().toString()
        requestJob = viewModelScope.launch {
            mutableUiState.value = AnalysisUiState.Loading
            var inputPrepared = false
            try {
                // 먼저 이미지를 준비한 뒤 분석을 요청하며, 어느 단계의 실패든 아래에서 처리한다.
                val image = prepare()
                inputPrepared = true
                if (screenCrop) {
                    val (imageOutcome, textOutcome) = coroutineScope {
                        val imageRequest = async { attempt { checkNotNull(repository.analyzeResult(image)) } }
                        val textRequest = async { attempt { analyzeScreenText(image) } }
                        imageRequest.await() to textRequest.await()
                    }
                    ensureActive()
                    screenImage = imageOutcome
                    screenText = textOutcome
                    publishScreenResult()
                } else {
                    val result = checkNotNull(repository.analyzeResult(image))
                    ensureActive()
                    // 서버 값은 보존하고, 최종 판정 표시 여부는 화면 매핑에서 결정합니다.
                    mutableUiState.value = AnalysisUiState.Success(result)
                }
            // 화면 종료 등에 따른 작업 취소는 검사 실패가 아니므로 Error와 구분한다.
            } catch (cancelled: CancellationException) {
                mutableUiState.value = AnalysisUiState.Idle
                throw cancelled
            } catch (exception: Exception) {
                // Repository가 취소를 다른 예외로 변환해도 Error를 발행하지 않습니다.
                if (!isActive) {
                    mutableUiState.value = AnalysisUiState.Idle
                    ensureActive()
                }
                mutableUiState.value = if (!inputPrepared) {
                    AnalysisUiState.Error(AnalysisErrorKind.INPUT)
                } else exception.toUiState()
            }
        }
    }

    private fun Throwable.lookupId(): String? = when (this) {
        is RestoredScreenError -> state.pendingAnalysisId
        is AnalysisLookupException -> analysisId
        is AnalysisNotCompletedException -> analysisId
        else -> null
    }

    private fun screenHasLookup(): Boolean =
        screenImage?.exceptionOrNull()?.lookupId() != null || screenText?.exceptionOrNull()?.lookupId() != null

    /** Continue a previously displayed partial result without restarting either analysis. */
    @MainThread
    internal fun restoreScreenResult(result: AnalysisUiState.ScreenSuccess) {
        if (mutableUiState.value != AnalysisUiState.Idle) return
        screenImage = result.image?.let { Result.success(it) }
            ?: result.imageError?.let { Result.failure(RestoredScreenError(it)) }
        screenText = result.text?.let { Result.success(it) }
            ?: result.textError?.let { Result.failure(RestoredScreenError(it)) }
        screenTextPhoneNumbers = result.pendingTextPhoneNumbers?.takeIf {
            it.analysisId == result.textError?.pendingAnalysisId
        }
        screenResultType = result.resultType
        mutableUiState.value = result
    }

    private class RestoredScreenError(val state: AnalysisUiState.Error) : Exception()

    /** Recheck only unfinished IDs and keep an already successful side intact. */
    private fun refreshScreen() {
        if (requestJob?.isActive == true || !screenHasLookup()) return
        requestJob = viewModelScope.launch {
            mutableUiState.value = AnalysisUiState.Loading
            try {
                coroutineScope {
                    val imageRequest = async {
                        screenImage?.exceptionOrNull()?.lookupId()?.let { id ->
                            screenImage = attempt { repository.findResultForDisplay(id) }
                        }
                    }
                    val textRequest = async {
                        screenText?.exceptionOrNull()?.lookupId()?.let { id ->
                            screenText = attempt { findScreenText(id) }
                        }
                    }
                    imageRequest.await()
                    textRequest.await()
                }
                ensureActive()
                publishScreenResult()
            } catch (cancelled: CancellationException) {
                mutableUiState.value = AnalysisUiState.Idle
                throw cancelled
            }
        }
    }

    private fun publishScreenResult() {
        val image = screenImage
        val text = screenText
        val imageError = image?.exceptionOrNull()
        val textError = text?.exceptionOrNull()
        mutableUiState.value = if (image?.isSuccess == true || text?.isSuccess == true) {
            val textLookupError = textError?.toPartialError()
            AnalysisUiState.ScreenSuccess(
                image?.getOrNull(), text?.getOrNull(), imageError?.toPartialError(), textLookupError,
                resultType = screenResultType,
                pendingTextPhoneNumbers = screenTextPhoneNumbers?.takeIf {
                    it.analysisId == textLookupError?.pendingAnalysisId && it.numbers.isNotEmpty()
                },
            )
        } else {
            val errors = listOfNotNull(imageError, textError)
            val error = errors.firstOrNull { it !is AnalysisNotCompletedException } ?: errors.first()
            (error as Exception).toUiState(screenResultType)
        }
    }

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (exception: Exception) {
        Result.failure(exception)
    }

    private fun Throwable.toPartialError(): AnalysisUiState.Error =
        when (val state = (this as? Exception)?.toUiState()) {
            is AnalysisUiState.Error -> state
            is AnalysisUiState.Pending -> AnalysisUiState.Error(AnalysisErrorKind.IN_PROGRESS, pendingAnalysisId = state.analysisId)
            else -> AnalysisUiState.Error()
        }

    private fun Exception.toUiState(screenType: ScreenResultType? = null): AnalysisUiState = when (this) {
        is RestoredScreenError -> state
        is AnalysisLookupException -> when (val state = (cause as Exception).toUiState(screenType)) {
            is AnalysisUiState.Error -> state.copy(pendingAnalysisId = analysisId)
            else -> state
        }
        is AnalysisApiConfigurationException -> AnalysisUiState.Error(AnalysisErrorKind.CONFIGURATION)
        is AnalysisSessionException -> when (reason) {
            AnalysisSessionFailure.SIGN_IN_REQUIRED -> AnalysisUiState.Error(AnalysisErrorKind.HTTP, 401)
            AnalysisSessionFailure.CHECK_FAILED -> AnalysisUiState.Error(AnalysisErrorKind.SESSION_CHECK)
            AnalysisSessionFailure.RESUBMIT_REQUIRED -> AnalysisUiState.Error(AnalysisErrorKind.SESSION_RENEWED)
        }
        is AnalysisHttpException -> when (code) {
            "PHOTO_DETECTION503" -> AnalysisUiState.Error(AnalysisErrorKind.PHOTO_DETECTION, httpStatus)
            else -> AnalysisUiState.Error(AnalysisErrorKind.HTTP, httpStatus,
                reuploadRequired = httpStatus == 404 && pendingUploadId != null && screenType != ScreenResultType.TEXT)
        }
        is AnalysisProtocolException -> AnalysisUiState.Error(AnalysisErrorKind.RESPONSE)
        is AnalysisNotCompletedException -> {
            val id = analysisId
            if (id.isNullOrBlank()) AnalysisUiState.Error(AnalysisErrorKind.RESPONSE)
            else AnalysisUiState.Pending(id, status)
        }
        is AnalysisFailedException -> AnalysisUiState.Error(
            if (screenType == ScreenResultType.TEXT) AnalysisErrorKind.SCREEN_TEXT_SERVER else AnalysisErrorKind.SERVER,
        )
        // SocketTimeoutException and OkHttp call timeouts both extend InterruptedIOException.
        is InterruptedIOException -> AnalysisUiState.Error(AnalysisErrorKind.TIMEOUT)
        is ImageMemoryException -> AnalysisUiState.Error(AnalysisErrorKind.INPUT)
        is IOException -> AnalysisUiState.Error(AnalysisErrorKind.CONNECTION)
        else -> AnalysisUiState.Error()
    }
}
