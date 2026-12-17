package com.dundueni.app.feature.payment

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dundueni.app.feature.floatingbutton.FloatingButtonManager
import com.dundueni.app.ui.component.LegalDocument
import com.dundueni.app.ui.component.LegalDocumentDialog
import com.dundueni.app.ui.theme.BrandInk
import com.dundueni.app.ui.theme.DisabledSurface
import com.dundueni.app.ui.theme.DundueniDefaultShape
import com.dundueni.app.ui.theme.DundueniDimens
import com.dundueni.app.ui.theme.DundueniFETheme
import com.dundueni.app.ui.theme.DundueniPillShape
import com.dundueni.app.ui.theme.LocalEasyMode
import com.dundueni.app.ui.theme.PageBackground
import com.dundueni.app.ui.theme.ProtectiveBlue
import com.dundueni.app.ui.theme.SecondaryInk
import com.dundueni.app.ui.theme.SoftBlue
import com.dundueni.app.ui.theme.SubtleSurface
import com.dundueni.app.ui.theme.SurfaceLight
import java.util.UUID

private val ProBlue = Color(0xFF2563EB)

class PaymentActivity : ComponentActivity() {
    private val overlayOwner = "payment:${UUID.randomUUID()}"

    override fun onStart() {
        super.onStart()
        FloatingButtonManager.suspendForActivity(overlayOwner)
    }

