package com.dundueni.app.feature.auth

import com.dundueni.app.data.auth.AuthSession

data class LoginUiState(
    val email: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    val emailError: String? = null,
    val passwordError: String? = null,
    val message: String? = null,
    val credentialsRejected: Boolean = false,
    val submitting: Boolean = false,
    val navigationPending: Boolean = false,
) {
    override fun toString() = "LoginUiState(submitting=$submitting, navigationPending=$navigationPending)"
}

sealed interface LoginOutcome {
    data class Success(val session: AuthSession) : LoginOutcome
    data object InvalidCredentials : LoginOutcome
    data object Unavailable : LoginOutcome
    data object Cancelled : LoginOutcome
    data object ConnectionError : LoginOutcome
    data class Rejected(val reason: AuthFailure) : LoginOutcome
}

/** 인증 API 담당자가 연결할 제출 계약. 비밀번호를 저장하거나 로그에 남기지 않는다. */
fun interface LoginSubmitter {
    suspend fun submit(email: String, password: String): LoginOutcome
}
