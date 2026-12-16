package com.dundueni.app.feature.textinput

import android.os.Bundle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import com.dundueni.app.feature.floatingbutton.FloatingButtonService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import com.dundueni.app.data.auth.HistoryMaterialConsent
import com.dundueni.app.feature.analysis.rememberHistoryConsentGate
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dundueni.app.feature.analysisresult.AnalysisResultActivity
import com.dundueni.app.feature.analysis.requireInspectionOwner
import com.dundueni.app.feature.analysis.InspectionCompletionTarget
import com.dundueni.app.feature.analysis.inspectionCompletionTarget
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.feature.floatingbutton.FloatingButtonManager
import com.google.gson.JsonParser
import com.dundueni.app.ui.component.InspectionErrorDialog
import com.dundueni.app.ui.component.InspectionLoadingDialog
import com.dundueni.app.ui.theme.DundueniFETheme
import com.dundueni.app.ui.theme.PageBackground

/**
 * 텍스트 입력 및 검사 화면을 관리하는 Activity.
 * 검사 상태를 표시하고 결과가 준비되면 결과 화면으로 이동한다.
 */
class TextInputActivity : ComponentActivity() {
    private val overlayOwner = "text-input:${java.util.UUID.randomUUID()}"
    private lateinit var viewModel: TextInspectionViewModel
    private var movingInspectionToBackground = false

    override fun onResume() {
        movingInspectionToBackground = false
        super.onResume()
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        FloatingButtonService.prepareCompletionOverlay(this, overlayOwner)
        FloatingButtonManager.suspendForActivity(overlayOwner)
    }

    override fun onDestroy() {
        FloatingButtonService.releaseCompletionOverlay(overlayOwner)
        super.onDestroy()
    }

    override fun onStop() {
        FloatingButtonManager.resumeForActivity(overlayOwner)
        super.onStop()
    }

    private fun canDeliver(success: TextInspectionUiState.Success, owner: String): Boolean =
        !isFinishing && !isChangingConfigurations && lifecycle.currentState != Lifecycle.State.DESTROYED &&
            viewModel.uiState.value === success && AuthSessionRuntime.isOwner(this, owner)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val owner = requireInspectionOwner() ?: return
        enableEdgeToEdge()
        viewModel = ViewModelProvider(this)[TextInspectionViewModel::class.java]
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                viewModel.cancel()
                finish()
            }
        })

        lifecycleScope.launch {
            combine(viewModel.uiState, lifecycle.currentStateFlow) { state, visibility -> state to visibility }
                .collect { (state, _) ->
                    val success = state as? TextInspectionUiState.Success ?: return@collect
                    if (!canDeliver(success, owner) ||
                        inspectionCompletionTarget(lifecycle.currentState, movingInspectionToBackground) == null) return@collect
                    try {
                        val id = JsonParser.parseString(success.resultJson).asJsonObject.get("id").asString
                        val key = "text:$id"
                        if (viewModel.completionDelivery.isDelivered(key)) return@collect
                        val destination = withContext(Dispatchers.IO) {
                            AnalysisResultActivity.createIntent(applicationContext, success.resultJson,
                                isDemo = false, suspendFloatingButton = true, owner = owner)
                        }
                        if (!canDeliver(success, owner)) return@collect
                        val target = inspectionCompletionTarget(lifecycle.currentState, movingInspectionToBackground)
                            ?: return@collect
                        val delivered = viewModel.completionDelivery.deliver(key) {
                            when (target) {
                                InspectionCompletionTarget.FOREGROUND -> {
                                    startActivity(destination)
                                    true
                                }
                                InspectionCompletionTarget.OVERLAY ->
                                    FloatingButtonService.showInspectionCompleted(key, destination)
                            }
                        }
                        if (delivered) viewModel.onResultHandled(success.resultJson)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (viewModel.uiState.value === success) viewModel.onResultOpenFailure()
                    }
                }
        }

        setContent {
            DundueniFETheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                val inputText by viewModel.inputText.collectAsStateWithLifecycle()
                val withConsent = rememberHistoryConsentGate(owner)
                var loadingPopupDismissed by rememberSaveable { mutableStateOf(false) }
                Box(modifier = Modifier.background(PageBackground).safeDrawingPadding()) {
                    TextInputScreen(
                        textInput = inputText,
                        onTextChange = viewModel::updateInputText,
                        onInspect = { text ->
                            loadingPopupDismissed = false
                            withConsent(HistoryMaterialConsent.TEXT) { viewModel.inspect(text) }
                        },
                        onClose = { viewModel.cancel(); finish() },
                        isInspecting = state == TextInspectionUiState.Loading || state is TextInspectionUiState.Pending,
                        showLengthError = state == TextInspectionUiState.InvalidInput,
                    )
                }
                when (val currentState = state) {
                    TextInspectionUiState.Loading -> if (!loadingPopupDismissed) {
                        InspectionLoadingDialog(onDismissPopup = {
                            loadingPopupDismissed = true
                            movingInspectionToBackground = moveTaskToBack(true)
                        }, onBack = viewModel::cancel)
                    }
                    TextInspectionUiState.Error, is TextInspectionUiState.AuthenticationError -> InspectionErrorDialog(
                        message = (state as? TextInspectionUiState.AuthenticationError)?.message ?: if (viewModel.hasPendingLookup)
                            "결과를 조회하지 못했어요. 다시 시도하면 같은 분석 ID로 확인합니다."
                        else "텍스트 검사를 완료하지 못했어요. 다시 시도하면 같은 텍스트로 검사합니다.",
                        onRetry = {
                            loadingPopupDismissed = false
                            viewModel.retry()
                        },
                        onCancelInspection = viewModel::cancelError,
                    )
                    is TextInspectionUiState.RequestError -> InspectionErrorDialog(
                        message = buildString {
                            if (currentState.error.pendingAnalysisId != null) append("결과를 조회하지 못했어요.\n")
                            append(currentState.error.message)
                            if (currentState.error.pendingAnalysisId != null) append("\n다시 시도하면 같은 분석 ID로 확인합니다.")
                        },
                        onRetry = {
                            loadingPopupDismissed = false
                            viewModel.retry()
                        },
                        onCancelInspection = viewModel::cancelError,
                        showRetry = currentState.error.retryAllowed,
                    )
                    TextInspectionUiState.Interrupted -> InspectionErrorDialog(
                        message = "이전 검사 진행 상태를 복구하지 못했어요. 검사 기록을 먼저 확인해 주세요.",
                        onRetry = {},
                        onCancelInspection = viewModel::cancelError,
                        showRetry = false,
                    )
                    is TextInspectionUiState.Pending -> AlertDialog(
                        onDismissRequest = viewModel::cancel,
                        title = { Text("분석 진행 중") },
                        text = { Text("요청이 접수되었어요. 잠시 후 결과를 다시 확인해 주세요.") },
                        confirmButton = {
                            TextButton(onClick = {
                                loadingPopupDismissed = false
                                viewModel.retry()
                            }) { Text("결과 다시 확인") }
                        },
                        dismissButton = {
                            TextButton(onClick = { movingInspectionToBackground = moveTaskToBack(true) }) { Text("닫기") }
                        },
                    )
                    else -> Unit
                }
            }
        }
    }
}
