package com.dundueni.app.data.auth

import com.dundueni.app.data.repository.AuthUser
import com.dundueni.app.data.repository.PreparedApiHttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal sealed interface SessionRestoreResult {
    data class Ready(val session: AuthSession?) : SessionRestoreResult
    data class Retry(val expiresAtEpochMillis: Long?) : SessionRestoreResult
    data object SignInRequired : SessionRestoreResult
}

internal sealed interface SessionRequestResult<out T> {
    data class Complete<T>(val data: T) : SessionRequestResult<T>
    data object SignedOut : SessionRequestResult<Nothing>
    data object Retry : SessionRequestResult<Nothing>
}

/** Process-scoped session operations finish even when the requesting screen leaves composition. */
internal class AuthSessionRefresher(
    private val store: AuthSessionStore,
    private val scope: CoroutineScope,
    private val refresh: suspend (String) -> AuthSession?,
    private val onInvalidated: () -> Unit,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val sessionOperations = Mutex()
    private var inFlight: Deferred<SessionRestoreResult>? = null
    private var pending: Rotation? = null
    private var rejectedAccess: AuthSession? = null
    private var rejectedSession: AuthSession? = null

    suspend fun restore(): SessionRestoreResult {
        val attempt = synchronized(this) {
            inFlight?.takeUnless { it.isCompleted } ?: scope.async {
                try {
                    sessionOperations.withLock { restoreStoredSession() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    SessionRestoreResult.Retry(null)
                }
            }.also { started ->
                inFlight = started
                started.invokeOnCompletion {
                    synchronized(this) {
                        if (inFlight === started) inFlight = null
                    }
                }
            }
        }
        return attempt.await()
    }

    suspend fun restoreForInspection(expected: AuthSession, rejected: Boolean): SessionRestoreResult = scope.async {
        sessionOperations.withLock {
            val saved = store.read() ?: return@withLock SessionRestoreResult.SignInRequired
            if (!saved.hasSameSession(expected)) return@withLock SessionRestoreResult.Retry(null)
            restore(saved, forceRefresh = rejected && saved.hasSameTokens(expected))
                ?: SessionRestoreResult.Retry(null)
        }
    }.await()

    suspend fun me(session: AuthSession, request: suspend (String) -> AuthUser): SessionRequestResult<AuthUser> =
        authorizedRequest(session, request) { active, user ->
            if (active.userId != null && active.userId != user.id) SessionRequestResult.Retry
            else SessionRequestResult.Complete(user)
        }

    suspend fun logout(session: AuthSession, request: suspend (String) -> Unit): SessionRequestResult<Unit> =
        authorizedRequest(session, request) { active, _ -> endSession(active) }

    private suspend fun <T> authorizedRequest(
        expected: AuthSession,
        request: suspend (String) -> T,
        complete: (AuthSession, T) -> SessionRequestResult<T>,
    ): SessionRequestResult<T> = scope.async {
        sessionOperations.withLock {
            try {
                requestForSession(expected, request, complete)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                SessionRequestResult.Retry
            }
        }
    }.await()

    private suspend fun <T> requestForSession(
        expected: AuthSession,
        request: suspend (String) -> T,
        complete: (AuthSession, T) -> SessionRequestResult<T>,
    ): SessionRequestResult<T> {
        repeat(2) { attempt ->
            val saved = store.read() ?: return SessionRequestResult.SignedOut
            if (!saved.hasSameSession(expected)) return SessionRequestResult.Retry
            val active = when (val result = restore(saved, forceRefresh = attempt > 0)) {
                is SessionRestoreResult.Ready -> result.session ?: return SessionRequestResult.SignedOut
                SessionRestoreResult.SignInRequired -> return SessionRequestResult.SignedOut
                is SessionRestoreResult.Retry, null -> return SessionRequestResult.Retry
            }
            try {
                val data = request(active.accessToken)
                return synchronized(store) {
                    val current = store.read() ?: return@synchronized SessionRequestResult.SignedOut
                    if (!current.hasSameTokens(active)) return@synchronized SessionRequestResult.Retry
                    complete(current, data)
                }
            } catch (failure: PreparedApiHttpException) {
                if (!failure.rejectedAccessToken()) return SessionRequestResult.Retry
                if (attempt > 0) {
                    return if (failure.invalidSession()) endSession(active) else SessionRequestResult.Retry
                }
                rejectedAccess = active
            }
        }
        return SessionRequestResult.Retry
    }

    private fun endSession(session: AuthSession): SessionRequestResult<Nothing> =
        if (invalidate(session) == SessionRestoreResult.SignInRequired) SessionRequestResult.SignedOut
        else SessionRequestResult.Retry

    private suspend fun restoreStoredSession(): SessionRestoreResult {
        while (true) {
            val saved = store.read()
            if (saved == null) {
                pending = null
                rejectedSession = null
                rejectedAccess = null
                return SessionRestoreResult.Ready(null)
            }
            restore(saved)?.let { return it }
        }
    }

    private suspend fun restore(saved: AuthSession, forceRefresh: Boolean = false): SessionRestoreResult? {
        if (rejectedSession?.hasSameTokens(saved) == true) return invalidate(saved)
        rejectedSession = null
        val accessWasRejected = rejectedAccess?.hasSameTokens(saved) == true
        if (!accessWasRejected) rejectedAccess = null
        val rotation = pending?.takeIf { it.previous.hasSameTokens(saved) }
        pending = rotation
        val current = rotation?.replacement ?: saved
        val deadline = current.refreshExpiresAtEpochMillis
        val now = nowMillis()
        if (deadline != null && deadline <= now) return invalidate(saved)

        if (current.isValid(now / 1_000L) && ((!forceRefresh && !accessWasRejected) || rotation != null)) {
            return if (rotation == null) SessionRestoreResult.Ready(saved) else persist(saved, current)
        }

        val refreshToken = current.refreshToken ?: return invalidate(saved)
        val refreshed = try {
            withTimeoutOrNull(20_000L) { refresh(refreshToken) }
        } catch (failure: PreparedApiHttpException) {
            if (failure.invalidSession()) return invalidate(saved)
            return retry(saved, deadline)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return retry(saved, deadline)
        }
        val serverDeadline = refreshed?.refreshExpiresAtEpochMillis
        if (refreshed == null || serverDeadline == null || refreshed.refreshToken == refreshToken ||
            (current.userId != null && refreshed.userId != current.userId)
        ) return retry(saved, deadline)

        val replacement = refreshed.copy(refreshExpiresAtEpochMillis = minOf(requireNotNull(deadline), serverDeadline))
        pending = Rotation(saved, replacement)
        return persist(saved, replacement)
    }

    private fun persist(saved: AuthSession, replacement: AuthSession): SessionRestoreResult? = synchronized(store) {
        val latest = store.read()?.takeIf { it.hasSameTokens(saved) } ?: return@synchronized null
        val now = nowMillis()
        val deadline = requireNotNull(replacement.refreshExpiresAtEpochMillis)
        if (deadline <= now) return@synchronized invalidate(saved)
        if (!replacement.isValid(now / 1_000L)) return@synchronized SessionRestoreResult.Retry(deadline)

        val updated = replacement.copy(onboardingCompleted = latest.onboardingCompleted, localId = latest.localId)
        try {
            store.save(updated)
        } catch (_: Exception) {
            // The server has already rotated the token. Retry saving this pair before using it.
            return@synchronized SessionRestoreResult.Retry(deadline)
        }
        pending = null
        rejectedAccess = null
        SessionRestoreResult.Ready(updated)
    }

    private fun retry(saved: AuthSession, deadline: Long?): SessionRestoreResult? {
        if (deadline != null && deadline <= nowMillis()) return invalidate(saved)
        return synchronized(store) {
            if (store.read()?.hasSameTokens(saved) == true) SessionRestoreResult.Retry(deadline) else null
        }
    }

    private fun invalidate(saved: AuthSession): SessionRestoreResult? = synchronized(store) {
        if (store.read()?.hasSameTokens(saved) != true) return@synchronized null
        pending = null
        rejectedAccess = null
        rejectedSession = saved
        try {
            store.clear()
        } catch (_: Exception) {
            if (store.read()?.hasSameTokens(saved) == true) return@synchronized SessionRestoreResult.Retry(null)
        }
        rejectedSession = null
        onInvalidated()
        SessionRestoreResult.SignInRequired
    }

    // A 401 without a parsed code justifies refreshing the bearer, but cannot confirm revocation.
    private fun PreparedApiHttpException.rejectedAccessToken() =
        httpStatus == 401 && (apiCode == null || apiCode == "AUTH401")

    private fun PreparedApiHttpException.invalidSession() = httpStatus == 401 && apiCode == "AUTH401"

    private fun AuthSession.hasSameSession(other: AuthSession): Boolean {
        if (hasSameTokens(other)) return true
        return localId == other.localId && userId == other.userId
    }

    private fun AuthSession.hasSameTokens(other: AuthSession): Boolean =
        localId == other.localId && accessToken == other.accessToken && refreshToken == other.refreshToken

    private data class Rotation(val previous: AuthSession, val replacement: AuthSession)
}
