package com.dundueni.app.data.remote.network

import android.util.Base64
import com.dundueni.app.data.auth.AuthSession
import com.dundueni.app.data.auth.AuthSessionSource
import com.dundueni.app.data.auth.AuthSessionStore
import com.dundueni.app.data.remote.api.TextAnalysisRequest
import com.dundueni.app.data.remote.api.AnalysisSessionException
import com.dundueni.app.data.remote.api.AnalysisSessionFailure
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Headers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlinx.coroutines.test.runTest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class BearerAuthInterceptorTest {
    private val server = MockWebServer().apply { start() }
    private val sessions = MemorySessionStore()
    private var invalidations = 0
    private val api = Retrofit.Builder().baseUrl(server.url("/"))
        .client(OkHttpClient.Builder().addInterceptor(
            BearerAuthInterceptor(sessions, { invalidations++ }),
        ).build())
        .build().create(TestApi::class.java)

    @After fun close() = server.shutdown()

    @Test fun attachesBearerOnlyToMarkedProtectedCallsAndNeverSendsMockToken() = runTest {
        sessions.save(session(AuthSessionSource.BACKEND))
        server.enqueue(MockResponse().setResponseCode(200))
        api.protectedCall().body()?.close()
        assertEquals("Bearer ${sessions.read()!!.accessToken}", server.takeRequest().getHeader("Authorization"))

        sessions.save(session(AuthSessionSource.MOCK))
        server.enqueue(MockResponse().setResponseCode(200))
        api.protectedCall().body()?.close()
        assertNull(server.takeRequest().getHeader("Authorization"))

        sessions.save(session(AuthSessionSource.BACKEND))
        server.enqueue(MockResponse().setResponseCode(200))
        api.publicCall().body()?.close()
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test fun textAndScreenCropPostsUseTheExistingBackendBearerSession() = runTest {
        val backend = session(AuthSessionSource.BACKEND)
        sessions.save(backend)
        val textApi = RetrofitClient(server.url("/").toString(), sessions).textAnalysisApiService
        repeat(2) { server.enqueue(MockResponse().setResponseCode(202).setBody("{}")) }
        textApi.analyzeText(TextAnalysisRequest(text = "original text"))
        val capture = MultipartBody.Part.createFormData("file", "capture.png", byteArrayOf(1).toRequestBody())
        textApi.analyzeScreenCrop(capture)
        repeat(2) {
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/analysis", request.path)
            assertEquals("Bearer ${backend.accessToken}", request.getHeader("Authorization"))
            assertNull(request.getHeader(BearerAuthInterceptor.REQUIRES_AUTH_HEADER))
        }
    }

    @Test fun materialConsentIsScopedToEligibleSubmissionAndRedirectsNeverCarryHistoryAuth() = runTest {
        val backend = session(AuthSessionSource.BACKEND)
        sessions.save(backend)
        val client = RetrofitClient(server.url("/api/").toString(), sessions)
        val file = MultipartBody.Part.createFormData("file", "sample.webp", byteArrayOf(1).toRequestBody())
        val consent = "history-v1"
        repeat(6) { server.enqueue(MockResponse().setResponseCode(200).setBody("{}")) }

        client.analysisApiService.analyzeImage(file, historyConsent = consent, idempotencyKey = "stable-key").body()?.close()
        client.photoSelectionApiService.upload(file)
        client.photoSelectionApiService.select("upload-id", com.dundueni.app.data.remote.api.PhotoSelectionRequest("original"), consent).body()?.close()
        client.textAnalysisApiService.analyzeText(TextAnalysisRequest(text = "example text"), consent)
        client.textAnalysisApiService.analyzeScreenCrop(file, historyConsent = consent)
        client.textAnalysisApiService.analyzeText(TextAnalysisRequest(text = "example text"))

        val requests = List(6) { server.takeRequest() }
        assertEquals(listOf(consent, null, consent, consent, consent, null), requests.map { it.getHeader("X-History-Consent") })
        assertEquals("stable-key", requests.first().getHeader("Idempotency-Key"))
        assertTrue(requests.all { it.getHeader("Authorization") == "Bearer ${backend.accessToken}" })
        assertTrue(requests.none { it.body.readUtf8().contains("X-History-Consent") })

        val path = "/api/history/record-id/image"
        val base = server.url("/api/")
        val url = checkNotNull(com.dundueni.app.data.repository.historyImageUrl(base, "record-id", path, false))
        assertEquals(path, url.encodedPath)
        assertNull(com.dundueni.app.data.repository.historyImageUrl(base, "record-id", "https://other.invalid$path", false))
        assertNull(com.dundueni.app.data.repository.historyImageUrl(base, "another-id", path, false))
        assertNull(com.dundueni.app.data.repository.historyImageUrl(base, "record-id", path, true))
        assertEquals("size=thumbnail",
            com.dundueni.app.data.repository.historyImageUrl(base, "record-id", "$path?size=thumbnail", true)?.encodedQuery)
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://other.invalid/"))
        val response = client.historyImageApiService.image(url)
        response.errorBody()?.close()
        assertEquals(302, response.code())
        assertEquals(7, server.requestCount)
        val imageRequest = server.takeRequest()
        assertEquals("Bearer ${backend.accessToken}", imageRequest.getHeader("Authorization"))
        assertEquals("no-store", imageRequest.getHeader("Cache-Control"))
        assertNull(imageRequest.getHeader("X-History-Consent"))
    }

    @Test fun onlyAuthFailuresForProtectedCallsWithBackendTokenInvalidateTheSession() = runTest {
        sessions.save(session(AuthSessionSource.MOCK))
        server.enqueue(MockResponse().setResponseCode(401).setBody("{\"code\":\"AUTH401\"}"))
        api.protectedCall().errorBody()?.close()
        assertEquals(0, invalidations)
        assertEquals(AuthSessionSource.MOCK, sessions.read()?.source)

        sessions.save(session(AuthSessionSource.BACKEND))
        server.enqueue(MockResponse().setResponseCode(401).setBody("{\"code\":\"AUTH401\"}"))
        api.publicCall().errorBody()?.close()
        assertEquals(0, invalidations)
        assertTrue(sessions.read() != null)

        sessions.save(session(AuthSessionSource.BACKEND))
        server.enqueue(MockResponse().setResponseCode(200).setBody("{\"code\":\"AUTH401\"}"))
        api.protectedCall().body()?.close()
        assertEquals(1, invalidations)
        assertNull(sessions.read())

        sessions.save(session(AuthSessionSource.BACKEND))
        server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))
        api.protectedCall().errorBody()?.close()
        assertEquals(2, invalidations)
        assertNull(sessions.read())
    }

    @Test fun expiredBackendTokenIsNotAttachedAndIsClearedFromTheSession() = runTest {
        val expired = session(AuthSessionSource.BACKEND, System.currentTimeMillis() / 1_000L - 1L)
        sessions.forceSet(expired)
        server.enqueue(MockResponse().setResponseCode(200))
        api.protectedCall().body()?.close()
        assertNull(server.takeRequest().getHeader("Authorization"))
        assertEquals(1, invalidations)
        assertNull(sessions.read())
    }

    @Test fun expiredAccessTokenWithValidRefreshIsKeptForSessionRestoration() = runTest {
        val expired = session(AuthSessionSource.BACKEND, System.currentTimeMillis() / 1_000L - 1L).copy(
            refreshToken = "a".repeat(64),
            refreshExpiresAtEpochMillis = System.currentTimeMillis() + 60_000L,
        )
        sessions.forceSet(expired)
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"code":"AUTH401"}"""))

        api.protectedCall().errorBody()?.close()

        assertNull(server.takeRequest().getHeader("Authorization"))
        assertEquals(0, invalidations)
        assertEquals(expired, sessions.read())
    }

    @Test fun late401CannotClearNewlySavedSession() = runTest {
        val original = session(AuthSessionSource.BACKEND)
        val replacement = session(AuthSessionSource.BACKEND, System.currentTimeMillis() / 1000 + 1200)
        sessions.save(original)
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                sessions.save(replacement)
                return MockResponse().setResponseCode(401)
            }
        }
        api.protectedCall().errorBody()?.close()
        assertEquals(replacement, sessions.read())
        assertEquals(0, invalidations)
    }

    @Test fun nestedAuth401InSuccessfulPayloadDoesNotLogout() = runTest {
        val current = session(AuthSessionSource.BACKEND)
        sessions.save(current)
        server.enqueue(MockResponse().setBody("""{"isSuccess":true,"code":"ANALYSIS200","result":{"code":"AUTH401"}}"""))
        api.protectedCall().body()?.close()
        assertEquals(current, sessions.read())
        assertEquals(0, invalidations)
    }

    @Test fun expiredInspectionSessionIsRotatedBeforeSendingTheRequest() {
        val expired = session(AuthSessionSource.BACKEND, System.currentTimeMillis() / 1_000L - 1L)
        val fresh = session(AuthSessionSource.BACKEND).copy(localId = expired.localId)
        sessions.forceSet(expired)
        val call = inspectionCall { expected, rejected ->
            assertEquals(expired, expected)
            assertEquals(false, rejected)
            sessions.save(fresh)
            fresh
        }
        server.enqueue(MockResponse().setResponseCode(200))

        call.execute().use { assertEquals(200, it.code) }
        assertEquals("Bearer ${fresh.accessToken}", server.takeRequest().getHeader("Authorization"))
        assertEquals(1, server.requestCount)
    }

    @Test fun inspectionCannotStartWithSessionRevokedBeforeSend() {
        val expired = session(AuthSessionSource.BACKEND, System.currentTimeMillis() / 1_000L - 1L)
        val refreshed = session(AuthSessionSource.BACKEND).copy(localId = expired.localId)
        sessions.forceSet(expired)
        val call = inspectionCall { _, _ ->
            sessions.clear()
            refreshed
        }
        // A queued response prevents a slow read if a regression sends the request.
        server.enqueue(MockResponse().setResponseCode(200))
        val failure = assertThrows(AnalysisSessionException::class.java) { call.execute().close() }
        assertEquals(AnalysisSessionFailure.SIGN_IN_REQUIRED, failure.reason)
        assertEquals(0, server.requestCount)
    }

    @Test fun inspectionDiscardsResponseWhenSessionEndsWhileWaitingForHeaders() {
        val active = session(AuthSessionSource.BACKEND)
        sessions.save(active)
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                sessions.clear()
                return MockResponse().setResponseCode(200)
            }
        }
        val call = inspectionCall { _, _ -> error("No refresh expected") }
        assertThrows(java.io.IOException::class.java) { call.execute().close() }
        assertEquals(1, server.requestCount)
    }

    @Test fun inspectionReplaysKeyedPostOnceWithTheOriginalKeyAndBody() {
        val previous = session(AuthSessionSource.BACKEND)
        val fresh = session(AuthSessionSource.BACKEND, System.currentTimeMillis() / 1_000L + 1200L)
        sessions.save(previous)
        var refreshes = 0
        val call = inspectionCall(post = true, key = "original-key") { expected, rejected ->
            assertEquals(previous, expected)
            assertTrue(rejected)
            refreshes++
            sessions.save(fresh)
            fresh
        }
        repeat(2) { server.enqueue(auth401()) }

        val failure = assertThrows(AnalysisSessionException::class.java) { call.execute().close() }
        assertEquals(AnalysisSessionFailure.SIGN_IN_REQUIRED, failure.reason)
        assertEquals(1, refreshes)
        assertEquals(1, invalidations)
        assertNull(sessions.read())
        assertEquals(2, server.requestCount)
        listOf(previous, fresh).forEach { sent ->
            val request = server.takeRequest()
            assertEquals("Bearer ${sent.accessToken}", request.getHeader("Authorization"))
            assertEquals("original-key", request.getHeader("Idempotency-Key"))
            assertEquals("original body", request.body.readUtf8())
            assertNull(request.getHeader(BearerAuthInterceptor.REQUIRES_AUTH_HEADER))
        }
    }

    @Test fun inspectionDoesNotReplayUnkeyedPostAfterAuthRejectionOrServerFailure() {
        val backend = session(AuthSessionSource.BACKEND)
        sessions.save(backend)
        var refreshes = 0
        val rejected = inspectionCall(post = true) { _, _ -> refreshes++; backend }
        server.enqueue(auth401())
        val failure = assertThrows(AnalysisSessionException::class.java) { rejected.execute().close() }
        assertEquals(AnalysisSessionFailure.RESUBMIT_REQUIRED, failure.reason)

        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        server.enqueue(MockResponse().setResponseCode(202))
        inspectionCall(post = true) { _, _ -> error("Unexpected refresh") }
            .execute().use { assertEquals(503, it.code) }
        assertEquals(1, refreshes)
        assertEquals(2, server.requestCount)
    }

    @Test fun inspectionKeepsSessionOnNonAuthErrorsAndTransientRefreshFailure() {
        val backend = session(AuthSessionSource.BACKEND)
        sessions.save(backend)
        server.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        inspectionCall { _, _ -> error("Unexpected refresh") }.execute().use { assertEquals(401, it.code) }
        assertEquals(1, server.requestCount)
        assertEquals(backend, sessions.read())

        server.enqueue(auth401())
        val call = inspectionCall { _, _ -> throw AnalysisSessionException(AnalysisSessionFailure.CHECK_FAILED) }
        val failure = assertThrows(AnalysisSessionException::class.java) { call.execute().close() }
        assertEquals(AnalysisSessionFailure.CHECK_FAILED, failure.reason)
        assertEquals(backend, sessions.read())
        assertEquals(0, invalidations)
        assertEquals(2, server.requestCount)
    }

    private fun auth401() = MockResponse().setResponseCode(401).setBody("""{"code":"AUTH401"}""")

    private fun inspectionCall(
        post: Boolean = false,
        key: String? = null,
        resolveSession: (AuthSession?, Boolean) -> AuthSession,
    ): okhttp3.Call {
        val client = OkHttpClient.Builder().addInterceptor(BearerAuthInterceptor(
            sessions, { token -> if (sessions.clearIfAccessToken(token)) invalidations++ },
            resolveInspectionSession = resolveSession,
        )).build()
        val request = Request.Builder().url(server.url("/inspection"))
            .header(BearerAuthInterceptor.REQUIRES_AUTH_HEADER, "true")
        if (post) request.post("original body".toRequestBody())
        key?.let { request.header("Idempotency-Key", it) }
        return client.newCall(request.build())
    }

    private fun session(
        source: AuthSessionSource,
        exp: Long = System.currentTimeMillis() / 1_000L + 600L,
    ): AuthSession {
        return AuthSession("${encode("{}")}.${encode("{\"exp\":$exp}")}.sig", source)
    }
    private fun encode(value: String) = Base64.encodeToString(
        value.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
    )

    private interface TestApi {
        @GET("/protected")
        @Headers("X-Dundeuni-Auth-Required: true")
        suspend fun protectedCall(): Response<ResponseBody>

        @GET("/public")
        suspend fun publicCall(): Response<ResponseBody>
    }

    private class MemorySessionStore : AuthSessionStore {
        private var session: AuthSession? = null
        override fun read() = session
        override fun save(session: AuthSession) { this.session = session }
        override fun clear() { session = null }
        fun forceSet(session: AuthSession) { this.session = session }
    }
}
