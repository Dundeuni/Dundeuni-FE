package com.dundueni.app.feature.mypage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.dundueni.app.feature.payment.BasicInspectionQuota
import com.dundueni.app.ui.theme.DundueniFETheme
import com.dundueni.app.ui.theme.LocalEasyMode
import java.time.LocalDate

private val PreviewDate = LocalDate.of(2026, 4, 18)

@Preview(name = "마이페이지 · 로그인", widthDp = 390, heightDp = 1080, showBackground = true)
@Composable
private fun MyPageLoggedInPreview() = MyPagePreview(signedIn = true, easy = false)

@Preview(name = "마이페이지 · 비로그인", widthDp = 390, heightDp = 1080, showBackground = true)
@Composable
private fun MyPageLoggedOutPreview() = MyPagePreview(signedIn = false, easy = false)

@Preview(name = "마이페이지 · 쉬운 모드 · 로그인", widthDp = 390, heightDp = 1500, showBackground = true)
@Composable
private fun EasyMyPageLoggedInPreview() = MyPagePreview(signedIn = true, easy = true)

@Preview(name = "마이페이지 · 쉬운 모드 · 비로그인", widthDp = 390, heightDp = 1500, showBackground = true)
@Composable
private fun EasyMyPageLoggedOutPreview() = MyPagePreview(signedIn = false, easy = true)

@Composable
private fun MyPagePreview(signedIn: Boolean, easy: Boolean) = DundueniFETheme {
    CompositionLocalProvider(LocalEasyMode provides easy) {
        MyPageScreen(
            signedIn = signedIn,
            nickname = if (signedIn) "든든한지킴이" else null,
            email = if (signedIn) "guardian@example.com" else null,
            firstDate = PreviewDate.withDayOfMonth(1),
            today = PreviewDate,
            inspections = if (signedIn) 12 else null,
            familyCount = if (signedIn) 1 else null,
            quotaUsage = if (signedIn) {
                BasicInspectionQuota.Usage(remaining = 3, usedInPeriod = 2)
            } else {
                BasicInspectionQuota.Usage(remaining = BasicInspectionQuota.LIMIT, usedInPeriod = 0)
            },
            onBack = {},
            onLogin = {},
            onLogoutConfirmed = {},
            onWithdrawalConfirmed = {},
            onUpgrade = {},
            onNavigationSelected = {},
        )
    }
}

@Preview(name = "마이페이지 · 회원탈퇴 확인", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun MyPageWithdrawalConfirmationPreview() = AccountDialogPreview {
    WithdrawalConfirmationContent(onCancel = {}, onConfirm = {})
}

@Preview(name = "마이페이지 · 로그아웃 확인", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun MyPageLogoutConfirmationPreview() = AccountDialogPreview {
    LogoutConfirmationContent(onCancel = {}, onConfirm = {})
}

@Composable
private fun AccountDialogPreview(content: @Composable () -> Unit) = DundueniFETheme {
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0x73000000)).padding(horizontal = 34.dp),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
