package com.dundueni.app.data.auth

import java.util.UUID

/** Serialize adoption with session writes, including refresh, so a late response cannot replace a login. */
internal class AuthenticationAttempts(private val sessions: AuthSessionStore) {
    private var active: Attempt? = null

    fun begin(): Attempt = synchronized(sessions) {
        Attempt(sessions.read()?.localId).also { active = it }
    }

    inner class Attempt internal constructor(private val initialOwner: String?) {
        fun save(session: AuthSession) = synchronized(sessions) {
            check(active === this && sessions.read()?.localId == initialOwner) { "Authentication attempt expired" }
            sessions.save(session.copy(localId = UUID.randomUUID().toString()))
            active = null
        }
    }
}
