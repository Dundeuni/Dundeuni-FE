package com.dundueni.app.feature.mypage

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.dundueni.app.BuildConfig
import com.dundueni.app.ui.theme.DundueniFETheme
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MyPageSupportTest {
    @get:Rule val compose = createComposeRule()

    @Test fun withdrawalRequiresAcknowledgementAndExplainsUnavailableAction() {
        compose.setContent {
            DundueniFETheme {
                MyPageAccountActions(
                    onLogoutConfirmed = { error("Withdrawal must not log out the account") },
                    onWithdrawalConfirmed = null,
                )
            }
        }

        val withdrawal = compose.onNodeWithText("회원탈퇴")
        val proceed = compose.onNodeWithText("탈퇴 진행하기")
        val acknowledgement = compose.onNodeWithText("[필수]", substring = true)
        val unavailable = compose.onNodeWithText("현재 앱에서는 회원탈퇴를 지원하지 않습니다.")

        withdrawal.performClick()
        proceed.assertIsNotEnabled()
        acknowledgement.performClick()
        compose.onNodeWithText("든든이 계속 쓰고 보호받기").performScrollTo().performClick()
        proceed.assertDoesNotExist()
        unavailable.assertDoesNotExist()

        withdrawal.performClick()
        proceed.assertIsNotEnabled()
        acknowledgement.performClick()
        proceed.performScrollTo().performClick()
        unavailable.assertIsDisplayed()
        compose.onNodeWithText("확인").performClick()
        withdrawal.assertIsDisplayed()
    }

    @Test fun signedInNicknameStaysVisibleDuringProfileFailureAndEmailMayBeAbsent() {
        val profile = mutableStateOf<Pair<String, String?>>("First profile" to "first@example.com")
        compose.setContent {
            DundueniFETheme {
                val today = LocalDate.of(2026, 12, 15)
                MyPageScreen(
                    signedIn = true,
                    nickname = profile.value.first,
                    email = profile.value.second,
                    firstDate = today,
                    today = today,
                    inspections = null,
                    familyCount = null,
                    quotaUsage = null,
                    onBack = {},
                    onLogin = {},
                    onLogoutConfirmed = {},
                    onWithdrawalConfirmed = null,
                    onUpgrade = {},
                    onNavigationSelected = {},
                    profileFailure = "Server unavailable",
                )
            }
        }

        compose.onNodeWithText("First profile").assertIsDisplayed()
        compose.onNodeWithText("first@example.com").assertIsDisplayed()
        compose.runOnIdle { profile.value = "Second profile" to null }
        compose.onNodeWithText("Second profile").assertIsDisplayed()
        compose.onNodeWithText("First profile").assertDoesNotExist()
        compose.onNodeWithText("first@example.com").assertDoesNotExist()
        compose.onNodeWithText("Server unavailable", substring = true).assertIsDisplayed()
    }

    @Test fun supportRowsShowFeedbackAndInstalledBuildVersion() {
        compose.setContent {
            DundueniFETheme {
                val today = LocalDate.of(2026, 12, 15)
                MyPageScreen(
                    signedIn = false,
                    nickname = null,
                    email = null,
                    firstDate = today,
                    today = today,
                    inspections = null,
                    familyCount = null,
                    quotaUsage = null,
                    onBack = {},
                    onLogin = {},
                    onLogoutConfirmed = {},
                    onWithdrawalConfirmed = null,
                    onUpgrade = {},
                    onNavigationSelected = {},
                )
            }
        }

        val feedback = mapOf(
            "공지사항 & 신종 사기 수법 알림" to "공지사항과 신종 사기 수법 알림은 준비 중입니다.",
            "고객센터 및 오탐지 제보" to "고객센터 연결 기능은 준비 중입니다.",
            "서비스 이용약관 및 개인정보 처리방침" to "서비스 이용약관과 개인정보 처리방침 전문은 준비 중입니다.",
            "앱 버전" to "든든이 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        )
        feedback.forEach { (label, message) ->
            compose.onNodeWithText(label).performScrollTo().performClick()
            compose.onNodeWithText(message).assertIsDisplayed()
            compose.onNodeWithText("확인").performClick()
        }
    }
}
