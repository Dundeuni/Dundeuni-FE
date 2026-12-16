package com.dundueni.app.data.auth

import android.os.SystemClock
import androidx.lifecycle.ViewModelStore
import com.dundueni.app.data.remote.network.RetrofitClient
import com.dundueni.app.data.repository.AuthRepository
import com.dundueni.app.feature.auth.*
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.Base64

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class AuthHttpFlowTest {
    @Test fun localConsentVerificationSignupAndSessionPersistenceWorkTogether() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val models = ViewModelStore()
        val server = MockWebServer().apply { start() }
        var flowId: String? = null
        try {
            val userId = "8c1b24c0-3186-4ee5-a679-74acb055b001"
            val epoch = Instant.parse("2030-01-01T00:00:00Z").toEpochMilli()
            fun enqueue(result: String, status: Int = 200) {
                server.enqueue(MockResponse().setResponseCode(status).setBody(
                    """{"isSuccess":true,"code":"AUTH$status","message":"ok","result":$result}"""))
            }
            val api = RetrofitClient(server.url("/").toString()).authApiService
            val repository = AuthRepository(api) { epoch }
            val gateway = HttpAuthGateway(api, { epoch }, SystemClock::elapsedRealtime)
            val consent = TermsUiState(service = true, privacy = true)
            assertNull(SignUpFlowMemory.create(consent))
            val flow = requireNotNull(SignUpFlowMemory.create(consent.copy(age = true))).also { flowId = it }
            assertNull(SignUpFlowMemory.authorization(flow))

            val verification = EmailVerificationViewModel(gateway, purpose = EmailVerificationPurpose.SIGNUP).also { models.put("email", it) }
            enqueue("""{"expiresIn":180,"resendAfter":60}""")
            verification.changeEmail("  USER@EXAMPLE.COM "); verification.sendCode()
            withTimeout(5_000) { verification.uiState.first { it.hasSentCode } }
            assertFalse(verification.uiState.value.navigationPending)
            val proof = "a".repeat(64)
            enqueue("""{"emailVerificationToken":"$proof","expiresIn":600}""")
            verification.changeCode("123456"); verification.checkCode {}
            withTimeout(5_000) { verification.uiState.first { it.navigationPending } }
            assertTrue(SignUpFlowMemory.verify(flow, verification.uiState.value.email, requireNotNull(verification.grant)))
            verification.consumeNavigation()

            fun encode(text: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray())
            val token = "${encode("{}")}.${encode("""{"exp":1893459600,"sub":"$userId"}""")}.signature"
            val refresh = "b".repeat(64)
            enqueue("""{"user":{"id":"$userId","email":"user@example.com","nickname":"테스트","createdAt":"2030-01-01T00:00:00Z"},"accessToken":"$token","tokenType":"Bearer","expiresIn":3600,"refreshToken":"$refresh","refreshExpiresAt":"2030-02-01T00:00:00Z"}""", 201)
            val store = object : AuthSessionStore {
                var session: AuthSession? = null
                override fun read() = session
                override fun save(session: AuthSession) { this.session = session }
                override fun clear() { session = null }
            }
            val submitter = HttpSignUpSubmitter(repository, { SignUpFlowMemory.authorization(flow) }, { SignUpFlowMemory.clearVerification(flow) })
            val signup = SignUpCredentialsViewModel("user@example.com", submitter, AuthInputPolicy.LOCAL, store::save)
                .also { models.put("signup", it) }
            signup.changePassword("ValidPass123!"); signup.changeConfirmation("ValidPass123!"); signup.changeNickname("테스트")
            signup.submit()
            withTimeout(5_000) { signup.uiState.first { it.completed } }
            assertEquals(token, store.read()?.accessToken)
            assertEquals(false, store.read()?.onboardingCompleted)
            assertNull(SignUpFlowMemory.authorization(flow))
            assertEquals("", signup.uiState.value.password)
            assertEquals(refresh, store.read()?.refreshToken)
            assertEquals(userId, store.read()?.userId)
            val requests = List(3) { server.takeRequest() }
            assertEquals(listOf("/api/auth/email/send-code", "/api/auth/email/verify-code", "/api/auth/signup"), requests.map { it.path })
            requests.forEach { assertNull(it.getHeader("Authorization")) }
            val verifyBody = JsonParser.parseString(requests[1].body.readUtf8()).asJsonObject
            assertEquals("user@example.com", verifyBody["email"].asString)
            val signupBody = JsonParser.parseString(requests.last().body.readUtf8()).asJsonObject
            assertEquals(proof, signupBody["emailVerificationToken"].asString)
            assertFalse(signupBody.has("agreements"))
        } finally {
            SignUpFlowMemory.remove(flowId)
            models.clear()
            server.shutdown()
            Dispatchers.resetMain()
        }
    }
}
