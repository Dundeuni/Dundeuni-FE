package com.dundueni.app.feature.mypage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dundueni.app.BuildConfig
import com.dundueni.app.R
import com.dundueni.app.ui.component.TermsAndPrivacyDialog
import com.dundueni.app.feature.analysisresult.ResultGlyph
import com.dundueni.app.feature.analysisresult.ResultIcon
import com.dundueni.app.feature.home.HomeBottomNavigation
import com.dundueni.app.feature.home.HomeDestination
import com.dundueni.app.feature.home.HomeSettingsButton
import com.dundueni.app.feature.payment.BasicInspectionQuota
import com.dundueni.app.feature.support.SupportArticlesDialog
import com.dundueni.app.feature.support.SupportContactDialog
import com.dundueni.app.ui.component.DundueniButton
import com.dundueni.app.ui.component.DundueniButtonType
import com.dundueni.app.ui.theme.BrandInk
import com.dundueni.app.ui.theme.CanvasSubLayer
import com.dundueni.app.ui.theme.Danger
import com.dundueni.app.ui.theme.DundueniDefaultShape
import com.dundueni.app.ui.theme.DundueniPillShape
import com.dundueni.app.ui.theme.LocalEasyMode
import com.dundueni.app.ui.theme.PageBackground
import com.dundueni.app.ui.theme.PrimaryMidnight
import com.dundueni.app.ui.theme.ProtectiveBlue
import com.dundueni.app.ui.theme.SecondaryInk
import com.dundueni.app.ui.theme.SoftBlue
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val DateFormat = DateTimeFormatter.ofPattern("MM.dd")

