package com.dundueni.app.data.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AuthenticationAttemptsTest {
    @Test fun olderAttemptCannotOverwriteLaterAttemptOrAnotherLogin() {
        val store = MemoryStore()
        val attempts = AuthenticationAttempts(store)
        val old = attempts.begin()
        val latest = attempts.begin()

        assertThrows(IllegalStateException::class.java) { old.save(session("old")) }
        latest.save(session("new"))
        val previousOwner = store.read()?.localId
        assertEquals("new", store.read()?.userId)

        val stale = attempts.begin()
        store.value = session("replacement")
        assertThrows(IllegalStateException::class.java) { stale.save(session("old")) }
        assertEquals("replacement", store.read()?.userId)

        attempts.begin().save(session("new"))
        assertNotEquals(previousOwner, store.read()?.localId)
    }

    private fun session(id: String) = AuthSession(id, AuthSessionSource.BACKEND, userId = id)

    private class MemoryStore : AuthSessionStore {
        var value: AuthSession? = null
        override fun read() = value
        override fun save(session: AuthSession) { value = session }
        override fun clear() { value = null }
    }
}
