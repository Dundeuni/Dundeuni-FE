package com.dundueni.app.data.auth

import com.dundueni.app.BuildConfig
import com.dundueni.app.feature.auth.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AuthDependenciesTest {
    @Test fun unconfiguredReleaseReturnsUnavailable() = runBlocking {
        assertEquals("UNCONNECTED", BuildConfig.AUTH_API_MODE)
        assertNull(AuthDependencies.http)
        if (!BuildConfig.DEBUG) {
            assertEquals(LoginOutcome.Unavailable, AuthDependencies.loginSubmitter().submit("user@example.com", "password"))
            assertEquals(SendCodeOutcome.Unavailable, AuthDependencies.emailGateway().sendCode("user@example.com"))
            assertEquals(VerifyCodeOutcome.Unavailable, AuthDependencies.emailGateway().verifyCode("id", "123456"))
            assertEquals(SignUpOutcome.Rejected(AuthFailure.VERIFICATION_INVALID),
                AuthDependencies.signUpSubmitter(null).submit("user@example.com", "password", "name"))
            assertEquals(TermsOutcome.Unavailable, AuthDependencies.termsGateway().loadTerms())
        }
    }
}
