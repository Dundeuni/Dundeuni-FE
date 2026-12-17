package com.dundueni.app.feature.familyshare

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dundueni.app.data.remote.dto.FamilyMemberDto
import com.dundueni.app.data.remote.dto.FamilyNotificationSettingsDto
import com.dundueni.app.data.remote.dto.FamilyProtectionStatus
import com.dundueni.app.data.remote.dto.FamilyRiskLevel
import com.dundueni.app.data.remote.dto.FamilyRole
import com.dundueni.app.data.remote.dto.FamilySafeCodeDto
import com.dundueni.app.data.remote.dto.FamilySharingType
import com.dundueni.app.data.remote.dto.FamilySyncMode
import com.dundueni.app.data.remote.dto.IssuedFamilyInvitationDto
import com.dundueni.app.ui.component.DundueniButton
import com.dundueni.app.ui.component.DundueniButtonType
import com.dundueni.app.ui.component.dundueniOutlinedTextFieldColors
import com.dundueni.app.ui.theme.BrandInk
import com.dundueni.app.ui.theme.CanvasSubLayer
import com.dundueni.app.ui.theme.CautionInk
import com.dundueni.app.ui.theme.Danger
import com.dundueni.app.ui.theme.DundueniDefaultShape
import com.dundueni.app.ui.theme.DundueniPillShape
import com.dundueni.app.ui.theme.ProtectiveBlue
import com.dundueni.app.ui.theme.SafeInk
import com.dundueni.app.ui.theme.SecondaryInk
import com.dundueni.app.ui.theme.SoftBlue
import com.dundueni.app.ui.theme.SoftCaution
import com.dundueni.app.ui.theme.SoftDanger
import com.dundueni.app.ui.theme.SoftSafe
import com.dundueni.app.ui.theme.SurfaceLight

internal enum class InviteTab(val label: String) {
    SHARE("초대 코드 공유"),
    JOIN("초대 코드 입력"),
}

