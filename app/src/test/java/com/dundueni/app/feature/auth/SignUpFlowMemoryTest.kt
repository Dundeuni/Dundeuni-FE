package com.dundueni.app.feature.auth

import android.os.SystemClock
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class SignUpFlowMemoryTest {
    @Test fun memoryGrantIsRemovedOnConsumptionExpiryOrAbandonment() {
        val flow = requireNotNull(SignUpFlowMemory.create(TermsUiState(service = true, privacy = true, age = true)))
        val token = "a".repeat(64)
        try {
            assertNull(SignUpFlowMemory.authorization(flow))
            assertTrue(SignUpFlowMemory.verify(flow, "user@example.com",
                EmailVerificationGrant("user@example.com", token, SystemClock.elapsedRealtime() + 1000, EmailVerificationPurpose.SIGNUP)))
            val grant = requireNotNull(SignUpFlowMemory.authorization(flow))
            assertEquals("user@example.com", grant.email)
            assertFalse(grant.toString().contains(token))
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            assertNull(SignUpFlowMemory.authorization(flow))
            assertTrue(SignUpFlowMemory.verify(flow, "other@example.com",
                EmailVerificationGrant("other@example.com", "b".repeat(64), SystemClock.elapsedRealtime() + 1000, EmailVerificationPurpose.SIGNUP)))
            SignUpFlowMemory.clearVerification(flow)
            assertNull(SignUpFlowMemory.authorization(flow))
        } finally { SignUpFlowMemory.remove(flow) }
        assertFalse(SignUpFlowMemory.contains(flow))
        assertFalse(SignUpFlowMemory.verify(flow, "user@example.com",
            EmailVerificationGrant("user@example.com", token, SystemClock.elapsedRealtime() + 1000, EmailVerificationPurpose.SIGNUP)))
        assertNull(SignUpFlowMemory.authorization("process-death-stale-handle"))
    }
}
