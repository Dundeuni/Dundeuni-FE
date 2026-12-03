package com.dundueni.app.data.auth

import android.content.Context
import com.dundueni.app.data.repository.AuthUser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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
