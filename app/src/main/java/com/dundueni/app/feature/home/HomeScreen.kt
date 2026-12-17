package com.dundueni.app.feature.home

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dundueni.app.R
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dundueni.app.BuildConfig
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.feature.history.HistoryRecord
import com.dundueni.app.feature.history.HistoryStore
import kotlinx.coroutines.CancellationException
import com.dundueni.app.feature.analysis.AnalysisFlowDependencies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.dundueni.app.feature.history.toHistoryRecord
import com.dundueni.app.feature.payment.BasicInspectionQuota
import com.dundueni.app.feature.payment.rememberBasicInspectionRemaining
import com.dundueni.app.ui.theme.DundueniDefaultShape
import com.dundueni.app.ui.theme.DundueniDimens
import com.dundueni.app.ui.theme.ProtectiveBlue
import com.dundueni.app.ui.theme.BrandInk
import com.dundueni.app.ui.theme.PageBackground
import com.dundueni.app.ui.theme.SubtleSurface
import com.dundueni.app.ui.theme.SecondaryInk
import com.dundueni.app.ui.theme.SoftBlue
import com.dundueni.app.ui.theme.CautionInk
import com.dundueni.app.ui.theme.Danger
import com.dundueni.app.ui.theme.SafeInk
import com.dundueni.app.ui.theme.SoftCaution
import com.dundueni.app.ui.theme.SoftDanger
import com.dundueni.app.ui.theme.SoftSafe
import com.dundueni.app.ui.component.DundueniButton
import com.dundueni.app.ui.component.DundueniButtonType
import com.dundueni.app.ui.theme.LocalEasyMode

private val HomeBackground = PageBackground
private val HomeBlue = ProtectiveBlue
private val HomePaleBlue = SoftBlue
private val HomeInk = BrandInk
private val HomeMuted = SecondaryInk
private val HomeBorder = Color(0xFFE9ECF2)
private val FloatingOffGradient = Brush.linearGradient(listOf(Color.White, Color(0xFFE6E7EA), Color.White))

