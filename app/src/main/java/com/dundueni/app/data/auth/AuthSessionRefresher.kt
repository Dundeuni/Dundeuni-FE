package com.dundueni.app.data.auth

import com.dundueni.app.data.repository.AuthUser
import com.dundueni.app.data.repository.PreparedApiHttpException
import com.dundueni.app.data.repository.PreparedApiProtocolException
import com.google.gson.JsonParseException
import com.google.gson.stream.MalformedJsonException
import java.io.EOFException
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class AuthStorageException(cause: Throwable? = null) : Exception(cause)

internal enum class SessionFailure(val message: String) {
    AUTHORIZATION("서버에서 로그인 세션을 확인하지 못했어요."),
    NETWORK("네트워크 연결을 확인해 주세요."),
    TIMEOUT("서버 응답 시간이 초과됐어요."),
    SERVER("서버에 문제가 발생했어요. 잠시 후 다시 시도해 주세요."),
    RESPONSE("서버 응답을 처리하지 못했어요."),
    STORAGE("기기에 저장된 로그인 정보를 처리하지 못했어요."),
    SESSION_CHANGED("로그인 상태가 바뀌었어요."),
}

private fun Exception.sessionFailure(): SessionFailure = when (this) {
    is AuthStorageException -> SessionFailure.STORAGE
    is PreparedApiHttpException -> when (httpStatus) {
        401 -> SessionFailure.AUTHORIZATION
        in 500..599 -> SessionFailure.SERVER
        else -> SessionFailure.RESPONSE
    }
    is SocketTimeoutException -> SessionFailure.TIMEOUT
    is PreparedApiProtocolException, is JsonParseException, is MalformedJsonException, is EOFException ->
        SessionFailure.RESPONSE
    is IOException -> SessionFailure.NETWORK
    else -> SessionFailure.RESPONSE
}

internal sealed interface SessionRestoreResult {
    data class Ready(val session: AuthSession?) : SessionRestoreResult
    data class Retry(val expiresAtEpochMillis: Long?, val reason: SessionFailure) : SessionRestoreResult
    data object SignInRequired : SessionRestoreResult
}

internal sealed interface SessionRequestResult<out T> {
    data class Complete<T>(val data: T) : SessionRequestResult<T>
    data object SignedOut : SessionRequestResult<Nothing>
    data class Retry(val reason: SessionFailure) : SessionRequestResult<Nothing>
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
    private val logoutRequest = Mutex()
    private var inFlight: Deferred<SessionRestoreResult>? = null
    private val inspectionRefreshes = mutableMapOf<Pair<AuthSession, Boolean>, Deferred<SessionRestoreResult>>()
    private var pending: Rotation? = null
    private var rejectedAccess: AuthSession? = null
    private var rejectedSession: AuthSession? = null
    private var rejectedLogoutAccess: AuthSession? = null

