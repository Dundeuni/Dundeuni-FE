package com.dundueni.app.feature.analysis

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.data.auth.SessionArtifacts
import android.widget.Toast
import com.dundueni.app.feature.history.HistoryType
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import com.dundueni.app.data.auth.HistoryMaterialConsent
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dundueni.app.feature.floatingbutton.FloatingButtonManager
import com.dundueni.app.data.model.ImageInput
import com.dundueni.app.feature.home.returnToHome
import com.dundueni.app.feature.payment.BasicInspectionQuota
import com.dundueni.app.feature.payment.showLimitIfExhausted
import com.dundueni.app.ui.theme.DundueniFETheme
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import com.dundueni.app.feature.floatingbutton.FloatingButtonService
import com.dundueni.app.feature.analysisresult.AnalysisResultActivity
import com.dundueni.app.feature.analysisresult.AnalysisResultDelivery
import com.google.gson.Gson

internal fun InspectionCompletionDelivery.deliverImageResult(
    attempt: String,
    quota: BasicInspectionQuota,
    show: () -> Boolean,
): Boolean = deliver("image:$attempt") {
    quota.recordCompleted(attempt)
    show()
}

/** 기존 Activity 전환 방식으로 연결하는 내부 검사 화면입니다. */
/**
 * 전달된 이미지 입력을 확인하고 검사 화면을 시작하는 Activity다.
 * 사진은 원본을 읽을 URI로, 캡처는 이미 저장된 PNG의 파일명으로 받는다.
 * 큰 이미지 자체를 화면 사이에 넘기지 않고 필요한 주소만 전달받는다.
 * 입력 준비 방법을 ViewModel에 넘기고, 화면은 ViewModel 상태를 관찰하게 한다.
 * 재시도 시 같은 입력을 다시 준비하며, 실제 종료 시 캡처 캐시를 정리한다.
 */
class AnalysisActivity : ComponentActivity() {
    private val overlayOwner = "image-analysis:${UUID.randomUUID()}"
    private lateinit var viewModel: AnalysisViewModel
    private val inputProcessor by lazy {
        AnalysisInputProcessor(applicationContext.contentResolver, applicationContext.cacheDir)
    }
    private var captureFile: File? = null
    private var movingInspectionToBackground = false
    private var closingAnalysis = false

    override fun onResume() {
        movingInspectionToBackground = false
        super.onResume()
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        FloatingButtonService.prepareCompletionOverlay(this, overlayOwner)
        if (intent.getBooleanExtra(EXTRA_SUSPEND_FLOATING_BUTTON, false)) {
            FloatingButtonManager.suspendForActivity(overlayOwner)
        }
        android.util.Log.d("FloatingButtonService", "AnalysisActivity.onStart ${FloatingButtonService.debugState(this)}")
    }

