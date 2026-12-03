package com.dundueni.app.data.auth

import com.dundueni.app.data.repository.PreparedApiHttpException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
@OptIn(ExperimentalCoroutinesApi::class)
class AuthSessionRefresherTest {
    private val now = 1_800_000_000_000L
    private val deadline = now + 86_400_000L
    private val expired = session(now - 1_000L, "a").copy(onboardingCompleted = true)
    private val fresh = session(now + 900_000L, "b")
    private val store = MemoryStore(expired)

    @Test fun concurrentRestoresShareRotationAndPreserveTheAbsoluteDeadline() = runTest {
        var requests = 0
        val response = CompletableDeferred<AuthSession>()
        val coordinator = AuthSessionRefresher(store, backgroundScope, { token ->
            assertEquals(expired.refreshToken, token)
            requests++
            response.await()
        }, {}, { now })

        val first = async { coordinator.restore() }
        val second = async { coordinator.restore() }
        runCurrent()
        assertEquals(1, requests)
        response.complete(fresh.copy(refreshExpiresAtEpochMillis = deadline + 30_000L))

        val expected = fresh.copy(onboardingCompleted = true)
        assertEquals(SessionRestoreResult.Ready(expected), first.await())
        assertEquals(SessionRestoreResult.Ready(expected), second.await())
        assertEquals(expected, store.read())
    }

    @Test fun transientFailurePreservesSessionUntilTheServerConfirmsInvalidation() = runTest {
        var requests = 0
        var invalidations = 0
        val coordinator = AuthSessionRefresher(store, backgroundScope, {
            when (++requests) {
                1 -> throw IOException()
                2 -> throw PreparedApiHttpException(503, "COMMON503", null)
                else -> throw PreparedApiHttpException(401, "AUTH401", null)
            }
        }, { invalidations++ }, { now })

        repeat(2) {
            assertEquals(SessionRestoreResult.Retry(deadline), coordinator.restore())
            assertEquals(expired, store.read())
        }
        assertEquals(0, invalidations)
        assertEquals(SessionRestoreResult.SignInRequired, coordinator.restore())
        assertNull(store.read())
        assertEquals(1, invalidations)
    }

    @Test fun storageFailureRetriesTheNewPairWithoutReusingTheOldRefreshToken() = runTest {
        var requests = 0
        store.failNextSave = true
        val coordinator = AuthSessionRefresher(store, backgroundScope, { requests++; fresh }, {}, { now })

        assertEquals(SessionRestoreResult.Retry(deadline), coordinator.restore())
        assertEquals(expired, store.read())
        assertEquals(SessionRestoreResult.Ready(fresh.copy(onboardingCompleted = true)), coordinator.restore())
        assertEquals(1, requests)
    }

    @Test fun inFlightRotationCannotOverwriteAReplacementLogin() = runTest {
        val response = CompletableDeferred<AuthSession>()
        val coordinator = AuthSessionRefresher(store, backgroundScope, { response.await() }, {}, { now })
        val inFlight = async { coordinator.restore() }
        runCurrent()

        val newLogin = session(now + 600_000L, "c")
        store.save(newLogin)
        response.complete(fresh)
        assertEquals(SessionRestoreResult.Ready(newLogin), inFlight.await())
        assertEquals(newLogin, store.read())
    }

    @Test fun expiresTheSessionEvenIfTheAccessTokenStillHasTime() = runTest {
        store.save(fresh.copy(refreshExpiresAtEpochMillis = now))
        val coordinator = AuthSessionRefresher(store, backgroundScope, { error("Unexpected refresh") }, {}, { now })

        assertEquals(SessionRestoreResult.SignInRequired, coordinator.restore())
        assertNull(store.read())
    }

    private fun session(accessExpiry: Long, refreshMarker: String): AuthSession {
        fun encode(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray())
        return AuthSession(
            accessToken = "${encode("{}")}.${encode("""{"exp":${accessExpiry / 1_000L}}""")}.signature",
            source = AuthSessionSource.BACKEND,
            refreshToken = refreshMarker.repeat(64),
            refreshExpiresAtEpochMillis = deadline,
            userId = "local-user",
        )
    }

    private class MemoryStore(private var session: AuthSession?) : AuthSessionStore {
        var failNextSave = false

        override fun read() = session

        override fun save(session: AuthSession) {
            if (failNextSave) {
                failNextSave = false
                throw IOException()
            }
            this.session = session
        }

        override fun clear() {
            session = null
        }
    }
}