    suspend fun restore(): SessionRestoreResult {
        val attempt = synchronized(this) {
            inFlight?.takeUnless { it.isCompleted } ?: scope.async {
                try {
                    sessionOperations.withLock { restoreStoredSession() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    SessionRestoreResult.Retry(null, failure.sessionFailure())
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

    suspend fun restoreForInspection(expected: AuthSession, rejected: Boolean): SessionRestoreResult {
        val key = expected to rejected
        val attempt = synchronized(this) {
            inspectionRefreshes[key] ?: scope.async {
                try {
                    sessionOperations.withLock {
                        val saved = store.readForRestore() ?: return@withLock SessionRestoreResult.SignInRequired
                        if (!saved.hasSameSession(expected)) {
                            return@withLock SessionRestoreResult.Retry(null, SessionFailure.SESSION_CHANGED)
                        }
                        restore(saved, forceRefresh = rejected && saved.hasSameTokens(expected))
                            ?: SessionRestoreResult.Retry(null, SessionFailure.SESSION_CHANGED)
                    }
                } catch (_: AuthStorageException) {
                    SessionRestoreResult.Retry(null, SessionFailure.STORAGE)
                }
            }.also { started ->
                inspectionRefreshes[key] = started
                started.invokeOnCompletion { synchronized(this) { inspectionRefreshes.remove(key, started) } }
            }
        }
        return attempt.await()
    }

    suspend fun me(session: AuthSession, request: suspend (String) -> AuthUser): SessionRequestResult<AuthUser> =
        authorizedRequest(session, request) { active, user ->
            if (active.userId != null && active.userId != user.id) SessionRequestResult.Retry(SessionFailure.RESPONSE)
            else SessionRequestResult.Complete(user)
        }

    suspend fun logout(session: AuthSession, request: suspend (String) -> Unit): SessionRequestResult<Unit> =
        authorizedRequest(session, request, logout = true) { active, _ -> endSession(active) }

    private suspend fun <T> authorizedRequest(
        expected: AuthSession,
        request: suspend (String) -> T,
        logout: Boolean = false,
        complete: (AuthSession, T) -> SessionRequestResult<T>,
    ): SessionRequestResult<T> {
        val caller = currentCoroutineContext().job
        if (logout && !logoutRequest.tryLock()) return SessionRequestResult.Retry(SessionFailure.SESSION_CHANGED)
        return scope.async {
            try {
                sessionOperations.withLock {
                    requestForSession(
                        expected, request, logout, { logout || (caller.isActive && !logoutRequest.isLocked) }, complete,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                SessionRequestResult.Retry(failure.sessionFailure())
            } finally {
                if (logout) logoutRequest.unlock()
            }
        }.await()
    }

    private suspend fun <T> requestForSession(
        expected: AuthSession,
        request: suspend (String) -> T,
        logout: Boolean,
        shouldRequest: () -> Boolean,
        complete: (AuthSession, T) -> SessionRequestResult<T>,
    ): SessionRequestResult<T> {
        repeat(2) { attempt ->
            if (!shouldRequest()) return SessionRequestResult.Retry(SessionFailure.SESSION_CHANGED)
            val saved = store.readForRestore() ?: return SessionRequestResult.SignedOut
            if (!saved.hasSameSession(expected)) return SessionRequestResult.Retry(SessionFailure.SESSION_CHANGED)
            val canConfirmLogout = logout && attempt == 0 &&
                rejectedSession?.hasSameTokens(saved) != true &&
                rejectedLogoutAccess?.hasSameTokens(saved) != true &&
                saved.isValid(nowMillis() / 1_000L) &&
                (saved.refreshExpiresAtEpochMillis == null || saved.canRefresh(nowMillis()))
            // A bearer rejected by /me can still confirm an already completed logout.
            val active = if (canConfirmLogout) saved else when (val result = restore(saved, forceRefresh = attempt > 0)) {
                is SessionRestoreResult.Ready -> result.session ?: return SessionRequestResult.SignedOut
                SessionRestoreResult.SignInRequired -> return SessionRequestResult.SignedOut
                is SessionRestoreResult.Retry -> return SessionRequestResult.Retry(result.reason)
                null -> return SessionRequestResult.Retry(SessionFailure.SESSION_CHANGED)
            }
            if (!shouldRequest()) return SessionRequestResult.Retry(SessionFailure.SESSION_CHANGED)
            try {
                val data = request(active.accessToken)
                return synchronized(store) {
                    val current = store.readForRestore() ?: return@synchronized SessionRequestResult.SignedOut
                    if (!current.hasSameTokens(active)) return@synchronized SessionRequestResult.Retry(SessionFailure.SESSION_CHANGED)
                    complete(current, data)
                }
            } catch (failure: PreparedApiHttpException) {
                if (!failure.rejectedAccessToken()) return SessionRequestResult.Retry(failure.sessionFailure())
                if (attempt > 0) {
                    return if (failure.invalidSession()) endSession(active) else SessionRequestResult.Retry(SessionFailure.AUTHORIZATION)
                }
                rejectedAccess = active
                if (logout) rejectedLogoutAccess = active
            }
        }
        return SessionRequestResult.Retry(SessionFailure.AUTHORIZATION)
    }

    private fun endSession(session: AuthSession): SessionRequestResult<Nothing> = when (val result = invalidate(session)) {
        SessionRestoreResult.SignInRequired -> SessionRequestResult.SignedOut
        is SessionRestoreResult.Retry -> SessionRequestResult.Retry(result.reason)
        else -> SessionRequestResult.Retry(SessionFailure.SESSION_CHANGED)
    }

    private suspend fun restoreStoredSession(): SessionRestoreResult {
        while (true) {
            val saved = store.readForRestore()
            if (saved == null) {
                pending = null
                rejectedSession = null
                rejectedAccess = null
                rejectedLogoutAccess = null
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
            withTimeoutOrNull(20_000L) {
                refresh(refreshToken) ?: throw PreparedApiProtocolException("Missing refreshed session")
            } ?: return retry(saved, deadline, SessionFailure.TIMEOUT)
        } catch (failure: PreparedApiHttpException) {
            if (failure.invalidSession()) return invalidate(saved)
            return retry(saved, deadline, failure.sessionFailure())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return retry(saved, deadline, failure.sessionFailure())
        }
        val serverDeadline = refreshed.refreshExpiresAtEpochMillis
        if (serverDeadline == null || refreshed.refreshToken == refreshToken ||
            (current.userId != null && refreshed.userId != current.userId)
        ) return retry(saved, deadline, SessionFailure.RESPONSE)

        val replacement = refreshed.copy(refreshExpiresAtEpochMillis = minOf(requireNotNull(deadline), serverDeadline))
        pending = Rotation(saved, replacement)
        return persist(saved, replacement)
    }

    private fun persist(saved: AuthSession, replacement: AuthSession): SessionRestoreResult? = synchronized(store) {
        val latest = store.readForRestore()?.takeIf { it.hasSameTokens(saved) } ?: return@synchronized null
        val now = nowMillis()
        val deadline = requireNotNull(replacement.refreshExpiresAtEpochMillis)
        if (deadline <= now) return@synchronized invalidate(saved)
        if (!replacement.isValid(now / 1_000L)) return@synchronized SessionRestoreResult.Retry(deadline, SessionFailure.RESPONSE)

        val updated = replacement.copy(onboardingCompleted = latest.onboardingCompleted, localId = latest.localId)
        try {
            store.save(updated)
        } catch (_: Exception) {
            // The server has already rotated the token. Retry saving this pair before using it.
            return@synchronized SessionRestoreResult.Retry(deadline, SessionFailure.STORAGE)
        }
        pending = null
        rejectedAccess = null
        rejectedLogoutAccess = null
        SessionRestoreResult.Ready(updated)
    }

    private fun retry(saved: AuthSession, deadline: Long?, reason: SessionFailure): SessionRestoreResult? {
        if (deadline != null && deadline <= nowMillis()) return invalidate(saved)
        return synchronized(store) {
            if (store.readForRestore()?.hasSameTokens(saved) == true) SessionRestoreResult.Retry(deadline, reason) else null
        }
    }

    private fun invalidate(saved: AuthSession): SessionRestoreResult? = synchronized(store) {
        if (store.readForRestore()?.hasSameTokens(saved) != true) return@synchronized null
        pending = null
        rejectedAccess = null
        rejectedSession = saved
        try {
            store.clear()
        } catch (_: Exception) {
            return@synchronized SessionRestoreResult.Retry(null, SessionFailure.STORAGE)
        }
        rejectedSession = null
        rejectedLogoutAccess = null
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
