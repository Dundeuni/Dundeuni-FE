package com.dundueni.app.feature.auth

import android.os.SystemClock
import kotlinx.coroutines.delay

/** Debug-only local sample: sends no email, changes no password, and creates no login session. */
class PreviewPasswordResetGateway : PasswordResetGateway {
    private var email: String? = null
    private var deadline = 0L
    private var issuedGrant: EmailVerificationGrant? = null
    override suspend fun sendCode(email: String): SendCodeOutcome {
        delay(500)
        this.email = email
        issuedGrant = null
        deadline = SystemClock.elapsedRealtime() + 180_000
        return SendCodeOutcome.Sent(validForSeconds = 180, resendAfterSeconds = 60)
    }
    override suspend fun verifyCode(emailOrChallengeId: String, code: String): VerifyCodeOutcome {
        delay(500)
        if (emailOrChallengeId != email || SystemClock.elapsedRealtime() >= deadline) return VerifyCodeOutcome.Expired
        if (code != "123456") return VerifyCodeOutcome.Mismatch
        val proof = EmailVerificationGrant(emailOrChallengeId, "a".repeat(64),
            SystemClock.elapsedRealtime() + 600_000L, EmailVerificationPurpose.PASSWORD_RESET)
        issuedGrant = proof
        return VerifyCodeOutcome.VerifiedGrant(proof)
    }

    override suspend fun resetPassword(grant: EmailVerificationGrant, password: String, confirmation: String): PasswordResetOutcome {
        delay(500)
        if (grant !== issuedGrant) return PasswordResetOutcome.VerificationExpired
        issuedGrant = null
        return PasswordResetOutcome.Changed
    }
}
