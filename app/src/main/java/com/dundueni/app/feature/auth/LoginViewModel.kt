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
import kotlinx.coroutines.ensureActive

class LoginViewModel(
    private val submitter: LoginSubmitter,
    initialState: LoginUiState = LoginUiState(),
    private val saveSession: (AuthSession) -> Unit = {},
    private val beginSessionCommit: (() -> (AuthSession) -> Unit)? = null,
) : ViewModel() {
    private val state = MutableStateFlow(initialState)
    val uiState = state.asStateFlow()
    private var submission: Job? = null
    private var pendingSession: AuthSession? = null
    private var commitSession: ((AuthSession) -> Unit)? = null
    private var abandoned = false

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

    fun consumeNavigation(): Boolean {
        if (abandoned || !state.value.navigationPending) return false
        val session = pendingSession
        pendingSession = null
        val commit = commitSession
        commitSession = null
        state.update { it.copy(navigationPending = false) }
        if (session != null) {
            try {
                requireNotNull(commit)(session)
            } catch (_: Exception) {
                state.update { it.copy(message = "로그인 정보를 저장하지 못했습니다. 다시 시도해 주세요.") }
                return false
            }
        }
        return true
    }

    fun abandon() {
        abandoned = true
        submission?.cancel()
        pendingSession = null
        commitSession = null
        state.value = LoginUiState()
    }

    fun login() {
        if (!canSubmit()) return
        val input = state.value
        val email = input.email.trim().lowercase()
        val emailError = LoginInputValidator.emailError(email)
        val passwordError = LoginInputValidator.passwordError(input.password)
        if (emailError != null || passwordError != null) {
            state.update { it.copy(emailError = emailError, passwordError = passwordError, message = null, credentialsRejected = false) }
            return
        }
        submitLogin(email) { submitter.submit(email, input.password) }
    }

    fun loginSocial(operation: suspend () -> LoginOutcome?) {
        loginWithProvider { operation() ?: LoginOutcome.Cancelled }
    }

    internal fun loginWithProvider(authenticate: suspend () -> LoginOutcome) {
        if (canSubmit()) submitLogin(authenticate = authenticate)
    }

    private fun canSubmit(): Boolean =
        !abandoned && !state.value.submitting && !state.value.navigationPending && submission?.isActive != true

    private fun submitLogin(email: String = "", authenticate: suspend () -> LoginOutcome) {
        state.update {
            it.copy(submitting = true, message = null, credentialsRejected = false, emailError = null, passwordError = null)
        }
        commitSession = beginSessionCommit?.invoke()
        submission = viewModelScope.launch {
            val outcome = try {
                authenticate()
            } catch (cancelled: CancellationException) {
                finishSubmission()
                throw cancelled
            } catch (_: Exception) {
                LoginOutcome.ConnectionError
            }
            ensureActive()
            if (abandoned) return@launch
            when (outcome) {
                LoginOutcome.Cancelled -> finishSubmission()
                is LoginOutcome.Rejected -> finishSubmission(outcome.reason.message)
                is LoginOutcome.Success -> {
                    try {
                        if (commitSession != null) pendingSession = outcome.session
                        else saveSession(outcome.session)
                        state.update { LoginUiState(email = outcome.session.email ?: email, navigationPending = true) }
                    } catch (_: Exception) {
                        finishSubmission("로그인 정보를 저장하지 못했습니다. 다시 시도해 주세요.")
                    }
                }
                LoginOutcome.InvalidCredentials -> finishSubmission(
                    "이메일 또는 비밀번호가 일치하지 않습니다.",
                    credentialsRejected = true,
                )
                LoginOutcome.Unavailable -> finishSubmission("로그인 연결을 준비 중입니다.")
                LoginOutcome.ConnectionError -> finishSubmission("연결하지 못했습니다. 다시 시도해 주세요.")
            }
        }
    }

    private fun finishSubmission(message: String? = null, credentialsRejected: Boolean = false) {
        commitSession = null
        state.update { it.copy(submitting = false, credentialsRejected = credentialsRejected, message = message) }
    }
}
