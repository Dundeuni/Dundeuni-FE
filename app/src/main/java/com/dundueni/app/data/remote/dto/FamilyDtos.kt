package com.dundueni.app.data.remote.dto

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.annotations.JsonAdapter
import java.lang.reflect.Type

internal enum class FamilyRole { ADMIN, MEMBER }
internal enum class FamilyRiskLevel { SAFE, CAUTION, DANGER }
internal enum class FamilyProtectionStatus { PROTECTED, CAUTION, DANGER }
internal enum class FamilySharingType { TEXT, IMAGE }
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
    @field:JsonAdapter(FamilyMemberNameAdapter::class) val name: String? = null,
)

internal class FamilyMemberNameAdapter : JsonDeserializer<String?> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): String? =
        json.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
}

internal class CreateFamilyRequest(val name: String)

// The creation endpoint returns a Prisma FamilyGroup. Read the membership separately.
internal class CreatedFamilyDto(val id: String?)

internal class DisconnectFamilyMemberDto(val disconnected: Boolean?)

internal class LeaveFamilyDto(val left: Boolean?)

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
    val textSharingEnabled: Boolean?,
    val imageSharingEnabled: Boolean?,
)

internal data class FamilySharingSettingsDto(
    val textSharingEnabled: Boolean?,
    val imageSharingEnabled: Boolean?,
    val textSharingConsentedAt: String?,
    val imageSharingConsentedAt: String?,
    val requiredConsentVersion: String?,
)

// Gson omits null fields, leaving the other sharing type unchanged.
internal data class UpdateFamilySharingRequest(
    val textSharingEnabled: Boolean? = null,
    val imageSharingEnabled: Boolean? = null,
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
