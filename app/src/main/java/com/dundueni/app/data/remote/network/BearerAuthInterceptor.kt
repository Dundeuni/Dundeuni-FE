package com.dundueni.app.data.remote.network

import com.dundueni.app.data.auth.AuthSession
import com.dundueni.app.data.auth.AuthSessionSource
import com.dundueni.app.data.auth.AuthSessionStore
import com.dundueni.app.data.auth.AuthStorageException
import com.dundueni.app.data.remote.api.AnalysisSessionException
import com.dundueni.app.data.remote.api.AnalysisSessionFailure
import com.google.gson.JsonParser
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.IOException

class BearerAuthInterceptor(
    private val sessionStore: AuthSessionStore,
    private val onUnauthorized: (String) -> Unit,
    private val nowEpochSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val resolveInspectionSession: ((AuthSession?, Boolean) -> AuthSession)? = null,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val requiresAuth = original.header(REQUIRES_AUTH_HEADER) == "true"
        val request = original.newBuilder().removeHeader(REQUIRES_AUTH_HEADER)
        if (requiresAuth && resolveInspectionSession != null) {
            return try {
                interceptInspection(chain, request.build(), resolveInspectionSession)
            } catch (_: AuthStorageException) {
                throw AnalysisSessionException(AnalysisSessionFailure.CHECK_FAILED)
            }
        }
        var attachedToken: String? = null
        if (requiresAuth) {
            val session = sessionStore.read()
            if (session?.source == AuthSessionSource.BACKEND && session.isValid(nowEpochSeconds())) {
                attachedToken = session.accessToken
                request.header("Authorization", "Bearer ${session.accessToken}")
            } else if (session?.source == AuthSessionSource.BACKEND) {
                invalidate(session.accessToken)
            }
        }
        val response = chain.proceed(request.build().withoutImplicitWriteReplay())
        if (attachedToken != null && (response.code == 401 || response.isAuth401())) {
            invalidate(attachedToken!!)
        }
        return response
    }

    private fun interceptInspection(
        chain: Interceptor.Chain,
        request: Request,
        resolveSession: (AuthSession?, Boolean) -> AuthSession,
    ): Response {
        val saved = sessionStore.readForRestore()
        val now = nowEpochSeconds()
        val session = saved?.takeIf {
            it.source == AuthSessionSource.BACKEND && it.isValid(now) &&
                (it.refreshExpiresAtEpochMillis == null || it.canRefresh(now * 1_000L))
        } ?: resolveSession(saved, false)
        val response = chain.sendInspection(request, session)
        if (response.code != 401 || !response.isAuth401()) return response
        response.close()

        if (chain.call().isCanceled()) throw IOException("Canceled")
        val updated = resolveSession(session, true)
        if (!request.canReplayInspection()) throw AnalysisSessionException(AnalysisSessionFailure.RESUBMIT_REQUIRED)

        val retry = chain.sendInspection(request, updated)
        if (retry.code != 401 || !retry.isAuth401()) return retry
        retry.close()
        onUnauthorized(updated.accessToken)
        throw AnalysisSessionException(AnalysisSessionFailure.SIGN_IN_REQUIRED)
    }

    private fun Interceptor.Chain.sendInspection(request: Request, session: AuthSession): Response {
        if (call().isCanceled()) throw IOException("Canceled")
        if (sessionStore.readForRestore()?.localId != session.localId) {
            throw AnalysisSessionException(AnalysisSessionFailure.SIGN_IN_REQUIRED)
        }
        val authenticated = request.newBuilder().header("Authorization", "Bearer ${session.accessToken}").build()
        val response = proceed(authenticated.withoutImplicitWriteReplay())
        try {
            if (call().isCanceled() || sessionStore.readForRestore()?.localId != session.localId) {
                throw IOException("Inspection session ended")
            }
            return response
        } catch (failure: Exception) {
            response.close()
            throw failure
        }
    }

    // Disable implicit write follow-ups, including Retry-After. Explicit auth replay uses the original body.
    private fun Request.withoutImplicitWriteReplay(): Request = body?.let {
        newBuilder().method(method, SingleSendBody(it)).build()
    } ?: this

    private fun Request.canReplayInspection(): Boolean = method == "GET" ||
        (method == "POST" && !header("Idempotency-Key").isNullOrBlank() &&
            body?.let { !it.isOneShot() && !it.isDuplex() } == true)

    private class SingleSendBody(private val body: RequestBody) : RequestBody() {
        override fun contentType() = body.contentType()
        override fun contentLength() = body.contentLength()
        override fun isDuplex() = body.isDuplex()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
    }

    private fun Response.isAuth401(): Boolean = runCatching {
        val bodyText = peekBody(MAX_ERROR_BODY_BYTES).string()
        JsonParser.parseString(bodyText).asJsonObject.get("code")?.asString == "AUTH401"
    }.getOrDefault(false)

    private fun invalidate(token: String) {
        val session = sessionStore.read()?.takeIf { it.accessToken == token } ?: return
        val now = nowEpochSeconds()
        if (!session.isValid(now) && session.canRefresh(now * 1_000L)) return
        onUnauthorized(token)
        sessionStore.clearIfAccessToken(token)
    }

    companion object {
        const val REQUIRES_AUTH_HEADER = "X-Dundeuni-Auth-Required"
        private const val MAX_ERROR_BODY_BYTES = 64L * 1024L
    }
}
