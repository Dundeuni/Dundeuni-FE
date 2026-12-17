package com.dundueni.app.feature.familyshare

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.dundueni.app.data.remote.api.AnalysisSessionException
import com.dundueni.app.data.remote.api.AnalysisSessionFailure
import com.dundueni.app.data.remote.dto.FamilyDto
import com.dundueni.app.data.remote.dto.FamilyMemberDto
import com.dundueni.app.data.remote.dto.FamilyNotificationSettingsDto
import com.dundueni.app.data.remote.dto.FamilyRole
import com.dundueni.app.data.remote.dto.FamilySafeCodeDto
import com.dundueni.app.data.remote.dto.FamilySharingSettingsDto
import com.dundueni.app.data.remote.dto.FamilySharingType
import com.dundueni.app.data.remote.dto.FamilySyncMode
import com.dundueni.app.data.remote.dto.IssuedFamilyInvitationDto
import com.dundueni.app.data.remote.dto.VerifiedFamilyInvitationDto
import com.dundueni.app.data.repository.FamilyRepository
import com.dundueni.app.data.repository.PreparedApiHttpException
import com.dundueni.app.feature.home.HomeBottomNavigation
import com.dundueni.app.feature.home.HomeDestination
import com.dundueni.app.ui.theme.BrandInk
import com.dundueni.app.ui.theme.LocalEasyMode
import com.dundueni.app.ui.theme.PageBackground
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class FamilyGroup(
    val summary: FamilyDto,
    val members: List<FamilyMemberDto>?,
) {
    val isAdmin get() = summary.role == FamilyRole.ADMIN
    val canLeave get() = summary.role == FamilyRole.MEMBER

    fun canDisconnect(member: FamilyMemberDto, viewerId: String?): Boolean =
        isAdmin && member.role == FamilyRole.MEMBER &&
            !member.memberId.isNullOrBlank() && member.memberId != viewerId

    val remainingSlots get() = if (members != null && summary.maxMembers != null) {
        (summary.maxMembers - members.size).coerceAtLeast(0)
    } else summary.remainingSlots ?: 0
}

// Keep this version in sync with the notice shown in FamilyConsentSwitch.
private const val FAMILY_SHARING_NOTICE_VERSION = "family-v2"

internal data class FamilyDetails(
    val sharing: FamilySharingSettingsDto? = null,
    val syncMode: FamilySyncMode? = null,
    val notifications: FamilyNotificationSettingsDto? = null,
    val safeCode: FamilySafeCodeDto? = null,
) {
    val sharingConsentVersion get() =
        sharing?.requiredConsentVersion?.takeIf { it == FAMILY_SHARING_NOTICE_VERSION }

    val hasUnavailableSection get() =
        sharing == null || syncMode == null || safeCode?.configured == null ||
            notifications?.dangerNotificationsEnabled == null || notifications.cautionNotificationsEnabled == null ||
            notifications.sosNotificationsEnabled == null
}

internal data class VerifiedFamilyCode(val code: String, val invitation: VerifiedFamilyInvitationDto)

private enum class FamilySharePage(val title: String) {
    INVITATIONS("가족 공유"),
    DASHBOARD("가족 공유"),
    PASSPHRASE("가족 암구호"),
}

