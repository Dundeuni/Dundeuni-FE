package com.dundueni.app.feature.auth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.tooling.preview.Preview
import com.dundueni.app.ui.theme.DundueniFETheme
import com.dundueni.app.ui.theme.LocalEasyMode

@Composable
private fun P3LoginPreview(state: LoginUiState, easy: Boolean = false) {
    DundueniFETheme {
        CompositionLocalProvider(LocalEasyMode provides easy) {
            LoginScreen(
                state = state, onEmailChange = {}, onPasswordChange = {},
                onTogglePassword = {}, onLogin = {}, onSignUp = {},
                onResetPassword = {}, onKakaoLogin = {}, onGoogleLogin = {},
            )
        }
    }
}

private val LoginSubmittingSample = LoginUiState(
    email = "preview@example.com", password = "Preview123!", submitting = true,
)

@Preview(name = "P3 로그인 · 제출 중", widthDp = 390, heightDp = 854, showBackground = true)
@Composable
private fun LoginSubmittingPreview() = P3LoginPreview(LoginSubmittingSample)

@Preview(name = "로그인 · 쉬운 모드 · 제출 중", widthDp = 390, heightDp = 854, showBackground = true)
@Composable
private fun EasyLoginSubmittingPreview() = P3LoginPreview(LoginSubmittingSample, easy = true)

@Preview(name = "P3 로그인 · 서버 연결 오류", widthDp = 390, heightDp = 854, showBackground = true)
@Composable
private fun LoginConnectionErrorPreview() = P3LoginPreview(
    LoginUiState(
        email = "preview@example.com", password = "Preview123!",
        message = "연결하지 못했습니다. 다시 시도해 주세요.",
    ),
)

@Preview(name = "P3 비밀번호 재설정 · 이메일 인증 단계", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ResetVerificationPreview() = DundueniFETheme {
    EmailVerificationScreen(
        state = EmailVerificationUiState(
            email = "preview@example.com", hasSentCode = true, remainingSeconds = 180,
        ),
        onEmailChange = {}, onCodeChange = {}, onSendCode = {},
        onCheckCode = {}, onBack = {}, passwordReset = true,
    )
}

@Composable
private fun P3PasswordResetPreview(state: PasswordResetUiState, easy: Boolean = false) {
    DundueniFETheme {
        CompositionLocalProvider(LocalEasyMode provides easy) {
            PasswordResetScreen(
                state = state, onPasswordChange = {}, onConfirmationChange = {},
                onTogglePassword = {}, onSubmit = {}, onBack = {}, onLogin = {},
            )
        }
    }
}

private val ResetEmptyState = PasswordResetUiState(
    fields = SignUpCredentialsUiState(email = "preview@example.com", policy = AuthInputPolicy.PREVIEW_RESET),
    settingPassword = true,
)

private val ResetFilledState = ResetEmptyState.copy(
    fields = ResetEmptyState.fields.copy(password = "Preview123!", confirmation = "Preview123!"),
)

private val ResetSubmittingState = ResetFilledState.copy(submitting = true)
private val ResetNeedsVerificationState = ResetEmptyState.copy(
    needsVerification = true,
    message = "인증이 만료되었습니다. 이메일 인증을 다시 진행해 주세요.",
)
private val ResetFailedState = ResetFilledState.copy(
    message = "비밀번호를 변경하지 못했습니다. 다시 시도해 주세요.",
)
private val ResetCompletedState = ResetEmptyState.copy(completed = true)

@Preview(name = "P3 비밀번호 재설정 · 입력 전", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ResetEmptyPreview() = P3PasswordResetPreview(ResetEmptyState)

@Preview(name = "P3 비밀번호 재설정 · 입력 완료", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ResetFilledPreview() = P3PasswordResetPreview(ResetFilledState)

@Preview(name = "P3 비밀번호 재설정 · 변경 처리 중", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ResetSubmittingPreview() = P3PasswordResetPreview(ResetSubmittingState)

@Preview(name = "P3 비밀번호 재설정 · 재인증 필요", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ResetNeedsVerificationPreview() = P3PasswordResetPreview(ResetNeedsVerificationState)

@Preview(name = "P3 비밀번호 재설정 · 변경 실패", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ResetFailedPreview() = P3PasswordResetPreview(ResetFailedState)

@Preview(name = "P3 비밀번호 재설정 · 변경 완료", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ResetCompletedPreview() = P3PasswordResetPreview(ResetCompletedState)

@Preview(name = "쉬운 모드 · 비밀번호 재설정 · 입력 전", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun EasyResetEmptyPreview() = P3PasswordResetPreview(ResetEmptyState, easy = true)

@Preview(name = "쉬운 모드 · 비밀번호 재설정 · 입력 완료", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun EasyResetFilledPreview() = P3PasswordResetPreview(ResetFilledState, easy = true)

@Preview(name = "쉬운 모드 · 비밀번호 재설정 · 변경 처리 중", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun EasyResetSubmittingPreview() = P3PasswordResetPreview(ResetSubmittingState, easy = true)

@Preview(name = "쉬운 모드 · 비밀번호 재설정 · 재인증 필요", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun EasyResetNeedsVerificationPreview() = P3PasswordResetPreview(ResetNeedsVerificationState, easy = true)

@Preview(name = "쉬운 모드 · 비밀번호 재설정 · 변경 실패", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun EasyResetFailedPreview() = P3PasswordResetPreview(ResetFailedState, easy = true)

@Preview(name = "쉬운 모드 · 비밀번호 재설정 · 변경 완료", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun EasyResetCompletedPreview() = P3PasswordResetPreview(ResetCompletedState, easy = true)
