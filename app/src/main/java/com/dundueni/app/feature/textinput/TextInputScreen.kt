package com.dundueni.app.feature.textinput

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dundueni.app.R
import com.dundueni.app.ui.theme.BrandInk
import com.dundueni.app.ui.theme.CanvasSubLayer
import com.dundueni.app.ui.theme.DisabledSurface
import com.dundueni.app.ui.theme.DundueniPillShape
import com.dundueni.app.ui.theme.PageBackground
import com.dundueni.app.ui.theme.SubtleSurface
import com.dundueni.app.ui.theme.ProtectiveBlue
import com.dundueni.app.ui.theme.SecondaryInk
import com.dundueni.app.ui.theme.SoftBlue
import com.dundueni.app.ui.theme.SurfaceLight

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TextInputScreen(
    textInput: String,
    onTextChange: (String) -> Unit,
    onInspect: (String) -> Unit,
    onClose: () -> Unit,
    isInspecting: Boolean = false,
    showLengthError: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val clipboardManager = LocalClipboardManager.current
    // The inspection request validates Unicode code points after trimming.
    val trimmedInput = textInput.trim()
    val characterCount = trimmedInput.codePointCount(0, trimmedInput.length)
    val isValid = characterCount in 5..3_000
    val inputShape = RoundedCornerShape(12.dp)

    BoxWithConstraints(modifier.fillMaxSize().background(PageBackground).imePadding()) {
        val viewportHeight = maxHeight
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .heightIn(min = viewportHeight),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Surface(color = SubtleSurface, shadowElevation = 1.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onClose) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로가기", tint = BrandInk)
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("문자 검사", color = BrandInk, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }

                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp)) {
                    Text(
                        buildAnnotatedString {
                            append("의심스러운 문자, 안전한지\n")
                            withStyle(SpanStyle(color = ProtectiveBlue)) { append("든든이") }
                            append("가 먼저 확인해 드려요")
                        },
                        color = BrandInk, fontSize = 22.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "택배 배송, 대출 권유, 사칭 등 스미싱 의심 메시지를 검사해요.",
                        style = MaterialTheme.typography.bodySmall, color = SecondaryInk,
                    )
                    if (isInspecting) {
                        Spacer(Modifier.height(8.dp))
                        Text("검사가 진행 중이에요. 완료되면 결과가 표시됩니다.")
                    }
                    Spacer(Modifier.height(18.dp))

                    Surface(
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                        color = SurfaceLight, shadowElevation = 1.dp,
                    ) {
                        Column(Modifier.padding(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 16.dp)) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    modifier = Modifier.align(Alignment.CenterVertically),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(painterResource(R.drawable.menu_icon_text), null, Modifier.size(32.dp), tint = ProtectiveBlue)
                                    Text("메시지 원문 입력", color = BrandInk, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                }
                                TextButton(
                                    enabled = !isInspecting,
                                    onClick = {
                                        clipboardManager.getText()?.text?.let { pastedText ->
                                            onTextChange(pastedText)
                                        }
                                    },
                                    contentPadding = PaddingValues(0.dp),
                                    colors = ButtonDefaults.textButtonColors(contentColor = ProtectiveBlue),
                                ) {
                                    Row(
                                        modifier = Modifier.background(SoftBlue, DundueniPillShape)
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(painterResource(R.drawable.inspection_clipboard), null, Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("클립보드 붙여넣기", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Surface(color = SoftBlue, shape = inputShape) {
                                Column {
                                    OutlinedTextField(
                                        value = textInput,
                                        onValueChange = onTextChange,
                                        enabled = !isInspecting,
                                        shape = inputShape,
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = ProtectiveBlue,
                                            unfocusedBorderColor = Color.Transparent,
                                            disabledBorderColor = Color.Transparent,
                                            cursorColor = ProtectiveBlue,
                                        ),
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = BrandInk),
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 154.dp)
                                            .semantics { contentDescription = "메시지 원문 입력" },
                                        placeholder = {
                                            Text(
                                                "의심되는 문자 메시지나 메신저 대화 내용을 입력하거나 붙여넣어 주세요.\n" +
                                                    "(예: [우체국 택배] 배송지 확인이 필요합니다.)",
                                                color = SecondaryInk,
                                                style = MaterialTheme.typography.bodyMedium,
                                            )
                                        },
                                        maxLines = 6,
                                        keyboardOptions = KeyboardOptions.Default.copy(imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = {
                                            if (!isInspecting) onInspect(textInput)
                                        }),
                                    )
                                    Text(
                                        buildAnnotatedString {
                                            withStyle(SpanStyle(color = BrandInk, fontWeight = FontWeight.Bold)) {
                                                append(characterCount.toString())
                                            }
                                            append(" / 3,000자")
                                        },
                                        modifier = Modifier.fillMaxWidth().padding(end = 14.dp, bottom = 12.dp),
                                        textAlign = TextAlign.End, color = SecondaryInk,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                            if (textInput.isNotEmpty()) {
                                TextButton(
                                    enabled = !isInspecting,
                                    onClick = { onTextChange("") },
                                    modifier = Modifier.align(Alignment.End),
                                    colors = ButtonDefaults.textButtonColors(contentColor = SecondaryInk),
                                ) { Text("내용 지우기", style = MaterialTheme.typography.labelMedium) }
                            }
                        }
                    }
                    if (showLengthError || (textInput.isNotEmpty() && !isValid)) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "텍스트는 앞뒤 공백을 제외하고 5~3,000자로 입력해 주세요.",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (showLengthError) MaterialTheme.colorScheme.error else SecondaryInk,
                        )
                    }
                }
            }

            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                Surface(
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                    color = SurfaceLight, shadowElevation = 1.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(28.dp).background(CanvasSubLayer, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(painterResource(R.drawable.auth_terms_shield), null, Modifier.size(15.dp), tint = SecondaryInk)
                        }
                        Column {
                            Text("스미싱 의심 메시지 검사", color = BrandInk, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "입력한 메시지에 사기 의심 신호가 있는지 검사하고 결과를 알려 드려요.",
                                color = SecondaryInk, style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = { onInspect(textInput) }, enabled = isValid && !isInspecting,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).heightIn(min = 56.dp),
                    shape = DundueniPillShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ProtectiveBlue, contentColor = SurfaceLight,
                        disabledContainerColor = DisabledSurface, disabledContentColor = SecondaryInk,
                    ),
                ) {
                    Icon(Icons.Default.Search, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (isInspecting) "검사 중..." else "텍스트 검사 시작",
                        style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    "검사 기록에는 입력 내용의 일부가 남을 수 있어요.",
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    textAlign = TextAlign.Center, color = SecondaryInk,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}