@Suppress("DEPRECATION")
@Composable
internal fun FamilyShareRoute(
    repository: FamilyRepository?,
    viewerId: String?,
    onBack: () -> Unit,
    onNavigationSelected: (HomeDestination) -> Unit,
    inviteRetry: MutableLongState = remember { mutableLongStateOf(0L) },
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val easy = LocalEasyMode.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var subpage by rememberSaveable { mutableStateOf<FamilySharePage?>(null) }
    var group by remember { mutableStateOf<FamilyGroup?>(null) }
    var details by remember { mutableStateOf(FamilyDetails()) }
    var issued by remember { mutableStateOf<IssuedFamilyInvitationDto?>(null) }
    var verified by remember { mutableStateOf<VerifiedFamilyCode?>(null) }
    var loading by remember { mutableStateOf(repository != null) }
    var loadingDetails by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var groupReload by remember { mutableIntStateOf(0) }
    var detailsReload by remember { mutableIntStateOf(0) }
    var submitting by remember { mutableStateOf(false) }
    var inviteRetryAt by inviteRetry
    var codeRevision by remember { mutableIntStateOf(0) }
    val currentGroup = group
    val familyId = currentGroup?.summary?.familyId
    val root = if (currentGroup == null) FamilySharePage.INVITATIONS else FamilySharePage.DASHBOARD
    val page = if (currentGroup != null) subpage ?: root else root
    val goBack: () -> Unit = { if (page == root) onBack() else subpage = null }

    fun clearGroup() {
        group = null
        subpage = null
        details = FamilyDetails()
        issued = null
        verified = null
        codeRevision++
    }

    fun showMessage(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    fun queueGroupReload() {
        loading = true
        groupReload++
    }

    fun reloadGroup() {
        if (loading || loadingDetails || submitting) return
        queueGroupReload()
    }

    suspend fun recoverMembership(api: FamilyRepository, failure: Exception): Boolean {
        if (!failure.invalidatesGroup()) return false
        val forbidden = (failure as? PreparedApiHttpException)?.httpStatus == 403
        if (forbidden || failure is FamilyMembershipChanged) {
            try {
                val membership = api.getFamily()
                if (membership == null) {
                    clearGroup()
                    loadError = null
                    return true
                }
                if (forbidden && sameMembership(membership, group?.summary)) return false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Membership could not be confirmed. Discard the previous group's data.
            }
        }
        clearGroup()
        return false
    }

    LaunchedEffect(repository, groupReload) {
        if (repository == null) {
            loadError = "가족 공유 서버에 연결할 수 없어요."
            return@LaunchedEffect
        }
        loading = true
        loadError = null
        try {
            val membership = repository.getFamily()
            if (!sameMembership(membership, group?.summary)) clearGroup()
            group = membership?.let { repository.loadGroup(it) }
            if (group != null) {
                loadingDetails = true
                detailsReload++
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (!recoverMembership(repository, failure)) loadError = failure.familyMessage()
        } finally {
            loading = false
        }
    }

    LaunchedEffect(repository, familyId, currentGroup?.summary?.role, detailsReload) {
        val membership = currentGroup?.summary ?: return@LaunchedEffect
        if (repository == null) return@LaunchedEffect
        loadingDetails = true
        try {
            val next = repository.loadDetails()
            repository.checkMembership(membership)
            if (sameMembership(membership, group?.summary)) details = next
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (!sameMembership(membership, group?.summary)) return@LaunchedEffect
            if (!recoverMembership(repository, failure)) {
                if (group == null) loadError = failure.familyMessage()
                else showMessage(failure.familyMessage())
            }
        } finally {
            loadingDetails = false
        }
    }

    LaunchedEffect(issued) {
        val expiry = issued?.expiresAt.toFamilyInstant() ?: return@LaunchedEffect
        delay((expiry.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(0))
        issued = null
    }

    LaunchedEffect(verified) {
        val expiry = verified?.invitation?.expiresAt.toFamilyInstant() ?: return@LaunchedEffect
        delay((expiry.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(0))
        verified = null
        showMessage("초대 코드가 만료됐어요. 새 코드를 받아 주세요.")
    }

    LaunchedEffect(inviteRetryAt) {
        if (inviteRetryAt > 0L) {
            delay((inviteRetryAt - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            inviteRetryAt = 0L
        }
    }

    fun submit(
        invitationRequest: Boolean = false,
        onFailure: suspend (FamilyRepository, Exception) -> Unit = { _, _ -> },
        action: suspend FamilyRepository.() -> Unit,
    ) {
        if (repository == null || loading || loadingDetails || submitting || loadError != null) return
        if (invitationRequest && inviteRetryBlocked(inviteRetryAt, SystemClock.elapsedRealtime())) return
        submitting = true
        scope.launch {
            try {
                repository.action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val http = failure as? PreparedApiHttpException
                if (invitationRequest && http?.httpStatus == 429) {
                    inviteRetryAt = inviteRetryDeadline(http.retryAfterSeconds, SystemClock.elapsedRealtime())
                }
                showMessage(failure.familyMessage(invitationRequest))
                val hadGroup = group != null
                if (!recoverMembership(repository, failure) && hadGroup && group == null) {
                    loadError = failure.familyMessage()
                }
                try {
                    onFailure(repository, failure)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (recoveryFailure: Exception) {
                    if (!recoverMembership(repository, recoveryFailure) && recoveryFailure.invalidatesGroup() && group == null) {
                        loadError = recoveryFailure.familyMessage()
                    }
                }
            } finally {
                submitting = false
            }
        }
    }

    suspend fun refreshMembers(api: FamilyRepository) {
        val membership = group?.summary ?: return
        val members = requestOrNull { api.getMembers() }
        api.checkMembership(membership)
        if (sameMembership(membership, group?.summary)) group = group?.copy(members = members)
    }

    val refreshAfterFailure: suspend (FamilyRepository, Exception) -> Unit = { _, failure ->
        if (!failure.invalidatesGroup()) queueGroupReload()
    }

    BackHandler(onBack = goBack)
    Scaffold(
        modifier = Modifier.imePadding(),
        containerColor = PageBackground,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = goBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로 가기", tint = BrandInk)
                }
                Text(page.title, Modifier.weight(1f), color = BrandInk, style = MaterialTheme.typography.titleMedium)
                if (page == FamilySharePage.DASHBOARD) {
                    IconButton(onClick = ::reloadGroup, enabled = !loading && !loadingDetails && !submitting) {
                        Icon(Icons.Filled.Refresh, contentDescription = "가족 정보 새로고침", tint = BrandInk)
                    }
                }
            }
        },
        bottomBar = {
            HomeBottomNavigation(HomeDestination.FAMILY_SHARE.takeUnless { easy }) { destination ->
                if (destination == HomeDestination.FAMILY_SHARE) subpage = null else onNavigationSelected(destination)
            }
        },
    ) { padding ->
        key(page, familyId) {
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (loadError != null) {
                    Text(loadError.orEmpty())
                    TextButton(onClick = ::reloadGroup, enabled = repository != null) { Text("다시 시도") }
                }
                if (submitting && !loading) {
                    CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                }
                when {
                    loading -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                    loadError != null && currentGroup == null -> Unit
                    loadError != null && page == FamilySharePage.INVITATIONS -> Unit
                    page == FamilySharePage.INVITATIONS -> FamilyShareInvitations(
                        group = currentGroup,
                        issued = issued,
                        verified = verified,
                        submitting = submitting,
                        rateLimited = inviteRetryAt != 0L,
                        onEnableRetry = if (inviteRetryAt == MANUAL_INVITE_RETRY) {
                            { inviteRetryAt = 0L }
                        } else null,
                        onCreate = { input ->
                            val name = input.trim()
                            if (group == null && name.isNotBlank() && name.codePointCount(0, name.length) <= FAMILY_NAME_MAX_LENGTH) {
                                submit(onFailure = { _, failure ->
                                    if (failure !is AnalysisSessionException &&
                                        (failure as? PreparedApiHttpException)?.httpStatus != 401
                                    ) queueGroupReload()
                                }) {
                                    val created = createAndLoadGroup(name)
                                    clearGroup()
                                    group = created
                                    loadingDetails = true
                                    showMessage("가족 그룹을 만들었어요.")
                                }
                            }
                        },
                        onIssue = {
                            if (currentGroup?.isAdmin == true && currentGroup.remainingSlots > 0) submit {
                                issued = null
                                issued = issueInvitation().also { invitation ->
                                    check(!invitation.code.isNullOrBlank() && invitation.expiresAt.toFamilyInstant() != null)
                                }
                            }
                        },
                        onVerify = { input ->
                            val code = input.trim().uppercase(Locale.ROOT)
                            if (!FamilyInvitationPattern.matches(code)) {
                                showMessage("초대 코드를 DN-1234-FAM 형식으로 입력해 주세요.")
                            } else submit(invitationRequest = true) {
                                verified = null
                                val revision = codeRevision
                                val preview = verifyInvitation(code)
                                currentCoroutineContext().ensureActive()
                                if (revision == codeRevision) {
                                    if (preview.expiresAt.toFamilyInstant()?.isAfter(Instant.now()) != true) {
                                        showMessage("초대 코드가 만료됐어요. 새 코드를 받아 주세요.")
                                    } else {
                                        verified = VerifiedFamilyCode(code, preview)
                                    }
                                }
                            }
                        },
                        onAccept = { input ->
                            val checked = verified
                            if (checked != null && checked.code == input.trim().uppercase(Locale.ROOT) && (checked.invitation.remainingSlots ?: 0) > 0 &&
                                checked.invitation.expiresAt.toFamilyInstant()?.isAfter(Instant.now()) == true
                            ) {
                                submit(
                                    invitationRequest = true,
                                    onFailure = { _, failure ->
                                        if ((failure as? PreparedApiHttpException)?.httpStatus in setOf(400, 409)) {
                                            verified = null
                                            showMessage("초대 코드를 다시 확인해 주세요.")
                                        }
                                    },
                                ) {
                                    val joined = acceptInvitation(checked.code)
                                    verified = null
                                    subpage = null
                                    queueGroupReload()
                                    showMessage(
                                        if (joined.textSharingEnabled == false && joined.imageSharingEnabled == false) {
                                            "가족에 연결했어요. 텍스트와 이미지 검사 정보 공유는 모두 꺼져 있어요."
                                        } else "가족에 연결했어요.",
                                    )
                                }
                            }
                        },
                        onCodeChange = {
                            codeRevision++
                            verified = null
                        },
                        onPaste = {
                            clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }
                                .also { if (it == null) showMessage("붙여넣을 초대 코드가 없어요.") }
                        },
                        onCopy = { code ->
                            clipboard.setText(AnnotatedString(code))
                            showMessage("초대 코드를 복사했어요.")
                        },
                        onShare = { code ->
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "든든이 앱의 가족 공유에서 초대 코드를 입력해 주세요.\n$code")
                            }
                            try {
                                context.startActivity(Intent.createChooser(share, "가족 초대 코드 공유"))
                            } catch (_: ActivityNotFoundException) {
                                showMessage("초대 코드를 공유할 앱을 열 수 없어요.")
                            }
                        },
                    )
                    page == FamilySharePage.DASHBOARD && currentGroup != null -> {
                        FamilyShareDashboard(
                            group = currentGroup,
                            details = details,
                            viewerId = viewerId,
                            submitting = submitting || loadingDetails || loadError != null,
                            onInvite = { subpage = FamilySharePage.INVITATIONS },
                            onDisconnect = { memberId ->
                                val activeGroup = group
                                val members = activeGroup?.members
                                val member = members?.firstOrNull { it.memberId == memberId }
                                if (activeGroup != null && members != null && member != null && activeGroup.canDisconnect(member, viewerId)) {
                                    submit(onFailure = refreshAfterFailure) {
                                        if (!disconnectMember(memberId)) {
                                            throw FamilyMutationRejected("구성원의 연결을 해제하지 못했어요.")
                                        }
                                        group = activeGroup.copy(members = members.filterNot { it.memberId == memberId })
                                        queueGroupReload()
                                        showMessage("구성원의 연결을 해제했어요.")
                                    }
                                }
                            },
                            onLeave = {
                                if (group?.canLeave == true) submit(onFailure = refreshAfterFailure) {
                                    if (!leaveFamily()) {
                                        throw FamilyMutationRejected("가족 그룹에서 탈퇴하지 못했어요.")
                                    }
                                    clearGroup()
                                    queueGroupReload()
                                    showMessage("가족 그룹에서 탈퇴했어요.")
                                }
                            },
                            onOpenPassphrase = { subpage = FamilySharePage.PASSPHRASE },
                            onChangeSharing = { type, enabled, consentVersion ->
                                if (!enabled || (consentVersion != null && consentVersion == details.sharingConsentVersion)) {
                                    submit(onFailure = { api, failure ->
                                        if (enabled && (failure as? PreparedApiHttpException)?.httpStatus in setOf(400, 503)) {
                                            val version = requestOrNull { api.getSharingSettings() }?.requiredConsentVersion
                                            api.checkMembership(currentGroup.summary)
                                            details = details.copy(sharing = details.sharing?.copy(requiredConsentVersion = version))
                                        }
                                    }) {
                                        val sharing = updateSharingSettings(type, enabled, consentVersion)
                                        checkMembership(currentGroup.summary)
                                        details = details.copy(sharing = sharing)
                                        refreshMembers(this)
                                    }
                                }
                            },
                            onChangeSync = { mode ->
                                if (currentGroup.isAdmin) submit {
                                    val sync = updateSyncSettings(mode)
                                    checkMembership(currentGroup.summary)
                                    details = details.copy(syncMode = sync.syncMode)
                                    refreshMembers(this)
                                }
                            },
                            onChangeNotifications = { settings ->
                                submit {
                                    val updated = updateNotificationSettings(settings)
                                    checkMembership(currentGroup.summary)
                                    details = details.copy(notifications = updated)
                                }
                            },
                        )
                        if (loadingDetails) {
                            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                        } else if (details.hasUnavailableSection || currentGroup.members == null) {
                            TextButton(
                                enabled = !submitting && loadError == null,
                                onClick = ::reloadGroup,
                            ) { Text("가족 정보 다시 불러오기") }
                        }
                    }
                    page == FamilySharePage.PASSPHRASE -> FamilySharePassphrase(
                        safeCode = details.safeCode,
                        onBack = goBack,
                    )
                }
            }
        }
    }
}