@Composable
internal fun FamilyShareInvitations(
    group: FamilyGroup?,
    issued: IssuedFamilyInvitationDto?,
    verified: VerifiedFamilyCode?,
    submitting: Boolean,
    rateLimited: Boolean,
    onCreate: (String) -> Unit,
    onIssue: () -> Unit,
    onVerify: (String) -> Unit,
    onAccept: (String) -> Unit,
    onCodeChange: () -> Unit,
    onPaste: () -> String?,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onEnableRetry: (() -> Unit)? = null,
) {
    val initialTab = if (group == null) InviteTab.JOIN else InviteTab.SHARE
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var input by remember { mutableStateOf("") }
    var familyName by remember { mutableStateOf("") }
    FamilyCard {
        FamilySectionHeading(
            icon = Icons.Filled.Person,
            title = group?.summary?.familyName ?: "가족 연결하기",
            description = if (group == null) "가족 그룹을 만들거나 받은 초대 코드로 참여하세요."
            else "가족에게 초대 코드를 보내 그룹에 초대하세요.",
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(CanvasSubLayer, DundueniDefaultShape)
            .selectableGroup()
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        InviteTab.entries.forEach { choice ->
            val selected = tab == choice
            FamilyChoice(
                label = if (group == null && choice == InviteTab.SHARE) "가족 만들기" else choice.label,
                selected = selected,
                enabled = !submitting,
                role = Role.Tab,
                background = if (selected) SurfaceLight else Color.Transparent,
                foreground = if (selected) BrandInk else SecondaryInk,
                modifier = Modifier.weight(1f),
                onClick = { tab = choice },
            )
        }
    }

    FamilyCard {
        when (tab) {
            InviteTab.SHARE -> {
                FamilyTitle(if (group == null) "가족 그룹 만들기" else "우리 가족 초대 코드")
                val code = issued?.code
                when {
                    group == null -> {
                        FamilyDescription("가족 그룹을 만들면 가족을 초대할 수 있어요.")
                        OutlinedTextField(
                            value = familyName,
                            onValueChange = { value ->
                                if (value.codePointCount(0, value.length) <= FAMILY_NAME_MAX_LENGTH) familyName = value
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("가족 그룹 이름") },
                            singleLine = true,
                            enabled = !submitting,
                            shape = DundueniDefaultShape,
                            colors = dundueniOutlinedTextFieldColors(),
                        )
                        DundueniButton(
                            text = "가족 그룹 생성",
                            onClick = { onCreate(familyName) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = familyName.isNotBlank() && !submitting,
                        )
                    }
                    !group.isAdmin -> FamilyDescription("가족 관리자만 초대 코드를 발급할 수 있어요.")
                    group.remainingSlots == 0 -> FamilyDescription("가족 정원이 찼어요.")
                    else -> {
                        if (code != null) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = SoftBlue,
                                shape = DundueniDefaultShape,
                            ) {
                                Text(
                                    code,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 20.dp),
                                    style = MaterialTheme.typography.titleLarge.copy(letterSpacing = 2.sp),
                                    textAlign = TextAlign.Center,
                                )
                            }
                            issued.expiresAt.toFamilyDateLabel()?.let { FamilyDescription("유효 기간 $it") }
                            DundueniButton(
                                text = "초대 코드 공유하기",
                                onClick = { onShare(code) },
                                modifier = Modifier.fillMaxWidth(),
                                type = DundueniButtonType.SECONDARY,
                                enabled = !submitting,
                            )
                            FilledTonalButton(
                                onClick = { onCopy(code) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                enabled = !submitting,
                                shape = DundueniPillShape,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = CanvasSubLayer,
                                    contentColor = BrandInk,
                                ),
                            ) { Text("초대 코드 복사", style = MaterialTheme.typography.labelLarge) }
                            FamilyDescription("새 코드를 발급하면 이전 코드는 사용할 수 없어요.")
                        } else {
                            FamilyDescription("발급된 초대 코드가 없어요.")
                        }
                        DundueniButton(
                            text = if (code == null) "초대 코드 발급" else "새 초대 코드 발급",
                            onClick = onIssue,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !submitting,
                        )
                    }
                }
            }
            InviteTab.JOIN -> {
                FamilyTitle("받은 초대 코드")
                if (group != null) {
                    FamilyDescription("이미 가족 그룹에 연결되어 있어요.")
                } else {
                    OutlinedTextField(
                        value = input,
                        onValueChange = {
                            input = it
                            onCodeChange()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("초대 코드") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        enabled = !submitting,
                        shape = DundueniDefaultShape,
                        colors = dundueniOutlinedTextFieldColors(),
                    )
                    TextButton(
                        onClick = {
                            onPaste()?.let {
                                input = it
                                onCodeChange()
                            }
                        },
                        modifier = Modifier.align(Alignment.End),
                        enabled = !submitting,
                    ) { Text("클립보드에서 붙여넣기") }
                    if (onEnableRetry != null) {
                        FamilyDescription("요청이 많아요. 잠시 후 다시 시도해 주세요.")
                        TextButton(onClick = onEnableRetry) { Text("재시도 준비") }
                    } else if (rateLimited) {
                        FamilyDescription("요청이 많아요. 제한이 풀리면 다시 시도해 주세요.")
                    }
                    val confirmed = verified?.invitation
                    if (confirmed == null) {
                        DundueniButton(
                            text = "초대 코드 확인",
                            onClick = { onVerify(input) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = input.isNotBlank() && !submitting && !rateLimited,
                        )
                    } else {
                        confirmed.familyName?.let { FamilyTitle(it) }
                        FamilyDescription("현재 ${confirmed.memberCount}명 / 정원 ${confirmed.maxMembers}명")
                        if ((confirmed.remainingSlots ?: 0) > 0) {
                            confirmed.expiresAt.toFamilyDateLabel()?.let { FamilyDescription("유효 기간 $it") }
                            FamilyDescription("가입 직후에는 내 검사 정보 공유가 꺼져 있어요.")
                        } else {
                            FamilyDescription("가족 정원이 찼어요.")
                        }
                        DundueniButton(
                            text = "가족 그룹 참여하기",
                            onClick = { onAccept(input) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = (confirmed.remainingSlots ?: 0) > 0 && !submitting && !rateLimited,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun FamilyShareDashboard(
    group: FamilyGroup,
    details: FamilyDetails,
    viewerId: String?,
    submitting: Boolean,
    onInvite: () -> Unit,
    onDisconnect: (String) -> Unit,
    onLeave: () -> Unit,
    onOpenPassphrase: () -> Unit,
    onChangeSharing: (FamilySharingType, Boolean, String?) -> Unit,
    onChangeSync: (FamilySyncMode) -> Unit,
    onChangeNotifications: (FamilyNotificationSettingsDto) -> Unit,
) {
    FamilyCard {
        FamilyBadge(if (group.isAdmin) "관리자" else "구성원", SoftBlue, ProtectiveBlue)
        FamilyTitle(group.summary.familyName ?: "우리 가족")
        FamilyDescription("가족이 공개한 최근 검사 시각과 위험 단계를 확인할 수 있어요.")
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val count = group.members?.size ?: group.summary.memberCount
        val max = group.summary.maxMembers
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("연결된 구성원", style = MaterialTheme.typography.titleMedium, color = BrandInk)
            if (count != null && max != null) FamilyBadge("$count/$max", CanvasSubLayer, ProtectiveBlue)
        }
        val members = group.members
        if (members.isNullOrEmpty()) {
            FamilyCard {
                FamilyDescription(if (members == null) "구성원 정보를 불러오지 못했어요." else "연결된 구성원이 없어요.")
            }
        }
        members?.forEach { member ->
            key(member.memberId) {
                val memberId = member.memberId
                FamilyMemberCard(
                    member = member,
                    isViewer = viewerId != null && memberId == viewerId,
                    submitting = submitting,
                    onDisconnect = if (memberId != null && group.canDisconnect(member, viewerId)) {
                        { onDisconnect(memberId) }
                    } else null,
                )
            }
        }
        if (group.isAdmin) {
            DundueniButton(
                text = "구성원 초대",
                onClick = onInvite,
                modifier = Modifier.fillMaxWidth(),
                type = DundueniButtonType.SECONDARY,
                enabled = group.remainingSlots > 0 && !submitting,
                icon = { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp)) },
            )
        }
    }

    FamilyCard {
        FamilySectionHeading(
            icon = Icons.Filled.Refresh,
            title = "검사 정보 공유 및 동기화",
            description = if (group.isAdmin) "가족에게 검사 정보를 공개할 주기를 선택하세요."
            else "가족 관리자가 검사 정보 공개 주기를 설정해요.",
        )
        val syncMode = details.syncMode
        if (syncMode == null) {
            FamilyDescription("동기화 설정을 확인할 수 없어요.")
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FamilySyncMode.entries.forEach { interval ->
                    val selected = syncMode == interval
                    FamilyChoice(
                        label = interval.label,
                        selected = selected,
                        enabled = group.isAdmin && !submitting,
                        role = Role.RadioButton,
                        background = if (selected) ProtectiveBlue else SoftBlue,
                        foreground = if (selected) SurfaceLight else SecondaryInk,
                        modifier = Modifier.weight(1f),
                        onClick = { if (!selected) onChangeSync(interval) },
                    )
                }
            }
        }
        HorizontalDivider(color = CanvasSubLayer)
        val sharing = details.sharing
        if (sharing == null) {
            FamilyDescription("내 공유 설정을 확인할 수 없어요.")
        } else {
            FamilyConsentSwitch(
                label = "텍스트 검사 정보 공유",
                scopeDescription = "직접 입력한 텍스트 검사가 공유 대상이에요. 화면 캡처에서 인식한 텍스트(OCR)는 제외돼요.",
                checked = sharing.textSharingEnabled == true,
                consentedAt = sharing.textSharingConsentedAt,
                version = details.sharingConsentVersion,
                submitting = submitting,
                onChangeSharing = { enabled, version -> onChangeSharing(FamilySharingType.TEXT, enabled, version) },
            )
            HorizontalDivider(color = CanvasSubLayer)
            FamilyConsentSwitch(
                label = "이미지 검사 정보 공유",
                scopeDescription = "완료된 이미지 검사가 공유 대상이에요.",
                checked = sharing.imageSharingEnabled == true,
                consentedAt = sharing.imageSharingConsentedAt,
                version = details.sharingConsentVersion,
                submitting = submitting,
                onChangeSharing = { enabled, version -> onChangeSharing(FamilySharingType.IMAGE, enabled, version) },
            )
        }
    }
    FamilyCard {
        FamilySectionHeading(
            icon = Icons.Filled.Lock,
            title = "우리 가족 세이프 암구호",
            description = "사칭이 의심되는 통화에서 가족만 아는 질문과 답으로 서로를 확인해요.",
        )
        SafeCodeQuestion(details.safeCode)
        FilledTonalButton(
            onClick = onOpenPassphrase,
            modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp),
            shape = DundueniPillShape,
            enabled = details.safeCode?.configured != null,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = SoftBlue,
                contentColor = ProtectiveBlue,
            ),
        ) { Text("암구호 보기") }
    }
    FamilyCard {
        FamilySectionHeading(
            icon = Icons.Filled.Notifications,
            title = "가족 위험 알림",
            description = "수신 설정을 저장할 수 있어요. 실제 알림 발송은 준비 중이에요.",
            iconBackground = SoftDanger,
            iconTint = Danger,
        )
        val settings = details.notifications
        val danger = settings?.dangerNotificationsEnabled
        val caution = settings?.cautionNotificationsEnabled
        val sos = settings?.sosNotificationsEnabled
        if (settings == null || danger == null || caution == null || sos == null) {
            FamilyDescription("위험 알림 설정을 확인할 수 없어요.")
        } else {
            FamilySwitch("위험 결과 알림", danger, !submitting) {
                onChangeNotifications(settings.copy(dangerNotificationsEnabled = it))
            }
            HorizontalDivider(color = CanvasSubLayer)
            FamilySwitch("주의 결과 알림", caution, !submitting) {
                onChangeNotifications(settings.copy(cautionNotificationsEnabled = it))
            }
            HorizontalDivider(color = CanvasSubLayer)
            FamilySwitch("가족 도움 요청 알림", sos, !submitting) {
                onChangeNotifications(settings.copy(sosNotificationsEnabled = it))
            }
        }
    }
    if (group.canLeave) {
        var confirmingLeave by remember { mutableStateOf(false) }
        TextButton(enabled = !submitting, onClick = { confirmingLeave = true }) {
            Text("가족 탈퇴", color = Danger)
        }
        if (confirmingLeave) {
            FamilyMembershipConfirmation(
                title = "가족 그룹에서 탈퇴할까요?",
                description = "탈퇴하면 가족 공유 연결과 내 공유 설정이 초기화돼요.",
                actionLabel = "탈퇴",
                enabled = !submitting,
                onDismiss = { confirmingLeave = false },
                onConfirm = onLeave,
            )
        }
    }
}

@Composable
private fun FamilyMembershipConfirmation(
    title: String,
    description: String,
    actionLabel: String,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(description) },
        confirmButton = {
            TextButton(enabled = enabled, onClick = {
                onDismiss()
                onConfirm()
            }) { Text(actionLabel, color = Danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
private fun FamilyConsentSwitch(
    label: String,
    scopeDescription: String,
    checked: Boolean,
    consentedAt: String?,
    version: String?,
    submitting: Boolean,
    onChangeSharing: (Boolean, String?) -> Unit,
) {
    var showingConsent by remember(version, checked) { mutableStateOf(false) }
    FamilySwitch(
        label = label,
        checked = checked,
        enabled = !submitting && (checked || version != null),
        description = if (!checked && version == null) "현재 앱에서 제공할 수 있는 동의 안내가 없어요."
        else "검사 시각, 위험 단계, 보호 상태를 연결된 가족에게 공개해요.",
    ) { enabled ->
        if (enabled) showingConsent = true else onChangeSharing(false, null)
    }
    if (checked) consentedAt.toFamilyDateLabel()?.let { FamilyDescription("최초 동의 $it") }
    if (showingConsent && version != null) {
        AlertDialog(
            onDismissRequest = { showingConsent = false },
            title = { Text("${label}에 동의할까요?") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(scopeDescription)
                    Text("연결된 가족 구성원에게 검사 시각, 위험 단계, 보호 상태를 공개해요. 이미지와 텍스트 원본은 공유되지 않아요.")
                    Text("가족 공유 화면에서 이 항목을 끄면 다음 가족 조회부터 이 유형의 기존·신규 검사 정보가 공개되지 않아요. 내 검사 기록은 유지돼요.")
                    Text("동의 안내 버전 $version")
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !submitting,
                    onClick = {
                        showingConsent = false
                        onChangeSharing(true, version)
                    },
                ) { Text("동의하고 공유") }
            },
            dismissButton = { TextButton(onClick = { showingConsent = false }) { Text("취소") } },
        )
    }
}

private val FamilySyncMode.label get() = when (this) {
    FamilySyncMode.IMMEDIATE -> "실시간"
    FamilySyncMode.HOURLY -> "1시간마다"
    FamilySyncMode.DAILY -> "하루 1회"
}

@Composable
private fun FamilyMemberCard(
    member: FamilyMemberDto,
    isViewer: Boolean,
    submitting: Boolean,
    onDisconnect: (() -> Unit)?,
) {
    val name = member.name?.trim()?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
        ?: "이름 미확인"
    var confirmingDisconnect by remember { mutableStateOf(false) }
    val role = when (member.role) {
        FamilyRole.ADMIN -> "관리자"
        FamilyRole.MEMBER -> "구성원"
        null -> "역할 미확인"
    }
    val recent = member.recentAnalysisAt.toFamilyDateLabel()
    val protection = if (recent == null) null else member.protectionStatus ?: when (member.recentRiskLevel) {
        FamilyRiskLevel.DANGER -> FamilyProtectionStatus.DANGER
        FamilyRiskLevel.CAUTION -> FamilyProtectionStatus.CAUTION
        else -> null
    }
    FamilyCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val iconTint = when (protection) {
                FamilyProtectionStatus.DANGER -> Danger
                FamilyProtectionStatus.CAUTION -> CautionInk
                else -> BrandInk
            }
            FamilyIcon(Icons.Filled.Person, CanvasSubLayer, iconTint, Modifier.size(40.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall)
                Text(if (isViewer) "나 · $role" else role, style = MaterialTheme.typography.labelLarge)
                Text(
                    recent?.let { "최근 공개 검사 $it" } ?: "공개된 검사 정보 없음",
                    color = SecondaryInk,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            when (protection) {
                FamilyProtectionStatus.DANGER -> FamilyBadge("위험", SoftDanger, Danger, Icons.Filled.Warning)
                FamilyProtectionStatus.CAUTION -> FamilyBadge("주의", SoftCaution, CautionInk, Icons.Filled.Warning)
                FamilyProtectionStatus.PROTECTED -> FamilyBadge("안전", SoftSafe, SafeInk, Icons.Filled.Check)
                null -> Unit
            }
        }
        if (onDisconnect != null) {
            TextButton(
                enabled = !submitting,
                modifier = Modifier.align(Alignment.End),
                onClick = { confirmingDisconnect = true },
            ) { Text("연결 해제", color = Danger) }
        }
    }
    if (confirmingDisconnect && onDisconnect != null) {
        FamilyMembershipConfirmation(
            title = "${name}님의 연결을 해제할까요?",
            description = "연결을 해제하면 이 구성원은 가족 공유를 이용할 수 없어요.",
            actionLabel = "해제",
            enabled = !submitting,
            onDismiss = { confirmingDisconnect = false },
            onConfirm = onDisconnect,
        )
    }
}

@Composable
internal fun FamilySharePassphrase(safeCode: FamilySafeCodeDto?, onBack: () -> Unit) {
    FamilyCard {
        FamilySectionHeading(icon = Icons.Filled.Lock, title = "우리 가족 세이프 암구호")
        SafeCodeQuestion(safeCode)
        safeCode?.updatedAt.toFamilyDateLabel()?.let { FamilyDescription("마지막 변경 $it") }
        FamilyDescription("암구호 등록과 변경은 재인증 기능이 연결되면 이용할 수 있어요.")
    }
    TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("돌아가기") }
}

@Composable
private fun SafeCodeQuestion(safeCode: FamilySafeCodeDto?) {
    when (safeCode?.configured) {
        true -> {
            val question = safeCode.questionText
            if (question.isNullOrBlank()) {
                FamilyDescription("확인 질문을 불러오지 못했어요.")
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = DundueniDefaultShape,
                    color = SoftBlue,
                    contentColor = BrandInk,
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("확인 질문", color = ProtectiveBlue, style = MaterialTheme.typography.labelLarge)
                        Text(question, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        false -> FamilyDescription("등록된 암구호가 없어요.")
        null -> FamilyDescription("암구호 정보를 불러오지 못했어요.")
    }
}

@Composable
private fun FamilyCard(highlighted: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = if (highlighted) SoftBlue else SurfaceLight,
        contentColor = BrandInk,
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun FamilyTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun FamilyDescription(text: String) {
    Text(text, color = SecondaryInk, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun FamilyBenefit(title: String, description: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        FamilyDescription(description)
    }
}

@Composable
private fun FamilySectionHeading(
    icon: ImageVector,
    title: String,
    description: String? = null,
    iconBackground: Color = CanvasSubLayer,
    iconTint: Color = ProtectiveBlue,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = if (description == null) Alignment.CenterVertically else Alignment.Top,
    ) {
        FamilyIcon(icon, iconBackground, iconTint)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FamilyTitle(title)
            if (description != null) FamilyDescription(description)
        }
    }
}

@Composable
private fun FamilyIcon(
    image: ImageVector,
    background: Color,
    foreground: Color,
    modifier: Modifier = Modifier.size(36.dp),
) {
    Box(
        modifier = modifier.background(background, DundueniDefaultShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(image, contentDescription = null, modifier = Modifier.size(20.dp), tint = foreground)
    }
}

@Composable
private fun FamilyBadge(text: String, background: Color, foreground: Color, icon: ImageVector? = null) {
    Row(
        modifier = Modifier.background(background, DundueniPillShape).padding(horizontal = 9.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(12.dp), tint = foreground)
        Text(text, color = foreground, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun FamilyChoice(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    role: Role,
    background: Color,
    foreground: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier.heightIn(min = 48.dp)
            .clip(DundueniDefaultShape)
            .background(background)
            .selectable(selected = selected, enabled = enabled, role = role, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = foreground,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun FamilySwitch(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    description: String? = null,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            if (description != null) {
                Text(description, color = SecondaryInk, style = MaterialTheme.typography.bodySmall)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            modifier = Modifier.semantics { contentDescription = label },
            enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = ProtectiveBlue),
        )
    }
}
