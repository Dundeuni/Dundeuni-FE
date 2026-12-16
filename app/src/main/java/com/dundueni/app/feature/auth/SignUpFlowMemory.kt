package com.dundueni.app.feature.auth

import android.os.SystemClock
import java.util.UUID

/** A random handle may travel in Intents; credentials and grants never do. Process death restarts signup. */
object SignUpFlowMemory {
    const val EXTRA_FLOW_ID = "signup_flow_id"
    private class Flow(var grant: SignUpAuthorization? = null)
    private val flows = mutableMapOf<String, Flow>()

    @Synchronized fun create(selection: TermsUiState): String? {
        if (!selection.canContinue) return null
        return UUID.randomUUID().toString().also { flows[it] = Flow() }
    }
    @Synchronized fun contains(id: String?): Boolean = flows.containsKey(id)
    @Synchronized fun verify(id: String?, email: String, grant: VerifyCodeOutcome.VerifiedForSignUp): Boolean {
        val flow = flows[id] ?: return false
        if (!isEmailVerificationToken(grant.token) || grant.expiresAtElapsedMillis <= SystemClock.elapsedRealtime()) return false
        flow.grant = SignUpAuthorization(email, grant.token, grant.expiresAtElapsedMillis)
        return true
    }
    @Synchronized fun authorization(id: String?): SignUpAuthorization? {
        val flow = flows[id] ?: return null
        if (flow.grant?.let { it.expiresAtElapsedMillis <= SystemClock.elapsedRealtime() } == true) flow.grant = null
        return flow.grant
    }
    @Synchronized fun clearVerification(id: String?) { flows[id]?.grant = null }
    @Synchronized fun remove(id: String?) { flows.remove(id) }
}
