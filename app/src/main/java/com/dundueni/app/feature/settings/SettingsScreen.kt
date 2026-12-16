package com.dundueni.app.feature.settings

import android.content.Context
import com.dundueni.app.feature.phone.dialPhone
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.dundueni.app.ui.theme.LocalEasyMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dundueni.app.BuildConfig
import com.dundueni.app.data.auth.HistoryMaterialConsent
import com.dundueni.app.feature.analysis.HistoryMaterialConsentDialog
import com.dundueni.app.data.auth.AccountPreferences
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.feature.analysis.AnalysisFlowDependencies
import com.dundueni.app.feature.auth.TermsHeader
import com.dundueni.app.R
import com.dundueni.app.ui.component.TermsAndPrivacyDialog
import com.dundueni.app.feature.floatingbutton.FloatingButtonPreferences
import com.dundueni.app.feature.floatingbutton.FloatingButtonManager
import com.dundueni.app.feature.floatingbutton.view.FloatingButtonView
import com.dundueni.app.feature.history.HistoryStore
import com.dundueni.app.feature.home.HomeDestination
import com.dundueni.app.feature.support.SupportContactDialog
import com.dundueni.app.ui.theme.BrandInk
import com.dundueni.app.ui.theme.DundueniFont
import com.dundueni.app.ui.theme.PageBackground
import com.dundueni.app.ui.theme.ProtectiveBlue
import com.dundueni.app.ui.theme.SecondaryInk
import com.dundueni.app.ui.theme.SoftBlue
import com.dundueni.app.ui.component.DundueniButton
import com.dundueni.app.ui.component.DundueniButtonType
import com.dundueni.app.ui.component.dundueniOutlinedTextFieldColors
import com.dundueni.app.feature.phone.PhoneInputValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private val Bg = PageBackground
private val Blue = ProtectiveBlue
private val Ink = BrandInk
private val Muted = SecondaryInk
private val Pale = SoftBlue

private const val OPEN_SOURCE_LICENSES_TITLE = "오픈소스 라이선스"
private val OpenSourceLicenses = listOf(
    "AndroidX Core KTX" to "Apache License 2.0",
    "AndroidX Activity Compose" to "Apache License 2.0",
    "AndroidX Lifecycle" to "Apache License 2.0",
    "Jetpack Compose UI" to "Apache License 2.0",
    "Jetpack Compose Material 3" to "Apache License 2.0",
    "Retrofit" to "Apache License 2.0",
    "Retrofit Gson Converter" to "Apache License 2.0",
    "Gson" to "Apache License 2.0",
    "OkHttp" to "Apache License 2.0",
)

internal const val FAMILY_CONTACTS_KEY = "family_contacts"

internal fun com.dundueni.app.data.auth.AccountPreferences.readFamilyContacts(): List<Pair<String, String>>? {
    val stored = read(FAMILY_CONTACTS_KEY) ?: return null
    val array = try {
        JSONArray(stored)
    } catch (_: JSONException) {
        return null
    }
    return (0 until array.length()).mapNotNull { index ->
        val row = array.optJSONObject(index) ?: return@mapNotNull null
        val name = row.opt("name") as? String ?: return@mapNotNull null
        val phone = row.opt("phone") as? String ?: return@mapNotNull null
        guardianContact(name, phone)
    }
}

private fun guardianContact(name: String, phone: String): Pair<String, String>? =
    (name.trim() to phone.trim()).takeIf {
        name.isNotBlank() && PhoneInputValidator.normalize(phone) != null
    }

internal class HistoryDeletionViewModel : ViewModel() {
    data class Feedback(val owner: String, val title: String, val message: String)

    var deleting by mutableStateOf(false)
        private set
    var feedback by mutableStateOf<Feedback?>(null)
        private set

    fun dismissFeedback() {
        feedback = null
    }

