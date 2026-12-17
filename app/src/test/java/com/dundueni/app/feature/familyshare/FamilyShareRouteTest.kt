package com.dundueni.app.feature.familyshare

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.dundueni.app.data.remote.api.FamilyApiService
import com.dundueni.app.data.remote.dto.FamilyRole
import com.dundueni.app.data.repository.FamilyRepository
import com.dundueni.app.data.repository.PreparedApiHttpException
import com.dundueni.app.ui.theme.DundueniFETheme
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FamilyShareRouteTest {
    @get:Rule val compose = createComposeRule()

    @Test fun groupRefreshKeepsUsableDataAndRejectsMismatchedMembership() {
        MockWebServer().use { server ->
            val phase = AtomicInteger(0)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val current = phase.get()
                    val role = if (current == 3) "MEMBER" else "ADMIN"
                    val group = """{"familyId":"qa-group","familyName":"테스트 가족","role":"$role","maxMembers":4,"remainingSlots":2}"""
                    return when (request.path) {
                        "/api/family" -> if (current <= 1) MockResponse().setResponseCode(503) else ok(group)
                        "/api/family/dashboard" -> ok(if (current == 4) group.replace("qa-group", "qa-other") else group)
                        "/api/family/members" -> MockResponse().setResponseCode(503)
                        "/api/family/sharing-settings" -> ok("""{"textSharingEnabled":false,"imageSharingEnabled":false}""")
                        "/api/family/sync-settings" -> ok("""{"syncMode":"DAILY"}""")
                        "/api/family/notification-settings" -> MockResponse().setResponseCode(503)
                        "/api/family/safe-code" -> ok("""{"configured":false}""")
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            screen(server)
            waitForText("다시 시도")
            compose.onNodeWithText("가족 연결하기").assertDoesNotExist()
            phase.set(2)
            compose.onNodeWithText("다시 시도").performClick()
            waitForText("구성원 초대")
            waitForText("가족 정보 다시 불러오기")
            compose.onNodeWithText("구성원 정보를 불러오지 못했어요.").assertExists()
            compose.onNodeWithText("암구호 보기").performScrollTo().performClick()
            waitForText("가족 암구호")
            compose.onNodeWithContentDescription("뒤로 가기").performClick()
            waitForText("테스트 가족")
            phase.set(1)
            compose.onNodeWithContentDescription("가족 정보 새로고침").performClick()
            waitForText("다시 시도")
            compose.onNodeWithText("테스트 가족").assertExists()
            phase.set(3)
            compose.onNodeWithText("다시 시도").performClick()
            waitForText("구성원")
            waitForText("가족 정보 다시 불러오기")
            compose.onNodeWithText("구성원 초대").assertDoesNotExist()
            phase.set(4)
            compose.onNodeWithContentDescription("가족 정보 새로고침").performClick()
            waitForText("다시 시도")
            compose.onNodeWithText("테스트 가족").assertDoesNotExist()
        }
    }

    @Test fun inviteConflictRequiresVerificationAgainAndUnknownLimitRequiresExplicitRetry() {
        MockWebServer().use { server ->
            server.enqueue(ok("null"))
            server.enqueue(ok("""{"familyName":"가입 대상","remainingSlots":1,"memberCount":1,"maxMembers":2,"expiresAt":"2099-01-01T00:00:00Z"}"""))
            server.enqueue(MockResponse().setResponseCode(409))
            server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "invalid"))
            server.enqueue(MockResponse().setResponseCode(503))
            screen(server)
            waitForText("가족 연결하기")
            compose.onNodeWithText("초대 코드", substring = false).performScrollTo().performTextInput("DN-1234-FAM")
            clickInvitationAction("초대 코드 확인")
            waitForText("가족 그룹 참여하기")
            clickInvitationAction("가족 그룹 참여하기")
            waitForText("초대 코드 확인")
            compose.onNodeWithText("가입 대상").assertDoesNotExist()
            clickInvitationAction("초대 코드 확인")
            compose.waitUntil(5_000) { server.requestCount == 4 }
            waitForText("재시도 준비")
            compose.onNodeWithText("초대 코드 확인").assertIsNotEnabled()
            clickInvitationAction("재시도 준비")
            clickInvitationAction("초대 코드 확인")
            compose.waitUntil(5_000) { server.requestCount == 5 }
            compose.onNodeWithText("가족 그룹 참여하기").assertDoesNotExist()
        }
    }

    @Test fun invitationHttpErrorsAndRetryDeadlineUseTheContract() = runBlocking {
        MockWebServer().use { server ->
            val api = repository(server)
            for (status in listOf(400, 403, 409, 429, 503)) {
                server.enqueue(MockResponse().setResponseCode(status))
                val failure = runCatching { api.acceptInvitation("DN-1234-FAM") }.exceptionOrNull()
                assertEquals(status, (failure as PreparedApiHttpException).httpStatus)
                assertNull(failure.retryAfterSeconds)
            }
            server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "12"))
            val failure = runCatching { api.verifyInvitation("DN-1234-FAM") }.exceptionOrNull()
            val seconds = (failure as PreparedApiHttpException).retryAfterSeconds
            assertEquals(12L, seconds)
            val deadline = inviteRetryDeadline(seconds, 100L)
            assertTrue(inviteRetryBlocked(deadline, 12_099L))
            assertFalse(inviteRetryBlocked(deadline, 12_100L))
            assertTrue(inviteRetryBlocked(inviteRetryDeadline(null, 100L), 99_000L))
        }
    }

    @Test fun creationConfirmsServerMembershipAndUsesExactRolesForMemberActions() = runBlocking {
        MockWebServer().use { server ->
            val group = """{"familyId":"created-group","role":"ADMIN","maxMembers":4,"memberCount":2,"remainingSlots":2}"""
            val members = """[
                {"memberId":"qa-viewer","name":"관리자 이름","role":"ADMIN"},
                {"memberId":"target-id","name":"구성원 이름","role":"MEMBER"}
            ]"""
            val created = ok("""{"id":"created-group","name":"우리 가족","ownerId":"qa-viewer"}""")
                .setResponseCode(201)
                .setBody("""{"isSuccess":true,"code":"FAMILY201","result":{"id":"created-group","name":"우리 가족","ownerId":"qa-viewer"}}""")
            server.enqueue(created)
            server.enqueue(ok(group))
            server.enqueue(ok(group.replace("}", ""","members":$members}""")))
            server.enqueue(ok(members))
            server.enqueue(ok(group))

            val repository = repository(server)
            val loaded = repository.createAndLoadGroup("우리 가족")
            val (admin, member) = requireNotNull(loaded.members)
            assertTrue(loaded.isAdmin)
            assertFalse(loaded.canLeave)
            assertTrue(loaded.canDisconnect(member, "qa-viewer"))
            assertFalse(loaded.canDisconnect(admin, "qa-viewer"))
            assertFalse(loaded.canDisconnect(member, "target-id"))
            assertFalse(loaded.canDisconnect(member.copy(memberId = null), "qa-viewer"))
            val joined = loaded.copy(summary = loaded.summary.copy(role = FamilyRole.MEMBER))
            assertTrue(joined.canLeave)
            assertFalse(joined.canDisconnect(member, "qa-viewer"))
            assertEquals(2, loaded.remainingSlots)

            assertEquals("POST", server.takeRequest().method)
            for (path in listOf("/api/family", "/api/family/dashboard", "/api/family/members", "/api/family")) {
                val request = server.takeRequest()
                assertEquals("GET", request.method)
                assertEquals(path, request.path)
            }

            server.enqueue(created)
            server.enqueue(ok("""{"familyId":"created-group","role":"MEMBER"}"""))
            assertTrue(runCatching { repository.createAndLoadGroup("우리 가족") }.isFailure)
            assertEquals(7, server.requestCount)
        }
    }

    private fun screen(server: MockWebServer) {
        val repository = repository(server)
        compose.setContent {
            DundueniFETheme { FamilyShareRoute(repository, "qa-viewer", {}, {}) }
        }
    }

    private fun waitForText(text: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun clickInvitationAction(label: String) {
        compose.onNodeWithText(label).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun repository(server: MockWebServer): FamilyRepository = FamilyRepository(
        Retrofit.Builder().baseUrl(server.url("/")).addConverterFactory(GsonConverterFactory.create())
            .build().create(FamilyApiService::class.java),
    )

    private fun ok(result: String) = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody("""{"isSuccess":true,"code":"FAMILY200","result":$result}""")
}
