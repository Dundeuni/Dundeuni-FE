package com.dundueni.app.data.repository

import com.dundueni.app.data.remote.api.FamilyApiService
import com.dundueni.app.data.remote.dto.FamilyRole
import com.dundueni.app.data.remote.dto.FamilySharingSettingsDto
import com.dundueni.app.data.remote.dto.FamilySharingType
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class FamilySharingContractTest {
    @Test
    fun sharingSettingsReadBothFlagsAndPatchOnlyTheChangedType() = runBlocking {
        MockWebServer().use { server ->
            val repository = repository(server)
            val version = "family-v2"
            val timestamp = "2026-12-16T00:00:00.000Z"
            val settings = FamilySharingSettingsDto(false, true, null, timestamp, version)
            val result = """
                {"textSharingEnabled":false,"imageSharingEnabled":true,"textSharingConsentedAt":null,
                 "imageSharingConsentedAt":"$timestamp","requiredConsentVersion":"$version"}
            """.trimIndent()
            server.enqueue(response(result))

            assertEquals(settings, repository.getSharingSettings())
            val get = server.takeRequest()
            assertEquals("GET", get.method)
            assertEquals("/api/family/sharing-settings", get.path)

            for ((type, field) in listOf(
                FamilySharingType.TEXT to "textSharingEnabled",
                FamilySharingType.IMAGE to "imageSharingEnabled",
            )) {
                for (enabled in listOf(true, false)) {
                    server.enqueue(response(result))
                    val consentVersion = version.takeIf { enabled }
                    assertEquals(settings, repository.updateSharingSettings(type, enabled, consentVersion))

                    val expected = if (enabled) """{"$field":true,"consentVersion":"$version"}"""
                    else """{"$field":false}"""
                    val patch = server.takeRequest()
                    assertEquals("PATCH", patch.method)
                    assertEquals("/api/family/sharing-settings", patch.path)
                    assertEquals(JsonParser.parseString(expected), JsonParser.parseString(patch.body.readUtf8()))
                }
            }
        }
    }

    @Test
    fun invitationAcceptanceReadsBothFlagsAsOff() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(response(
                """{"familyId":"family","role":"MEMBER","textSharingEnabled":false,"imageSharingEnabled":false}""",
                status = 201,
            ))

            val joined = repository(server).acceptInvitation("DN-1234-FAM")

            assertEquals("family", joined.familyId)
            assertEquals(FamilyRole.MEMBER, joined.role)
            assertEquals(false, joined.textSharingEnabled)
            assertEquals(false, joined.imageSharingEnabled)
            val post = server.takeRequest()
            assertEquals("POST", post.method)
            assertEquals("/api/family/invitations/accept", post.path)
        }
    }

    @Test
    fun membershipMutationsUsePrismaCreationResultAndExplicitDeleteFlags() = runBlocking {
        MockWebServer().use { server ->
            val repository = repository(server)
            server.enqueue(response("""{"id":"group-id","name":"우리 가족","ownerId":"owner-id","syncMode":"IMMEDIATE"}""", 201))

            assertEquals("group-id", repository.createFamily("우리 가족"))
            val create = server.takeRequest()
            assertEquals("POST", create.method)
            assertEquals("/api/family", create.path)
            assertEquals(JsonParser.parseString("""{"name":"우리 가족"}"""), JsonParser.parseString(create.body.readUtf8()))

            server.enqueue(response("""{"disconnected":false}"""))
            server.enqueue(response("""{"disconnected":true}"""))
            server.enqueue(response("""{"left":false}"""))
            server.enqueue(response("""{"left":true}"""))
            assertFalse(repository.disconnectMember("member-id"))
            assertTrue(repository.disconnectMember("member-id"))
            assertFalse(repository.leaveFamily())
            assertTrue(repository.leaveFamily())

            for (path in listOf(
                "/api/family/members/member-id", "/api/family/members/member-id",
                "/api/family/membership", "/api/family/membership",
            )) {
                val delete = server.takeRequest()
                assertEquals("DELETE", delete.method)
                assertEquals(path, delete.path)
                assertEquals(0L, delete.bodySize)
            }
            server.enqueue(MockResponse().setResponseCode(403))
            val failure = runCatching { repository.leaveFamily() }.exceptionOrNull()
            assertEquals(403, (failure as PreparedApiHttpException).httpStatus)
        }
    }

    @Test
    fun memberNamesPreserveIdentityAndTreatInvalidValuesAsMissing() = runBlocking {
        MockWebServer().use { server ->
            val members = """[
                {"memberId":"member-id","name":"김민수","role":"MEMBER"},
                {"memberId":"unknown-name","name":{"unexpected":"value"},"role":"MEMBER"},
                {"memberId":"missing-name","role":"MEMBER"}
            ]"""
            server.enqueue(response("""{"members":$members}"""))
            server.enqueue(response(members))

            val repository = repository(server)
            val fromDashboard = requireNotNull(repository.getDashboard().members)
            assertEquals(repository.getMembers(), fromDashboard)
            assertEquals("member-id", fromDashboard.first().memberId)
            assertEquals("김민수", fromDashboard.first().name)
            assertNull(fromDashboard[1].name)
            assertNull(fromDashboard[2].name)
        }
    }

    private fun repository(server: MockWebServer) = FamilyRepository(
        Retrofit.Builder().baseUrl(server.url("/")).addConverterFactory(GsonConverterFactory.create())
            .build().create(FamilyApiService::class.java),
    )

    private fun response(result: String, status: Int = 200) = MockResponse()
        .setResponseCode(status)
        .setHeader("Content-Type", "application/json")
        .setBody("""{"isSuccess":true,"code":"FAMILY$status","result":$result}""")
}
