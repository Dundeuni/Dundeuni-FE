package com.dundueni.app.data.repository

import com.dundueni.app.data.remote.api.FamilyApiService
import com.dundueni.app.data.remote.dto.CreateFamilyRequest
import com.dundueni.app.data.remote.dto.FamilyInvitationRequest
import com.dundueni.app.data.remote.dto.FamilyNotificationSettingsDto
import com.dundueni.app.data.remote.dto.FamilySharingSettingsDto
import com.dundueni.app.data.remote.dto.FamilySharingType
import com.dundueni.app.data.remote.dto.FamilySyncMode
import com.dundueni.app.data.remote.dto.FamilySyncSettingsDto
import com.dundueni.app.data.remote.dto.UpdateFamilySharingRequest

internal class FamilyRepository(private val api: FamilyApiService) {
    suspend fun getFamily() = api.getFamily().requireSuccess(200, "FAMILY200").result

    suspend fun createFamily(name: String): String =
        api.createFamily(CreateFamilyRequest(name)).requireResult(201, "FAMILY201").id
            ?.takeIf { it.isNotBlank() } ?: throw PreparedApiProtocolException("Missing created family ID")

    suspend fun disconnectMember(memberId: String): Boolean =
        api.disconnectMember(memberId).requireResult(200, "FAMILY200").disconnected == true

    suspend fun leaveFamily(): Boolean =
        api.leaveFamily().requireResult(200, "FAMILY200").left == true

    suspend fun getDashboard() = api.getDashboard().requireResult(200, "FAMILY200")

    suspend fun getMembers() = api.getMembers().requireResult(200, "FAMILY200")

    suspend fun issueInvitation() = api.issueInvitation().requireResult(201, "FAMILY201")

    suspend fun verifyInvitation(code: String) =
        api.verifyInvitation(FamilyInvitationRequest(code)).requireResult(200, "FAMILY200")

    suspend fun acceptInvitation(code: String) =
        api.acceptInvitation(FamilyInvitationRequest(code)).requireResult(201, "FAMILY201")

    suspend fun getSharingSettings() =
        api.getSharingSettings().requireResult(200, "FAMILY200").requireSharingFlags()

    suspend fun updateSharingSettings(
        type: FamilySharingType,
        enabled: Boolean,
        consentVersion: String? = null,
    ): FamilySharingSettingsDto {
        require(!enabled || !consentVersion.isNullOrBlank())
        val version = consentVersion.takeIf { enabled }
        val request = when (type) {
            FamilySharingType.TEXT -> UpdateFamilySharingRequest(textSharingEnabled = enabled, consentVersion = version)
            FamilySharingType.IMAGE -> UpdateFamilySharingRequest(imageSharingEnabled = enabled, consentVersion = version)
        }
        return api.updateSharingSettings(request).requireResult(200, "FAMILY200").requireSharingFlags()
    }

    suspend fun getSyncSettings() = api.getSyncSettings().requireResult(200, "FAMILY200")

    suspend fun updateSyncSettings(mode: FamilySyncMode) =
        api.updateSyncSettings(FamilySyncSettingsDto(mode)).requireResult(200, "FAMILY200")

    suspend fun getNotificationSettings() = api.getNotificationSettings().requireResult(200, "FAMILY200")

    suspend fun updateNotificationSettings(settings: FamilyNotificationSettingsDto) =
        api.updateNotificationSettings(settings).requireResult(200, "FAMILY200")

    suspend fun getSafeCode() = api.getSafeCode().requireResult(200, "FAMILY200")
}

private fun FamilySharingSettingsDto.requireSharingFlags(): FamilySharingSettingsDto {
    checked(textSharingEnabled != null && imageSharingEnabled != null, "Incomplete family sharing settings")
    return this
}
