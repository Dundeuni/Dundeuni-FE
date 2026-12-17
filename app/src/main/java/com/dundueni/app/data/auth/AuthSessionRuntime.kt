package com.dundueni.app.data.auth

import android.content.Context
import com.dundueni.app.data.remote.api.AnalysisSessionException
import com.dundueni.app.data.remote.api.AnalysisSessionFailure
import com.dundueni.app.data.repository.AuthUser
import com.dundueni.app.feature.auth.normalizedSignUpEmail
import com.dundueni.app.feature.floatingbutton.FloatingButtonPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

/** Small process-wide bridge used by app entry points and OkHttp's worker thread. */
object AuthSessionRuntime {
    @Volatile private var store: AuthSessionStore? = null
    @Volatile private var refresher: AuthSessionRefresher? = null
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionRevisionMutable = MutableStateFlow(0L)
    internal val sessionRevision = sessionRevisionMutable.asStateFlow()
    private val unauthorizedRevisionMutable = MutableStateFlow(0L)
    val unauthorizedRevision: StateFlow<Long> = unauthorizedRevisionMutable.asStateFlow()

    fun store(context: Context): AuthSessionStore = store ?: synchronized(this) {
        store ?: run {
            val app = context.applicationContext
            val encrypted = AndroidEncryptedAuthSessionStore(app)
            object : AuthSessionStore {
                private var observedOwner: String? = null
                private var observedUserId: String? = null
                private var initialized = false

                override fun read(): AuthSession? = try {
                    readForRestore()
                } catch (_: AuthStorageException) {
                    null
                }

                @Synchronized override fun readForRestore(): AuthSession? = encrypted.readForRestore().also {
                    observe(it)
                }

                @Synchronized override fun save(session: AuthSession) {
                    encrypted.save(session)
                    observe(session)
                }

                @Synchronized override fun clear() {
                    encrypted.clear()
                    observe(null)
                }

                private fun observe(session: AuthSession?) {
                    val owner = session?.localId
                    val userId = session?.userId
                    if (!initialized) {
                        SessionArtifacts.discardUnowned(app, owner)
                        initialized = true
                    }
                    val previous = observedOwner
                    if (previous == owner && observedUserId == userId) return
                    observedOwner = owner
                    observedUserId = userId
                    sessionRevisionMutable.update { it + 1 }
                    if (previous == owner) return
                    previous?.let { owner ->
                        app.getSharedPreferences(FloatingButtonPreferences.PREFERENCES_NAME, Context.MODE_PRIVATE)
                            .edit().putBoolean(FloatingButtonPreferences.KEY_ENABLED, false).apply()
                        refreshScope.launch { SessionArtifacts.discard(app, owner) }
                    }
                }
            }.also { store = it }
        }
    }

    internal fun owner(context: Context): String? = store(context).read()
        ?.takeIf { it.source == AuthSessionSource.BACKEND }?.localId

    internal fun isOwner(context: Context, owner: String?): Boolean =
        owner != null && this.owner(context) == owner

    internal fun isSignedOut(context: Context): Boolean = try {
        store(context).readForRestore() == null
    } catch (_: AuthStorageException) {
        false
    }

    internal fun hasSessionEnded(context: Context, owner: String): Boolean = try {
        store(context).readForRestore()?.localId != owner
    } catch (_: AuthStorageException) {
        false
    }

    /** Bind repositories before asynchronous input processing starts. Token rotation keeps this owner. */
    internal fun boundStore(context: Context, owner: String? = owner(context)): AuthSessionStore {
        val sessions = store(context)
        return object : AuthSessionStore {
            override fun read() = sessions.read()?.takeIf { owner != null && it.localId == owner }
            override fun readForRestore() = sessions.readForRestore()?.takeIf { owner != null && it.localId == owner }
            override fun save(session: AuthSession) = error("Read-only session view")
            override fun clear() = error("Read-only session view")
        }
    }

    @Volatile private var attempts: AuthenticationAttempts? = null

    internal fun beginAuthentication(context: Context): AuthenticationAttempts.Attempt {
        val sessions = store(context)
        return synchronized(sessions) {
            val coordinator = attempts ?: AuthenticationAttempts(sessions).also { attempts = it }
            coordinator.begin()
        }
    }

    internal suspend fun restore(context: Context): SessionRestoreResult =
        withTimeoutOrNull(25_000L) { coordinator(context).restore() }
            ?: SessionRestoreResult.Retry(null, SessionFailure.TIMEOUT)

    internal suspend fun me(context: Context, session: AuthSession): SessionRequestResult<AuthUser> {
        val repository = AuthDependencies.authRepository ?: return SessionRequestResult.Retry(SessionFailure.RESPONSE)
        return coordinator(context).me(session, repository::me)
    }

    internal suspend fun logout(context: Context, session: AuthSession): SessionRequestResult<Unit> {
        val repository = AuthDependencies.authRepository ?: return SessionRequestResult.Retry(SessionFailure.RESPONSE)
        return coordinator(context).logout(session, repository::logout)
    }

    // This runs on an OkHttp worker. The auth repository has its own client and dispatcher.
    internal fun inspectionSession(context: Context, expected: AuthSession?, rejected: Boolean): AuthSession {
        if (expected?.source != AuthSessionSource.BACKEND) {
            val sessions = store(context)
            if (expected != null) synchronized(sessions) { onUnauthorized(expected.accessToken) }
            throw AnalysisSessionException(AnalysisSessionFailure.SIGN_IN_REQUIRED)
        }
        return when (val result = runBlocking {
            withTimeoutOrNull(25_000L) { coordinator(context).restoreForInspection(expected, rejected) }
                ?: SessionRestoreResult.Retry(expected.refreshExpiresAtEpochMillis, SessionFailure.TIMEOUT)
        }) {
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

    internal fun clearAfterPasswordReset(context: Context, email: String) {
        val sessions = store(context)
        val cleared = synchronized(sessions) {
            val session = sessions.readForRestore()
            if (session?.source == AuthSessionSource.BACKEND && session.email?.normalizedSignUpEmail() == email) {
                sessions.clearIfAccessToken(session.accessToken)
            } else false
        }
        if (cleared) onInvalidated()
    }

    fun onUnauthorized(sessionToken: String) {
        if (store?.clearIfAccessToken(sessionToken) == true) onInvalidated()
    }

    private fun onInvalidated() {
        unauthorizedRevisionMutable.update { it + 1L }
    }
}
