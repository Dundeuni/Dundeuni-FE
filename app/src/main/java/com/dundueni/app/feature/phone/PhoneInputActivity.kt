package com.dundueni.app.feature.phone

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dundueni.app.feature.analysisresult.AnalysisResultActivity
import com.dundueni.app.feature.analysis.requireInspectionOwner
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.feature.floatingbutton.FloatingButtonManager
import com.dundueni.app.ui.theme.DundueniFETheme
import com.dundueni.app.ui.theme.PageBackground
import com.dundueni.app.ui.component.InspectionErrorDialog
import com.dundueni.app.ui.component.InspectionLoadingDialog
import java.io.IOException
import java.util.UUID

class PhoneInputActivity : ComponentActivity() {
    private val overlayOwner = "phone-input:${UUID.randomUUID()}"
    private lateinit var viewModel: PhoneInspectionViewModel
    private var movingInspectionToBackground = false

    override fun onResume() {
        movingInspectionToBackground = false
        super.onResume()
    }

    override fun onStart() {
        super.onStart()
        FloatingButtonManager.suspendForActivity(overlayOwner)
    }

    override fun onStop() {
        FloatingButtonManager.resumeForActivity(overlayOwner)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val owner = requireInspectionOwner() ?: return
        enableEdgeToEdge()
        viewModel = ViewModelProvider(this)[PhoneInspectionViewModel::class.java]
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                viewModel.cancel()
                finish()
            }
        })
        setContent {
            DundueniFETheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                val draft by viewModel.draft.collectAsStateWithLifecycle()
                val visibility by lifecycle.currentStateFlow.collectAsState()
                var loadingPopupDismissed by rememberSaveable { mutableStateOf(false) }
                Box(modifier = Modifier.background(PageBackground).safeDrawingPadding()) {
                    PhoneInputScreen(
                        onInspect = { phone ->
                            loadingPopupDismissed = false
                            viewModel.inspect(phone)
                        },
                        onClose = { viewModel.cancel(); finish() },
                        isInspecting = state == PhoneInspectionUiState.Loading,
                        draft = draft,
                        onDraftChange = viewModel::updateDraft,
                    )
                }
                when (state) {
                    PhoneInspectionUiState.Loading -> if (!loadingPopupDismissed) {
                        InspectionLoadingDialog(onDismissPopup = {
                            loadingPopupDismissed = true
                            movingInspectionToBackground = moveTaskToBack(true)
                        }, onBack = viewModel::cancel)
                    }
                    is PhoneInspectionUiState.Error -> InspectionErrorDialog(
                        message = (state as PhoneInspectionUiState.Error).message,
                        onRetry = {
                            loadingPopupDismissed = false
                            viewModel.retry()
                        },
                        onCancelInspection = viewModel::dismiss,
                        showRetry = (state as PhoneInspectionUiState.Error).canRetry,
                    )
                    else -> Unit
                }
                LaunchedEffect(state, visibility) {
                    if (visibility != Lifecycle.State.RESUMED || movingInspectionToBackground) return@LaunchedEffect
                    when (val current = state) {
                        is PhoneInspectionUiState.Success -> {
                            current.response.analysisId ?: return@LaunchedEffect
                            val result = current.result
                            val destination = try {
                                AnalysisResultActivity.createPhoneResultIntent(this@PhoneInputActivity, result, owner)
                            } catch (_: IOException) {
                                viewModel.onResultOpenFailure()
                                return@LaunchedEffect
                            }
                            if (!AuthSessionRuntime.isOwner(this@PhoneInputActivity, owner) ||
                                lifecycle.currentState != Lifecycle.State.RESUMED || movingInspectionToBackground ||
                                isFinishing || viewModel.uiState.value !== current)
                                return@LaunchedEffect
                            viewModel.dismiss()
                            startActivity(destination)
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
}