@Composable
internal fun MyPageScreen(
    signedIn: Boolean,
    nickname: String?,
    email: String?,
    firstDate: LocalDate,
    today: LocalDate,
    inspections: Int?,
    familyCount: Int?,
    quotaUsage: BasicInspectionQuota.Usage?,
    onBack: () -> Unit,
    onLogin: () -> Unit,
    onLogoutConfirmed: () -> Unit,
    onWithdrawalConfirmed: (() -> Unit)?,
    onUpgrade: () -> Unit,
    onNavigationSelected: (HomeDestination) -> Unit,
    profileLoading: Boolean = false,
    profileFailure: String? = null,
    onRetryProfile: () -> Unit = {},
    loggingOut: Boolean = false,
    logoutFailure: String? = null,
) {
    val easy = LocalEasyMode.current
    Scaffold(
        containerColor = PageBackground,
        topBar = {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "홈으로 돌아가기", tint = BrandInk)
                }
                Text("마이페이지", Modifier.weight(1f), color = BrandInk, style = MaterialTheme.typography.titleMedium)
                HomeSettingsButton(onClick = { onNavigationSelected(HomeDestination.SETTINGS) })
            }
        },
        bottomBar = {
            HomeBottomNavigation(HomeDestination.MY_SHELTER, onNavigationSelected)
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (easy) 20.dp else 16.dp),
        ) {
            ProfileCard(signedIn, nickname, email, onLogin, easy, profileLoading, profileFailure, onRetryProfile)
            MonthlyInspectionsCard(
                "${firstDate.format(DateFormat)} ~ ${today.format(DateFormat)}", inspections, familyCount, easy,
            )
            PlanCard(quotaUsage, onUpgrade, easy)
            SupportCard(easy)
            if (signedIn) {
                Column(
                    modifier = if (easy) {
                        Modifier.fillMaxWidth().background(Color.White, MaterialTheme.shapes.large).padding(20.dp)
                    } else {
                        Modifier.align(Alignment.CenterHorizontally)
                    },
                    verticalArrangement = if (easy) Arrangement.spacedBy(8.dp) else Arrangement.Top,
                ) {
                    if (easy) {
                        Text("계정 관리", color = BrandInk, style = MaterialTheme.typography.titleLarge)
                    }
                    MyPageAccountActions(
                        onLogoutConfirmed = onLogoutConfirmed,
                        onWithdrawalConfirmed = onWithdrawalConfirmed,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                        loggingOut = loggingOut,
                    )
                    if (logoutFailure != null) {
                        Text("로그아웃을 완료하지 못했어요. $logoutFailure", color = Danger)
                        TextButton(onClick = onLogoutConfirmed, enabled = !loggingOut) { Text("다시 시도") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileCard(
    signedIn: Boolean,
    nickname: String?,
    email: String?,
    onLogin: () -> Unit,
    easy: Boolean,
    profileLoading: Boolean,
    profileFailure: String?,
    onRetryProfile: () -> Unit,
) {
    val typography = MaterialTheme.typography
    MyPageCard(easy) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(56.dp).background(SoftBlue, CircleShape), contentAlignment = Alignment.Center) {
                ResultGlyph(ResultIcon.SHIELD, ProtectiveBlue, 28.dp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (easy) 6.dp else 4.dp)) {
                Text(
                    if (signedIn) nickname ?: email ?: "내 계정" else "로그인이 필요해요",
                    color = BrandInk,
                    style = if (easy) typography.titleLarge else typography.titleMedium,
                )
                val description = when {
                    !signedIn -> "로그인하면 프로필을 확인할 수 있어요."
                    nickname != null -> email
                    email == null -> "저장된 프로필 정보가 없어요."
                    else -> null
                }
                description?.let {
                    Text(it, color = SecondaryInk, style = if (easy) typography.bodyLarge else typography.bodySmall)
                }
                if (signedIn) {
                    Text(
                        "Basic",
                        Modifier.background(SoftBlue, DundueniPillShape).padding(horizontal = 8.dp, vertical = 2.dp),
                        color = ProtectiveBlue,
                        style = if (easy) typography.labelLarge else typography.labelSmall,
                    )
                }
            }
        }
        if (signedIn && profileLoading) {
            Text("사용자 정보를 불러오고 있어요.", color = SecondaryInk)
        } else if (signedIn && profileFailure != null) {
            Text("사용자 정보를 확인하지 못했어요. $profileFailure", color = Danger)
            TextButton(onClick = onRetryProfile) { Text("다시 시도") }
        }
        if (!signedIn) {
            if (easy) {
                Button(
                    onClick = onLogin,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                    shape = DundueniPillShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondary,
                        contentColor = MaterialTheme.colorScheme.onSecondary,
                    ),
                ) {
                    Text("로그인", style = typography.titleMedium)
                }
            } else {
                DundueniButton("로그인", onLogin, Modifier.fillMaxWidth(), DundueniButtonType.SECONDARY)
            }
        }
    }
}

@Composable
private fun MonthlyInspectionsCard(period: String, inspections: Int?, familyCount: Int?, easy: Boolean) {
    val typography = MaterialTheme.typography
    val title: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            "이번 달 든든이 검사 현황", modifier, color = BrandInk,
            style = if (easy) typography.titleLarge else typography.labelLarge, fontWeight = FontWeight.Bold,
        )
    }
    val stats: @Composable (Modifier) -> Unit = { tile ->
        StatTile("검사 횟수", inspections?.let { "${it}회" } ?: "—", tile, easy)
        StatTile("사기 차단/예방", "—", tile, easy)
        StatTile("가족 연결", familyCount?.let { "${it}명" } ?: "—", tile, easy)
    }
    MyPageCard(easy) {
        if (easy) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                title(Modifier)
                Text(period, color = SecondaryInk, style = typography.bodyMedium)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                stats(Modifier.fillMaxWidth())
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                title(Modifier.weight(1f))
                Text(period, color = SecondaryInk, style = typography.labelSmall)
            }
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                stats(Modifier.weight(1f).fillMaxHeight())
            }
        }
        Text(
            "검사는 저장 기록, 가족은 기기 등록 기준",
            color = SecondaryInk,
            style = if (easy) typography.bodyMedium else typography.labelSmall,
        )
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier, easy: Boolean) {
    val typography = MaterialTheme.typography
    val tile = modifier.background(SoftBlue, DundueniDefaultShape)
    if (easy) {
        Row(
            tile.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.weight(1f), color = BrandInk, style = typography.bodyLarge)
            Text(value, color = BrandInk, style = typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    } else {
        Column(
            tile.padding(horizontal = 6.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            Text(label, color = SecondaryInk, textAlign = TextAlign.Center, style = typography.labelSmall)
            Text(value, color = BrandInk, style = typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlanCard(usage: BasicInspectionQuota.Usage?, onUpgrade: () -> Unit, easy: Boolean) {
    val typography = MaterialTheme.typography
    val detailStyle = if (easy) typography.bodyLarge else typography.bodySmall
    val plan: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("현재 이용 중인 플랜", color = SecondaryInk, style = detailStyle)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "든든이 베이직",
                    modifier = Modifier.align(Alignment.CenterVertically),
                    color = BrandInk,
                    style = if (easy) typography.titleLarge else typography.bodyLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "(평생 무료)",
                    modifier = Modifier.align(Alignment.CenterVertically),
                    color = ProtectiveBlue,
                    style = detailStyle,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
    val quota: @Composable (Alignment.Horizontal) -> Unit = { alignment ->
        Column(horizontalAlignment = alignment, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("이번 달 무료 검사", color = SecondaryInk, style = detailStyle)
            Text(
                buildAnnotatedString {
                    withStyle(
                        SpanStyle(
                            color = ProtectiveBlue,
                            fontSize = typography.titleMedium.fontSize,
                            fontWeight = FontWeight.Bold,
                        ),
                    ) {
                        append(usage?.let { "${it.remaining}회" } ?: "—")
                    }
                    append(" / ${BasicInspectionQuota.LIMIT}회")
                },
                color = SecondaryInk,
                style = detailStyle,
            )
            Text("기록 7일 보관", color = SecondaryInk, style = detailStyle)
        }
    }
    MyPageCard(easy, contentPadding = PaddingValues(20.dp)) {
        if (easy || LocalDensity.current.fontScale >= 1.3f) {
            plan(Modifier)
            quota(Alignment.Start)
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                plan(Modifier.weight(1f))
                quota(Alignment.End)
            }
        }
        Row(
            Modifier.fillMaxWidth().clip(DundueniDefaultShape)
                .background(Brush.horizontalGradient(listOf(PrimaryMidnight, Color(0xFF0050CC))))
                .clickable(role = Role.Button, onClick = onUpgrade)
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "PRO",
                        modifier = Modifier.align(Alignment.CenterVertically)
                            .background(SoftBlue, DundueniPillShape)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                        color = BrandInk,
                        style = if (easy) typography.labelLarge else typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "든든이 프로 업그레이드",
                        modifier = Modifier.align(Alignment.CenterVertically),
                        color = Color.White,
                        style = if (easy) typography.titleMedium else typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    "월 4,900원으로 월 100회 AI 검사 & 보호자 연동",
                    color = SoftBlue,
                    style = if (easy) typography.bodyLarge else typography.bodySmall,
                )
                Text(
                    "패밀리 플랜 월 9,900원 (최대 4인) 선택 가능",
                    color = SoftBlue,
                    style = if (easy) typography.bodyMedium else typography.labelSmall,
                )
            }
            Box(
                Modifier.size(if (easy) 44.dp else 40.dp).background(Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = BrandInk)
            }
        }
    }
}

@Composable
private fun SupportCard(easy: Boolean) {
    var selectedItem by rememberSaveable { mutableStateOf<SupportIcon?>(null) }
    val versionLabel = "v${BuildConfig.VERSION_NAME}"
    MyPageCard(easy, contentPadding = PaddingValues(top = if (easy) 20.dp else 16.dp)) {
        Text(
            "안내 및 지원",
            modifier = Modifier.padding(horizontal = 20.dp),
            color = if (easy) BrandInk else SecondaryInk,
            style = if (easy) MaterialTheme.typography.titleLarge else MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Column {
            val divider = Modifier.padding(horizontal = 20.dp)
            SupportRow(stringResource(R.string.support_notice), SupportIcon.NOTICE, easy) { selectedItem = SupportIcon.NOTICE }
            if (easy) HorizontalDivider(divider, color = CanvasSubLayer)
            SupportRow(stringResource(R.string.support_contact), SupportIcon.HEADSET, easy) { selectedItem = SupportIcon.HEADSET }
            if (easy) HorizontalDivider(divider, color = CanvasSubLayer)
            SupportRow(stringResource(R.string.support_terms), SupportIcon.PRIVACY, easy) { selectedItem = SupportIcon.PRIVACY }
            if (easy) HorizontalDivider(divider, color = CanvasSubLayer)
            SupportRow("앱 버전", SupportIcon.INFO, easy, versionLabel) { selectedItem = SupportIcon.INFO }
        }
    }
    val closeSupport = { selectedItem = null }
    when (selectedItem) {
        SupportIcon.NOTICE -> SupportArticlesDialog(closeSupport)
        SupportIcon.HEADSET -> SupportContactDialog(closeSupport)
        SupportIcon.PRIVACY -> TermsAndPrivacyDialog(closeSupport)
        SupportIcon.INFO -> AlertDialog(
            onDismissRequest = closeSupport,
            title = { Text(stringResource(R.string.support_version)) },
            text = {
                Text(stringResource(R.string.support_version_detail, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
            },
            confirmButton = { TextButton(onClick = closeSupport) { Text("확인") } },
        )
        null -> Unit
    }
}

@Composable
private fun SupportRow(
    label: String,
    icon: SupportIcon,
    easy: Boolean,
    versionLabel: String? = null,
    onClick: () -> Unit,
) {
    val typography = MaterialTheme.typography
    Row(
        modifier = Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = if (easy) 64.dp else 48.dp)
            .padding(horizontal = 20.dp, vertical = if (easy) 10.dp else 6.dp),
        horizontalArrangement = Arrangement.spacedBy(if (easy) 12.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SupportGlyph(icon, easy)
        if (easy && versionLabel != null) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, color = BrandInk, style = typography.bodyLarge)
                Text(versionLabel, color = ProtectiveBlue, style = typography.bodyMedium)
            }
        } else {
            Text(
                label,
                modifier = Modifier.weight(1f),
                color = BrandInk,
                style = if (easy) typography.bodyLarge else typography.bodyMedium,
            )
        }
       if (versionLabel == null) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(if (easy) 22.dp else 18.dp),
                tint = SecondaryInk,
            )
        } else if (!easy) {
            Text(versionLabel, color = ProtectiveBlue, style = typography.labelMedium)
        }
    }
}

private enum class SupportIcon { NOTICE, HEADSET, PRIVACY, INFO }

@Composable
private fun SupportGlyph(icon: SupportIcon, easy: Boolean) {
    Canvas(Modifier.size(if (easy) 22.dp else 18.dp)) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            val stroke = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
                drawLine(SecondaryInk, Offset(x1, y1), Offset(x2, y2), stroke.width, stroke.cap)
            }

            when (icon) {
                SupportIcon.NOTICE -> {
                    val speaker = Path().apply {
                        moveTo(2f, 10f)
                        lineTo(7f, 10f)
                        lineTo(13f, 6f)
                        lineTo(13f, 18f)
                        lineTo(7f, 14f)
                        lineTo(2f, 14f)
                        close()
                    }
                    drawPath(speaker, SecondaryInk, style = stroke)
                    line(6f, 14f, 8f, 19f)
                    line(17f, 8f, 20f, 6f)
                    line(18f, 12f, 22f, 12f)
                    line(17f, 16f, 20f, 18f)
                }
                SupportIcon.HEADSET -> {
                    drawArc(SecondaryInk, 180f, 180f, false, Offset(3f, 3f), Size(18f, 18f), style = stroke)
                    val earcups = Path().apply {
                        moveTo(3f, 12f)
                        lineTo(7f, 12f)
                        lineTo(7f, 17f)
                        lineTo(3f, 17f)
                        close()
                        moveTo(21f, 12f)
                        lineTo(17f, 12f)
                        lineTo(17f, 17f)
                        lineTo(21f, 17f)
                        quadraticTo(21f, 21f, 16f, 21f)
                        lineTo(13f, 21f)
                    }
                    drawPath(earcups, SecondaryInk, style = stroke)
                }
                SupportIcon.PRIVACY -> {
                    val shield = Path().apply {
                        moveTo(12f, 2f)
                        lineTo(21f, 6f)
                        lineTo(20f, 13f)
                        quadraticTo(19f, 19f, 12f, 22f)
                        quadraticTo(5f, 19f, 4f, 13f)
                        lineTo(3f, 6f)
                        close()
                    }
                    drawPath(shield, SecondaryInk, style = stroke)
                    drawCircle(SecondaryInk, radius = 3f, center = Offset(11f, 11f), style = stroke)
                    line(13f, 13f, 16f, 16f)
                }
                SupportIcon.INFO -> {
                    drawCircle(SecondaryInk, radius = 10f, center = Offset(12f, 12f), style = stroke)
                    drawCircle(SecondaryInk, radius = 1f, center = Offset(12f, 8f))
                    line(12f, 11f, 12f, 16f)
                }
            }
        }
    }
}

@Composable
private fun MyPageCard(
    easy: Boolean,
    color: Color = Color.White,
    contentPadding: PaddingValues = PaddingValues(if (easy) 20.dp else 16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = color,
        shadowElevation = 1.dp,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(if (easy) 16.dp else 12.dp),
            content = content,
        )
    }
}