    fun delete(context: Context, owner: String) {
        if (deleting) return
        deleting = true
        feedback = null
        val application = context.applicationContext
        viewModelScope.launch {
            try {
                feedback = withContext(Dispatchers.IO) {
                    val userId = AuthSessionRuntime.boundStore(application, owner).read()
                        ?.userId?.takeIf(String::isNotBlank)
                        ?: return@withContext Feedback(owner, "삭제 실패", "다시 로그인한 뒤 검사 기록 삭제를 시도해 주세요.")
                    val store = HistoryStore.forAccount(application, AccountPreferences(application, userId))
                    AnalysisFlowDependencies.createHistoryRepository(application, owner).deleteAll()
                    if (runCatching { store.clear() }.getOrDefault(false)) {
                        Feedback(owner, "삭제 완료", "현재 계정의 서버와 기기 내 검사 기록을 모두 삭제했어요.")
                    } else {
                        Feedback(owner, "일부 삭제 완료", "서버 검사 기록은 삭제했지만 기기 내 기록을 지우지 못했어요. 다시 시도해 주세요.")
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                feedback = Feedback(owner, "삭제 실패", "서버 검사 기록 삭제를 확인하지 못했어요. 기기 내 기록 삭제는 보류됐어요. 다시 시도해 주세요.")
            } finally {
                deleting = false
            }
        }
    }
}

@Composable
internal fun SettingsScreen(
    onNavigationSelected: (HomeDestination) -> Unit,
    owner: String? = null,
    historyDeletion: HistoryDeletionViewModel? = null,
) {
    val context = LocalContext.current
    val preview = LocalInspectionMode.current
    if (!preview) {
        DisposableEffect(Unit) {
            FloatingButtonManager.suspendForActivity("settings")
            onDispose { FloatingButtonManager.resumeForActivity("settings") }
        }
    }
    val prefs = remember { context.getSharedPreferences(FloatingButtonPreferences.PREFERENCES_NAME, Context.MODE_PRIVATE) }
    val account = remember(context) { if (preview) null else com.dundueni.app.data.auth.AccountPreferences.current(context) }
    val initialButtonSize = remember { prefs.getString(FloatingButtonPreferences.KEY_SIZE, "보통") ?: "보통" }
    val initialEdgeSnap = remember { prefs.getBoolean("edge_snap", true) }
    val initialOpacity = remember { prefs.getFloat(FloatingButtonPreferences.KEY_OPACITY, .85f) }
    val initialFontSize = remember { FloatingButtonPreferences.readFontSize(prefs) }
    val initialHaptics = remember { prefs.getBoolean(FloatingButtonPreferences.KEY_HAPTICS, true) }
    val initialLocalBackup = remember { prefs.getBoolean("local_backup", true) }
    var buttonSize by remember { mutableStateOf(initialButtonSize) }
    var appliedButtonSize by remember { mutableStateOf(initialButtonSize) }
    var edgeSnap by remember { mutableStateOf(initialEdgeSnap) }
    var appliedEdgeSnap by remember { mutableStateOf(initialEdgeSnap) }
    var opacity by remember { mutableFloatStateOf(initialOpacity) }
    var appliedOpacity by remember { mutableFloatStateOf(initialOpacity) }
    var fontSize by remember { mutableStateOf(initialFontSize) }
    var appliedFontSize by remember { mutableStateOf(initialFontSize) }
    var haptics by remember { mutableStateOf(initialHaptics) }
    var appliedHaptics by remember { mutableStateOf(initialHaptics) }
    var localBackup by remember { mutableStateOf(initialLocalBackup) }
    var appliedLocalBackup by remember { mutableStateOf(initialLocalBackup) }
    var showClear by remember(owner) { mutableStateOf(false) }
    var materialSetting by remember(owner) { mutableStateOf<HistoryMaterialConsent?>(null) }
    var materialRevision by remember(owner) { mutableIntStateOf(0) }
    if (owner != null) materialSetting?.let { kind ->
        HistoryMaterialConsentDialog(kind, owner, onClose = { materialSetting = null }) {
            materialSetting = null
            materialRevision++
        }
    }
    val deletingHistory = historyDeletion?.deleting == true
    val historyFeedback = historyDeletion?.feedback?.takeIf { it.owner == owner }
    var showOpenSourceLicenses by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showTerms by rememberSaveable { mutableStateOf(false) }
    var showSupportContact by rememberSaveable { mutableStateOf(false) }
    var family by remember {
        mutableStateOf(runCatching { account?.readFamilyContacts().orEmpty() }.getOrDefault(emptyList()))
    }
    var appliedFamily by remember { mutableStateOf(family) }
    var familyDialog by remember { mutableStateOf(false) }
    var editingFamily by remember { mutableIntStateOf(-1) }
    var familyName by remember { mutableStateOf("") }
    var familyPhone by remember { mutableStateOf("") }
    var showSaveChanges by rememberSaveable { mutableStateOf(false) }

    val hasPreferenceChanges = buttonSize != appliedButtonSize ||
        edgeSnap != appliedEdgeSnap ||
        opacity != appliedOpacity ||
        fontSize != appliedFontSize ||
        haptics != appliedHaptics ||
        localBackup != appliedLocalBackup
    val hasPendingChanges = hasPreferenceChanges || family != appliedFamily

    fun goBack() {
        if (deletingHistory) return
        if (hasPendingChanges) showSaveChanges = true
        else onNavigationSelected(HomeDestination.HOME)
    }

    if (!preview) BackHandler(onBack = ::goBack)

    fun restoreAppliedPreferences() {
        prefs.edit()
            .putString(FloatingButtonPreferences.KEY_SIZE, appliedButtonSize)
            .putBoolean("edge_snap", appliedEdgeSnap)
            .putFloat(FloatingButtonPreferences.KEY_OPACITY, appliedOpacity)
            .putString(FloatingButtonPreferences.KEY_FONT_SIZE, appliedFontSize)
            .putBoolean(FloatingButtonPreferences.KEY_HAPTICS, appliedHaptics)
            .putBoolean("local_backup", appliedLocalBackup)
            .commit()
    }

    fun applySettings() {
        val editor = prefs.edit()
            .putString(FloatingButtonPreferences.KEY_SIZE, buttonSize)
            .putBoolean("edge_snap", edgeSnap)
            .putFloat(FloatingButtonPreferences.KEY_OPACITY, opacity)
            .putString(FloatingButtonPreferences.KEY_FONT_SIZE, fontSize)
            .putBoolean(FloatingButtonPreferences.KEY_HAPTICS, haptics)
            .putBoolean("local_backup", localBackup)
        if (hasPreferenceChanges && !editor.commit()) {
            restoreAppliedPreferences()
            dialog = "설정 저장 실패" to "설정을 저장하지 못했어요. 다시 시도해 주세요."
            return
        }
        if (family != appliedFamily) {
            val familyJson = JSONArray().apply {
                family.forEach { (name, phone) -> put(JSONObject().put("name", name).put("phone", phone)) }
            }.toString()
            if (!runCatching { account?.write(FAMILY_CONTACTS_KEY, familyJson) == true }.getOrDefault(false)) {
                if (hasPreferenceChanges) restoreAppliedPreferences()
                dialog = "보호자 저장 실패" to "로그인 상태를 확인한 뒤 다시 시도해 주세요."
                return
            }
        }
        appliedFamily = family
        appliedButtonSize = buttonSize
        appliedEdgeSnap = edgeSnap
        appliedOpacity = opacity
        appliedFontSize = fontSize
        appliedHaptics = haptics
        appliedLocalBackup = localBackup
        onNavigationSelected(HomeDestination.HOME)
    }
    val easy = LocalEasyMode.current
    val density = LocalDensity.current
    Scaffold(
        containerColor = Bg,
    ) { padding ->
        CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * if (easy) 1.2f else 1f)) {
        Column(Modifier.fillMaxSize().padding(padding)) {
            CompositionLocalProvider(LocalDensity provides density) {
                TermsHeader(
                    onBack = ::goBack,
                    backLabel = "뒤로가기",
                    title = "설정",
                    background = Color(0xCCF8F9FF),
                    horizontalPadding = 10.dp,
                    titleSpacing = 6.dp,
                    titleStyle = TextStyle(
                        color = Color(0xFF191F28),
                        fontFamily = DundueniFont,
                        fontSize = if (easy) 20.sp else 17.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 28.sp,
                        letterSpacing = (-0.5f).sp,
                    ),
                )
            }
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 18.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                SettingsSection("화면 모드") {
                    Surface(shape = RoundedCornerShape(16.dp), color = Color.White) {
                        SettingToggle(
                            title = if (easy) "쉬운 모드 사용 중" else "쉬운 모드로 전환하기",
                            subtitle = if (easy) "끄면 일반 모드로 돌아가요." else "글씨를 더 크게, 조작을 더 단순하게 바꿔요.",
                            checked = easy,
                            switchModifier = Modifier.semantics { contentDescription = "쉬운 모드" },
                        ) { enabled ->
                            if (!preview) prefs.edit().putBoolean(FloatingButtonPreferences.KEY_EASY_MODE, enabled).apply()
                        }
                    }
                }
                SettingsSection("플로팅 버튼 설정") {
                    Column(Modifier.background(Color.White, RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) { Text("크기 조절", Modifier.weight(1f), color = Ink, fontWeight = FontWeight.SemiBold); Text("$buttonSize (기본 권장)", color = Blue, fontSize = 12.sp) }
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Pale).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf("작게", "보통", "크게").forEach { size ->
                                    Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(7.dp)).background(if (buttonSize == size) Color.White else Color.Transparent).clickable { buttonSize = size }, contentAlignment = Alignment.Center) { Text(size, color = Ink, fontSize = 13.sp) }
                                }
                            }
                        }
                        FloatingButtonPreview(buttonSize, opacity)
                        Column {
                            Row { Text("버튼 대기 투명도", Modifier.weight(1f), color = Ink, fontWeight = FontWeight.SemiBold); Text("${(opacity * 100).toInt()}%", color = Blue, fontWeight = FontWeight.Bold) }
                            Slider(opacity, { opacity = it }, valueRange = .25f..1f, colors = SliderDefaults.colors(thumbColor = Blue, activeTrackColor = Blue))
                        }
                        if (easy) {
                            Row(
                                Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("안심 버튼 위치 고정", Modifier.weight(1f), color = Ink, fontWeight = FontWeight.SemiBold)
                                Switch(edgeSnap, { edgeSnap = it }, Modifier.widthIn(min = 52.dp).heightIn(min = 48.dp),
                                    colors = SwitchDefaults.colors(checkedTrackColor = Blue))
                            }
                        } else Box(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                            Text("안심 버튼 위치 고정", Modifier.fillMaxWidth(), color = Ink, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                            Switch(edgeSnap, { edgeSnap = it }, Modifier.align(Alignment.CenterEnd), colors = SwitchDefaults.colors(checkedTrackColor = Blue))
                        }
                        Text("끄면 버튼을 옮길 수 있고, 옮긴 버튼은 화면 가장자리에 붙어요.", color = Ink, fontSize = 13.sp)
                    }
                }
                SettingsSection("접근성 및 편의") {
                    Column(Modifier.background(Color.White, RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        Column {
                            Text("글자 크기", color = Ink, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Pale).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf("작게", "보통", "크게").forEach { size ->
                                    Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(7.dp)).background(if (fontSize == size) Color.White else Color.Transparent).clickable { fontSize = size }, contentAlignment = Alignment.Center) { Text(size, color = Ink, fontSize = 13.sp) }
                                }
                            }
                        }
                        Column(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("촉각 햅틱 경고 진동", Modifier.weight(1f), color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Spacer(Modifier.width(12.dp))
                                Switch(haptics, { haptics = it }, colors = SwitchDefaults.colors(checkedTrackColor = Blue))
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("버튼 조작과 주의, 위험 검사 결과에\n진동을 적용합니다", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                        }
                    }
                }
                SettingsSection("개인정보 및 데이터 보안") {
                    if (BuildConfig.HISTORY_MATERIAL_ENABLED && owner != null && !preview) {
                        HistoryMaterialConsent.entries.forEach { kind ->
                            val allowed = remember(owner, kind, materialRevision) { kind.choice(context, owner) == true }
                            SettingAction("${kind.label} 검사 자료 보관", "앞으로 진행할 검사에 적용돼요",
                                if (allowed) "동의" else "미동의") { materialSetting = kind }
                        }
                    }
                    Column(Modifier.background(Color.White, RoundedCornerShape(16.dp))) {
                        if (easy) {
                            Column(
                                Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("검사 기록 기기 내 안전 보관", Modifier.weight(1f), color = Ink,
                                        fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    Switch(localBackup, { localBackup = it }, Modifier.widthIn(min = 52.dp).heightIn(min = 48.dp),
                                        colors = SwitchDefaults.colors(checkedTrackColor = Blue))
                                }
                                Text("온디바이스", Modifier.clip(RoundedCornerShape(5.dp)).background(Pale)
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                                    color = Blue, fontSize = 12.sp, maxLines = 1, softWrap = false)
                                Text("기록은 기기에 저장됩니다 · 보관 정책 토글 연동 준비 중",
                                    color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                            }
                        } else SettingToggle("검사 기록 기기 내 안전 보관", "기록은 기기에 저장됩니다 · 보관 정책 토글 연동 준비 중", localBackup, badge = "온디바이스") { localBackup = it }
                        SettingAction("기기 내 임시 캡처 파일", "분석 화면 종료 시 정리", "✓") {
                            dialog = "기기 내 임시 캡처 파일" to "전체 화면 캡처는 분석 서버로 전송돼요. 앱의 임시 캡처 파일은 분석 화면을 닫거나 앱 프로세스를 다시 시작할 때 정리돼요."
                        }
                        SettingAction("기기 내 검사 기록 보관", "자동 삭제 기능 미지원", "안내") {
                            dialog = "기기 내 검사 기록 보관" to "이 앱에서 기기 내 검사 기록을 자동으로 삭제하는 기능은 아직 제공되지 않아요. 아래에서 현재 계정의 서버와 기기 내 기록을 함께 지울 수 있어요."
                        }
                        Row(Modifier.fillMaxWidth().background(Color(0xFFFFF8F7)).clickable { showClear = true }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text("검사 기록 지우기", color = Color(0xFFCA2424), fontWeight = FontWeight.Bold); Text("현재 계정의 모든 검사 기록을 삭제해요", color = Color(0xFFB66A6A), fontSize = 11.sp) }
                            Button(onClick = { showClear = true }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFBE1E24)), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 7.dp)) { Text("지우기") }
                        }
                    }
                }
                SettingsSection("보호자 및 비상 신고망", trailing = { Text("+ 가족 추가", Modifier.clickable { editingFamily = -1; familyName = ""; familyPhone = ""; familyDialog = true }, color = Blue, fontSize = 12.sp) }) {
                    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        family.forEachIndexed { index, person ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Pale).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("●", color = Blue); Spacer(Modifier.width(10.dp)); Column(Modifier.weight(1f)) { Text(person.first, color = Ink, fontWeight = FontWeight.SemiBold); Text(person.second, color = Muted, fontSize = 12.sp) }
                    Text("☎", Modifier.clickable {
                        dialPhone(context, person.second) {
                            dialog = "보호자 전화번호" to "보호자 상세 정보에서 실제 전화번호를 입력해 주세요."
                        }
                    }.padding(8.dp), color = Blue, fontSize = 20.sp)
                                Text("⋮", Modifier.clickable { editingFamily = index; familyName = person.first; familyPhone = person.second; familyDialog = true }.padding(8.dp), color = Muted, fontSize = 22.sp)
                            }
                        }
                        Text("원터치 비상 신고 채널", color = Muted, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            EmergencyCard("경찰청 112", "보이스피싱 긴급신고", Modifier.weight(1f)) { dialPhone(context, "112", official = true) }
                            EmergencyCard("KISA 118", "스미싱·해킹 상담", Modifier.weight(1f)) { dialPhone(context, "118", official = true) }
                        }
                    }
                }
                SettingsSection("ⓘ  앱 정보 및 고객지원") {
                    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp)) {
                        SettingAction(context.getString(R.string.support_version), "든든이 안전 엔진 v${BuildConfig.VERSION_NAME}", "v${BuildConfig.VERSION_NAME}") { dialog = context.getString(R.string.support_version) to context.getString(R.string.support_version_detail, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE) }
                        SettingAction(OPEN_SOURCE_LICENSES_TITLE, "", "›") { showOpenSourceLicenses = true }
                        SettingAction(context.getString(R.string.support_terms), "", "›") { showTerms = true }
                        SettingAction(context.getString(R.string.support_contact), "", "›") { showSupportContact = true }
                    }
                }
                Text("© 든든이 · 개인정보보호 규정을 준수합니다", Modifier.fillMaxWidth(), color = Muted, fontSize = 11.sp)
                if (hasPendingChanges) {
                    Text("변경한 설정은 적용 버튼을 눌러야 저장됩니다.", color = Muted, fontSize = 12.sp)
                }
            }
            DundueniButton(
                "적용",
                ::applySettings,
                Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp),
                DundueniButtonType.SECONDARY,
                hasPendingChanges,
            )
        }
    }
    }
    if (showSaveChanges) AlertDialog(
        onDismissRequest = { showSaveChanges = false },
        title = { Text("변경사항을 저장할까요?") },
        text = { Text("저장하지 않은 변경사항이 있습니다.") },
        confirmButton = {
            TextButton(onClick = {
                showSaveChanges = false
                applySettings()
            }) { Text("저장") }
        },
        dismissButton = {
            TextButton(onClick = { showSaveChanges = false }) { Text("취소") }
            TextButton(onClick = {
                showSaveChanges = false
                onNavigationSelected(HomeDestination.HOME)
            }) { Text("저장하지 않기") }
        },
    )

    if (showClear || deletingHistory) AlertDialog(
        onDismissRequest = { if (!deletingHistory) showClear = false },
        title = { Text("검사 기록을 지울까요?") },
        text = { Text("현재 계정의 서버와 기기 내 검사 기록을 모두 삭제해요. 삭제한 기록은 복구할 수 없어요.") },
        confirmButton = {
            TextButton(enabled = !deletingHistory, onClick = {
                showClear = false
                if (owner != null) historyDeletion?.delete(context, owner)
            }) { Text(if (deletingHistory) "삭제 중…" else "삭제", color = Color.Red) }
        },
        dismissButton = {
            TextButton(enabled = !deletingHistory, onClick = { showClear = false }) { Text("취소") }
        },
    )
    if (historyDeletion != null && historyFeedback != null) AlertDialog(
        onDismissRequest = { historyDeletion.dismissFeedback() },
        title = { Text(historyFeedback.title) },
        text = { Text(historyFeedback.message) },
        confirmButton = { TextButton(onClick = { historyDeletion.dismissFeedback() }) { Text("확인") } },
    )
    if (showOpenSourceLicenses) AlertDialog(
        onDismissRequest = { showOpenSourceLicenses = false },
        title = { Text(OPEN_SOURCE_LICENSES_TITLE) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OpenSourceLicenses.forEach { (name, license) ->
                    Column {
                        Text(name, fontWeight = FontWeight.SemiBold)
                        Text(license)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { showOpenSourceLicenses = false }) { Text("확인") }
        },
    )
    if (showTerms) TermsAndPrivacyDialog { showTerms = false }
    if (showSupportContact) SupportContactDialog { showSupportContact = false }
    dialog?.let { (title, message) -> AlertDialog(
        onDismissRequest = { dialog = null }, title = { Text(title) }, text = { Text(message) },
        confirmButton = { TextButton(onClick = { dialog = null }) { Text("확인") } },
    ) }
    if (familyDialog) {
        GuardianContactDialog(
            name = familyName,
            phone = familyPhone,
            onNameChange = { familyName = it },
            onPhoneChange = { familyPhone = it },
            onDismissRequest = { familyDialog = false },
            onConfirm = confirm@{
                val row = guardianContact(familyName, familyPhone) ?: return@confirm
                val updated = family.toMutableList()
                if (editingFamily >= 0) updated[editingFamily] = row else updated.add(row)
                family = updated
                familyDialog = false
            },
            onDelete = if (editingFamily >= 0) {
                {
                    val updated = family.filterIndexed { i, _ -> i != editingFamily }
                    family = updated
                    familyDialog = false
                }
            } else null,
        )
    }
}

