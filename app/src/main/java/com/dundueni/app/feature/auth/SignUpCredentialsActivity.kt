package com.dundueni.app.feature.auth

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dundueni.app.MainActivity
import com.dundueni.app.data.auth.AuthDependencies
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.ui.theme.DundueniFETheme

class SignUpCredentialsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val flowId = intent.getStringExtra(SignUpFlowMemory.EXTRA_FLOW_ID)
        val authorization = { SignUpFlowMemory.authorization(flowId) }
        val viewModel = ViewModelProvider(this, object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass == SignUpCredentialsViewModel::class.java)
                @Suppress("UNCHECKED_CAST")
                return SignUpCredentialsViewModel(
                    email = authorization()?.email.orEmpty(),
                    submitter = AuthDependencies.signUpSubmitter(flowId),
                    policy = AuthInputPolicy.LOCAL,
                    saveSession = { error("Missing authentication attempt") },
                    beginSessionCommit = { AuthSessionRuntime.beginAuthentication(applicationContext)::save },
                ) as T
            }
        })[SignUpCredentialsViewModel::class.java]
        val state = viewModel.uiState.value
        if (!state.completed && !state.submitting && !state.savingSession &&
            !state.signupUnconfirmed && authorization() == null
        ) {
            returnToVerification(flowId)
            return
        }
        setContent {
            DundueniFETheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                BackHandler(enabled = state.submitting) {}
                SignUpCredentialsScreen(
                    state = state,
                    onPasswordChange = viewModel::changePassword,
                    onConfirmationChange = viewModel::changeConfirmation,
                    onNicknameChange = viewModel::changeNickname,
                    onTogglePassword = viewModel::togglePassword,
                    onSubmit = viewModel::submit,
                    onBack = { if (!viewModel.uiState.value.submitting) finish() },
                    onHome = {
                        startActivity(Intent(this, MainActivity::class.java).addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK,
                        ))
                        finish()
                    },
                    onProfile = { Toast.makeText(this, "프로필·보호자 설정 기능을 준비 중입니다.", Toast.LENGTH_SHORT).show() },
                    onReverify = { returnToVerification(flowId) },
                    onLogin = {
                        SignUpFlowMemory.remove(flowId)
                        startActivity(Intent(this, LoginActivity::class.java).addFlags(
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
                        ))
                        finish()
                    },
                )
            }
        }
    }

    private fun returnToVerification(flowId: String?) {
        val destination = if (SignUpFlowMemory.contains(flowId)) {
            EmailVerificationActivity::class.java
        } else {
            SignUpTermsActivity::class.java
        }
        startActivity(Intent(this, destination).apply {
            putExtra(SignUpFlowMemory.EXTRA_FLOW_ID, flowId)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
        finish()
    }
}
