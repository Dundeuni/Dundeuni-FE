package com.dundueni.app.data.auth

import androidx.lifecycle.ViewModelStore
import com.dundueni.app.data.remote.api.AuthApiService
import com.dundueni.app.data.remote.dto.*
import com.dundueni.app.data.remote.network.BearerAuthInterceptor
import com.dundueni.app.data.remote.network.RetrofitClient
import com.dundueni.app.data.repository.AuthRepository
import com.dundueni.app.feature.auth.*
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class HttpAuthGatewayTest {
    private val server = MockWebServer().apply { start() }
    private val now = Instant.parse("2030-01-01T00:00:00Z").toEpochMilli()
    private val sessions = object : AuthSessionStore {
        var value: AuthSession? = null
        override fun read() = value
        override fun save(session: AuthSession) { value = session }
        override fun clear() { value = null }
    }
    private var invalidations = 0
    private val api = RetrofitClient(server.url("/").toString(), sessions) { invalidations++ }.authApiService
    private val repository = AuthRepository(api) { now }
    private val proof = "a".repeat(64)
    private val gateway = HttpAuthGateway(api, { now }, { 1_000L })
    private val email = "user@example.com"
    private val id = "8c1b24c0-3186-4ee5-a679-74acb055b001"
    private val privacyId = "a65d2da5-8ec3-4f89-b066-0f24ce940001"

    @After fun close() = server.shutdown()

    private fun success(result: String, status: Int = 200, code: String = "AUTH200") =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json")
            .setBody("""{"isSuccess":true,"code":"$code","message":"ok","result":$result}""")
    private fun error(status: Int, code: String) = MockResponse().setResponseCode(status)
        .setBody("""{"isSuccess":false,"code":"$code","message":"never reflect password token or code","result":null}""")
    private fun token(expiry: Long = now / 1000 + 3600): String {
        fun encode(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray())
        return "${encode("""{"alg":"HS256"}""")}.${encode("""{"sub":"$id","exp":$expiry}""")}.signature"
    }
    private fun authResult(onboarding: String = ",\"onboardingCompleted\":true", accessToken: String = token(), expiry: String = "2030-01-01T01:00:00Z") =
        """{"user":{"userId":"$id","email":"$email","nickname":"테스트"},"accessToken":"$accessToken","tokenType":"Bearer","accessTokenExpiresAt":"$expiry"$onboarding}"""
    private fun localAuthResult() =
        """{"user":{"id":"$id","email":"$email","nickname":"테스트","createdAt":"2030-01-01T00:00:00Z"},"accessToken":"${token()}","tokenType":"Bearer","expiresIn":3600,"refreshToken":"${"b".repeat(64)}","refreshExpiresAt":"2030-02-01T00:00:00Z"}"""
    private fun grant(emailValue: String = email, deadline: Long = 60_000) = EmailVerificationGrant(emailValue, proof, deadline, EmailVerificationPurpose.SIGNUP)
    private fun submitter(value: EmailVerificationGrant? = grant(), consumed: () -> Unit = {}) =
        HttpSignUpSubmitter(repository, { value }, consumed, { 1_000L })

    @Test fun loginPostsExactFieldsAndReturnsBackendSessionWithOnboarding() = runBlocking {
        server.enqueue(success(authResult()))
        val result = gateway.submit(email, " password preserved ") as LoginOutcome.Success
        assertEquals(AuthSessionSource.BACKEND, result.session.source)
        assertEquals(true, result.session.onboardingCompleted)
        assertEquals(now / 1000 + 3600, result.session.expiresAtEpochSeconds())
        val request = server.takeRequest()
        assertEquals("/api/auth/login", request.path)
        assertEquals("POST", request.method)
        val body = JsonParser.parseString(request.body.readUtf8()).asJsonObject
        assertEquals(setOf("email", "password"), body.keySet())
        assertEquals(" password preserved ", body["password"].asString)
        assertNull(request.getHeader("Authorization"))
        assertNull(request.getHeader("X-Dundeuni-Auth-Required"))
        assertFalse(result.toString().contains(result.session.accessToken))
    }

    @Test fun loginRequiresOnboardingAndRejectsMalformedExpiredOrWrongUserTokens() = runBlocking {
        val invalid = listOf(authResult(onboarding = ""), authResult(accessToken = "not-jwt"),
            authResult(accessToken = token(now / 1000 - 1)), authResult(expiry = "2029-12-31T23:59:59Z"),
            authResult().replace(email, "another@example.com"), authResult().replace("Bearer", "Basic"))
        invalid.forEach {
            server.enqueue(success(it))
            assertEquals(LoginOutcome.Rejected(AuthFailure.CONTRACT), gateway.submit(email, "password"))
        }
    }

    @Test fun loginFalseOnboardingAndEarlierServerExpiryArePreserved() = runBlocking {
        server.enqueue(success(authResult(onboarding = ",\"onboardingCompleted\":false", expiry = "2030-01-01T00:30:00Z")))
        val result = gateway.submit(email, "password") as LoginOutcome.Success
        assertEquals(false, result.session.onboardingCompleted)
        assertEquals(now / 1000 + 1800, result.session.expiresAtEpochSeconds())
    }

    @Test fun login401IsCredentialsFailureAndDoesNotInvalidateExistingSession() = runBlocking {
        sessions.save(AuthSession(token(), AuthSessionSource.BACKEND))
        server.enqueue(error(401, "AUTH401"))
        assertEquals(LoginOutcome.InvalidCredentials, gateway.submit(email, "password"))
        assertNotNull(sessions.read())
        assertEquals(0, invalidations)
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test fun loginRequestAndServerErrorsAreDistinctFromInvalidCredentials() = runBlocking {
        server.enqueue(error(400, "COMMON400"))
        assertEquals(LoginOutcome.Rejected(AuthFailure.INVALID_REQUEST), gateway.submit(email, "password"))
        server.enqueue(error(500, "COMMON500"))
        assertEquals(LoginOutcome.Rejected(AuthFailure.SERVER), gateway.submit(email, "password"))
        assertNull(sessions.read())
        assertEquals(0, invalidations)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun expiredSessionCanBeReplacedByLoginBeforeNavigating() = runBlocking {
        val expiredToken = token(now / 1000)
        sessions.save(AuthSession(expiredToken, AuthSessionSource.BACKEND, onboardingCompleted = true))
        val interceptor = BearerAuthInterceptor(sessions, { invalidations++ }, { now / 1000 })
        val client = OkHttpClient.Builder().addInterceptor(interceptor).build()
        val protectedRequest = Request.Builder().url(server.url("/protected"))
            .header(BearerAuthInterceptor.REQUIRES_AUTH_HEADER, "true")
            .build()

        server.enqueue(error(401, "AUTH401"))
        client.newCall(protectedRequest).execute().use { assertEquals(401, it.code) }
        val expiredRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertNull(expiredRequest.getHeader("Authorization"))
        assertNull(sessions.read())
        assertEquals(1, invalidations)

        Dispatchers.setMain(UnconfinedTestDispatcher())
        val models = ViewModelStore()
        try {
            val viewModel = LoginViewModel(gateway, saveSession = sessions::save)
                .also { models.put("login", it) }
            val newToken = token()
            server.enqueue(success(authResult(onboarding = ",\"onboardingCompleted\":false", accessToken = newToken)))
            viewModel.changeEmail(email)
            viewModel.changePassword("password")
            viewModel.login()
            withTimeout(5_000) { viewModel.uiState.first { it.navigationPending } }
            val loginRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertEquals("/api/auth/login", loginRequest.path)
            assertNull(loginRequest.getHeader("Authorization"))
            assertEquals(newToken, sessions.read()?.accessToken)
            assertEquals(false, sessions.read()?.onboardingCompleted)

            server.enqueue(MockResponse().setResponseCode(200))
            client.newCall(protectedRequest).execute().use { assertEquals(200, it.code) }
            val authenticatedRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertEquals("Bearer $newToken", authenticatedRequest.getHeader("Authorization"))
            assertEquals(1, invalidations)
        } finally {
            models.clear()
            Dispatchers.resetMain()
        }
    }

    @Test fun sendPostsOnlyEmailAndReturnsServerDurations() = runBlocking {
        server.enqueue(success("""{"expiresIn":180,"resendAfter":60}"""))
        val result = gateway.sendCode(email) as SendCodeOutcome.Sent
        assertEquals(180, result.validForSeconds)
        assertEquals(60, result.resendAfterSeconds)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/auth/email/send-code", request.path)
        assertEquals("""{"email":"$email","purpose":"SIGNUP"}""", request.body.readUtf8())
    }

    @Test fun verificationPostsEmailAndCodeAndReturnsGrantWithMonotonicExpiry() = runBlocking {
        server.enqueue(success("""{"emailVerificationToken":"$proof","expiresIn":600}"""))
        val result = (gateway.verifyCode(email, "012345") as VerifyCodeOutcome.VerifiedGrant).grant
        assertEquals(proof, result.token)
        assertEquals(601_000L, result.expiresAtElapsedMillis)
        assertFalse(result.toString().contains(result.token))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/auth/email/verify-code", request.path)
        assertEquals("""{"email":"$email","code":"012345","purpose":"SIGNUP"}""", request.body.readUtf8())
    }

    @Test fun resetUsesItsPurposeAndAcceptsNullResult() = runBlocking {
        val sends = EmailVerificationSends()
        var elapsed = 1_000L
        val signup = HttpAuthGateway(api, { now }, { elapsed }, sends = sends)
        val reset = HttpAuthGateway(api, { now }, { elapsed }, EmailVerificationPurpose.PASSWORD_RESET, sends)
        server.enqueue(success("""{"expiresIn":180,"resendAfter":60}"""))
        assertTrue(signup.sendCode(email) is SendCodeOutcome.Sent)
        server.takeRequest()
        assertEquals(SendCodeOutcome.Failed(AuthFailure.RATE_LIMITED.message, 60), reset.sendCode(email))
        server.enqueue(success("""{"emailVerificationToken":"$proof","expiresIn":600}"""))
        val signupGrant = (signup.verifyCode(email, "012345") as VerifyCodeOutcome.VerifiedGrant).grant
        assertEquals(PasswordResetOutcome.VerificationExpired, reset.resetPassword(signupGrant, "ValidPass123!", "ValidPass123!"))
        assertEquals(2, server.requestCount)
        server.takeRequest()
        elapsed += 60_000L
        server.enqueue(error(503, "AUTH503"))
        assertTrue(reset.sendCode(email) is SendCodeOutcome.Failed)
        assertTrue(signupGrant.isValidFor(email, EmailVerificationPurpose.SIGNUP, 1_000L))
        server.takeRequest()
        server.enqueue(success("""{"expiresIn":180,"resendAfter":60}"""))
        assertTrue(reset.sendCode(email) is SendCodeOutcome.Sent)
        assertFalse(signupGrant.isValidFor(email, EmailVerificationPurpose.SIGNUP, 1_000L))
        assertEquals("""{"email":"$email","purpose":"PASSWORD_RESET"}""", server.takeRequest().body.readUtf8())

        server.enqueue(success("""{"emailVerificationToken":"$proof","expiresIn":600}"""))
        val grant = (reset.verifyCode(email, "012345") as VerifyCodeOutcome.VerifiedGrant).grant
        assertEquals("""{"email":"$email","code":"012345","purpose":"PASSWORD_RESET"}""", server.takeRequest().body.readUtf8())
        assertEquals(SignUpOutcome.Rejected(AuthFailure.VERIFICATION_INVALID),
            submitter(grant).submit(email, "ValidPass123!", "tester"))
        server.enqueue(error(400, "AUTH400"))
        assertEquals(PasswordResetOutcome.Rejected, reset.resetPassword(grant, "ValidPass123!", "ValidPass123!"))
        server.takeRequest()
        server.enqueue(success("null"))
        assertEquals(PasswordResetOutcome.Changed, reset.resetPassword(grant, " ValidPass123! ", " ValidPass123! "))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/auth/password/reset", request.path)
        assertEquals("""{"email":"$email","emailVerificationToken":"$proof","newPassword":" ValidPass123! ","confirmPassword":" ValidPass123! "}""",
            request.body.readUtf8())
        assertNull(request.getHeader("Authorization"))
    }

    @Test fun verificationKeepsAuth400AmbiguousAndMapsFormatAndRateLimitSeparately() = runBlocking {
        server.enqueue(error(400, "AUTH400"))
        assertEquals(VerifyCodeOutcome.Failed(AuthFailure.CODE_INVALID), gateway.verifyCode(email, "123456"))
        server.enqueue(error(400, "COMMON400"))
        assertEquals(VerifyCodeOutcome.Failed(AuthFailure.INVALID_REQUEST), gateway.verifyCode(email, "123456"))
        server.enqueue(error(429, "AUTH429").setHeader("Retry-After", "90"))
        assertEquals(VerifyCodeOutcome.Failed(AuthFailure.RATE_LIMITED, 90), gateway.verifyCode(email, "123456"))
    }

    @Test fun sendRateLimitMailOutageAndServerErrorsUseSafeMessages() = runBlocking {
        server.enqueue(error(429, "AUTH429").setHeader("Retry-After", "60"))
        assertEquals(SendCodeOutcome.Failed(AuthFailure.RATE_LIMITED.message, 60), gateway.sendCode(email))
        server.enqueue(error(503, "AUTH503"))
        assertEquals(SendCodeOutcome.Failed(AuthFailure.MAIL_UNAVAILABLE.message), gateway.sendCode(email))
        server.enqueue(error(500, "COMMON500"))
        assertEquals(SendCodeOutcome.Failed(AuthFailure.SERVER.message), gateway.sendCode(email))
        server.enqueue(error(400, "COMMON400"))
        assertEquals(SendCodeOutcome.Failed(AuthFailure.INVALID_REQUEST.message), gateway.sendCode(email))
    }

    @Test fun retryAfterHttpDateIsSupported() = runBlocking {
        server.enqueue(error(429, "AUTH429").setHeader("Date", "Tue, 1 Jan 2030 00:00:00 GMT")
            .setHeader("Retry-After", "Tue, 1 Jan 2030 00:01:30 GMT"))
        assertEquals(90, (gateway.sendCode(email) as SendCodeOutcome.Failed).retryAfterSeconds)
    }

    @Test fun signupForwardsExactFieldsAndConsumesGrantOnce() = runBlocking {
        var current: EmailVerificationGrant? = grant()
        val submitter = HttpSignUpSubmitter(repository, { current }, { current = null }, { 1_000L })
        server.enqueue(success(localAuthResult(), 201, "AUTH201"))
        val result = submitter.submit(email, "abcdefghij", "테스트") as SignUpOutcome.Authenticated
        assertEquals(false, result.session.onboardingCompleted)
        assertEquals(id, result.session.userId)
        assertEquals("b".repeat(64), result.session.refreshToken)
        assertNull(current)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/auth/signup", request.path)
        val body = JsonParser.parseString(request.body.readUtf8()).asJsonObject
        assertEquals(setOf("email", "password", "nickname", "emailVerificationToken"), body.keySet())
        assertEquals(proof, body["emailVerificationToken"].asString)
        assertEquals("abcdefghij", body["password"].asString)
        assertEquals("테스트", body["nickname"].asString)
        assertEquals(email, body["email"].asString)
        assertEquals(SignUpOutcome.Rejected(AuthFailure.VERIFICATION_INVALID), submitter.submit(email, "abcdefghij", "테스트"))
        assertEquals(1, server.requestCount)
    }

    @Test fun missingExpiredOrDifferentEmailGrantBlocksHttp() = runBlocking {
        val cases = listOf(
            null to AuthFailure.VERIFICATION_INVALID,
            grant(deadline = 1_000) to AuthFailure.VERIFICATION_EXPIRED,
            grant(emailValue = "other@example.com") to AuthFailure.VERIFICATION_INVALID,
        )
        cases.forEach { (authorization, reason) ->
            assertEquals(SignUpOutcome.Rejected(reason), submitter(authorization).submit(email, "abcdefghij", "tester"))
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun signupMapsContractErrorsAndInvalidatesRejectedGrant() = runBlocking {
        val cases = listOf(
            Triple(409, "AUTH409", AuthFailure.EMAIL_TAKEN),
            Triple(400, "AUTH400", AuthFailure.VERIFICATION_INVALID),
            Triple(400, "COMMON400", AuthFailure.INVALID_REQUEST),
            Triple(429, "AUTH429", AuthFailure.RATE_LIMITED),
        )
        cases.forEach { (status, code, expected) ->
            var consumed = false
            server.enqueue(error(status, code))
            assertEquals(SignUpOutcome.Rejected(expected), submitter(consumed = { consumed = true }).submit(email, "abcdefghij", "tester"))
            assertEquals(code == "AUTH400" || code == "AUTH409", consumed)
        }
    }

    @Test fun interruptedSignupResponseInvalidatesGrantWithoutReplayingTheRequest() = runBlocking {
        server.enqueue(success(localAuthResult(), 201, "AUTH201").setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        var current: EmailVerificationGrant? = grant()
        val submitter = HttpSignUpSubmitter(repository, { current }, { current = null }, { 1_000L })
        assertEquals(SignUpOutcome.Unconfirmed, submitter.submit(email, "abcdefghij", "tester"))
        assertNull(current)
        assertEquals(1, server.requestCount)
    }

    @Test fun termsCarryServerIdsVersionsTitlesAndContentAndEmptyListIsValidTransport() = runBlocking {
        server.enqueue(success("""{"terms":[{"termsId":"$id","type":"SERVICE","version":"3.2","title":"약관","required":true,"content":"서버 약관 본문"}]}"""))
        val terms = (gateway.loadTerms() as TermsOutcome.Loaded).terms
        assertEquals("3.2", terms.single().version)
        assertEquals("서버 약관 본문", terms.single().content)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/terms", request.path)
        assertEquals(0, request.bodySize)
        server.enqueue(success("""{"terms":[]}"""))
        assertTrue((gateway.loadTerms() as TermsOutcome.Loaded).terms.isEmpty())
    }

    @Test fun nullEmptyMalformedOrContradictorySuccessEnvelopeNeverAuthenticates() = runBlocking {
        listOf("{}", "null", "not-json", """{"isSuccess":false,"code":"AUTH200","result":${authResult()}}""",
            """{"isSuccess":true,"code":"AUTH200","result":null}""",
            """{"isSuccess":true,"code":"WRONG","result":${authResult()}}""").forEach {
            server.enqueue(MockResponse().setResponseCode(200).setBody(it))
            assertFalse(gateway.submit(email, "password") is LoginOutcome.Success)
        }
        server.enqueue(success(authResult(), 201))
        assertFalse(gateway.submit(email, "password") is LoginOutcome.Success)
    }

    @Test fun malformedDurationsAndTokensDoNotAdvanceVerification() = runBlocking {
        server.enqueue(success("""{"expiresIn":0,"resendAfter":60}"""))
        assertTrue(gateway.sendCode(email) is SendCodeOutcome.Failed)
        server.enqueue(success("""{"expiresIn":"300","resendAfter":60}"""))
        assertTrue(gateway.sendCode(email) is SendCodeOutcome.Failed)
        for (body in listOf(
            """{"emailVerificationToken":"$proof","expiresIn":0}""",
            """{"emailVerificationToken":"token","expiresIn":600}""",
            """{"emailVerificationToken":${"1".repeat(64)},"expiresIn":600}""",
        )) {
            server.enqueue(success(body))
            assertEquals(VerifyCodeOutcome.Failed(AuthFailure.CONTRACT), gateway.verifyCode(email, "123456"))
        }
    }

    @Test fun disconnectedTransportMapsNetworkFailureWithoutAutomaticRetry() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        assertEquals(LoginOutcome.ConnectionError, gateway.submit(email, "password"))
        assertEquals(1, server.requestCount)
    }

    @Test fun timeoutMapsNetworkFailure() = runBlocking {
        val slowApi = Retrofit.Builder().baseUrl(server.url("/"))
            .client(OkHttpClient.Builder().readTimeout(100, TimeUnit.MILLISECONDS).retryOnConnectionFailure(false).build())
            .addConverterFactory(GsonConverterFactory.create()).build().create(AuthApiService::class.java)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        assertEquals(LoginOutcome.ConnectionError, HttpAuthGateway(slowApi).submit(email, "password"))
    }

    @Test fun redirectIsNotFollowedWithCredentials() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", server.url("/unexpected")))
        assertEquals(LoginOutcome.Rejected(AuthFailure.CONTRACT), gateway.submit(email, "password"))
        assertEquals(1, server.requestCount)
    }

    @Test fun cancellationPropagatesInsteadOfBecomingFailure() = runBlocking {
        val cancelledApi = object : AuthApiService by api {
            override suspend fun login(request: LoginRequest): retrofit2.Response<AuthEnvelope<AuthTokenResult>> = throw CancellationException()
        }
        try { HttpAuthGateway(cancelledApi).submit(email, "password"); fail("Cancellation swallowed") }
        catch (_: CancellationException) { }
    }

    @Test fun configurationRequiresExplicitHttpModeAndHttpsOrigin() {
        assertTrue(AuthDependencies.isHttpConfiguration("HTTP", "https://example.com/"))
        assertFalse(AuthDependencies.isHttpConfiguration("UNCONNECTED", "https://example.com/"))
        assertFalse(AuthDependencies.isHttpConfiguration("MOCK", "https://example.com/"))
        assertFalse(AuthDependencies.isHttpConfiguration("HTTP", "http://example.com/"))
        assertFalse(AuthDependencies.isHttpConfiguration("HTTP", "https://example.com/api/"))
        assertFalse(AuthDependencies.isHttpConfiguration("HTTP", "https://user:pass@example.com/"))
    }
}