private val FamilyInvitationPattern = Regex("^DN-[0-9]{4}-FAM$")
private val FamilyDateFormat = DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm")

private fun String?.toFamilyInstant(): Instant? =
    this?.let { runCatching { Instant.parse(it) }.getOrNull() }

internal fun String?.toFamilyDateLabel(): String? =
    toFamilyInstant()?.atZone(ZoneId.systemDefault())?.format(FamilyDateFormat)

internal const val FAMILY_NAME_MAX_LENGTH = 100
private class FamilyMembershipChanged : IllegalStateException()
private class FamilyMutationRejected(message: String) : IllegalStateException(message)

private fun sameMembership(first: FamilyDto?, second: FamilyDto?): Boolean =
    !first?.familyId.isNullOrBlank() && first?.familyId == second?.familyId && first?.role == second?.role

private suspend fun FamilyRepository.checkMembership(expected: FamilyDto) {
    // Members and settings have no group ID. Confirm the membership again before publishing them.
    val current = getFamily()
    currentCoroutineContext().ensureActive()
    if (!sameMembership(current, expected)) throw FamilyMembershipChanged()
}

private fun Exception.invalidatesGroup(): Boolean =
    this is FamilyMembershipChanged || this is AnalysisSessionException ||
        (this as? PreparedApiHttpException)?.httpStatus in setOf(401, 403, 404)

