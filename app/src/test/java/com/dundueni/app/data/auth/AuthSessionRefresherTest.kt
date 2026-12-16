package com.dundueni.app.data.auth

import com.dundueni.app.data.repository.AuthUser
import com.dundueni.app.data.repository.PreparedApiHttpException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant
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

        val expected = fresh.copy(onboardingCompleted = true, localId = expired.localId)
        assertEquals(SessionRestoreResult.Ready(expected), first.await())
        assertEquals(SessionRestoreResult.Ready(expected), second.await())
        assertEquals(expected, store.read())
    }

    @Test fun simultaneousInspectionRejectionsShareATransientRefreshFailure() = runTest {
        var requests = 0
        val response = CompletableDeferred<AuthSession>()
        val coordinator = AuthSessionRefresher(store, backgroundScope, {
            requests++
            response.await()
        }, {}, { now })

        val first = async { coordinator.restoreForInspection(expired, rejected = true) }
        val second = async { coordinator.restoreForInspection(expired, rejected = true) }
        runCurrent()
        response.completeExceptionally(IOException("offline"))

        val expected = SessionRestoreResult.Retry(deadline, SessionFailure.NETWORK)
        assertEquals(expected, first.await())
        assertEquals(expected, second.await())
        assertEquals(1, requests)
        assertEquals(expired, store.read())
        assertEquals(expected, coordinator.restoreForInspection(expired, rejected = true))
        assertEquals(2, requests)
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

        for (reason in listOf(SessionFailure.NETWORK, SessionFailure.SERVER)) {
            assertEquals(SessionRestoreResult.Retry(deadline, reason), coordinator.restore())
            assertEquals(expired, store.read())
        }
        assertEquals(0, invalidations)
        assertEquals(SessionRestoreResult.SignInRequired, coordinator.restore())
        assertNull(store.read())
        assertEquals(1, invalidations)
    }

    @Test fun unresponsiveRefreshReturnsRetryWithinLocalBudgetAndPreservesSession() = runTest {
        val stalled = CompletableDeferred<AuthSession>()
        val coordinator = AuthSessionRefresher(store, backgroundScope, { stalled.await() }, {}, { now })
        val request = async { coordinator.restore() }
        runCurrent()
        advanceTimeBy(20_000L)
        runCurrent()
        assertEquals(SessionRestoreResult.Retry(deadline, SessionFailure.TIMEOUT), request.await())
        assertEquals(expired, store.read())
    }

    @Test fun storageFailureRetriesTheNewPairWithoutReusingTheOldRefreshToken() = runTest {
        var requests = 0
        store.failNextSave = true
        val coordinator = AuthSessionRefresher(store, backgroundScope, { requests++; fresh }, {}, { now })

        assertEquals(SessionRestoreResult.Retry(deadline, SessionFailure.STORAGE), coordinator.restore())
        assertEquals(expired, store.read())
        assertEquals(SessionRestoreResult.Ready(fresh.copy(onboardingCompleted = true, localId = expired.localId)), coordinator.restore())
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

    @Test fun meRetriesOnceWithTheRotatedBearerAfter401WithoutAnEnvelope() = runTest {
        store.save(fresh)
        val replacement = session(now + 960_000L, "c")
        var refreshRequests = 0
        val coordinator = AuthSessionRefresher(store, backgroundScope, {
            assertEquals(fresh.refreshToken, it)
            refreshRequests++
            replacement
        }, {}, { now })
        val returnedUser = AuthUser("local-user", "account@example.com", "서버 이름", Instant.EPOCH)
        val accesses = mutableListOf<String>()

        val result = coordinator.me(fresh) { access ->
            accesses.add(access)
            if (access == fresh.accessToken) throw PreparedApiHttpException(401, null, null)
            returnedUser
        }

        assertEquals(SessionRequestResult.Complete(returnedUser), result)
        assertEquals(listOf(fresh.accessToken, replacement.accessToken), accesses)
        assertEquals(1, refreshRequests)
        assertEquals(replacement.copy(localId = fresh.localId), store.read())
    }

    @Test fun failedOrMismatchedProfileLookupPreservesTheSignedInProfile() = runTest {
        val social = fresh.copy(userId = "first", nickname = "Signed-in user", email = null)
        store.save(social)
        val coordinator = AuthSessionRefresher(store, backgroundScope, { error("Unexpected refresh") }, {}, { now })

        val unavailable = coordinator.me(social) {
            throw PreparedApiHttpException(503, null, null)
        }
        val mismatched = coordinator.me(social) {
            AuthUser("another", null, "Another user", Instant.EPOCH)
        }

        assertEquals(SessionRequestResult.Retry(SessionFailure.SERVER), unavailable)
        assertEquals(SessionRequestResult.Retry(SessionFailure.RESPONSE), mismatched)
        assertEquals(social, store.read())
    }

    @Test fun logoutUsesTheRotatedBearerAndQueuedRestoreCannotReviveTheSession() = runTest {
        val rotation = CompletableDeferred<AuthSession>()
        val logoutResponse = CompletableDeferred<Unit>()
        var invalidations = 0
        var logoutRequests = 0
        val coordinator = AuthSessionRefresher(store, backgroundScope, { rotation.await() }, { invalidations++ }, { now })

        val refresh = async { coordinator.restore() }
        runCurrent()
        val logout = async {
            coordinator.logout(expired) { access ->
                assertEquals(fresh.accessToken, access)
                logoutRequests++
                logoutResponse.await()
            }
        }
        runCurrent()
        assertEquals(0, logoutRequests)

        rotation.complete(fresh)
        runCurrent()
        assertEquals(1, logoutRequests)
        assertEquals(SessionRestoreResult.Ready(fresh.copy(onboardingCompleted = true, localId = expired.localId)), refresh.await())

        val queuedRestore = async { coordinator.restore() }
        runCurrent()
        logoutResponse.complete(Unit)
        assertEquals(SessionRequestResult.SignedOut, logout.await())
        assertEquals(SessionRestoreResult.Ready(null), queuedRestore.await())
        assertEquals(1, invalidations)
        assertNull(store.read())
    }

    @Test fun logoutPreservesSessionOnServerFailureAndClearsItWhenRefreshConfirmsRevocation() = runTest {
        store.save(fresh)
        val coordinator = AuthSessionRefresher(store, backgroundScope, {
            throw PreparedApiHttpException(401, "AUTH401", null)
        }, {}, { now })

        val failure = coordinator.logout(fresh) { throw PreparedApiHttpException(503, "COMMON503", null) }
        assertEquals(SessionRequestResult.Retry(SessionFailure.SERVER), failure)
        assertEquals(fresh, store.read())

        val revoked = coordinator.logout(fresh) { throw PreparedApiHttpException(401, "AUTH401", null) }
        assertEquals(SessionRequestResult.SignedOut, revoked)
        assertNull(store.read())
    }

    @Test fun logoutRetryRefreshesTheRejectedBearerBeforeSendingAnotherRequest() = runTest {
        store.save(fresh)
        val replacement = session(now + 960_000L, "c")
        var refreshRequests = 0
        val coordinator = AuthSessionRefresher(store, backgroundScope, {
            when (++refreshRequests) {
                1 -> throw IOException()
                2 -> throw PreparedApiHttpException(401, null, null)
                else -> replacement
            }
        }, {}, { now })
        val logoutRequests = mutableListOf<String>()
        val logout: suspend (String) -> Unit = { access ->
            logoutRequests += access
            if (access == fresh.accessToken) throw PreparedApiHttpException(401, null, null)
        }

        for (reason in listOf(SessionFailure.NETWORK, SessionFailure.AUTHORIZATION)) {
            assertEquals(SessionRequestResult.Retry(reason), coordinator.logout(fresh, logout))
            assertEquals(fresh, store.read())
        }
        assertEquals(SessionRequestResult.SignedOut, coordinator.logout(fresh, logout))
        assertEquals(listOf(fresh.accessToken, replacement.accessToken), logoutRequests)
        assertNull(store.read())
    }

    @Test fun lostLogoutResponseCanBeConfirmedWithTheSameBearerEvenAfterProfileRejection() = runTest {
        store.save(fresh)
        var refreshRequests = 0
        val coordinator = AuthSessionRefresher(store, backgroundScope, {
            refreshRequests++
            throw IOException()
        }, {}, { now })
        var logoutRequests = 0
        val logout: suspend (String) -> Unit = { access ->
            assertEquals(fresh.accessToken, access)
            if (++logoutRequests == 1) throw java.net.SocketTimeoutException()
        }

        assertEquals(SessionRequestResult.Retry(SessionFailure.TIMEOUT), coordinator.logout(fresh, logout))
        assertEquals(fresh, store.read())
        assertEquals(SessionRequestResult.Retry(SessionFailure.NETWORK), coordinator.me(fresh) {
            throw PreparedApiHttpException(401, "AUTH401", null)
        })
        assertEquals(SessionRequestResult.SignedOut, coordinator.logout(fresh, logout))
        assertEquals(1, refreshRequests)
        assertEquals(2, logoutRequests)
        assertNull(store.read())
    }

    @Test fun inspectionReadFailureKeepsTheSessionAndAllowsRetry() = runTest {
        store.save(fresh)
        val coordinator = AuthSessionRefresher(store, backgroundScope, { error("Unexpected refresh") },
            { error("Unexpected invalidation") }, { now })

        store.failNextRead = true
        assertEquals(SessionRestoreResult.Retry(null, SessionFailure.STORAGE),
            coordinator.restoreForInspection(fresh, rejected = true))
        assertEquals(fresh, store.read())
        assertEquals(SessionRestoreResult.Ready(fresh), coordinator.restoreForInspection(fresh, rejected = false))
    }

    @Test fun failedLocalClearCanBeRetriedWithoutSendingAnotherLogout() = runTest {
        store.save(fresh)
        store.failNextClear = true
        var logoutRequests = 0
        val coordinator = AuthSessionRefresher(store, backgroundScope, { error("Unexpected refresh") }, {}, { now })
        val logout: suspend (String) -> Unit = { logoutRequests++ }

        assertEquals(SessionRequestResult.Retry(SessionFailure.STORAGE), coordinator.logout(fresh, logout))
        assertEquals(fresh, store.read())
        assertEquals(SessionRequestResult.SignedOut, coordinator.logout(fresh, logout))
        assertEquals(1, logoutRequests)
        assertNull(store.read())
    }

    @Test fun completedLogoutDoesNotClearAReplacementLogin() = runTest {
        store.save(fresh)
        val replacement = session(now + 960_000L, "c").copy(userId = "other-user")
        val coordinator = AuthSessionRefresher(store, backgroundScope, { error("Unexpected refresh") }, {}, { now })

        assertEquals(SessionRequestResult.Retry(SessionFailure.SESSION_CHANGED), coordinator.logout(fresh) { store.save(replacement) })
        assertEquals(replacement, store.read())
    }

    @Test fun concurrentInspectionRejectionsReuseTheSameRotation() = runTest {
        store.save(fresh)
        val replacement = session(now + 960_000L, "c")
        val response = CompletableDeferred<AuthSession>()
        var requests = 0
        val coordinator = AuthSessionRefresher(store, backgroundScope, {
            assertEquals(fresh.refreshToken, it)
            requests++
            response.await()
        }, {}, { now })

        val first = async { coordinator.restoreForInspection(fresh, rejected = true) }
        val second = async { coordinator.restoreForInspection(fresh, rejected = true) }
        runCurrent()
        assertEquals(1, requests)
        response.complete(replacement)

        val rotated = replacement.copy(localId = fresh.localId)
        assertEquals(SessionRestoreResult.Ready(rotated), first.await())
        assertEquals(SessionRestoreResult.Ready(rotated), second.await())
        assertEquals(1, requests)
    }

    private fun session(accessExpiry: Long, refreshMarker: String): AuthSession {
        fun encode(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray())
        return AuthSession(
            accessToken = "${encode("{}")}.${encode("""{"exp":${accessExpiry / 1_000L},"sid":"local-session"}""")}.signature",
            source = AuthSessionSource.BACKEND,
            refreshToken = refreshMarker.repeat(64),
            refreshExpiresAtEpochMillis = deadline,
            userId = "local-user",
        )
    }

    private class MemoryStore(private var session: AuthSession?) : AuthSessionStore {
        var failNextSave = false
        var failNextClear = false
        var failNextRead = false

        override fun read() = session

        override fun readForRestore(): AuthSession? {
            if (failNextRead) {
                failNextRead = false
                throw AuthStorageException()
            }
            return read()
        }

        override fun save(session: AuthSession) {
            if (failNextSave) {
                failNextSave = false
                throw IOException()
            }
            this.session = session
        }

        override fun clear() {
            if (failNextClear) {
                failNextClear = false
                throw IOException()
            }
            session = null
        }
    }
}
