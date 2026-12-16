package com.dundueni.app.feature.capture

import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.dundueni.app.data.auth.AccountPreferences
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.feature.analysis.bindInspectionOwner
import com.dundueni.app.feature.analysis.requireInspectionOwner
import com.dundueni.app.feature.floatingbutton.FloatingButtonService
import com.dundueni.app.ui.theme.DundueniFETheme

/**
 * 이름에 Test가 있지만 실제 화면 검사에서 권한 승인을 중계하는 Activity다.
 * 다른 앱의 화면을 읽으려면 사용자가 시스템 화면 공유 창에서 승인해야 한다.
 * 플로팅 서비스의 요청을 받아 승인 창을 열고, 승인 결과를 캡처 서비스에 넘긴다.
 * ResultReceiver는 Activity와 플로팅 서비스가 상태와 응답을 주고받는 통로다.
 * 요청한 쪽이 여전히 유효한지 확인해 불필요한 캡처 서비스 실행을 막는다.
 * 이 Activity가 닫힌 뒤 플로팅 서비스에 알리고, 실제 캡처는 서비스에 맡긴다.
 */
class MediaProjectionTestActivity : ComponentActivity() {
    companion object {
        const val EXTRA_RECEIVER = "capture_result_receiver"
        const val EXTRA_REPLY = "capture_owner_reply"
        const val PERMISSION_OPENED = 1
        const val PERMISSION_APPROVED = 2
        const val PERMISSION_CANCELLED = 3
        const val CHECK_REQUEST = 4
        const val PERMISSION_LAUNCH_FAILED = 5
        const val CAPTURE_SERVICE_START_FAILED = 6
        private const val DISCLOSURE_KEY = "screen_capture_disclosure_version"
        private const val DISCLOSURE_VERSION = "1"
        private const val STATE_FAILURE = "permission_failure"
        private const val STATE_COMPLETED = "permission_completed"
        private const val STATE_STARTED = "service_started"
        private const val STATE_REQUESTED = "permission_requested"
    }

    private var receiver: ResultReceiver? = null
    private var completed = false
    private var serviceStarted = false
    private var failureCode = 0
    private var permissionRequested = false
    private val handler = Handler(Looper.getMainLooper())
    private val ownerTimeout = Runnable { finish() }
    private var sessionOwner: String? = null
    private val captureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (completed || !permissionRequested) return@registerForActivityResult
            completed = true
            if (result.resultCode == RESULT_OK && result.data != null) {
                val token = intent.getStringExtra(MediaProjectionService.EXTRA_REQUEST_TOKEN)
                if (AuthSessionRuntime.isOwner(this, sessionOwner) && FloatingButtonService.claimCaptureApproval(token)) {
                    try {
                        ContextCompat.startForegroundService(this,
                            Intent(this, MediaProjectionService::class.java).bindInspectionOwner(this, sessionOwner).apply {
                                putExtra(MediaProjectionService.EXTRA_REQUEST_TOKEN, token)
                                putExtra(MediaProjectionService.EXTRA_RESULT_CODE, result.resultCode)
                                putExtra(MediaProjectionService.EXTRA_DATA, result.data)
                            })
                        serviceStarted = true
                    } catch (error: RuntimeException) {
                        Log.e("ProjectionPermission", "캡처 서비스 시작 실패", error)
                        failureCode = CAPTURE_SERVICE_START_FAILED
                    }
                }
                finish()
            } else {
                finish()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessionOwner = requireInspectionOwner() ?: return
        @Suppress("DEPRECATION")
        val resultReceiver = intent.getParcelableExtra<ResultReceiver>(EXTRA_RECEIVER)
        receiver = resultReceiver
        completed = savedInstanceState?.getBoolean(STATE_COMPLETED) ?: false
        serviceStarted = savedInstanceState?.getBoolean(STATE_STARTED) ?: false
        failureCode = savedInstanceState?.getInt(STATE_FAILURE) ?: 0
        permissionRequested = savedInstanceState?.getBoolean(STATE_REQUESTED) ?: false
        if (receiver == null || completed) {
            finish()
            return
        }
        confirmOwner(PERMISSION_OPENED) {
            // Activity Result registry restores the in-flight request on recreation.
            if (permissionRequested) return@confirmOwner
            val session = AuthSessionRuntime.boundStore(this, sessionOwner).read() ?: run {
                finish()
                return@confirmOwner
            }
            val preferences = session.userId?.takeIf(String::isNotBlank)?.let {
                AccountPreferences(this, it)
            }
            if (preferences?.read(DISCLOSURE_KEY) == DISCLOSURE_VERSION) {
                confirmOwner(CHECK_REQUEST, ::requestScreenShare)
            } else {
                showDisclosure(preferences)
            }
        }
    }