    override fun onStop() {
        if (intent.getBooleanExtra(EXTRA_SUSPEND_FLOATING_BUTTON, false)) {
            FloatingButtonManager.resumeForActivity(overlayOwner)
        }
        android.util.Log.d("FloatingButtonService", "AnalysisActivity.onStop ${FloatingButtonService.debugState(this)}")
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val owner = requireInspectionOwner() ?: return
        // Both delivery paths charge the account that owns this inspection.
        val quota = BasicInspectionQuota.current(this, owner) ?: run { finish(); return }
        val captureName = intent.getStringExtra(EXTRA_CAPTURE_FILENAME)
        captureFile = captureName?.let { resolveCapture(this, owner, it) }
        if (captureName != null && captureFile?.isFile != true ||
            captureName == null && intent.data?.scheme != "content") {
            showInterruptedInspection()
            finish()
            return
        }
        // 회전으로 Activity가 다시 만들어져도 기존 ViewModel을 얻어 진행 상태를 이어 간다.
        viewModel = ViewModelProvider(this, object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass == AnalysisViewModel::class.java)
                @Suppress("UNCHECKED_CAST")
                val results = AnalysisFlowDependencies.createRepository(applicationContext, owner)
                return AnalysisViewModel(
                    results,
                    screenCropApi = { AnalysisFlowDependencies.createTextApiService(applicationContext, owner) },
                    photoSelectionProvider = { AnalysisFlowDependencies.createPhotoSelectionRepository(applicationContext, results, owner) },
                    inputProcessor = inputProcessor,
                    imageConsent = { HistoryMaterialConsent.IMAGE.header(applicationContext, owner) },
                    textConsent = { HistoryMaterialConsent.TEXT.header(applicationContext, owner) },
                ) as T
            }
        })[AnalysisViewModel::class.java]

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = closeAnalysis()
        })
        if (viewModel.isClosing) {
            closeAnalysis()
            return
        }
        if (viewModel.uiState.value == AnalysisUiState.Idle) {
            if (savedInstanceState != null) {
                showInterruptedInspection()
                finish()
                return
            }
            startAnalysis(owner)
        }
        val historyType = if (captureFile != null) HistoryType.SCREEN else HistoryType.IMAGE
        lifecycleScope.launch {
            combine(viewModel.uiState, lifecycle.currentStateFlow) { state, visibility -> state to visibility }
                .collect { (state, _) ->
                    val result = state.toPresentedResult(false, historyType) ?: return@collect
                    val attempt = viewModel.attemptId
                    val key = "image:$attempt"
                    if (!canDeliver(state, attempt, owner)) return@collect
                    when (inspectionCompletionTarget(lifecycle.currentState, movingInspectionToBackground)) {
                        InspectionCompletionTarget.FOREGROUND -> {
                            showForegroundResult(attempt, key, quota)
                            return@collect
                        }
                        InspectionCompletionTarget.OVERLAY -> if (viewModel.completionDelivery.isDelivered(key)) return@collect
                        null -> return@collect
                    }

                    var cachedIntent: Intent? = null
                    var delivered = false
                    try {
                        val destination = withContext(Dispatchers.IO) {
                            if (state is AnalysisUiState.ScreenSuccess) {
                                AnalysisResultActivity.createScreenIntent(applicationContext, state, owner)
                            } else {
                                AnalysisResultActivity.createDeliveryIntent(
                                    applicationContext, AnalysisResultDelivery(resultJson = Gson().toJson(result)),
                                    isDemo = false, suspendFloatingButton = true, owner = owner,
                                    inspectedImage = (state as? AnalysisUiState.Success)?.inspectedImage,
                                )
                            }.also { cachedIntent = it }
                        }
                        if (!canDeliver(state, attempt, owner)) return@collect
                        // A resume during cache preparation makes the foreground path eligible instead.
                        when (inspectionCompletionTarget(lifecycle.currentState, movingInspectionToBackground)) {
                            InspectionCompletionTarget.FOREGROUND -> showForegroundResult(attempt, key, quota)
                            InspectionCompletionTarget.OVERLAY -> {
                                delivered = viewModel.completionDelivery.deliverImageResult(attempt, quota) {
                                    FloatingButtonService.showInspectionCompleted(key, destination, onDismissed = {
                                        AnalysisResultActivity.discardDeliveryImage(applicationContext, destination)
                                    })
                                }
                            }
                            null -> Unit
                        }
                    } catch (_: IOException) {
                        return@collect
                    } finally {
                        if (!delivered) cachedIntent?.let { AnalysisResultActivity.discardDeliveryImage(applicationContext, it) }
                    }
                }
        }

        setContent {
            DundueniFETheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                val withConsent = rememberHistoryConsentGate(owner)
                val isResult = state.toPresentedResult(false, historyType) != null
                Box(Modifier.safeDrawingPadding()) {
                    if (!isResult || viewModel.foregroundResultId == viewModel.attemptId) {
                        AnalysisFlowScreen(state, onRetry = { startAnalysis(owner) }, onClose = ::closeAnalysis,
                            onHome = { closeAnalysis(goHome = true) }, historyType = historyType,
                            onRefresh = viewModel::refreshPending, onChoosePhoto = { id, type ->
                                val kind = if (type == ScreenResultType.TEXT) HistoryMaterialConsent.TEXT
                                    else HistoryMaterialConsent.IMAGE
                                withConsent(kind) { viewModel.choosePhoto(id, type) }
                            },
                            onContinueInBackground = { movingInspectionToBackground = moveTaskToBack(true) })
                    }
                }
            }
        }
    }

    private fun showInterruptedInspection() {
        Toast.makeText(this, "이전 검사 상태를 복구하지 못했어요. 검사 기록을 먼저 확인해 주세요.", Toast.LENGTH_LONG).show()
    }

    private fun canDeliver(state: AnalysisUiState, attempt: String, owner: String): Boolean =
        !closingAnalysis && !isFinishing && !isChangingConfigurations &&
            lifecycle.currentState != Lifecycle.State.DESTROYED &&
            viewModel.uiState.value === state && viewModel.attemptId == attempt &&
            AuthSessionRuntime.isOwner(this, owner)

    private fun showForegroundResult(attempt: String, key: String, quota: BasicInspectionQuota) {
        if (viewModel.completionDelivery.isDelivered(key)) {
            if (viewModel.foregroundResultId != attempt) closeAnalysis()
            return
        }
        viewModel.completionDelivery.deliverImageResult(attempt, quota) {
            viewModel.foregroundResultId = attempt
            true
        }
    }

    private fun startAnalysis(owner: String) {
        if (showLimitIfExhausted(this, owner)) { finish(); return }
        val file = captureFile
        val uri = intent.data
        // 최초 실행과 재시도 모두 입력 준비부터 시작해 준비 실패도 검사 상태에 포함한다.
        viewModel.uploadPrepared(screenCrop = file != null) {
            if (file != null) inputProcessor.prepareCaptureUpload(file)
            else inputProcessor.preparePhotoUpload(ImageInput.PhotoPicker(requireNotNull(uri)))
        }
    }

    private fun closeAnalysis() = closeAnalysis(goHome = false)

    private fun closeAnalysis(goHome: Boolean) {
        if (closingAnalysis) return
        closingAnalysis = true
        val cleanup = viewModel.close()
        lifecycleScope.launch {
            if (!cleanup.await()) {
                Toast.makeText(this@AnalysisActivity, "이미지 업로드 취소를 확인하지 못했어요.", Toast.LENGTH_SHORT).show()
            }
            if (goHome) returnToHome() else finish()
        }
    }

    override fun onDestroy() {
        FloatingButtonService.releaseCompletionOverlay(overlayOwner)
        super.onDestroy()
        // 회전 중에는 파일을 유지하고, 사용자가 검사 화면을 끝낼 때 삭제한다.
        if (isFinishing) captureFile?.delete()
    }

    companion object {
        private const val EXTRA_CAPTURE_FILENAME = "analysis_capture_filename"
        private const val EXTRA_SUSPEND_FLOATING_BUTTON = "suspend_floating_button"
        private val captureNamePattern = Regex("capture_[0-9]+[.]png")

        internal fun captureDirectory(context: Context, owner: String): File =
            SessionArtifacts.directory(context, SessionArtifacts.CAPTURE_ROOT, owner).apply { mkdirs() }

        internal fun resolveCapture(context: Context, owner: String, name: String): File? {
            if (!captureNamePattern.matches(name) || !AuthSessionRuntime.isOwner(context, owner)) return null
            val directory = SessionArtifacts.directory(context, SessionArtifacts.CAPTURE_ROOT, owner)
            val candidate = File(directory, name)
            return try {
                val canonicalRoot = File(context.cacheDir.canonicalFile, SessionArtifacts.CAPTURE_ROOT)
                val expected = File(File(canonicalRoot, owner), name)
                candidate.takeIf { it.canonicalFile == expected && it.isFile }
            } catch (_: IOException) {
                null
            }
        }

        fun forPhoto(context: Context, uri: Uri, suspendFloatingButton: Boolean = false,
                     owner: String? = AuthSessionRuntime.owner(context)): Intent = Intent(context, AnalysisActivity::class.java)
            .bindInspectionOwner(context, owner).apply {
            data = uri
            clipData = ClipData.newRawUri("analysis image", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(EXTRA_SUSPEND_FLOATING_BUTTON, suspendFloatingButton)
        }

        fun forCapture(context: Context, file: File, owner: String? = AuthSessionRuntime.owner(context)): Intent =
            Intent(context, AnalysisActivity::class.java).bindInspectionOwner(context, owner).apply {
            require(owner != null && resolveCapture(context, owner, file.name) == file.absoluteFile)
            putExtra(EXTRA_CAPTURE_FILENAME, file.name)
            putExtra(EXTRA_SUSPEND_FLOATING_BUTTON, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        }
    }
}