@Composable
fun HomeScreen(
    floatingButtonEnabled: Boolean,
    onFloatingButtonChange: (Boolean) -> Unit,
    onScreenScan: () -> Unit,
    onImageScan: () -> Unit,
    onTextScan: () -> Unit,
    onPhoneScan: () -> Unit,
    onNotifications: () -> Unit,
    onMembership: () -> Unit,
    onViewAllHistory: () -> Unit,
    onRecentHistory: (String) -> Unit = {},
    onNavigationSelected: (HomeDestination) -> Unit,
) {
    val context = LocalContext.current
    val easy = LocalEasyMode.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val realHistory = BuildConfig.ANALYSIS_API_MODE.trim().equals("REAL", ignoreCase = true)
    val sessionRevision = AuthSessionRuntime.sessionRevision.collectAsStateWithLifecycle().value
    val owner = remember(context, sessionRevision) { AuthSessionRuntime.owner(context) }
    var recentRevision by remember { mutableIntStateOf(0) }
    var recentHistory by remember(context, sessionRevision, recentRevision) {
        mutableStateOf<Result<List<HistoryRecord>>?>(null)
    }
    LaunchedEffect(context, sessionRevision, recentRevision) {
        val requestRevision = sessionRevision
        val fetched = try {
            Result.success(withContext(Dispatchers.IO) {
                if (realHistory) {
                    AnalysisFlowDependencies.createHistoryRepository(context, owner).list(limit = 2)
                        .items.map { it.toHistoryRecord() }
                } else {
                    HistoryStore.forAccount(context).read().take(2)
                }
            })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
        if (AuthSessionRuntime.sessionRevision.value == requestRevision) recentHistory = fetched
    }
    fun retryRecent() { recentRevision++ }
    val openRecent: (String) -> Unit = { id ->
        if (AuthSessionRuntime.sessionRevision.value == sessionRevision) onRecentHistory(id)
    }
    val remainingInspections = rememberBasicInspectionRemaining()
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                recentRevision++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        containerColor = HomeBackground,
        bottomBar = { HomeBottomNavigation(HomeDestination.HOME, onNavigationSelected) },
    ) { contentPadding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(contentPadding),
        ) {
            HomeHeader(
                onNotifications = onNotifications,
                onSettings = { onNavigationSelected(HomeDestination.SETTINGS) },
            )
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp).padding(top = 14.dp, bottom = 22.dp),
            ) {
                if (easy) {
                    EasyHomeContent(
                        floatingButtonEnabled, onFloatingButtonChange,
                        onScreenScan, onImageScan, onTextScan, onPhoneScan,
                        onViewAllHistory, recentHistory, openRecent, ::retryRecent,
                        remainingInspections, onMembership, { onNavigationSelected(HomeDestination.CONSULTATION) },
                    )
                } else {
                FloatingHeroCard(floatingButtonEnabled, onFloatingButtonChange)
                Spacer(Modifier.height(24.dp))
                SectionTitle("빠른 검사")
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickScanCard("screen", "AI 화면\n검사", Modifier.weight(1f), onScreenScan)
                    QuickScanCard("image", "이미지\n검사", Modifier.weight(1f), onImageScan)
                    QuickScanCard("text", "문자\n검사", Modifier.weight(1f), onTextScan)
                    QuickScanCard("phone", "전화번호\n검사", Modifier.weight(1f), onPhoneScan)
                }
                Spacer(Modifier.height(24.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("최근 검사", Modifier.weight(1f))
                    Surface(onClick = onViewAllHistory, color = Color.Transparent) {
                        Text("전체 기록 보기 ›", color = HomeBlue, fontSize = 12.sp, modifier = Modifier.padding(6.dp))
                    }
                }
                Spacer(Modifier.height(9.dp))
                RecentHistoryCard(recentHistory, openRecent, ::retryRecent)
                Spacer(Modifier.height(22.dp))
                SectionTitle("이번 달 화면·이미지 검사")
                Spacer(Modifier.height(10.dp))
                Surface(shape = RoundedCornerShape(16.dp), color = Color.White, shadowElevation = 1.dp) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("베이직", modifier = Modifier.weight(1f), color = HomeInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            if (remainingInspections != null) {
                                Text("$remainingInspections/${BasicInspectionQuota.LIMIT}회", color = HomeBlue, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = onMembership,
                            modifier = Modifier.fillMaxWidth().height(DundueniDimens.ButtonHeight),
                            shape = DundueniDefaultShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = HomeBlue,
                                contentColor = MaterialTheme.colorScheme.onSecondary,
                            ),
                        ) {
                            Text("업그레이드", style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                SafetyTipCard()
                Spacer(Modifier.height(18.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotificationsScreen(onBack: () -> Unit) {
    Scaffold(
        containerColor = HomeBackground,
        topBar = {
            TopAppBar(
                title = { Text("알림", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로가기")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SubtleSurface,
                    titleContentColor = HomeInk,
                    navigationIconContentColor = HomeInk,
                ),
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
            val typography = MaterialTheme.typography
            Text(
                "알림이 없습니다.",
                color = HomeMuted,
                style = if (LocalEasyMode.current) typography.bodyLarge else typography.bodyMedium,
            )
        }
    }
}

enum class HomeDestination { HOME, REPORT, CONSULTATION, MY_SHELTER, SETTINGS, FAMILY_SHARE }

@Composable
private fun HomeHeader(
    onNotifications: () -> Unit,
    onSettings: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxWidth().height(72.dp).background(Color.White),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.dundeuni_logo_wordmark),
            contentDescription = "든든이",
            modifier = Modifier.width(93.dp).height(56.dp),
            contentScale = ContentScale.Fit,
        )
        Row(
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HeaderAction("알림", "notification", onNotifications)
            HomeSettingsButton(onClick = onSettings)
        }
    }
}

@Composable
internal fun HomeSettingsButton(onClick: () -> Unit) {
    HeaderAction("설정", "settings", onClick)
}

@Composable
private fun HeaderAction(label: String, icon: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = Color.Transparent,
        shape = CircleShape,
        modifier = Modifier.size(DundueniDimens.MinTouchSize).semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) { HomeGlyph(icon, HomeInk, Modifier.size(25.dp)) }
    }
}

@Composable
private fun FloatingHeroCard(enabled: Boolean, onEnabledChange: (Boolean) -> Unit) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().background(
                if (enabled) Brush.linearGradient(listOf(Color.White, Color(0xFFEAF0FF), Color.White))
                else FloatingOffGradient,
            ).padding(horizontal = 22.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(if (enabled) R.drawable.dundeuni_mascot_wink else R.drawable.dundeuni_mascot_sleep),
                contentDescription = if (enabled) "윙크하는 든든이 캐릭터" else "잠든 든든이 캐릭터",
                modifier = Modifier.size(118.dp),
                contentScale = ContentScale.Fit,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                if (enabled) "든든이가 켜져 있어요" else "든든이가 꺼져 있어요",
                color = HomeBlue,
                fontSize = 23.sp,
                lineHeight = 29.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(7.dp))
            Text(
                "다른 앱을 사용하다 의심되는 순간,\n화면 옆 든든이 버튼을 눌러보세요.",
                color = Color(0xFF4D515A),
                fontSize = 13.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .border(1.dp, HomeBorder, RoundedCornerShape(16.dp))
                    .padding(horizontal = 13.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("화면 위 플로팅 버튼", modifier = Modifier.weight(1f),
                    color = HomeInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = enabled,
                    onCheckedChange = onEnabledChange,
                    colors = SwitchDefaults.colors(checkedTrackColor = ProtectiveBlue),
                    modifier = Modifier.semantics { contentDescription = if (enabled) "화면 위 플로팅 버튼 숨기기" else "화면 위 플로팅 버튼 띄우기" },
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, color = HomeInk, fontSize = if (LocalEasyMode.current) 19.sp else 16.sp, fontWeight = FontWeight.Bold)
}

@Composable
internal fun QuickScanCard(icon: String, label: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(108.dp),
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        shadowElevation = 1.dp,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(HomePaleBlue),
                contentAlignment = Alignment.Center,
            ) {
                HomeGlyph(icon, HomeBlue, Modifier.size(22.dp))
            }
            Spacer(Modifier.height(8.dp))
            Text(label, color = HomeInk, fontSize = 11.sp, lineHeight = 15.sp, textAlign = TextAlign.Center, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
internal fun RecentHistoryCard(
    history: Result<List<HistoryRecord>>?,
    onRecord: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val records = history?.getOrNull().orEmpty()
    Surface(shape = RoundedCornerShape(17.dp), color = Color.White, shadowElevation = 1.dp) {
        if (records.isEmpty()) {
            val easy = LocalEasyMode.current
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(min = if (easy) 92.dp else 64.dp).padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                val message = when {
                    history == null -> "최근 검사 기록을 불러오는 중이에요"
                    history.isFailure -> "최근 검사 기록을 불러오지 못했어요"
                    else -> "아직 저장된 검사 기록이 없어요"
                }
                Text(message, color = HomeMuted, fontSize = if (easy) 18.sp else 13.sp)
                if (history?.isFailure == true) {
                    TextButton(onClick = onRetry) { Text("다시 시도") }
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                records.forEachIndexed { index, record ->
                    RecentHistoryRow(record, onRecord)
                    if (index < records.lastIndex) Spacer(Modifier.fillMaxWidth().height(1.dp).background(HomeBorder))
                }
            }
        }
    }
}

@Composable
private fun RecentHistoryRow(record: HistoryRecord, onRecord: (String) -> Unit) {
    val hasOutcome = record.status == null || record.status == "COMPLETED"
    val risk = if (hasOutcome) record.riskLevel.name else "UNKNOWN"
    val badge = when (record.status) {
        "QUEUED", "ANALYZING" -> "분석 중"
        "FAILED" -> "분석 실패"
        else -> when (risk) {
            "DANGER" -> "위험"
            "CAUTION" -> "주의"
            "SAFE" -> "안전"
            else -> record.aiScore?.takeIf { hasOutcome }?.let { "AI 생성 ${it.toInt()}%" } ?: "판정 미확정"
        }
    }
    val badgeColor = when (risk) {
        "DANGER" -> SoftDanger
        "CAUTION" -> SoftCaution
        "SAFE" -> SoftSafe
        else -> Color(0xFFE6E4FF)
    }
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onRecord(record.id) }.heightIn(min = 77.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(badgeColor), contentAlignment = Alignment.Center) {
            HomeGlyph(if (record.aiScore != null) "robot" else "warning", badgeTextColor(risk), Modifier.size(23.dp))
        }
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(record.title, color = HomeInk, fontSize = if (LocalEasyMode.current) 18.sp else 14.sp, fontWeight = FontWeight.Medium)
            Text(DateUtils.getRelativeTimeSpanString(record.savedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(), color = Color(0xFF737984), fontSize = if (LocalEasyMode.current) 16.sp else 11.sp)
        }
        Text(badge, color = badgeTextColor(risk), fontSize = if (LocalEasyMode.current) 16.sp else 11.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(CircleShape).background(badgeColor).padding(horizontal = 11.dp, vertical = 6.dp))
    }
}

private fun badgeTextColor(risk: String) = when (risk.uppercase()) {
    "DANGER" -> Danger
    "CAUTION" -> CautionInk
    "SAFE" -> SafeInk
    else -> Color(0xFF3F35C8)
}

@Composable
private fun SafetyTipCard() {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xFFEDF2FF))
            .padding(horizontal = 17.dp, vertical = 17.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(38.dp).clip(CircleShape).background(Color(0xFFDCE5FF)), contentAlignment = Alignment.Center) {
            HomeGlyph("bulb", HomeBlue, Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text("문자나 메신저로 온 알 수 없는 내용은 든든이로 먼저 확인하세요.", color = Color(0xFF525966), fontSize = 12.sp, lineHeight = 18.sp)
    }
}

@Composable
fun HomeBottomNavigation(
    selectedDestination: HomeDestination?,
    onNavigationSelected: (HomeDestination) -> Unit,
) {
    val easy = LocalEasyMode.current
    val items = if (easy) listOf(
        Triple(HomeDestination.HOME, "protect", "홈"),
        Triple(HomeDestination.REPORT, "history", "검사기록"),
        Triple(HomeDestination.MY_SHELTER, "profile", "마이페이지"),
    ) else listOf(
        Triple(HomeDestination.HOME, "home", "홈"),
        Triple(HomeDestination.REPORT, "report", "검사 기록"),
        Triple(HomeDestination.FAMILY_SHARE, "chat", "가족 공유"),
        Triple(HomeDestination.MY_SHELTER, "profile", "마이페이지"),
    )
    LaunchedEffect(easy, selectedDestination) {
        if (easy && selectedDestination != null && items.none { it.first == selectedDestination }) {
            onNavigationSelected(HomeDestination.HOME)
        }
    }
    NavigationBar(containerColor = Color.White, tonalElevation = if (easy) 0.dp else 3.dp, windowInsets = WindowInsets.navigationBars) {
        items.forEach { (destination, icon, label) ->
            val selected = destination == selectedDestination
            NavigationBarItem(
                selected = selected,
                onClick = { onNavigationSelected(destination) },
                modifier = Modifier.weight(1f).heightIn(min = if (easy) 72.dp else 0.dp),
                icon = { HomeGlyph(icon, if (easy) {
                    if (selected) HomeBlue else HomeMuted
                } else if (selected) HomeInk else Color(0xFF9BA0A8), Modifier.size(if (easy) 28.dp else 24.dp)) },
                label = {
                    Text(
                        label,
                        fontSize = if (easy) 18.sp else 12.sp,
                        lineHeight = if (easy) 26.sp else 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = if (easy) HomeBlue else HomeInk,
                    selectedTextColor = if (easy) HomeBlue else HomeInk,
                    indicatorColor = if (easy) HomePaleBlue else Color.Transparent,
                    unselectedIconColor = if (easy) HomeMuted else Color(0xFF9BA0A8),
                    unselectedTextColor = if (easy) HomeMuted else Color(0xFF9BA0A8),
                ),
            )
        }
    }
}

@Composable
private fun HomeGlyph(name: String, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val sx = size.width / 24f
        val sy = size.height / 24f
        fun p(x: Float, y: Float) = Offset(x * sx, y * sy)
        val stroke = Stroke(width = 2f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (name) {
            "protect" -> {
                val shield = Path().apply {
                    moveTo(12f*sx, 2f*sy); lineTo(20f*sx, 5f*sy); lineTo(19f*sx, 13f*sy)
                    cubicTo(18f*sx, 18f*sy, 15f*sx, 21f*sy, 12f*sx, 22f*sy)
                    cubicTo(9f*sx, 21f*sy, 6f*sx, 18f*sy, 5f*sx, 13f*sy)
                    lineTo(4f*sx, 5f*sy); close()
                }
                drawPath(shield, color, style = stroke)
            }
            "history" -> {
                drawArc(color, -140f, 300f, false, p(3f, 3f), Size(18f*sx, 18f*sy), style = stroke)
                val arrow = Path().apply { moveTo(2f*sx, 3f*sy); lineTo(2f*sx, 9f*sy); lineTo(8f*sx, 9f*sy) }
                drawPath(arrow, color, style = stroke)
                drawLine(color, p(12f, 7f), p(12f, 12f), strokeWidth = 2f*sx, cap = StrokeCap.Round)
                drawLine(color, p(12f, 12f), p(16f, 15f), strokeWidth = 2f*sx, cap = StrokeCap.Round)
            }
            "home" -> {
                val path = Path().apply { moveTo(3f*sx, 10f*sy); lineTo(12f*sx, 3f*sy); lineTo(21f*sx, 10f*sy); lineTo(19f*sx, 10f*sy); lineTo(19f*sx, 21f*sy); lineTo(5f*sx, 21f*sy); lineTo(5f*sx, 10f*sy); close() }
                drawPath(path, color, style = stroke)
                drawLine(color, p(10f, 21f), p(10f, 15f), strokeWidth = 2f*sx)
                drawLine(color, p(10f, 15f), p(14f, 15f), strokeWidth = 2f*sx)
                drawLine(color, p(14f, 15f), p(14f, 21f), strokeWidth = 2f*sx)
            }
            "report" -> {
                drawRoundRect(color, p(5f, 3f), Size(14f*sx, 18f*sy), cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f*sx), style = stroke)
                listOf(8f, 12f, 16f).forEach { drawLine(color, p(8f, it), p(15f, it), strokeWidth = 1.6f*sx) }
                drawLine(color, p(16f, 19f), p(21f, 14f), strokeWidth = 2f*sx, cap = StrokeCap.Round)
            }
            "chat" -> {
                val largeBubble = Path().apply {
                    moveTo(7f * sx, 10f * sy)
                    cubicTo(7f * sx, 0f * sy, 22f * sx, 0f * sy, 22f * sx, 9f * sy)
                    cubicTo(22f * sx, 11f * sy, 21f * sx, 13f * sy, 19.5f * sx, 14f * sy)
                    lineTo(20.5f * sx, 17f * sy)
                    lineTo(16f * sx, 15.5f * sy)
                    quadraticBezierTo(14.5f * sx, 16f * sy, 13f * sx, 15.5f * sy)
                }
                val smallBubble = Path().apply {
                    moveTo(5f * sx, 19f * sy)
                    cubicTo(3f * sx, 18.2f * sy, 2f * sx, 16.8f * sy, 2f * sx, 15f * sy)
                    cubicTo(2f * sx, 8.6f * sy, 13f * sx, 8.6f * sy, 13f * sx, 15f * sy)
                    cubicTo(13f * sx, 18f * sy, 10.4f * sx, 20f * sy, 7.4f * sx, 19.7f * sy)
                    lineTo(3.8f * sx, 21.5f * sy)
                    close()
                }
                drawPath(largeBubble, color, style = stroke)
                drawPath(smallBubble, color, style = stroke)
            }
            "profile" -> {
                drawCircle(color, 4f*sx, p(12f, 7f), style = stroke)
                drawArc(color, 190f, 160f, false, p(3f, 12f), Size(18f*sx, 12f*sy), style = stroke)
            }
            "notification" -> {
                val bell = Path().apply { moveTo(5f*sx, 17f*sy); lineTo(7f*sx, 15f*sy); lineTo(7f*sx, 10f*sy); cubicTo(7f*sx, 3f*sy, 17f*sx, 3f*sy, 17f*sx, 10f*sy); lineTo(17f*sx, 15f*sy); lineTo(19f*sx, 17f*sy); close() }
                drawPath(bell, color, style = stroke)
                drawLine(color, p(5f,17f), p(19f,17f), strokeWidth = 2f*sx, cap = StrokeCap.Round)
                drawArc(color, 0f, 180f, false, p(9f,17f), Size(6f*sx, 5f*sy), style = stroke)
            }
            "settings" -> {
                val gear = Path()
                val toothProfile = listOf(7.2f, 7.2f, 9.8f, 9.8f, 9.8f, 9.8f, 7.2f, 7.2f)
                toothProfile.forEachIndexed { index, radiusStep ->
                    val angle = (index * (Math.PI / 32.0)) - Math.PI / 2.0
                    val radius = radiusStep * sx
                    val x = size.width / 2f + kotlin.math.cos(angle).toFloat() * radius
                    val y = size.height / 2f + kotlin.math.sin(angle).toFloat() * radius
                    if (index == 0) gear.moveTo(x, y) else gear.lineTo(x, y)
                }
                // Eight broad teeth make the icon read as a gear instead of a sun or target.
                for (tooth in 1 until 8) {
                    toothProfile.forEachIndexed { index, radiusStep ->
                        val profileIndex = tooth * toothProfile.size + index
                        val angle = (profileIndex * (Math.PI / 32.0)) - Math.PI / 2.0
                        val radius = radiusStep * sx
                        gear.lineTo(
                            size.width / 2f + kotlin.math.cos(angle).toFloat() * radius,
                            size.height / 2f + kotlin.math.sin(angle).toFloat() * radius,
                        )
                    }
                }
                gear.close()
                drawPath(gear, color, style = stroke)
                drawCircle(color, 2.8f * sx, p(12f, 12f), style = stroke)
            }
            "screen" -> {
                drawLine(color, p(4f,9f), p(4f,5f), strokeWidth = 2f*sx); drawLine(color, p(4f,5f), p(8f,5f), strokeWidth = 2f*sx)
                drawLine(color, p(16f,5f), p(20f,5f), strokeWidth = 2f*sx); drawLine(color, p(20f,5f), p(20f,9f), strokeWidth = 2f*sx)
                drawLine(color, p(4f,15f), p(4f,19f), strokeWidth = 2f*sx); drawLine(color, p(4f,19f), p(8f,19f), strokeWidth = 2f*sx)
                drawLine(color, p(16f,19f), p(20f,19f), strokeWidth = 2f*sx); drawLine(color, p(20f,19f), p(20f,15f), strokeWidth = 2f*sx)
                drawLine(color, p(8f,12f), p(16f,12f), strokeWidth = 2f*sx)
            }
            "image" -> {
                drawRoundRect(color, p(3f,4f), Size(17f*sx,16f*sy), cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f*sx), style = stroke)
                drawCircle(color, 2f*sx, p(9f,9f))
                val mountain = Path().apply { moveTo(5f*sx,17f*sy); lineTo(10f*sx,12f*sy); lineTo(13f*sx,15f*sy); lineTo(16f*sx,11f*sy); lineTo(20f*sx,16f*sy) }
                drawPath(mountain, color, style = stroke)
                drawCircle(color, 3.5f*sx, p(19f,18f), style = stroke)
                drawLine(color, p(21.5f,20.5f), p(23f,22f), strokeWidth = 1.8f*sx, cap = StrokeCap.Round)
            }
            "text" -> {
                drawRoundRect(color, p(3f,4f), Size(18f*sx,15f*sy), cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f*sx), style = stroke)
                val tail = Path().apply { moveTo(7f*sx,19f*sy); lineTo(7f*sx,16f*sy); lineTo(4f*sx,19f*sy) }
                drawPath(tail, color, style = stroke)
                listOf(8f, 12f, 16f).forEach { drawLine(color, p(6f,it), p(17f,it), strokeWidth = 1.4f*sx) }
            }
            "warning" -> {
                val triangle = Path().apply { moveTo(12f*sx,3f*sy); lineTo(22f*sx,20f*sy); lineTo(2f*sx,20f*sy); close() }
                drawPath(triangle, color, style = stroke)
                drawLine(color, p(12f,9f), p(12f,14f), strokeWidth = 2f*sx, cap = StrokeCap.Round)
                drawCircle(color, 1f*sx, p(12f,17f))
            }
            "robot" -> {
                drawRoundRect(color, p(4f,7f), Size(16f*sx,13f*sy), cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f*sx), style = stroke)
                drawLine(color, p(12f,4f), p(12f,7f), strokeWidth = 2f*sx)
                drawCircle(color, 1f*sx, p(12f,3f)); drawCircle(color, 1f*sx, p(9f,12f)); drawCircle(color, 1f*sx, p(15f,12f))
                drawLine(color, p(8f,17f), p(16f,17f), strokeWidth = 1.5f*sx)
            }
            "bulb" -> {
                drawCircle(color, 7f*sx, p(12f,10f), style = stroke)
                drawLine(color, p(9f,17f), p(15f,17f), strokeWidth = 2f*sx, cap = StrokeCap.Round)
                drawLine(color, p(10f,20f), p(14f,20f), strokeWidth = 2f*sx, cap = StrokeCap.Round)
                drawLine(color, p(12f,1f), p(12f,3f), strokeWidth = 1.8f*sx)
            }
            "link" -> {
                drawRoundRect(color, p(3f,5f), Size(18f*sx,14f*sy), cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f*sx), style = stroke)
                drawLine(color, p(8f,12f), p(16f,12f), strokeWidth = 2f*sx, cap = StrokeCap.Round)
                drawLine(color, p(12f,8f), p(12f,16f), strokeWidth = 2f*sx, cap = StrokeCap.Round)
            }
            "phone" -> {
                drawRoundRect(color, p(5f,2f), Size(14f*sx,20f*sy), cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f*sx), style = stroke)
                drawLine(color, p(10f,4f), p(14f,4f), strokeWidth = 2f*sx, cap = StrokeCap.Round)
                drawCircle(color, 1f*sx, p(12f,18f))
            }
        }
    }
}

