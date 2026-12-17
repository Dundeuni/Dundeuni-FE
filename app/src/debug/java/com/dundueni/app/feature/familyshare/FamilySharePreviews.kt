package com.dundueni.app.feature.familyshare

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.dundueni.app.data.remote.dto.FamilyDto
import com.dundueni.app.data.remote.dto.FamilyMemberDto
import com.dundueni.app.data.remote.dto.FamilyNotificationSettingsDto
import com.dundueni.app.data.remote.dto.FamilyProtectionStatus
import com.dundueni.app.data.remote.dto.FamilyRiskLevel
import com.dundueni.app.data.remote.dto.FamilyRole
import com.dundueni.app.data.remote.dto.FamilySafeCodeDto
import com.dundueni.app.data.remote.dto.FamilySharingSettingsDto
import com.dundueni.app.data.remote.dto.FamilySyncMode
import com.dundueni.app.data.remote.dto.IssuedFamilyInvitationDto
import com.dundueni.app.feature.home.HomeBottomNavigation
import com.dundueni.app.feature.home.HomeDestination
import com.dundueni.app.ui.theme.BrandInk
import com.dundueni.app.ui.theme.DundueniFETheme
import com.dundueni.app.ui.theme.PageBackground

private const val FAMILY_SHARE_PREVIEW_GROUP = "가족 공유"
private const val SAMPLE_DATE = "2026-12-03T04:00:00.000Z"

private val previewMembers = listOf(
    FamilyMemberDto("viewer", FamilyRole.ADMIN, SAMPLE_DATE, SAMPLE_DATE, FamilyRiskLevel.SAFE, FamilyProtectionStatus.PROTECTED, name = "든든"),
    FamilyMemberDto("member", FamilyRole.MEMBER, SAMPLE_DATE, SAMPLE_DATE, FamilyRiskLevel.CAUTION, FamilyProtectionStatus.CAUTION, name = "보라"),
    FamilyMemberDto("other", FamilyRole.MEMBER, SAMPLE_DATE, null, null, null),
)
private val previewGroup = FamilyGroup(
    FamilyDto("preview-family", "우리 가족", FamilyRole.ADMIN, 3, 4, 1, previewMembers),
    previewMembers,
)
private val previewSafeCode = FamilySafeCodeDto(
    configured = true,
    questionId = "preview-question",
    questionText = "우리 가족이 처음 함께 여행한 곳은?",
    updatedAt = SAMPLE_DATE,
    syncMode = FamilySyncMode.IMMEDIATE,
)
private val previewDetails = FamilyDetails(
    sharing = FamilySharingSettingsDto(
        textSharingEnabled = true,
        imageSharingEnabled = false,
        textSharingConsentedAt = SAMPLE_DATE,
        imageSharingConsentedAt = null,
        requiredConsentVersion = null,
    ),
    syncMode = FamilySyncMode.IMMEDIATE,
    notifications = FamilyNotificationSettingsDto(true, false, true),
    safeCode = previewSafeCode,
)

@Preview(name = "초대 코드 입력", group = FAMILY_SHARE_PREVIEW_GROUP, widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun FamilyShareCodeInputPreview() = FamilyShareInvitationPreview(null)

@Preview(name = "초대 코드 공유", group = FAMILY_SHARE_PREVIEW_GROUP, widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun FamilyShareCodeSharePreview() = FamilyShareInvitationPreview(previewGroup)

@Composable
private fun FamilyShareInvitationPreview(group: FamilyGroup?) = FamilySharePreview {
    FamilyShareInvitations(
        group = group,
        issued = group?.let { IssuedFamilyInvitationDto("preview-invitation", "DN-8842-FAM", SAMPLE_DATE) },
        verified = null,
        submitting = false,
        rateLimited = false,
        onCreate = {},
        onIssue = {},
        onVerify = {},
        onAccept = {},
        onCodeChange = {},
        onPaste = { "DN-8842-FAM" },
        onCopy = {},
        onShare = {},
    )
}

@Preview(name = "암구호 조회", group = FAMILY_SHARE_PREVIEW_GROUP, widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun FamilySharePassphrasePreview() = FamilySharePreview(title = "가족 암구호") {
    FamilySharePassphrase(safeCode = previewSafeCode, onBack = {})
}

@Preview(name = "가족 대시보드", group = FAMILY_SHARE_PREVIEW_GROUP, widthDp = 390, heightDp = 1600, showBackground = true)
@Composable
private fun FamilyShareHomePreview() = FamilySharePreview {
    FamilyShareDashboard(
        group = previewGroup,
        details = previewDetails,
        viewerId = "viewer",
        submitting = false,
        onInvite = {},
        onDisconnect = {},
        onLeave = {},
        onOpenPassphrase = {},
        onChangeSharing = { _, _, _ -> },
        onChangeSync = {},
        onChangeNotifications = {},
    )
}

@Composable
private fun FamilySharePreview(
    title: String = "가족 공유",
    content: @Composable () -> Unit,
) = DundueniFETheme {
    Scaffold(
        containerColor = PageBackground,
        topBar = {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = {}) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로 가기", tint = BrandInk)
                }
                Text(title, color = BrandInk, style = MaterialTheme.typography.titleMedium)
            }
        },
        bottomBar = { HomeBottomNavigation(HomeDestination.FAMILY_SHARE, onNavigationSelected = {}) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            content()
        }
    }
}