@Composable
private fun FloatingButtonPreview(buttonSize: String, opacity: Float) {
    val size = with(LocalDensity.current) {
        (FloatingButtonPreferences.buttonSizeDp(buttonSize) * density).toInt().toDp()
    }
    val previewAreaSize = FloatingButtonPreferences.buttonSizeDp("크게").dp + 8.dp
    Row(
        modifier = Modifier.fillMaxWidth().background(Pale, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("미리보기", Modifier.weight(1f), color = Ink, fontSize = 13.sp)
        Box(Modifier.size(previewAreaSize), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = FloatingButtonView::createPreview,
                modifier = Modifier.size(size),
                update = { it.alpha = FloatingButtonPreferences.buttonOpacity(opacity) },
            )
        }
    }
}

@Composable
internal fun GuardianContactDialog(
    name: String,
    phone: String,
    onNameChange: (String) -> Unit,
    onPhoneChange: (String) -> Unit,
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val easy = LocalEasyMode.current
    val buttonModifier = if (easy) Modifier.sizeIn(minWidth = 72.dp, minHeight = 52.dp) else Modifier
    val controlFontSize = if (easy) 16.sp else TextUnit.Unspecified
    val phoneError = PhoneInputValidator.phoneError(phone)
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(if (onDelete == null) "보호자 등록" else "보호자 정보") },
        text = {
            val fieldModifier = if (easy) Modifier.fillMaxWidth() else Modifier
            val fieldStyle = if (easy) {
                MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 26.sp)
            } else LocalTextStyle.current
            Column(verticalArrangement = if (easy) Arrangement.spacedBy(12.dp) else Arrangement.Top) {
                OutlinedTextField(
                    name, onNameChange, modifier = fieldModifier, textStyle = fieldStyle,
                    label = { Text("이름 및 관계", fontSize = controlFontSize) }, singleLine = true,
                    shape = RoundedCornerShape(12.dp), colors = dundueniOutlinedTextFieldColors(),
                )
                OutlinedTextField(
                    phone, onPhoneChange, modifier = fieldModifier, textStyle = fieldStyle,
                    label = { Text("전화번호", fontSize = controlFontSize) }, singleLine = true,
                    isError = phoneError != null,
                    supportingText = phoneError?.let { error -> { Text(error) } },
                    shape = RoundedCornerShape(12.dp), colors = dundueniOutlinedTextFieldColors(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = buttonModifier, enabled = guardianContact(name, phone) != null) {
                Text("완료", fontSize = controlFontSize)
            }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("삭제", color = Color.Red) }
                TextButton(onClick = onDismissRequest, modifier = buttonModifier) {
                    Text("취소", fontSize = controlFontSize)
                }
            }
        },
    )
}

@Composable private fun SettingsSection(title: String, trailing: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Text(title, Modifier.weight(1f), color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold); trailing?.invoke() }; content() }
}

@Composable
private fun SettingToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    badge: String? = null,
    switchModifier: Modifier = Modifier,
    onChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Row(verticalAlignment = Alignment.CenterVertically) { Text(title, color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp); if (badge != null) Text(badge, Modifier.padding(start = 8.dp).clip(RoundedCornerShape(5.dp)).background(Pale).padding(horizontal = 7.dp, vertical = 3.dp), color = Blue, fontSize = 10.sp) }; Text(subtitle, color = Muted, fontSize = 11.sp, lineHeight = 16.sp) }
        Switch(checked, onChange, switchModifier, colors = SwitchDefaults.colors(checkedTrackColor = Blue))
    }
}

@Composable private fun SettingAction(title: String, subtitle: String, value: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(title, color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp); if (subtitle.isNotBlank()) Text(subtitle, color = Muted, fontSize = 11.sp) }; Text(value, color = Blue, fontSize = 12.sp) }
}

@Composable private fun EmergencyCard(title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(Pale).clickable(onClick = onClick).padding(10.dp)) { Text(title, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold); Text(subtitle, color = Muted, fontSize = 11.sp) }
}