@Composable
private fun EasyHomeContent(
    enabled: Boolean, onEnabledChange: (Boolean) -> Unit,
    onScreen: () -> Unit, onImage: () -> Unit,
    onText: () -> Unit, onPhone: () -> Unit, onHistory: () -> Unit,
    history: Result<List<HistoryRecord>>?, onRecord: (String) -> Unit, onRetry: () -> Unit,
    remaining: Int?, onMembership: () -> Unit, onEasyConsultation: () -> Unit,
) {
    Surface(color = HomePaleBlue, shape = RoundedCornerShape(16.dp)) {
        Text("쉬운 모드 켜짐 · 큰 글씨와 큰 버튼", Modifier.fillMaxWidth().padding(16.dp),
            color = HomeBlue, fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)
    }
    Spacer(Modifier.height(20.dp))
    Surface(color = Color.White, shape = RoundedCornerShape(24.dp)) {
        val background = if (enabled) Modifier else Modifier.background(FloatingOffGradient)
        Column(Modifier.fillMaxWidth().then(background).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (enabled) "화면 도우미 켜짐" else "화면 도우미 꺼짐", color = HomeBlue, fontSize = 18.sp)
                    Text("의심되는 화면을\n든든이로 확인하세요", color = HomeInk,
                        fontSize = 24.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
                }
                Image(
                    painterResource(if (enabled) R.drawable.dundeuni_mascot_confident else R.drawable.dundeuni_mascot_sleep),
                    null,
                    Modifier.size(80.dp),
                )
            }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(HomePaleBlue).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("화면 위 도우미 버튼", Modifier.weight(1f), color = HomeInk, fontSize = 18.sp)
                Switch(checked = enabled, onCheckedChange = onEnabledChange,
                    modifier = Modifier.semantics { contentDescription = "화면 위 도우미 버튼" },
                    colors = SwitchDefaults.colors(checkedTrackColor = HomeBlue))
            }
        }
    }
    Spacer(Modifier.height(24.dp))
    SectionTitle("간편 빠른 검사")
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        EasyScanCard("screen", "화면 즉시 검사", "보고 있는 화면 분석", Modifier.weight(1f), onScreen)
        EasyScanCard("image", "이미지 검사", "받은 사진 확인", Modifier.weight(1f), onImage)
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        EasyScanCard("text", "문자·글 검사", "의심 문구 붙여넣기", Modifier.weight(1f), onText)
        EasyScanCard("phone", "전화번호 검사", "모르는 전화번호 확인", Modifier.weight(1f), onPhone)
    }
    Spacer(Modifier.height(20.dp))
    Surface(color = HomePaleBlue, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("어려우실 땐 혼자 고민하지 마세요", color = HomeInk, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("믿을 수 있는 사람과 함께 확인하세요.", color = HomeMuted, fontSize = 18.sp, lineHeight = 26.sp)
            DundueniButton(text = "맞춤 상담", onClick = onEasyConsultation, modifier = Modifier.fillMaxWidth())
        }
    }
    Spacer(Modifier.height(24.dp))
    SectionTitle("최근 검사 기록")
    TextButton(onClick = onHistory, modifier = Modifier.heightIn(min = 48.dp)) {
        Text("전체 기록 보기 ›", fontSize = 18.sp, color = HomeBlue)
    }
    RecentHistoryCard(history, onRecord, onRetry)
    Spacer(Modifier.height(20.dp))
    if (remaining != null) {
        Text("이번 달 남은 화면·이미지 검사 $remaining/${BasicInspectionQuota.LIMIT}회", color = HomeInk, fontSize = 20.sp)
        Spacer(Modifier.height(12.dp))
    }
    DundueniButton(text = "업그레이드", onClick = onMembership, modifier = Modifier.fillMaxWidth(), type = DundueniButtonType.SECONDARY)
}

@Composable
private fun EasyScanCard(icon: String, title: String, description: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = modifier, color = Color.White, shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(18.dp).heightIn(min = 140.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(HomePaleBlue), contentAlignment = Alignment.Center) {
                HomeGlyph(icon, HomeBlue, Modifier.size(28.dp))
            }
            Text(title, color = HomeInk, fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
            Text(description, color = HomeMuted, fontSize = 16.sp, lineHeight = 24.sp)
        }
    }
}
