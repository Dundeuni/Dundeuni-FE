package com.dundueni.app.feature.auth

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

interface PasswordResetGateway : EmailVerificationGateway {
    suspend fun resetPassword(
        grant: EmailVerificationGrant,
        password: String,
        confirmation: String,
    ): PasswordResetOutcome
}

sealed interface PasswordResetOutcome {
    data object Changed : PasswordResetOutcome
    data object Unavailable : PasswordResetOutcome
    data object VerificationExpired : PasswordResetOutcome
    data object Rejected : PasswordResetOutcome
    data object Unconfirmed : PasswordResetOutcome
    data class Failed(val reason: AuthFailure) : PasswordResetOutcome
}

data class PasswordResetUiState(
    val fields: SignUpCredentialsUiState = SignUpCredentialsUiState(policy = AuthInputPolicy.LOCAL),
    val settingPassword: Boolean = false,
    val submitting: Boolean = false,
    val completed: Boolean = false,
    val needsVerification: Boolean = false,
    val canReverify: Boolean = false,
    val unconfirmed: Boolean = false,
    val message: String? = null,
) {
    val editable get() = settingPassword && !submitting && !completed && !needsVerification && !unconfirmed
    val canSubmit get() = editable && fields.newPasswordValid && fields.passwordsMatch
}

class PasswordResetViewModel(
    private val gateway: PasswordResetGateway,
    private val onChanged: (String) -> Unit = {},
    private val now: () -> Long = SystemClock::elapsedRealtime,
) : ViewModel() {
    private val state = MutableStateFlow(PasswordResetUiState())
    val uiState = state.asStateFlow()
    private var expiry: Job? = null
    private var grant: EmailVerificationGrant? = null

    fun begin(verificationGrant: EmailVerificationGrant) {
        if (state.value.settingPassword || LoginInputValidator.emailError(verificationGrant.email) != null ||
            !verificationGrant.isValidFor(verificationGrant.email, EmailVerificationPurpose.PASSWORD_RESET, now())
        ) return
        grant = verificationGrant
        state.value = PasswordResetUiState(settingPassword = true, fields = emptyFields(verificationGrant.email))
        expiry = viewModelScope.launch {
            delay((verificationGrant.expiresAtElapsedMillis - now()).coerceAtLeast(0L))
            refreshGrant()
        }
    }

    fun returnToVerification() {
        if (state.value.submitting) return
        clearGrant()
        state.value = PasswordResetUiState()
    }

    fun refreshGrant() {
        val current = grant ?: return
        if (!state.value.submitting &&
            !current.isValidFor(state.value.fields.email, EmailVerificationPurpose.PASSWORD_RESET, now())
        ) {
            clearGrant()
            state.update { it.copy(needsVerification = true, fields = emptyFields(it.fields.email),
                message = "이메일 인증을 다시 진행해 주세요.") }
        }
    }

    fun changePassword(value: String) {
        if (state.value.editable) state.update { it.copy(fields = it.fields.copy(password = value, passwordTouched = true), message = null) }
    }

    fun changeConfirmation(value: String) {
        if (state.value.editable) state.update { it.copy(fields = it.fields.copy(confirmation = value, confirmationTouched = true), message = null) }
    }

    fun togglePassword() {
        if (state.value.editable) state.update { it.copy(fields = it.fields.copy(passwordVisible = !it.fields.passwordVisible)) }
    }

    fun submit() {
        refreshGrant()
        if (!state.value.editable) return
        state.update { it.copy(fields = it.fields.copy(passwordTouched = true, confirmationTouched = true)) }
        val proof = grant ?: return
        if (!state.value.canSubmit) return
        val fields = state.value.fields
        state.update { it.copy(submitting = true, message = null) }
        viewModelScope.launch {
            val outcome = try {
                gateway.resetPassword(proof, fields.password, fields.confirmation)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                PasswordResetOutcome.Unconfirmed
            }
            val message = when (outcome) {
                PasswordResetOutcome.Changed -> {
                    clearGrant()
                    val cleanup = runCatching { onChanged(fields.email) }
                    state.update { it.copy(submitting = false, completed = true, fields = emptyFields(fields.email),
                        message = if (cleanup.isFailure) "기기에 남은 로그인 정보를 정리하지 못했습니다." else null) }
                    return@launch
                }
                PasswordResetOutcome.VerificationExpired -> {
                    clearGrant()
                    state.update { it.copy(submitting = false, needsVerification = true, fields = emptyFields(fields.email),
                        message = "이메일 인증을 다시 진행해 주세요.") }
                    return@launch
                }
                PasswordResetOutcome.Unconfirmed -> {
                    clearGrant()
                    state.update { it.copy(submitting = false, unconfirmed = true, fields = emptyFields(fields.email),
                        message = "변경 결과를 확인하지 못했습니다. 새 비밀번호로 로그인해 보세요.") }
                    return@launch
                }
                PasswordResetOutcome.Rejected -> "다른 비밀번호로 다시 시도하거나 이메일을 다시 인증해 주세요."
                PasswordResetOutcome.Unavailable -> "비밀번호 변경에 연결할 수 없습니다."
                is PasswordResetOutcome.Failed -> outcome.reason.message
            }
            state.update { it.copy(submitting = false, canReverify = it.canReverify || outcome == PasswordResetOutcome.Rejected, message = message) }
            refreshGrant()
        }
    }

    private fun clearGrant() {
        expiry?.cancel()
        grant = null
    }

    private fun emptyFields(email: String) = SignUpCredentialsUiState(email = email, policy = AuthInputPolicy.LOCAL)
}

internal object UnconnectedPasswordResetGateway : PasswordResetGateway {
    override suspend fun sendCode(email: String) = SendCodeOutcome.Unavailable
    override suspend fun verifyCode(emailOrChallengeId: String, code: String) = VerifyCodeOutcome.Unavailable
    override suspend fun resetPassword(grant: EmailVerificationGrant, password: String, confirmation: String) =
        PasswordResetOutcome.Unavailable
}
