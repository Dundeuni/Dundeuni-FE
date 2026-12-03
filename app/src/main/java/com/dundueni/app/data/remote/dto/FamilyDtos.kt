package com.dundueni.app.data.remote.dto

internal enum class FamilyRole { ADMIN, MEMBER }
internal enum class FamilyRiskLevel { SAFE, CAUTION, DANGER }
internal enum class FamilyProtectionStatus { PROTECTED, CAUTION, DANGER }
internal enum class FamilySyncMode { IMMEDIATE, HOURLY, DAILY }

internal data class FamilyDto(
    val familyId: String?,
    val familyName: String?,
    val role: FamilyRole?,
    val memberCount: Int?,
    val maxMembers: Int?,
    val remainingSlots: Int?,
    val members: List<FamilyMemberDto>?,
)

internal data class FamilyMemberDto(
    val memberId: String?,
    val role: FamilyRole?,
    val joinedAt: String?,
    val recentAnalysisAt: String?,
    val recentRiskLevel: FamilyRiskLevel?,
    val protectionStatus: FamilyProtectionStatus?,
)

internal class FamilyInvitationRequest(val code: String)

internal class IssuedFamilyInvitationDto(
    val invitationId: String?,
    val code: String?,
    val expiresAt: String?,
)

internal data class VerifiedFamilyInvitationDto(
    val familyName: String?,
    val memberCount: Int?,
    val maxMembers: Int?,
    val remainingSlots: Int?,
    val expiresAt: String?,
)

internal data class JoinedFamilyDto(
    val familyId: String?,
    val role: FamilyRole?,
    val sharingEnabled: Boolean?,
)

internal data class FamilySharingSettingsDto(
    val sharingEnabled: Boolean?,
    val consentedAt: String?,
    val requiredConsentVersion: String?,
)

internal data class UpdateFamilySharingRequest(
    val sharingEnabled: Boolean,
    val consentVersion: String? = null,
)

internal data class FamilySyncSettingsDto(val syncMode: FamilySyncMode?)

internal data class FamilyNotificationSettingsDto(
    val dangerNotificationsEnabled: Boolean?,
    val cautionNotificationsEnabled: Boolean?,
    val sosNotificationsEnabled: Boolean?,
)

internal data class FamilySafeCodeDto(
    val configured: Boolean?,
    val questionId: String?,
    val questionText: String?,
    val updatedAt: String?,
    val syncMode: FamilySyncMode?,
)
