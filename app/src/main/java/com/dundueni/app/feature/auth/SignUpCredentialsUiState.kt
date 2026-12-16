package com.dundueni.app.feature.auth

import com.dundueni.app.data.auth.AuthSession

data class SignUpCredentialsUiState(
    val email: String = "",
    val password: String = "",
    val confirmation: String = "",
    val nickname: String = "",
    val passwordVisible: Boolean = false,
    val passwordTouched: Boolean = false,
    val confirmationTouched: Boolean = false,
    val nicknameTouched: Boolean = false,
    val submitting: Boolean = false,
    val completed: Boolean = false,
    val message: String? = null,
    val serverNicknameError: String? = null,
    val policy: AuthInputPolicy = AuthInputPolicy.PREVIEW_RESET,
    val savingSession: Boolean = false,
    val emailTouched: Boolean = false,
    val needsVerification: Boolean = false,
    val signupUnconfirmed: Boolean = false,
) {
    private val isLocalSignUp get() = policy == AuthInputPolicy.LOCAL
    val normalizedEmail get() = if (isLocalSignUp) email.normalizedSignUpEmail() else email
    val normalizedNickname get() = if (isLocalSignUp) nickname.trimForSignup() else nickname.trim()
    val lengthSatisfied get() = password.length in policy.passwordMin..policy.passwordMax
    // The backend's JavaScript lookaheads stop at a line or paragraph separator.
    private val combinationInput get() = if (isLocalSignUp) password.takeWhile { it != '\u2028' && it != '\u2029' } else password
    val combinationSatisfied get() = !policy.requiresCombination || combinationInput.let { value ->
        value.any { it in 'a'..'z' || it in 'A'..'Z' } && value.any { it in '0'..'9' }
    }
    val specialSatisfied get() = if (isLocalSignUp) serverSpecialCharacter.containsMatchIn(combinationInput)
        else password.any { !it.isLetterOrDigit() && !it.isWhitespace() }
    private val hasControlCharacter get() = isLocalSignUp && password.any { it <= '\u001f' || it == '\u007f' }
    val newPasswordValid get() = lengthSatisfied && combinationSatisfied &&
        (!isLocalSignUp || specialSatisfied) && !hasControlCharacter
    val passwordsMatch get() = password.isNotEmpty() && password == confirmation
    val nicknameLength get() = if (isLocalSignUp) normalizedNickname.signupLength() else nickname.codePointCount(0, nickname.length)

    private val emailValidationError: String? get() = if (isLocalSignUp) LoginInputValidator.emailError(normalizedEmail) else null
    val emailError: String? get() = if (emailTouched) emailValidationError else null
    val passwordError: String? get() = when {
        !passwordTouched -> null
        password.isEmpty() -> "비밀번호를 입력해 주세요."
        !lengthSatisfied -> "비밀번호는 ${policy.passwordMin}~${policy.passwordMax}자로 입력해 주세요."
        hasControlCharacter -> "비밀번호에 제어문자를 사용할 수 없습니다."
        !combinationSatisfied -> "영문과 숫자를 함께 입력해 주세요."
        isLocalSignUp && !specialSatisfied -> "특수문자를 하나 이상 입력해 주세요."
        else -> null
    }
    val confirmationError: String? get() = when {
        !confirmationTouched -> null
        confirmation.isEmpty() -> "비밀번호를 다시 입력해 주세요."
        !passwordsMatch -> "비밀번호가 일치하지 않습니다."
        else -> null
    }
    val nicknameValidationError: String? get() = serverNicknameError ?: when {
        normalizedNickname.isEmpty() -> "닉네임을 입력해 주세요."
        nicknameLength < policy.nicknameMin -> "닉네임은 ${policy.nicknameMin}자 이상 입력해 주세요."
        nicknameLength > policy.nicknameMax -> "글자 제한수를 초과하였습니다."
        isLocalSignUp && normalizedNickname.any { it <= '\u001f' || it == '\u007f' } -> "닉네임에 제어문자를 사용할 수 없습니다."
        else -> null
    }
    val nicknameError get() = if (nicknameTouched) nicknameValidationError else serverNicknameError

    val canSubmit get() = !submitting && !completed && !needsVerification && !signupUnconfirmed && (
        savingSession || (emailValidationError == null && newPasswordValid &&
            passwordsMatch && nicknameValidationError == null)
        )

    override fun toString() = "SignUpCredentialsUiState(submitting=$submitting, completed=$completed, savingSession=$savingSession)"
}

internal fun String.normalizedSignUpEmail() = trimForSignup().lowercase()

private fun String.trimForSignup() = trim { it in '\t'..'\r' || it == '\uFEFF' || Character.isSpaceChar(it) }

// Match the backend's validator.js length for surrogate pairs and emoji presentation selectors.
private fun String.signupLength() = codePointCount(0, length) - presentationSequence.findAll(this).count()

// ECMAScript \s includes these whitespace and line-terminator characters.
private val serverSpecialCharacter = Regex("[^A-Za-z0-9\\u0009-\\u000d\\u0020\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]")

private val presentationSequence = Regex("[^\\uFE0E\\uFE0F][\\uFE0E\\uFE0F]")

sealed interface SignUpOutcome {
    data object Unavailable : SignUpOutcome
    data object NicknameTaken : SignUpOutcome
    data object Unconfirmed : SignUpOutcome
    data class Authenticated(val session: AuthSession) : SignUpOutcome
    data class Rejected(val reason: AuthFailure) : SignUpOutcome
}

fun interface SignUpSubmitter {
    suspend fun submit(email: String, password: String, nickname: String): SignUpOutcome
}