internal suspend fun FamilyRepository.createAndLoadGroup(name: String): FamilyGroup {
    val familyId = createFamily(name)
    val membership = getFamily()
    if (membership == null || membership.familyId != familyId || membership.role != FamilyRole.ADMIN) {
        throw FamilyMembershipChanged()
    }
    return loadGroup(membership)
}

internal suspend fun FamilyRepository.loadGroup(family: FamilyDto): FamilyGroup {
    val dashboard = getDashboard()
    if (!sameMembership(family, dashboard)) throw FamilyMembershipChanged()
    val members = requestOrNull { getMembers() } ?: dashboard.members
    checkMembership(family)
    return FamilyGroup(dashboard, members)
}

private const val MANUAL_INVITE_RETRY = -1L

internal fun inviteRetryDeadline(seconds: Long?, now: Long): Long =
    seconds?.takeIf { it > 0L }?.let { now + it.coerceAtMost((Long.MAX_VALUE - now) / 1000L) * 1000L }
        ?: MANUAL_INVITE_RETRY

internal fun inviteRetryBlocked(deadline: Long, now: Long): Boolean =
    deadline == MANUAL_INVITE_RETRY || deadline > now

private suspend fun FamilyRepository.loadDetails(): FamilyDetails = coroutineScope {
    val sharing = async { requestOrNull { getSharingSettings() } }
    val syncMode = async { requestOrNull { getSyncSettings().syncMode } }
    val notifications = async { requestOrNull { getNotificationSettings() } }
    val safeCode = async { requestOrNull { getSafeCode() } }
    FamilyDetails(sharing.await(), syncMode.await(), notifications.await(), safeCode.await())
}

