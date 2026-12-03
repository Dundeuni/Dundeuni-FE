package com.dundueni.app.data.auth

import com.dundueni.app.data.repository.PreparedApiHttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

internal sealed interface SessionRestoreResult {
    data class Ready(val session: AuthSession?) : SessionRestoreResult
    data class Retry(val expiresAtEpochMillis: Long?) : SessionRestoreResult
    data object SignInRequired : SessionRestoreResult
}

/** A process-scoped refresh keeps running if the activity that requested it is recreated. */
internal class AuthSessionRefresher(
    private val store: AuthSessionStore,
    private val scope: CoroutineScope,
    private val refresh: suspend (String) -> AuthSession?,
    private val onInvalidated: () -> Unit,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private var inFlight: Deferred<SessionRestoreResult>? = null
    private var pending: Rotation? = null

    suspend fun restore(): SessionRestoreResult {
        val attempt = synchronized(this) {
            inFlight?.takeUnless { it.isCompleted } ?: scope.async {
                try {
                    restoreStoredSession()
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

    private suspend fun restoreStoredSession(): SessionRestoreResult {
        while (true) {
            val saved = store.read()
            if (saved == null) {
                pending = null
                return SessionRestoreResult.Ready(null)
            }
            restore(saved)?.let { return it }
        }
    }

    private suspend fun restore(saved: AuthSession): SessionRestoreResult? {
        val rotation = pending?.takeIf { it.previous.hasSameTokens(saved) }
        pending = rotation
        val current = rotation?.replacement ?: saved
        val deadline = current.refreshExpiresAtEpochMillis
        val now = nowMillis()
        if (deadline != null && deadline <= now) return invalidate(saved)

        if (current.isValid(now / 1_000L)) {
            return if (rotation == null) SessionRestoreResult.Ready(saved) else persist(saved, current)
        }

        val refreshToken = current.refreshToken ?: return invalidate(saved)
        val refreshed = try {
            refresh(refreshToken)
        } catch (failure: PreparedApiHttpException) {
            if (failure.httpStatus == 401 && failure.apiCode == "AUTH401") return invalidate(saved)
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

        val updated = replacement.copy(onboardingCompleted = latest.onboardingCompleted)
        try {
            store.save(updated)
        } catch (_: Exception) {
            // The server has already rotated the token. Retry saving this pair before using it.
            return@synchronized SessionRestoreResult.Retry(deadline)
        }
        pending = null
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
        try {
            store.clear()
        } catch (_: Exception) {
            if (store.read()?.hasSameTokens(saved) == true) return@synchronized SessionRestoreResult.Retry(null)
        }
        pending = null
        onInvalidated()
        SessionRestoreResult.SignInRequired
    }

    private fun AuthSession.hasSameTokens(other: AuthSession): Boolean =
        accessToken == other.accessToken && refreshToken == other.refreshToken

    private data class Rotation(val previous: AuthSession, val replacement: AuthSession)
}
