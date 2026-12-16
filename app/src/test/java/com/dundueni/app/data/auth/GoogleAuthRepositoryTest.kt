package com.dundueni.app.data.auth

import com.dundueni.app.data.remote.network.RetrofitClient
import com.dundueni.app.data.repository.AuthRepository
import com.dundueni.app.data.repository.PreparedApiHttpException
import com.dundueni.app.data.repository.PreparedApiProtocolException
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class GoogleAuthRepositoryTest {
    private fun body(email: String = "null"): String {
        val claims = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"exp\":1800000000}".toByteArray())
        return """{"isSuccess":true,"code":"AUTH200","result":{"user":{"id":"social-user","email":$email,"nickname":"Google 사용자","createdAt":"2023-01-01T00:00:00Z"},"accessToken":"e30.$claims.signature","refreshToken":"${"a".repeat(64)}","tokenType":"Bearer","expiresIn":900,"refreshExpiresAt":"2030-01-01T00:00:00Z"}}"""
    }
    private fun repository(server: MockWebServer) = AuthRepository(RetrofitClient(server.url("/").toString()).authApiService) { 1_700_000_000_000L }

    @Test fun exchangesProviderTokenForServiceSessionWithoutRequiringEmail() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(body()))
            val result = repository(server).loginGoogle("provider-token-fixture")
            val request = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals("/api/auth/google", request.path)
            assertEquals("POST", request.method)
            assertNull(request.getHeader("Authorization"))
            assertEquals("provider-token-fixture", JsonParser.parseString(request.body.readUtf8()).asJsonObject["idToken"].asString)
            assertEquals(AuthSessionSource.BACKEND, result.session.source)
            assertEquals("social-user", result.session.userId)
            assertNull(result.session.email)
            assertEquals("a".repeat(64), result.session.refreshToken)
            assertFalse(result.session.toString().contains(result.session.accessToken))
        }
    }
    @Test fun refreshAndMeAcceptSocialAccountsWithoutEmail() = runBlocking {
        MockWebServer().use { server ->
            val repository = repository(server)
            server.enqueue(MockResponse().setBody(body()))
            assertNull(repository.refresh("a".repeat(64)).session.email)
            server.enqueue(MockResponse().setBody("""{"isSuccess":true,"code":"AUTH200","result":{"id":"social-user","email":null,"nickname":"Google 사용자","createdAt":"2023-01-01T00:00:00Z"}}"""))
            assertNull(repository.me("service-access-token").email)
        }
    }
    @Test fun localLoginStillRejectsMissingEmail() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(body()))
            assertThrows(PreparedApiProtocolException::class.java) {
                runBlocking { repository(server).login("local@example.com", "Password123!") }
            }
        }
    }
    @Test fun socialConflictNeverReturnsASession() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(409).setBody("""{"isSuccess":false,"code":"AUTH409","message":"existing email","result":null}"""))
            assertThrows(PreparedApiHttpException::class.java) {
                runBlocking { repository(server).loginGoogle("provider-token-fixture") }
            }
        }
    }
}
