package com.dundueni.app.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dundueni.app.data.auth.AuthSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive

class SignUpCredentialsViewModel(
    email: String,
    private val submitter: SignUpSubmitter,
    policy: AuthInputPolicy = AuthInputPolicy.PREVIEW_RESET,
    private val saveSession: (AuthSession) -> Unit,
    private val beginSessionCommit: (() -> (AuthSession) -> Unit)? = null,
) : ViewModel() {
    private val state = MutableStateFlow(SignUpCredentialsUiState(email = email, policy = policy))
    private var pendingSession: AuthSession? = null
    val uiState = state.asStateFlow()
    private val editable get() = with(state.value) {
        !submitting && !completed && !savingSession && !needsVerification && !signupUnconfirmed
    }

    fun changeEmail(value: String) { if (editable) state.update { it.copy(email = value, emailTouched = true, message = null) } }

    fun changePassword(value: String) { if (editable) state.update { it.copy(password = value, passwordTouched = true, message = null) } }
    fun changeConfirmation(value: String) { if (editable) state.update { it.copy(confirmation = value, confirmationTouched = true, message = null) } }
    fun changeNickname(value: String) { if (editable) state.update { it.copy(nickname = value, nicknameTouched = true, serverNicknameError = null, message = null) } }
    fun togglePassword() { if (editable) state.update { it.copy(passwordVisible = !it.passwordVisible) } }

    private var commitSession: ((AuthSession) -> Unit)? = null

    fun submit() {
        if (state.value.submitting || state.value.completed) return
        if (pendingSession != null) { persistSession(); return }
        state.update { it.copy(emailTouched = true, passwordTouched = true, confirmationTouched = true, nicknameTouched = true) }
        if (!state.value.canSubmit) return
        val input = state.value
        commitSession = try {
            beginSessionCommit?.invoke()
        } catch (_: Exception) {
            state.update { it.copy(message = "로그인을 준비하지 못했습니다. 다시 시도해 주세요.") }
            return
        }
        state.update { it.copy(submitting = true, message = null) }
        viewModelScope.launch {
            val outcome = try {
                submitter.submit(input.normalizedEmail, input.password, input.normalizedNickname)
            } catch (cancelled: CancellationException) {
                state.update { it.copy(submitting = false) }
                throw cancelled
            } catch (_: Exception) { SignUpOutcome.Unconfirmed }
            ensureActive()
            if (outcome is SignUpOutcome.Authenticated) {
                pendingSession = outcome.session
                state.update { it.copy(password = "", confirmation = "", passwordVisible = false, savingSession = true) }
                persistSession()
                return@launch
            }
            commitSession = null
            state.update {
                when (outcome) {
                    is SignUpOutcome.Authenticated -> error("Handled above")
                    is SignUpOutcome.Rejected -> when (outcome.reason) {
                        AuthFailure.VERIFICATION_EXPIRED, AuthFailure.VERIFICATION_INVALID -> it.copy(
                            submitting = false, needsVerification = true, message = outcome.reason.message,
                            password = "", confirmation = "", passwordVisible = false,
                        )
                        else -> it.copy(submitting = false, message = outcome.reason.message)
                    }
                    SignUpOutcome.Unavailable -> it.copy(submitting = false, message = "회원가입 연결을 준비 중입니다.")
                    SignUpOutcome.NicknameTaken -> it.copy(submitting = false, serverNicknameError = "이미 사용 중인 닉네임입니다.")
                    SignUpOutcome.Unconfirmed -> it.copy(
                        submitting = false, signupUnconfirmed = true,
                        password = "", confirmation = "", passwordVisible = false,
                        message = "가입 결과를 확인하지 못했습니다. 설정한 비밀번호로 로그인해 보세요.",
                    )
                }
            }
        }
    }

    private fun persistSession() {
        val session = pendingSession ?: return
        state.update { it.copy(submitting = true, message = null) }
        try {
            (commitSession ?: saveSession)(session)
            commitSession = null
            pendingSession = null
            state.update {
                it.copy(
                    submitting = false,
                    savingSession = false,
                    completed = true,
                    emailTouched = false,
                    passwordTouched = false,
                    confirmationTouched = false,
                    email = session.email ?: it.normalizedEmail,
                    nickname = session.nickname ?: it.normalizedNickname,
                )
            }
        } catch (_: Exception) {
            state.update { it.copy(submitting = false, message = "가입은 완료되었지만 로그인 정보를 저장하지 못했습니다. 다시 시도해 주세요.") }
        }
    }
}
