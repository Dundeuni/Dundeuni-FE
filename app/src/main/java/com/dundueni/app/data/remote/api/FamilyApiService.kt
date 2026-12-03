package com.dundueni.app.data.remote.api

import com.dundueni.app.data.remote.dto.FamilyDto
import com.dundueni.app.data.remote.dto.FamilyInvitationRequest
import com.dundueni.app.data.remote.dto.FamilyMemberDto
import com.dundueni.app.data.remote.dto.FamilyNotificationSettingsDto
import com.dundueni.app.data.remote.dto.FamilySafeCodeDto
import com.dundueni.app.data.remote.dto.FamilySharingSettingsDto
import com.dundueni.app.data.remote.dto.FamilySyncSettingsDto
import com.dundueni.app.data.remote.dto.IssuedFamilyInvitationDto
import com.dundueni.app.data.remote.dto.JoinedFamilyDto
import com.dundueni.app.data.remote.dto.PreparedApiEnvelope
import com.dundueni.app.data.remote.dto.UpdateFamilySharingRequest
import com.dundueni.app.data.remote.dto.VerifiedFamilyInvitationDto
import com.dundueni.app.data.remote.network.BearerAuthInterceptor
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Headers
import retrofit2.http.PATCH
import retrofit2.http.POST

private const val FAMILY_AUTH = "${BearerAuthInterceptor.REQUIRES_AUTH_HEADER}: true"

internal interface FamilyApiService {
    @Headers(FAMILY_AUTH)
    @GET("api/family")
    suspend fun getFamily(): Response<PreparedApiEnvelope<FamilyDto>>

    @Headers(FAMILY_AUTH)
    @GET("api/family/dashboard")
    suspend fun getDashboard(): Response<PreparedApiEnvelope<FamilyDto>>

    @Headers(FAMILY_AUTH)
    @GET("api/family/members")
    suspend fun getMembers(): Response<PreparedApiEnvelope<List<FamilyMemberDto>>>

    @Headers(FAMILY_AUTH)
    @POST("api/family/invitations")
    suspend fun issueInvitation(): Response<PreparedApiEnvelope<IssuedFamilyInvitationDto>>

    @Headers(FAMILY_AUTH)
    @POST("api/family/invitations/verify")
    suspend fun verifyInvitation(
        @Body request: FamilyInvitationRequest,
    ): Response<PreparedApiEnvelope<VerifiedFamilyInvitationDto>>

    @Headers(FAMILY_AUTH)
    @POST("api/family/invitations/accept")
    suspend fun acceptInvitation(
        @Body request: FamilyInvitationRequest,
    ): Response<PreparedApiEnvelope<JoinedFamilyDto>>

    @Headers(FAMILY_AUTH)
    @GET("api/family/sharing-settings")
    suspend fun getSharingSettings(): Response<PreparedApiEnvelope<FamilySharingSettingsDto>>

    @Headers(FAMILY_AUTH)
    @PATCH("api/family/sharing-settings")
    suspend fun updateSharingSettings(
        @Body request: UpdateFamilySharingRequest,
    ): Response<PreparedApiEnvelope<FamilySharingSettingsDto>>

    @Headers(FAMILY_AUTH)
    @GET("api/family/sync-settings")
    suspend fun getSyncSettings(): Response<PreparedApiEnvelope<FamilySyncSettingsDto>>

    @Headers(FAMILY_AUTH)
    @PATCH("api/family/sync-settings")
    suspend fun updateSyncSettings(
        @Body request: FamilySyncSettingsDto,
    ): Response<PreparedApiEnvelope<FamilySyncSettingsDto>>

    @Headers(FAMILY_AUTH)
    @GET("api/family/notification-settings")
    suspend fun getNotificationSettings(): Response<PreparedApiEnvelope<FamilyNotificationSettingsDto>>

    @Headers(FAMILY_AUTH)
    @PATCH("api/family/notification-settings")
    suspend fun updateNotificationSettings(
        @Body request: FamilyNotificationSettingsDto,
    ): Response<PreparedApiEnvelope<FamilyNotificationSettingsDto>>

    @Headers(FAMILY_AUTH)
    @GET("api/family/safe-code")
    suspend fun getSafeCode(): Response<PreparedApiEnvelope<FamilySafeCodeDto>>
}
