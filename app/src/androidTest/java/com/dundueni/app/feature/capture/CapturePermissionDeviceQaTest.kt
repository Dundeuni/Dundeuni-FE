package com.dundueni.app.feature.capture

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Base64
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.dundueni.app.BuildConfig
import com.dundueni.app.MainActivity
import com.dundueni.app.data.auth.AuthSession
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.data.auth.AuthSessionSource
import com.dundueni.app.feature.floatingbutton.FloatingButtonManager
import com.dundueni.app.feature.floatingbutton.FloatingButtonPreferences
import com.dundueni.app.feature.payment.BasicInspectionQuota
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class CapturePermissionDeviceQaTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun permissionReturnAndSystemCancelKeepTheFloatingButtonOff() = withQaSession { remaining ->
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithText("AI 화면\n검사").performClick()
            waitForResumed("com.android.settings")
            shell("input keyevent KEYCODE_BACK")
            waitForResumed("MainActivity")
            assertFalse(FloatingButtonManager.isUserEnabled(context))
            assertFalse(services().contains("FloatingButtonService"))

            compose.onNodeWithText("AI 화면\n검사").performClick()
            waitForResumed("com.android.settings")
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            shell("input keyevent KEYCODE_BACK")
            waitForResumed("MediaProjectionTestActivity")
            assertTrue(services().contains("foregroundId=1001"))
            assertFalse(services().contains("MediaProjectionService"))
            clickDisclosure()
            waitForResumed("MediaProjectionPermissionActivity")
            assertFalse(services().contains("MediaProjectionService"))
            shell("input keyevent KEYCODE_BACK")
            waitForResumed("MainActivity")
            await { !services().contains("FloatingButtonService") }
            assertFalse(services().contains("MediaProjectionService"))
            assertFalse(FloatingButtonManager.isUserEnabled(context))
            assertEquals(remaining, checkNotNull(BasicInspectionQuota.current(context)).remaining())

            compose.onNodeWithText("이미지\n검사").performClick()
            await { isResumed("providers.media") || isResumed("documentsui") }
            shell("input keyevent KEYCODE_BACK")
            waitForResumed("MainActivity")
            assertEquals(remaining, checkNotNull(BasicInspectionQuota.current(context)).remaining())

            compose.onNodeWithContentDescription("화면 위 플로팅 버튼 띄우기").performClick()
            await { FloatingButtonManager.isUserEnabled(context) && services().contains("foregroundId=1001") }
            compose.onNodeWithContentDescription("화면 위 플로팅 버튼 숨기기").performClick()
            await { !services().contains("FloatingButtonService") }
        }
    }

    @Test fun enablePermissionReturnSurvivesActivityRecreation() = withQaSession {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var original: MainActivity
            scenario.onActivity { original = it }
            compose.onNodeWithContentDescription("화면 위 플로팅 버튼 띄우기").performClick()
            waitForResumed("com.android.settings")
            instrumentation.runOnMainSync { original.recreate() }
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            shell("input keyevent KEYCODE_BACK")
            waitForResumed("MainActivity")
            await { FloatingButtonManager.isUserEnabled(context) && services().contains("foregroundId=1001") }
            assertFalse(services().contains("MediaProjectionService"))
            assertFalse(isResumed("MediaProjectionTestActivity"))
            scenario.onActivity { assertFalse(it === original) }
        }
    }

    @Test fun approvedCaptureHandsOffOneFrameToLoopback() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("captureLoopback") == "true")
        check(BuildConfig.ANALYSIS_API_BASE_URL == "http://127.0.0.1:18763/" && BuildConfig.AUTH_API_BASE_URL.isEmpty())
        withQaSession { remaining ->
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.onNodeWithText("AI 화면\n검사").performClick()
                waitForResumed("MediaProjectionTestActivity")
                clickDisclosure()
                waitForResumed("MediaProjectionPermissionActivity")
                await {
                    val root = instrumentation.uiAutomation.rootInActiveWindow ?: return@await false
                    val button = root.findAccessibilityNodeInfosByViewId("android:id/button1").firstOrNull()
                        ?: listOf("Start now", "Share", "Start", "공유", "시작").firstNotNullOfOrNull { label ->
                            root.findAccessibilityNodeInfosByText(label).firstOrNull { it.isClickable }
                        }
                    button?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true
                }
                waitForResumed("AnalysisActivity")
                compose.waitUntil(10_000) { compose.onAllNodesWithText("HTTP 상태: 422", substring = true).fetchSemanticsNodes().isNotEmpty() }
                await { !services().contains("MediaProjectionService") }
                assertTrue(shell("dumpsys media_projection").contains("null", ignoreCase = true))
                assertEquals(remaining, checkNotNull(BasicInspectionQuota.current(context)).remaining())
                compose.onNodeWithText("검사 취소").performClick()
                await { !services().contains("FloatingButtonService") }
            }
        }
    }

    private fun withQaSession(action: (Int) -> Unit) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("captureQa") == "true")
        check(shell("settings get global airplane_mode_on").trim() == "1")
        val store = AuthSessionRuntime.store(context)
        val preferences = context.getSharedPreferences(FloatingButtonPreferences.PREFERENCES_NAME, 0)
        val originalSession = store.read()
        val originalEnabled = FloatingButtonManager.isUserEnabled(context)
        val expiry = System.currentTimeMillis() / 1_000 + 600
        fun encode(text: String) = Base64.encodeToString(text.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val sample = AuthSession(
            "${encode("{}")}.${encode("""{"sub":"capture-qa","exp":$expiry}""")}.test",
            AuthSessionSource.BACKEND, expiry, true, userId = "capture-qa",
        )
        try {
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW deny")
            preferences.edit().putBoolean(FloatingButtonPreferences.KEY_ENABLED, false).commit()
            store.save(sample)
            val remaining = checkNotNull(BasicInspectionQuota.current(context)).remaining()
            check(remaining > 0)
            action(remaining)
        } finally {
            instrumentation.runOnMainSync { FloatingButtonManager.stop(context) }
            preferences.edit().putBoolean(FloatingButtonPreferences.KEY_ENABLED, originalEnabled).commit()
            store.clear()
            originalSession?.takeIf { it.isValid() }?.let(store::save)
            shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW default")
        }
    }

    private fun clickDisclosure() = await {
        instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText("계속")
            ?.any { it.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) } == true
    }

    private fun waitForResumed(name: String) = await { isResumed(name) }

    private fun isResumed(name: String) =
        shell("dumpsys activity activities").lineSequence().any {
            ("topResumedActivity" in it || "mResumedActivity" in it) && name in it
        }

    private fun services() = shell("dumpsys activity services ${context.packageName}")

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        assertTrue(condition())
    }
}
