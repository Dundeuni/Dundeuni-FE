package com.dundueni.app.data.auth

import com.dundueni.app.data.remote.dto.LoginRequest
import com.dundueni.app.data.remote.api.TextAnalysisRequest
import com.dundueni.app.data.remote.network.RetrofitClient
import com.dundueni.app.data.repository.AuthRepository
import com.dundueni.app.data.repository.AuthTokens
import com.dundueni.app.data.repository.PreparedApiProtocolException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class AuthContractBoundaryTest {
    @Test fun expiredAndMalformedTokensAreRejectedBeforeSessionAdoption() {
        MockWebServer().use { server ->
            val repo = AuthRepository(RetrofitClient(server.url("/").toString()).authApiService) { 1_700_000_000_000L }
            listOf(
                result("1800000000", "2020-01-01T00:00:00Z"),
                result("1600000000", "2030-01-01T00:00:00Z"),
                result("\"1800000000\"", "2030-01-01T00:00:00Z"),
                result("9999999999999999999999", "2030-01-01T00:00:00Z"),
            ).forEach { body ->
                server.enqueue(MockResponse().setBody(body))
                assertThrows(PreparedApiProtocolException::class.java) {
                    runBlocking { repo.login("qa@example.test", "synthetic-password") }
                }
            }
            server.enqueue(MockResponse().setBody(result("1800000000", "2030-01-01T00:00:00Z")))
            assertEquals("test-user", runBlocking { repo.login("qa@example.test", "synthetic-password") }.user.id)
        }
    }

    @Test fun loginRejectsWrongJsonTypesAndAcceptsValidTokens() =
        verifyTokenResponseTypes("/api/auth/login") { it.login("qa@example.test", "synthetic-password") }

    @Test fun signupRejectsWrongJsonTypesAndAcceptsValidTokens() =
        verifyTokenResponseTypes("/api/auth/signup", status = 201, code = "AUTH201") {
            it.signUp("qa@example.test", "synthetic-password", "QA", "b".repeat(64))
        }

    @Test fun refreshRejectsWrongJsonTypesAndAcceptsValidTokens() =
        verifyTokenResponseTypes("/api/auth/refresh") { it.refresh("b".repeat(64)) }

    private fun verifyTokenResponseTypes(
        path: String,
        status: Int = 200,
        code: String = "AUTH200",
        submit: suspend (AuthRepository) -> AuthTokens,
    ) {
        MockWebServer().use { server ->
            val repo = AuthRepository(RetrofitClient(server.url("/").toString()).authApiService) { 1_700_000_000_000L }
            val valid = result("1800000000", "2030-01-01T00:00:00Z", code)
            val invalid = listOf(
                valid.replace(""""id":"test-user"""", """"id":123"""),
                valid.replace(""""expiresIn":3600""", """"expiresIn":"3600""""),
                valid.replace(""""id":"test-user"""", """"id":null"""),
                valid.replace(""""expiresIn":3600""", """"expiresIn":null"""),
            )
            invalid.forEach { body ->
                server.enqueue(MockResponse().setResponseCode(status).setBody(body))
                assertThrows(PreparedApiProtocolException::class.java) {
                    runBlocking { submit(repo) }
                }
            }

            server.enqueue(MockResponse().setResponseCode(status).setBody(valid))
            val result = runBlocking { submit(repo) }
            assertEquals("test-user", result.session.userId)
            assertEquals(3600, result.expiresIn)
            repeat(invalid.size + 1) {
                val request = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
                assertEquals("POST", request.method)
                assertEquals(path, request.path)
            }
        }
    }

    @Test fun socialLoginAndSessionRefreshAcceptNullEmailAndSendOnlyTheExpectedToken() {
        MockWebServer().use { server ->
            val repo = AuthRepository(RetrofitClient(server.url("/").toString()).authApiService) { 1_700_000_000_000L }
            val response = result("1800000000", "2030-01-01T00:00:00Z")
                .replace(""""email":"qa@example.test"""", """"email":null""")
            repeat(3) { server.enqueue(MockResponse().setBody(response)) }

            val sessions = runBlocking {
                listOf(repo.loginKakao("test-access-token"), repo.loginGoogle("test.id.token"), repo.refresh("a".repeat(64)))
            }
            sessions.forEach {
                assertNull(it.user.email)
                assertNull(it.session.email)
                assertEquals("test-user", it.session.userId)
                assertEquals("a".repeat(64), it.session.refreshToken)
            }
            val expectedRequests = listOf(
                "/api/auth/kakao" to """{"accessToken":"test-access-token"}""",
                "/api/auth/google" to """{"idToken":"test.id.token"}""",
                "/api/auth/refresh" to """{"refreshToken":"${"a".repeat(64)}"}""",
            )
            expectedRequests.forEach { (path, body) ->
                val request = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
                assertEquals("POST", request.method)
                assertEquals(path, request.path)
                assertEquals(body, request.body.readUtf8())
                assertNull(request.getHeader("Authorization"))
            }

            server.enqueue(MockResponse().setBody(response))
            assertThrows(PreparedApiProtocolException::class.java) {
                runBlocking { repo.login("qa@example.test", "synthetic-password") }
            }
        }
    }

    @Test fun logoutRequiresTheSuccessEnvelopeRegardlessOfTheUnusedResult() {
        MockWebServer().use { server ->
            val repo = AuthRepository(RetrofitClient(server.url("/").toString()).authApiService)
            server.enqueue(MockResponse().setBody("""{"isSuccess":false,"code":"AUTH200","result":null}"""))
            assertThrows(PreparedApiProtocolException::class.java) {
                runBlocking { repo.logout("synthetic-token") }
            }
            server.enqueue(MockResponse().setBody("""{"isSuccess":true,"code":"AUTH200","result":{}}"""))
            runBlocking { repo.logout("synthetic-token") }
        }
    }

    @Test fun profileRejectsNumericIdAndAcceptsStringId() {
        MockWebServer().use { server ->
            val repo = AuthRepository(RetrofitClient(server.url("/").toString()).authApiService)
            val valid = """{"isSuccess":true,"code":"AUTH200","result":{"id":"test-user","email":"qa@example.test","nickname":"QA","createdAt":"2023-01-01T00:00:00Z"}}"""
            server.enqueue(MockResponse().setBody(valid.replace(""""id":"test-user"""", """"id":123""")))
            assertThrows(PreparedApiProtocolException::class.java) {
                runBlocking { repo.me("synthetic-token") }
            }
            server.enqueue(MockResponse().setBody(valid))
            assertEquals("test-user", runBlocking { repo.me("synthetic-token") }.id)
            server.enqueue(MockResponse().setBody(valid.replace(""""email":"qa@example.test"""", """"email":null""")))
            assertNull(runBlocking { repo.me("synthetic-token") }.email)
        }
    }

    @Test fun authenticationDoesNotFollowCrossOriginRedirectOrReplayCancelledUpload() {
        MockWebServer().use { origin ->
            MockWebServer().use { other ->
                origin.enqueue(MockResponse().setResponseCode(307).setHeader("Location", other.url("/elsewhere")))
                val service = RetrofitClient(origin.url("/").toString()).authApiService
                val credentials = LoginRequest("qa@example.test", "synthetic-password")
                val response = runBlocking { service.loginLocal(credentials) }
                assertEquals(307, response.code())
                response.errorBody()?.close()
                assertNull(other.takeRequest(150, TimeUnit.MILLISECONDS))

                origin.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
                val throttled = runBlocking { service.loginLocal(credentials) }
                assertEquals(503, throttled.code())
                throttled.errorBody()?.close()
                assertEquals(2, origin.requestCount)

                origin.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
                assertThrows(TimeoutCancellationException::class.java) {
                    runBlocking { withTimeout(350) { service.loginLocal(credentials) } }
                }
                assertEquals(3, origin.requestCount)
            }
        }
    }

    @Test fun analysisDoesNotForwardMessagesOrReplayCancelledAndInterruptedRequests() {
        MockWebServer().use { origin ->
            MockWebServer().use { other ->
                origin.enqueue(MockResponse().setResponseCode(307).setHeader("Location", other.url("/elsewhere")))
                val service = RetrofitClient(origin.url("/").toString()).textAnalysisApiService
                val message = TextAnalysisRequest(text = "synthetic message")
                val response = runBlocking { service.analyzeText(message) }
                assertEquals(307, response.code())
                response.errorBody()?.close()
                assertEquals(1, origin.requestCount)
                assertNull(other.takeRequest(150, TimeUnit.MILLISECONDS))

                origin.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
                assertThrows(TimeoutCancellationException::class.java) {
                    runBlocking { withTimeout(500) { service.analyzeText(message) } }
                }

                origin.enqueue(MockResponse().setBody("""{"message":"${"x".repeat(8192)}"}""")
                    .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
                assertThrows(java.io.IOException::class.java) {
                    runBlocking { service.analyzeText(message) }
                }
                assertEquals(3, origin.requestCount)
            }
        }
    }

    private fun result(exp: String, refreshExpiry: String, code: String = "AUTH200"): String {
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"exp":$exp}""".toByteArray())
        return """{"isSuccess":true,"code":"$code","result":{"accessToken":"e30.$payload.signature","tokenType":"Bearer","expiresIn":3600,"refreshToken":"${"a".repeat(64)}","refreshExpiresAt":"$refreshExpiry","user":{"id":"test-user","email":"qa@example.test","nickname":"QA","createdAt":"2023-01-01T00:00:00Z"}}}"""
    }
}