private suspend fun <T> requestOrNull(request: suspend () -> T): T? = try {
    request()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    if (failure is AnalysisSessionException || (failure as? PreparedApiHttpException)?.httpStatus in setOf(401, 403)) {
        throw failure
    }
    null
}

private fun Exception.familyMessage(invitation: Boolean = false): String = when (this) {
    is FamilyMutationRejected -> message.orEmpty()
    is FamilyMembershipChanged -> "가족 소속 정보가 변경됐어요. 다시 불러와 주세요."
    is AnalysisSessionException -> if (reason == AnalysisSessionFailure.RESUBMIT_REQUIRED) {
        "로그인 상태를 갱신했어요. 가족 공유 요청을 다시 시도해 주세요."
    } else reason.userMessage
    is PreparedApiHttpException -> when (httpStatus) {
        400 -> if (invitation) "만료됐거나 사용할 수 없는 초대 코드예요."
            else serverMessage ?: "가족 공유 설정을 확인해 주세요."
        401 -> "로그인이 필요합니다."
        403 -> "가족 그룹에서 이 작업을 할 권한이 없어요."
        409 -> serverMessage ?: "이미 가족 그룹에 연결되어 있거나 가족 정원이 찼어요."
        429 -> retryAfterSeconds?.let { "${it}초 후 다시 시도해 주세요." }
            ?: "요청이 너무 많아요. 잠시 후 다시 시도해 주세요."
        503 -> "가족 공유 서버 설정이 준비되지 않았어요. 잠시 후 다시 시도해 주세요."
        else -> "가족 공유 요청을 처리하지 못했어요. 다시 시도해 주세요."
    }
    else -> "가족 공유 요청을 처리하지 못했어요. 다시 시도해 주세요."
}
