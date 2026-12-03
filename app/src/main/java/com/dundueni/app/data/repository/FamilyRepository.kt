package com.dundueni.app.data.repository

import com.dundueni.app.data.remote.api.FamilyApiService
import com.dundueni.app.data.remote.dto.FamilyInvitationRequest
import com.dundueni.app.data.remote.dto.FamilyNotificationSettingsDto
import com.dundueni.app.data.remote.dto.FamilySyncMode
import com.dundueni.app.data.remote.dto.FamilySyncSettingsDto
import com.dundueni.app.data.remote.dto.UpdateFamilySharingRequest

internal class FamilyRepository(private val api: FamilyApiService) {
    suspend fun getFamily() = api.getFamily().requireSuccess(200, "FAMILY200").result

    suspend fun getDashboard() = api.getDashboard().requireResult(200, "FAMILY200")

    suspend fun getMembers() = api.getMembers().requireResult(200, "FAMILY200")

    suspend fun issueInvitation() = api.issueInvitation().requireResult(201, "FAMILY201")

    suspend fun verifyInvitation(code: String) =
        api.verifyInvitation(FamilyInvitationRequest(code)).requireResult(200, "FAMILY200")

    suspend fun acceptInvitation(code: String) =
        api.acceptInvitation(FamilyInvitationRequest(code)).requireResult(201, "FAMILY201")

    suspend fun getSharingSettings() = api.getSharingSettings().requireResult(200, "FAMILY200")

    suspend fun updateSharingSettings(enabled: Boolean, consentVersion: String? = null) =
        api.updateSharingSettings(UpdateFamilySharingRequest(enabled, consentVersion))
            .requireResult(200, "FAMILY200")

    suspend fun getSyncSettings() = api.getSyncSettings().requireResult(200, "FAMILY200")

    suspend fun updateSyncSettings(mode: FamilySyncMode) =
        api.updateSyncSettings(FamilySyncSettingsDto(mode)).requireResult(200, "FAMILY200")

    suspend fun getNotificationSettings() = api.getNotificationSettings().requireResult(200, "FAMILY200")

    suspend fun updateNotificationSettings(settings: FamilyNotificationSettingsDto) =
        api.updateNotificationSettings(settings).requireResult(200, "FAMILY200")

    suspend fun getSafeCode() = api.getSafeCode().requireResult(200, "FAMILY200")
}
