package com.dundueni.app.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dundueni.app.data.auth.AuthSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LoginViewModel(
    private val submitter: LoginSubmitter,
    initialState: LoginUiState = LoginUiState(),
    private val saveSession: (AuthSession) -> Unit = {},
) : ViewModel() {
    private val state = MutableStateFlow(initialState)
    val uiState = state.asStateFlow()
    private var submission: Job? = null

    fun changeEmail(value: String) {
        if (state.value.submitting) return
        state.update { it.copy(email = value, emailError = null, message = null, credentialsRejected = false) }
    }

    fun changePassword(value: String) {
        if (state.value.submitting) return
        state.update { it.copy(password = value, passwordError = null, message = null, credentialsRejected = false) }
    }

    fun togglePasswordVisibility() {
        if (state.value.submitting) return
        state.update { it.copy(passwordVisible = !it.passwordVisible) }
    }

    fun consumeNavigation() {
        state.update { it.copy(navigationPending = false) }
    }

    fun login() {
        if (state.value.submitting || state.value.navigationPending || submission?.isActive == true) return
        val input = state.value
        val email = input.email.trim().lowercase()
        val emailError = LoginInputValidator.emailError(email)
        val passwordError = LoginInputValidator.passwordError(input.password)
        if (emailError != null || passwordError != null) {
            state.update { it.copy(emailError = emailError, passwordError = passwordError, message = null, credentialsRejected = false) }
            return
        }
        state.update { it.copy(submitting = true, message = null, credentialsRejected = false) }
        submission = viewModelScope.launch {
            val outcome = try {
                submitter.submit(email, input.password)
            } catch (cancelled: CancellationException) {
                state.update { it.copy(submitting = false) }
                throw cancelled
            } catch (_: Exception) {
                LoginOutcome.ConnectionError
            }
            when (outcome) {
                is LoginOutcome.Rejected -> state.update { it.copy(submitting = false, message = outcome.reason.message) }
                is LoginOutcome.Success -> {
                    try {
                        saveSession(outcome.session)
                        state.update { LoginUiState(email = outcome.session.email ?: email, navigationPending = true) }
                    } catch (_: Exception) {
                        state.update { it.copy(submitting = false, message = "로그인 정보를 저장하지 못했습니다. 다시 시도해 주세요.") }
                    }
                }
                LoginOutcome.InvalidCredentials -> state.update {
                    it.copy(submitting = false, credentialsRejected = true, message = "이메일 또는 비밀번호가 일치하지 않습니다.")
                }
                LoginOutcome.Unavailable -> state.update {
                    it.copy(submitting = false, message = "로그인 연결을 준비 중입니다.")
                }
                LoginOutcome.ConnectionError -> state.update {
                    it.copy(submitting = false, message = "연결하지 못했습니다. 다시 시도해 주세요.")
                }
            }
        }
    }
}
