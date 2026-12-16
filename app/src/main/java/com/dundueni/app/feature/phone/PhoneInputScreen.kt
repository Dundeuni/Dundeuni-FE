package com.dundueni.app.feature.phone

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
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dundueni.app.R
import com.dundueni.app.ui.theme.BrandInk
import com.dundueni.app.ui.theme.CanvasSubLayer
import com.dundueni.app.ui.theme.DundueniPillShape
import com.dundueni.app.ui.theme.PageBackground
import com.dundueni.app.ui.theme.SubtleSurface
import com.dundueni.app.ui.theme.ProtectiveBlue
import com.dundueni.app.ui.theme.SecondaryInk
import com.dundueni.app.ui.theme.SurfaceLight

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneInputScreen(
    onInspect: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    isInspecting: Boolean = false,
    draft: String? = null,
    onDraftChange: ((String) -> Unit)? = null,
) {
    var localDraft by remember { mutableStateOf("") }
    val phoneInput = draft ?: localDraft
    val changeDraft: (String) -> Unit = onDraftChange ?: { localDraft = it }
    val clipboardManager = LocalClipboardManager.current
    val phoneError = PhoneInputValidator.phoneError(phoneInput)
    val isValid = phoneInput.isNotBlank() && phoneError == null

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
                        Text("전화번호 검사", color = BrandInk, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }

                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp)) {
                    Text(
                        text = buildAnnotatedString {
                            append("모르는 번호, 안전한지\n")
                            withStyle(SpanStyle(color = ProtectiveBlue)) { append("든든이") }
                            append("가 먼저 확인해 드려요")
                        },
                        modifier = Modifier.padding(horizontal = 4.dp),
                        color = BrandInk, fontSize = 22.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "스팸 및 보이스피싱 신고 이력을 조회해요.",
                        modifier = Modifier.padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.bodySmall, color = SecondaryInk,
                    )
                    Spacer(Modifier.height(18.dp))

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = SurfaceLight, shadowElevation = 1.dp,
                    ) {
                        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 4.dp)) {
                            Text(
                                "검사할 번호", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                                color = BrandInk, style = MaterialTheme.typography.labelMedium,
                            )
                            OutlinedTextField(
                                value = phoneInput,
                                onValueChange = { changeDraft(it) },
                                readOnly = isInspecting,
                                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "검사할 번호" },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = ProtectiveBlue,
                                    unfocusedBorderColor = Color.Transparent,
                                    errorBorderColor = Color.Transparent,
                                    cursorColor = ProtectiveBlue,
                                ),
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = BrandInk, fontSize = 20.sp, textAlign = TextAlign.Center,
                                ),
                                placeholder = {
                                    Text(
                                        "번호를 입력해 주세요", modifier = Modifier.fillMaxWidth(),
                                        color = SecondaryInk.copy(alpha = 0.65f),
                                        fontSize = 18.sp, textAlign = TextAlign.Center,
                                    )
                                },
                                singleLine = true,
                                isError = phoneError != null,
                                keyboardOptions = KeyboardOptions.Default.copy(
                                    keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = { if (isValid && !isInspecting) onInspect(phoneInput) },
                                ),
                            )
                            HorizontalDivider(color = CanvasSubLayer)
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                TextButton(
                                    enabled = !isInspecting,
                                    onClick = {
                                        clipboardManager.getText()?.text?.let { pasted ->
                                            changeDraft(pasted.trim())
                                        }
                                    },
                                    contentPadding = PaddingValues(0.dp),
                                    colors = ButtonDefaults.textButtonColors(contentColor = ProtectiveBlue),
                                ) {
                                    Row(
                                        modifier = Modifier.background(CanvasSubLayer, DundueniPillShape)
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(painterResource(R.drawable.inspection_clipboard), null, Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("최근 복사한 번호", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                TextButton(
                                    onClick = { changeDraft("") },
                                    enabled = phoneInput.isNotEmpty() && !isInspecting,
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    colors = ButtonDefaults.textButtonColors(contentColor = SecondaryInk),
                                ) {
                                    Icon(Icons.Default.Clear, null, Modifier.size(14.dp))
                                    Text("전체 지우기", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                    if (phoneError != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(phoneError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(
                        modifier = Modifier.padding(start = 4.dp, top = 12.dp, end = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Info, null, Modifier.size(14.dp), tint = ProtectiveBlue)
                        Text(
                            "국내 휴대폰, 지역번호(02 등), 인터넷전화(070) 검사 가능",
                            color = SecondaryInk, style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }

            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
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
                            Text("든든이 안심 약속", color = BrandInk, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "검사 기록에는 일부를 가린 번호가 남아요. 스마트폰 주소록에는 접근하지 않아요.",
                                color = SecondaryInk, style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = { onInspect(phoneInput) },
                    enabled = isValid && !isInspecting,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    shape = DundueniPillShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ProtectiveBlue, contentColor = SurfaceLight,
                        disabledContainerColor = Color(0xFF95B6ED), disabledContentColor = SurfaceLight,
                    ),
                ) {
                    Icon(Icons.Default.Search, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("전화번호 검사 시작", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
