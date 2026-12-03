package com.dundueni.app.feature.auth

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.WindowInsets
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.filters.SdkSuppress
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.dundueni.app.MainActivity
import com.dundueni.app.data.auth.AuthSession
import com.dundueni.app.data.auth.AuthSessionRuntime
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertTrue

/** 실제 Activity 연결·회전 및 로그인·회원가입 폼 검증. */
@SdkSuppress(minSdkVersion = 30)
class AuthFlowQaTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val authIsolation = object : ExternalResource() {
        private var previous: AuthSession? = null
        private lateinit var onboarding: AuthQaOnboardingState
        private val store get() = AuthSessionRuntime.store(InstrumentationRegistry.getInstrumentation().targetContext)
        override fun before() {
            onboarding = AuthQaOnboardingState(InstrumentationRegistry.getInstrumentation().targetContext).also { it.skip() }
            previous = store.read(); store.clear()
        }
        override fun after() { store.clear(); previous?.takeIf { it.isValid() }?.let(store::save); onboarding.restore() }
    }
    @get:Rule val rules = RuleChain.outerRule(authIsolation).around(compose)

    private fun click(text: String) {
        val node = compose.onNodeWithText(text)
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()
    }
    private fun input(label: String, value: String) = compose.onNodeWithContentDescription(label)
        .performScrollTo().performTextReplacement(value)

    private fun waitForText(text: String) {
        compose.waitUntil(10_000) { runCatching { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false) }
    }

    private fun currentActivity(): Activity {
        var activity: Activity? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).single()
        }
        return requireNotNull(activity)
    }

    private fun back() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { currentResumed().onBackPressedDispatcherOrFinish() }
        compose.waitForIdle()
    }

    private fun currentResumed(): Activity = ActivityLifecycleMonitorRegistry.getInstance()
        .getActivitiesInStage(Stage.RESUMED).single()

    private fun Activity.onBackPressedDispatcherOrFinish() {
        (this as androidx.activity.ComponentActivity).onBackPressedDispatcher.onBackPressed()
    }

    private fun rotate(orientation: Int) {
        val previous = currentActivity()
        InstrumentationRegistry.getInstrumentation().runOnMainSync { previous.requestedOrientation = orientation }
        val expected = if (orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        compose.waitUntil(10_000) {
            var ready = false
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                ready = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .firstOrNull()?.resources?.configuration?.orientation == expected
            }
            ready
        }
        compose.waitForIdle()
    }

    private fun openKeyboard(label: String) {
        val field = compose.onNodeWithContentDescription(label)
        field.performScrollTo().performClick()
        compose.waitUntil(10_000) {
            var visible = false
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                visible = currentResumed().window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
            }
            visible
        }
        compose.waitForIdle()
    }

    private fun assertAboveKeyboard(node: SemanticsNodeInteraction) {
        var keyboardTop = 0
        // IME 표시·회전 애니메이션은 Compose의 idle 신호 뒤에도 진행될 수 있다.
        compose.waitUntil(5_000) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val view = currentResumed().window.decorView
                keyboardTop = view.height - view.rootWindowInsets.getInsets(WindowInsets.Type.ime()).bottom
            }
            val semantics = node.fetchSemanticsNode()
            semantics.boundsInWindow.height >= semantics.size.height - 1 &&
                semantics.boundsInWindow.bottom <= keyboardTop + 1
        }
        node.assertIsDisplayed()
        val semantics = node.fetchSemanticsNode()
        assertTrue("Node clipped: ${semantics.boundsInWindow}, size=${semantics.size}",
            semantics.boundsInWindow.height >= semantics.size.height - 1)
        assertTrue("Node behind keyboard: ${semantics.boundsInWindow}, IME top=$keyboardTop",
            semantics.boundsInWindow.bottom <= keyboardTop + 1)
    }

    private fun openCredentials() {
        waitForText("빠른 검사")
        click("My 쉼터")
        waitForText("회원가입")
        click("회원가입")
        waitForText("약관 동의")
        click("서비스 이용약관 동의")
        click("개인정보 수집 동의")
        click("연령 확인 및 보호자 동의")
        click("다음 단계로")
        waitForText("가입 정보 입력")
    }

    @Test fun signupFormAllowsEditingEmailAndValidatesCredentials() {
        openCredentials()
        compose.onNodeWithText("본인 인증").assertDoesNotExist()
        compose.onNodeWithText("회원가입 완료하기").assertIsNotEnabled()
        input("이메일 주소", "invalid")
        compose.onNodeWithText("이메일 형식을 확인해 주세요.").performScrollTo().assertIsDisplayed()
        input("이메일 주소", "qa@kau.kr")
        input("비밀번호", "ValidPass123!")
        input("비밀번호 확인", "WrongPass123!")
        input("닉네임 설정", "a".repeat(31))
        compose.onNodeWithText("비밀번호가 일치하지 않습니다.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("글자 제한수를 초과하였습니다.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("회원가입 완료하기").assertIsNotEnabled()
        input("비밀번호 확인", "ValidPass123!")
        input("닉네임 설정", "tester")
        compose.onNodeWithText("회원가입 완료하기").assertIsEnabled()
    }

    @Test fun signupFieldsSurviveRotationAndBackReturnsToTerms() {
        openCredentials()
        input("이메일 주소", "qa@kau.kr")
        input("비밀번호", "ValidPass123!")
        input("비밀번호 확인", "ValidPass123!")
        input("닉네임 설정", "tester")
        rotate(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
        compose.onNodeWithContentDescription("이메일 주소").assertTextEquals("qa@kau.kr")
        compose.onNodeWithContentDescription("닉네임 설정").assertTextEquals("tester")
        compose.onNodeWithText("회원가입 완료하기").assertIsEnabled()
        rotate(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
        back()
        waitForText("약관 동의")
        compose.onNodeWithContentDescription("서비스 이용약관 동의").assertIsOn()
        compose.onNodeWithContentDescription("개인정보 수집 동의").assertIsOn()
        compose.onNodeWithContentDescription("연령 확인 및 보호자 동의").assertIsOn()
    }

    @Test fun loginKeyboardNextDoneAndButtonRemainAccessible() {
        click("My 쉼터")
        click("로그인")
        waitForText("이메일로 로그인")
        input("이메일 계정", "qa@kau.kr")
        openKeyboard("이메일 계정")
        assertAboveKeyboard(compose.onNodeWithContentDescription("이메일 계정"))
        assertAboveKeyboard(compose.onNodeWithText("로그인"))
        compose.onNodeWithContentDescription("이메일 계정").performImeAction()
        compose.onNodeWithContentDescription("비밀번호").assertIsFocused()
        input("비밀번호", "ValidPass123!")
        rotate(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
        openKeyboard("비밀번호")
        assertAboveKeyboard(compose.onNodeWithContentDescription("비밀번호"))
        assertAboveKeyboard(compose.onNodeWithText("로그인"))
        input("비밀번호", "")
        compose.onNodeWithContentDescription("비밀번호").performImeAction()
        waitForText("비밀번호를 입력해 주세요.")
        rotate(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
    }

    @Test fun signupKeyboardDoesNotCoverFieldsOrFooter() {
        openCredentials()
        input("이메일 주소", "qa@kau.kr")
        openKeyboard("이메일 주소")
        assertAboveKeyboard(compose.onNodeWithContentDescription("이메일 주소"))
        assertAboveKeyboard(compose.onNodeWithText("회원가입 완료하기"))
        compose.onNodeWithContentDescription("이메일 주소").performImeAction()
        compose.onNodeWithContentDescription("비밀번호").assertIsFocused()
        rotate(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
        input("비밀번호", "ValidPass123!")
        openKeyboard("비밀번호")
        assertAboveKeyboard(compose.onNodeWithContentDescription("비밀번호"))
        assertAboveKeyboard(compose.onNodeWithText("회원가입 완료하기"))
        compose.onNodeWithContentDescription("비밀번호").performImeAction()
        compose.onNodeWithContentDescription("비밀번호 확인").assertIsFocused()
        input("비밀번호 확인", "ValidPass123!")
        compose.onNodeWithContentDescription("비밀번호 확인").performImeAction()
        compose.onNodeWithContentDescription("닉네임 설정").assertIsFocused()
        input("닉네임 설정", "tester")
        openKeyboard("닉네임 설정")
        assertAboveKeyboard(compose.onNodeWithContentDescription("닉네임 설정"))
        assertAboveKeyboard(compose.onNodeWithText("회원가입 완료하기"))
        rotate(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
        openKeyboard("닉네임 설정")
        assertAboveKeyboard(compose.onNodeWithContentDescription("닉네임 설정"))
        assertAboveKeyboard(compose.onNodeWithText("회원가입 완료하기"))
    }
}
