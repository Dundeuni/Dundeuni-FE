package com.dundueni.app.data.auth

import android.content.Context
import com.dundueni.app.data.remote.api.AnalysisSessionException
import com.dundueni.app.data.remote.api.AnalysisSessionFailure
import com.dundueni.app.data.repository.AuthUser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking

/** Small process-wide bridge used by app entry points and OkHttp's worker thread. */
object AuthSessionRuntime {
    @Volatile private var store: AuthSessionStore? = null
    @Volatile private var refresher: AuthSessionRefresher? = null
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val unauthorizedRevisionMutable = MutableStateFlow(0L)
    val unauthorizedRevision: StateFlow<Long> = unauthorizedRevisionMutable.asStateFlow()

    fun store(context: Context): AuthSessionStore = store ?: synchronized(this) {
        store ?: AndroidEncryptedAuthSessionStore(context.applicationContext).also { store = it }
    }

    internal suspend fun restore(context: Context): SessionRestoreResult = coordinator(context).restore()

    internal suspend fun me(context: Context, session: AuthSession): SessionRequestResult<AuthUser> {
        val repository = AuthDependencies.authRepository ?: return SessionRequestResult.Retry
        return coordinator(context).me(session, repository::me)
    }

    internal suspend fun logout(context: Context, session: AuthSession): SessionRequestResult<Unit> {
        val repository = AuthDependencies.authRepository ?: return SessionRequestResult.Retry
        return coordinator(context).logout(session, repository::logout)
    }

    // This runs on an OkHttp worker. The auth repository has its own client and dispatcher.
    internal fun inspectionSession(context: Context, expected: AuthSession?, rejected: Boolean): AuthSession {
        if (expected?.source != AuthSessionSource.BACKEND) {
            val sessions = store(context)
            synchronized(sessions) {
                if (expected != null) onUnauthorized(expected.accessToken)
                else if (sessions.read() == null) onInvalidated()
            }
            throw AnalysisSessionException(AnalysisSessionFailure.SIGN_IN_REQUIRED)
        }
        return when (val result = runBlocking { coordinator(context).restoreForInspection(expected, rejected) }) {
            is SessionRestoreResult.Ready -> requireNotNull(result.session)
            SessionRestoreResult.SignInRequired -> throw AnalysisSessionException(AnalysisSessionFailure.SIGN_IN_REQUIRED)
            is SessionRestoreResult.Retry -> throw AnalysisSessionException(AnalysisSessionFailure.CHECK_FAILED)
        }
    }

    private fun coordinator(context: Context): AuthSessionRefresher = refresher ?: synchronized(this) {
        refresher ?: AuthSessionRefresher(
            store(context), refreshScope, AuthDependencies::refreshSession, ::onInvalidated,
        ).also { refresher = it }
    }

    fun onUnauthorized(sessionToken: String) {
        if (store?.clearIfAccessToken(sessionToken) == true) onInvalidated()
    }

    private fun onInvalidated() {
        unauthorizedRevisionMutable.update { it + 1L }
    }
}
