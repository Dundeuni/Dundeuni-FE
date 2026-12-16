package com.dundueni.app.feature.auth

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*

@OptIn(ExperimentalCoroutinesApi::class)
class PasswordResetViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    @Before fun setup() { Dispatchers.setMain(dispatcher) }
    @After fun cleanup() { store.clear(); Dispatchers.resetMain() }
    private val email = "example@kau.kr"
    private val token = "a".repeat(64)
    private fun proof(purpose: EmailVerificationPurpose = EmailVerificationPurpose.PASSWORD_RESET) =
        EmailVerificationGrant(email, token, 600_000L, purpose)

    private fun model(outcome: PasswordResetOutcome = PasswordResetOutcome.Changed,
        reset: (suspend (EmailVerificationGrant, String) -> PasswordResetOutcome)? = null) = PasswordResetViewModel(object : PasswordResetGateway {
        override suspend fun sendCode(email: String) = SendCodeOutcome.Unavailable
        override suspend fun verifyCode(challengeId: String, code: String) = VerifyCodeOutcome.Unavailable
        override suspend fun resetPassword(grant: EmailVerificationGrant, password: String, confirmation: String) =
            reset?.invoke(grant, password) ?: outcome
    }, now = { dispatcher.scheduler.currentTime }).also { store.put("reset", it) }
    private fun valid(vm: PasswordResetViewModel) {
        vm.begin(proof())
        vm.changePassword("ValidPass123!"); vm.changeConfirmation("ValidPass123!")
    }
    @Test fun noGrantCannotOpenPasswordStepOrSubmit() = runTest {
        var calls = 0
        val vm = model(reset = { _, _ -> calls++; PasswordResetOutcome.Changed })
        vm.begin(proof(EmailVerificationPurpose.SIGNUP))
        vm.changePassword("ValidPass123!"); vm.changeConfirmation("ValidPass123!"); vm.submit(); runCurrent()
        assertFalse(vm.uiState.value.settingPassword)
        assertEquals(0, calls)
        val fresh = model()
        assertFalse(fresh.uiState.value.settingPassword)
    }
    @Test fun rulesAndMismatchBlockSubmissionUntilCorrected() = runTest {
        val vm = model(); vm.begin(proof())
        vm.changePassword("abc"); vm.changeConfirmation("abc"); vm.submit(); runCurrent()
        assertFalse(vm.uiState.value.canSubmit)
        assertNotNull(vm.uiState.value.fields.passwordError)
        vm.changePassword("ValidPass123!"); vm.changeConfirmation("ValidPass321!")
        assertNotNull(vm.uiState.value.fields.confirmationError)
        assertFalse(vm.uiState.value.canSubmit)
        vm.changeConfirmation("ValidPass123!")
        assertTrue(vm.uiState.value.canSubmit)
    }
    @Test fun newPasswordMatchesBackendCharacterRules() {
        fun valid(password: String) = SignUpCredentialsUiState(
            password = password, confirmation = password, policy = AuthInputPolicy.LOCAL,
        ).newPasswordValid
        assertTrue(valid(" Abcdef1! "))
        assertTrue(valid("Abcdef1한"))
        assertFalse(valid("Abcdef12"))
        assertFalse(valid("Abcdef1\u00a0"))
        assertFalse(valid("Abcdef1!\u007f"))
        assertFalse(valid("Abcdef\u20281!"))
        assertFalse(valid("A1!" + "😀".repeat(9)))
    }

    @Test fun localGrantExpiresAtTenMinutes() = runTest {
        val vm = model()
        valid(vm)
        advanceTimeBy(599_999)
        assertTrue(vm.uiState.value.canSubmit)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(vm.uiState.value.needsVerification)
        assertFalse(vm.uiState.value.canSubmit)
    }

    @Test fun verifiedGrantIsPassedOnceAndSecretsAreClearedOnCompletion() = runTest {
        var calls = 0
        val pending = CompletableDeferred<PasswordResetOutcome>()
        val vm = model(reset = { grant, password ->
            calls++; assertEquals(token, grant.token); assertEquals("ValidPass123!", password); pending.await()
        })
        valid(vm); vm.submit(); vm.submit(); runCurrent()
        assertEquals(1, calls); assertTrue(vm.uiState.value.submitting)
        pending.complete(PasswordResetOutcome.Changed); runCurrent()
        assertTrue(vm.uiState.value.completed)
        assertEquals("", vm.uiState.value.fields.password)
        assertEquals("", vm.uiState.value.fields.confirmation)
        vm.submit(); runCurrent(); assertEquals(1, calls)
    }
    @Test fun unavailableAndFailedDoNotReportSuccessAndAllowRetry() = runTest {
        for (outcome in listOf(PasswordResetOutcome.Unavailable, PasswordResetOutcome.Failed(AuthFailure.INVALID_REQUEST), PasswordResetOutcome.Rejected)) {
            val vm = model(outcome); valid(vm); vm.submit(); runCurrent()
            assertFalse(vm.uiState.value.completed)
            assertNotNull(vm.uiState.value.message)
            assertTrue(vm.uiState.value.canSubmit)
        }
    }
    @Test fun expiredGrantClearsPasswordsAndRequiresEmailVerification() = runTest {
        val vm = model(PasswordResetOutcome.VerificationExpired); valid(vm); vm.submit(); runCurrent()
        assertTrue(vm.uiState.value.needsVerification)
        assertFalse(vm.uiState.value.canSubmit)
        assertEquals("", vm.uiState.value.fields.password)
        vm.returnToVerification()
        assertFalse(vm.uiState.value.settingPassword)
    }
    @Test fun backCannotCancelInFlightSubmissionAndUnknownResultBlocksRetry() = runTest {
        val pending = CompletableDeferred<PasswordResetOutcome>()
        val vm = model(reset = { _, _ -> pending.await() }); valid(vm); vm.submit(); runCurrent()
        vm.returnToVerification()
        assertTrue(vm.uiState.value.submitting)
        pending.complete(PasswordResetOutcome.Unconfirmed); runCurrent()
        assertFalse(vm.uiState.value.completed)
        assertTrue(vm.uiState.value.unconfirmed)
        assertFalse(vm.uiState.value.canSubmit)
        assertEquals("", vm.uiState.value.fields.password)
    }
    @Test fun emailChangeInvalidatesResetVerificationGrant() = runTest {
        val verification = EmailVerificationViewModel(object : EmailVerificationGateway {
            override suspend fun sendCode(email: String) = SendCodeOutcome.Sent(validForSeconds = 180)
            override suspend fun verifyCode(challengeId: String, code: String) = VerifyCodeOutcome.VerifiedGrant(proof())
        }, purpose = EmailVerificationPurpose.PASSWORD_RESET, now = { dispatcher.scheduler.currentTime }).also { store.put("email", it) }
        verification.changeEmail("example@kau.kr"); verification.sendCode(); runCurrent()
        verification.changeCode("123456"); verification.checkCode {}; runCurrent()
        assertEquals(token, verification.grant?.token)
        verification.changeEmail("new@kau.kr")
        assertNull(verification.grant)
        assertFalse(verification.uiState.value.verified)
    }
}