    private fun showDisclosure(preferences: AccountPreferences?) {
        setContent {
            DundueniFETheme {
                var showDialog by remember { mutableStateOf(true) }
                var submitting by remember { mutableStateOf(false) }
                var saveFailed by remember { mutableStateOf(false) }
                if (showDialog) {
                    AlertDialog(
                        onDismissRequest = ::finish,
                        title = { Text("화면 검사 전 확인") },
                        text = {
                            val message = "화면 공유를 승인하면 검사 대상 선택 전에 전체 화면 캡처 이미지가 분석 서버로 전송돼요. " +
                                "부분 검사는 그 전송이 끝난 뒤에 선택할 수 있어요. " +
                                "계속하기 전에 화면에 보이는 개인정보를 가려 주세요."
                            Text(
                                text = if (saveFailed) "$message\n\n동의를 저장하지 못했어요. 다시 시도해 주세요." else message,
                                modifier = Modifier.verticalScroll(rememberScrollState()),
                            )
                        },
                        dismissButton = { TextButton(onClick = ::finish) { Text("취소") } },
                        confirmButton = {
                            TextButton(
                                enabled = !submitting,
                                onClick = approve@{
                                    if (submitting) return@approve
                                    submitting = true
                                    confirmOwner(CHECK_REQUEST) {
                                        if (!AuthSessionRuntime.isOwner(this, sessionOwner)) {
                                            finish()
                                        } else if (preferences?.write(DISCLOSURE_KEY, DISCLOSURE_VERSION) == false) {
                                            saveFailed = true
                                            submitting = false
                                        } else {
                                            showDialog = false
                                            requestScreenShare()
                                        }
                                    }
                                },
                            ) { Text("계속") }
                        },
                    )
                }
            }
        }
    }

    private fun requestScreenShare() {
        if (permissionRequested) return
        if (!AuthSessionRuntime.isOwner(this, sessionOwner)) {
            finish()
            return
        }
        permissionRequested = true
        try {
            val manager = getSystemService(MediaProjectionManager::class.java)
            val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            }
            captureLauncher.launch(captureIntent)
        } catch (error: Exception) {
            Log.e("ProjectionPermission", "화면 공유 승인 화면 실행 실패", error)
            failureCode = PERMISSION_LAUNCH_FAILED
            completed = true
            finish()
        }
    }

    // 요청한 플로팅 서비스가 응답할 때만 진행하며, 응답이 없으면 중계 화면을 닫는다.
    private fun confirmOwner(event: Int, onConfirmed: () -> Unit) {
        handler.postDelayed(ownerTimeout, 5_000L)
        val reply = object : ResultReceiver(handler) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                handler.removeCallbacks(ownerTimeout)
                if (isFinishing || isDestroyed) return
                if (resultCode == RESULT_OK) onConfirmed() else finish()
            }
        }
        receiver?.send(event, Bundle().apply { putParcelable(EXTRA_REPLY, reply) })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_COMPLETED, completed)
        outState.putBoolean(STATE_STARTED, serviceStarted)
        outState.putInt(STATE_FAILURE, failureCode)
        outState.putBoolean(STATE_REQUESTED, permissionRequested)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        handler.removeCallbacks(ownerTimeout)
        super.onDestroy()
        // Do not arm capture while this Activity is still alive, or on configuration change.
        if (!isChangingConfigurations) {
            val resultCode = when {
                failureCode != 0 -> failureCode
                serviceStarted -> PERMISSION_APPROVED
                else -> PERMISSION_CANCELLED
            }
            receiver?.send(resultCode, null)
        }
    }
}
