package com.dundueni.app.data.auth

import android.content.Context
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

    internal suspend fun restore(context: Context): SessionRestoreResult {
        val coordinator = refresher ?: synchronized(this) {
            refresher ?: AuthSessionRefresher(
                store(context), refreshScope, AuthDependencies::refreshSession, ::onInvalidated,
            ).also { refresher = it }
        }
        return coordinator.restore()
    }

    fun onUnauthorized(sessionToken: String) {
        if (store?.clearIfAccessToken(sessionToken) == true) onInvalidated()
    }

    private fun onInvalidated() {
        unauthorizedRevisionMutable.update { it + 1L }
    }
}
