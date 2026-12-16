package com.dundueni.app.feature.auth

enum class AuthFailure(val message: String) {
    INVALID_REQUEST("입력 정보를 확인해 주세요."),
    RATE_LIMITED("요청이 너무 많습니다. 잠시 후 다시 시도해 주세요."),
    MAIL_UNAVAILABLE("이메일 발송이 지연되고 있습니다. 잠시 후 다시 시도해 주세요."),
    SERVER("서버에서 처리하지 못했습니다. 잠시 후 다시 시도해 주세요."),
    NETWORK("연결하지 못했습니다. 다시 시도해 주세요."),
    CONTRACT("응답을 확인하지 못했습니다. 잠시 후 다시 시도해 주세요."),
    EMAIL_TAKEN("이미 가입된 이메일입니다. 로그인해 주세요."),
    SOCIAL_ACCOUNT_CONFLICT("이미 가입된 계정이 있습니다. 기존 로그인 방식으로 로그인해 주세요."),
    SOCIAL_UNAVAILABLE("현재 소셜 로그인을 이용할 수 없습니다."),
    SOCIAL_AUTH_FAILED("소셜 계정 인증을 완료하지 못했습니다. 다시 시도해 주세요."),
    CODE_INVALID("번호가 틀렸거나 만료됐거나 확인 가능 횟수를 넘겼을 수 있습니다. 번호를 확인하거나 새 번호를 받아 주세요."),
    VERIFICATION_INVALID("이메일 인증을 확인할 수 없습니다. 이메일을 다시 인증해 주세요."),
    VERIFICATION_EXPIRED("인증이 만료되었습니다. 이메일 인증을 다시 진행해 주세요."),
}

data class SignUpTermsDocument(
    val id: String, val type: SignUpTerm, val version: String,
    val title: String, val content: String, val required: Boolean,
)
sealed interface TermsOutcome {
    data class Loaded(val terms: List<SignUpTermsDocument>) : TermsOutcome
    data class Failed(val reason: AuthFailure) : TermsOutcome
    data object Unavailable : TermsOutcome
}
fun interface TermsGateway { suspend fun loadTerms(): TermsOutcome }

/** Only held in process memory; never put the token in an Intent or SavedStateHandle. */
enum class EmailVerificationPurpose { SIGNUP, PASSWORD_RESET }

class EmailVerificationGrant(
    val email: String,
    val token: String,
    val expiresAtElapsedMillis: Long,
    val purpose: EmailVerificationPurpose,
    private val isCurrent: () -> Boolean = { true },
) {
    fun isValidFor(email: String, purpose: EmailVerificationPurpose, now: Long): Boolean =
        this.email == email && this.purpose == purpose && expiresAtElapsedMillis > now &&
            isEmailVerificationToken(token) && isCurrent()
}

internal fun isEmailVerificationToken(value: String): Boolean = emailVerificationTokenPattern.matches(value)

private val emailVerificationTokenPattern = Regex("[a-f0-9]{64}")

/** Signup and password reset use separate input policies. */
enum class AuthInputPolicy(
    val passwordMax: Int,
    val nicknameMax: Int,
    val requiresCombination: Boolean,
    val passwordMin: Int = 8,
    val nicknameMin: Int = 1,
) {
    DRAFT(64, 50, false),
    PREVIEW_RESET(20, 10, true),
    LOCAL(20, 30, true, nicknameMin = 2),
}