    override fun onStop() {
        FloatingButtonManager.resumeForActivity(overlayOwner)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DundueniFETheme {
                PaymentScreen(
                    remaining = rememberBasicInspectionRemaining(),
                    onClose = ::finish,
                )
            }
        }
    }

    companion object {
        fun createIntent(context: Context): Intent = Intent(context, PaymentActivity::class.java)
            .addFlags(if (context is ComponentActivity) 0 else Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PaymentScreen(remaining: Int?, onClose: () -> Unit, initialAnnual: Boolean = false) {
    var annual by rememberSaveable { mutableStateOf(initialAnnual) }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedPlan by rememberSaveable { mutableStateOf("pro") }
    val easy = LocalEasyMode.current
    val typography = MaterialTheme.typography
    val detailStyle = if (easy) typography.bodyLarge else typography.bodyMedium
    val proPrice = if (annual) "연 50,000원" else "월 4,900원"
    val familyPrice = if (annual) "연 110,000원" else "월 9,900원"
    val proAction = "Pro 플랜 시작하기 ($proPrice)"
    val familyAction = "Family 플랜 시작하기 ($familyPrice)"

    Scaffold(
        containerColor = PageBackground,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            Surface(color = SubtleSurface, shadowElevation = 1.dp) {
                Row(
                    Modifier.fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.size(if (easy) DundueniDimens.ButtonHeight else DundueniDimens.MinTouchSize),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로가기", tint = BrandInk)
                    }
                    Text(
                        "요금제 안내 및 구독 멤버십",
                        modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                        color = BrandInk,
                        style = if (easy) typography.titleLarge else typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (easy) 24.dp else 20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "금융 안심 보장 케어",
                    color = ProtectiveBlue,
                    style = if (easy) typography.titleMedium else typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    buildAnnotatedString {
                        append("온 가족 금융사기 걱정 없는\n")
                        withStyle(SpanStyle(color = ProtectiveBlue)) { append("든든이") }
                        append(" 멤버십을 만나보세요")
                    },
                    color = BrandInk,
                    style = typography.headlineSmall.copy(lineBreak = LineBreak.Heading),
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    "내게 맞는 보호 기능을 살펴보세요.",
                    color = SecondaryInk,
                    style = detailStyle,
                )
            }

            BillingPeriodSelector(annual = annual, onSelect = { annual = it })

            PlanCard(
                badge = "기본 제공",
                title = "든든이 베이직",
                price = "0원",
                description = "평생 무료",
                benefits = listOf(
                    AnnotatedString("화면·이미지 검사 월 ${BasicInspectionQuota.LIMIT}회"),
                    AnnotatedString("의심 스미싱 문자 키워드 감지"),
                    AnnotatedString("비상 안심 보호자 1명 등록"),
                ),
                action = if (remaining == null) "베이직 이용 한도 보기"
                else "이번 달 남은 횟수 $remaining/${BasicInspectionQuota.LIMIT}회\n현재 이용 중인 플랜",
                onClick = { dialog = "basic" },
            )
            PlanCard(
                badge = "개인 구독 · 추천",
                title = "Pro (개인 플랜)",
                price = proPrice,
                description = "1인 사용 · 반복 검사 수요 대응",
                benefits = listOf(
                    planBenefit("AI 이미지 화면 검사: ", "월 100회", ProBlue),
                    AnnotatedString("텍스트 피싱 분석 & 전화번호 위험 조회"),
                    AnnotatedString("플로팅 버튼 & 실시간 위험 결과 공유"),
                    planBenefit("검사 기록 보관: ", "90일"),
                    planBenefit("가족·보호자 연동: ", "1명 등록", ProBlue),
                ),
                action = proAction,
                actionColor = ProBlue,
                recommended = true,
                onClick = {
                    selectedPlan = "pro"
                    dialog = "payment"
                },
            )
            PlanCard(
                badge = "가족 구독 · 안심 케어",
                title = "Family (가족 플랜)",
                price = familyPrice,
                description = "최대 4인 공유 · 보호자 연동 강화",
                benefits = listOf(
                    planBenefit("AI 이미지 화면 검사: ", "월 200회 공유", ProBlue),
                    planBenefit("사용 가능 인원: ", "최대 4인"),
                    AnnotatedString("텍스트 피싱 분석 & 전화번호 위험 조회"),
                    AnnotatedString("플로팅 버튼 & 구성원 위험 결과 공유"),
                    planBenefit("검사 기록 보관: ", "180일"),
                    AnnotatedString("가족 구성원 전체 안심 연동"),
                ),
                action = familyAction,
                actionColor = BrandInk,
                onClick = {
                    selectedPlan = "family"
                    dialog = "payment"
                },
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HorizontalDivider(color = DisabledSurface, modifier = Modifier.padding(bottom = 8.dp))
                Text(
                    "요금제 한눈에 비교하기",
                    color = BrandInk,
                    style = if (easy) typography.titleLarge else typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "베이직은 계정별로 화면·이미지 검사를 합쳐 월 ${BasicInspectionQuota.LIMIT}회 이용할 수 있어요.",
                    color = SecondaryInk,
                    style = detailStyle,
                )
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    TextButton(onClick = { dialog = "terms" }) {
                        Text("구독 이용약관", color = BrandInk, style = detailStyle, textAlign = TextAlign.Center)
                    }
                    TextButton(onClick = { dialog = "privacy" }) {
                        Text(
                            "개인정보 제3자 제공 동의",
                            color = BrandInk,
                            style = detailStyle.copy(lineBreak = LineBreak.Heading),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            PaymentButton(
                text = if (selectedPlan == "family") familyAction else proAction,
                color = if (selectedPlan == "family") BrandInk else ProBlue,
                onClick = { dialog = "payment" },
            )
        }
    }
    if (dialog == "terms") {
        LegalDocumentDialog(LegalDocument.SUBSCRIPTION) { dialog = null }
    } else if (dialog != null) {
        AlertDialog(
            onDismissRequest = { dialog = null },
            title = {
                Text(
                    when (dialog) {
                        "basic" -> "현재 이용 중인 플랜"
                        "privacy" -> "개인정보 제3자 제공 동의"
                        else -> "결제 준비 중"
                    },
                    style = if (easy) typography.headlineSmall else typography.titleLarge,
                )
            },
            text = {
                Text(
                    when (dialog) {
                        "basic" -> if (remaining == null) "로그인하면 이번 달 남은 횟수를 확인할 수 있어요."
                        else "이번 달 베이직 화면·이미지 검사가 $remaining/${BasicInspectionQuota.LIMIT}회 남아 있어요."
                        "privacy" -> "해당 문서가 아직 앱에 연결되지 않았어요."
                        else -> {
                            val plan = if (selectedPlan == "family") "Family (가족 플랜)" else "Pro (개인 플랜)"
                            val period = if (annual) "연간" else "월간"
                            "현재 앱에서는 $plan $period 결제를 이용할 수 없어요."
                        }
                    },
                    style = detailStyle,
                )
            },
            confirmButton = {
                TextButton(onClick = { dialog = null }) { Text("확인", style = detailStyle) }
            },
        )
    }
}

@Composable
private fun BillingPeriodSelector(annual: Boolean, onSelect: (Boolean) -> Unit) {
    val easy = LocalEasyMode.current
    val typography = MaterialTheme.typography
    Row(
        Modifier.fillMaxWidth().selectableGroup()
            .background(DisabledSurface, MaterialTheme.shapes.large).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf(false to "월간 결제", true to "연간 결제").forEach { (value, label) ->
            val selected = annual == value
            Surface(
                selected = selected,
                onClick = { onSelect(value) },
                modifier = Modifier.weight(1f),
                shape = DundueniDefaultShape,
                color = if (selected) SurfaceLight else Color.Transparent,
            ) {
                Box(
                    Modifier.heightIn(min = if (easy) DundueniDimens.ButtonHeight else DundueniDimens.MinTouchSize)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (selected) ProtectiveBlue else BrandInk,
                        style = if (easy) typography.titleMedium else typography.labelLarge,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlanCard(
    badge: String,
    title: String,
    price: String,
    description: String,
    benefits: List<AnnotatedString>,
    action: String,
    actionColor: Color? = null,
    recommended: Boolean = false,
    onClick: () -> Unit,
) {
    val easy = LocalEasyMode.current
    val typography = MaterialTheme.typography
    val badgeBackground = when {
        recommended -> ProBlue
        actionColor == null -> SoftBlue
        else -> SubtleSurface
    }
    val badgeForeground = when {
        recommended -> SurfaceLight
        actionColor == null -> ProtectiveBlue
        else -> BrandInk
    }
    val titleStyle = if (easy) typography.titleLarge else typography.titleMedium
    val priceStyle = if (easy) typography.headlineSmall.copy(fontSize = 28.sp, lineHeight = 36.sp)
        else typography.headlineSmall
    val benefitStyle = if (easy) typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 26.sp)
        else typography.bodyMedium

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = SurfaceLight,
        border = if (recommended) BorderStroke(2.dp, ProBlue) else BorderStroke(1.dp, DisabledSurface),
        shadowElevation = if (recommended) 2.dp else 0.dp,
    ) {
        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(if (easy) 16.dp else 12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    maxItemsInEachRow = if (easy || LocalDensity.current.fontScale >= 1.3f) 1 else 2,
                ) {
                    PlanBadge(badge, badgeBackground, badgeForeground, Modifier.align(Alignment.CenterVertically))
                    Text(
                        price,
                        modifier = Modifier.align(Alignment.CenterVertically),
                        color = BrandInk,
                        style = priceStyle.copy(lineBreak = LineBreak.Heading),
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
                Text(title, color = BrandInk, style = titleStyle, fontWeight = FontWeight.Bold)
                Text(
                    description,
                    color = if (recommended) ProBlue else SecondaryInk,
                    style = if (easy) typography.bodyLarge else typography.bodySmall,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(if (easy) 8.dp else 6.dp)) {
                benefits.forEach { benefit ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("✓", Modifier.clearAndSetSemantics {}, color = ProtectiveBlue, style = benefitStyle)
                        Text(benefit, modifier = Modifier.weight(1f), color = BrandInk, style = benefitStyle)
                    }
                }
            }

            if (actionColor != null) {
                PaymentButton(text = action, color = actionColor, onClick = onClick)
            } else {
                OutlinedButton(
                    onClick = onClick,
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(min = if (easy) 64.dp else DundueniDimens.MinTouchSize),
                    shape = DundueniDefaultShape,
                    border = BorderStroke(1.dp, DisabledSurface),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = SubtleSurface, contentColor = BrandInk),
                ) {
                    Text(
                        action,
                        style = if (easy) typography.bodyLarge else typography.labelLarge,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

private fun planBenefit(label: String, value: String, color: Color = BrandInk) = buildAnnotatedString {
    append(label)
    withStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold)) { append(value) }
}

@Composable
private fun PlanBadge(text: String, background: Color, foreground: Color, modifier: Modifier) {
    Text(
        text,
        modifier.background(background, DundueniPillShape).padding(horizontal = 8.dp, vertical = 4.dp),
        color = foreground,
        style = if (LocalEasyMode.current) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun PaymentButton(text: String, color: Color, onClick: () -> Unit) {
    val easy = LocalEasyMode.current
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = if (easy) 64.dp else DundueniDimens.ButtonHeight),
        shape = DundueniDefaultShape,
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = SurfaceLight),
    ) {
        Text(
            text,
            style = if (easy) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
    }
}
