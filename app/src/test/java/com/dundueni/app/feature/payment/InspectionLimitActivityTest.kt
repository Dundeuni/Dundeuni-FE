package com.dundueni.app.feature.payment

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.dundueni.app.feature.floatingbutton.FloatingButtonService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class InspectionLimitActivityTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun exhaustedPopupRejectsRepeatsAndReleasesFloatingSuspensionOnLaterOrUpgrade() = withQuotaSessions { sessions ->
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions("${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        sessions.save(quotaTestSession("popup-account"))
        val quota = checkNotNull(BasicInspectionQuota.current(context))
        val popupComponent = ComponentName(context, InspectionLimitActivity::class.java)
        val hiddenState = "pending=[inspection-limit:"
        assertFalse(showLimitIfExhausted(context))
        repeat(5) { assertTrue(quota.recordCompleted("used-$it")) }
        assertTrue(showLimitIfExhausted(context))
        val popupIntent = shadowOf(context).nextStartedActivity
        assertEquals(popupComponent, popupIntent.component)
        assertTrue(popupIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TOP, context.packageManager.getActivityInfo(popupComponent, 0).launchMode)

        ActivityScenario.launch<InspectionLimitActivity>(popupIntent).use { scenario ->
            compose.onNodeWithText("검사 횟수를 다 썼어요").assertIsDisplayed()
            assertTrue(FloatingButtonService.debugState(context).contains(hiddenState))
            scenario.onActivity { activity ->
                repeat(3) { assertTrue(showLimitIfExhausted(activity)) }
                assertNull(shadowOf(activity).nextStartedActivity)
                // A launch already queued in a different task also exits before showing content.
                val duplicate = Robolectric.buildActivity(InspectionLimitActivity::class.java).create()
                assertTrue(duplicate.get().isFinishing)
                duplicate.destroy()
            }
            compose.onNodeWithText("다음에 하기").performClick()
        }
        assertFalse(FloatingButtonService.debugState(context).contains(hiddenState))
        assertEquals(0, quota.remaining())

        ActivityScenario.launch<InspectionLimitActivity>(popupIntent).use { scenario ->
            lateinit var popup: InspectionLimitActivity
            scenario.onActivity { popup = it }
            compose.onNodeWithText("요금제 업그레이드").performClick()
            val payment = shadowOf(popup).nextStartedActivity
            assertEquals(ComponentName(context, PaymentActivity::class.java), payment.component)
            assertTrue(popup.isFinishing)
        }
        assertFalse(FloatingButtonService.debugState(context).contains(hiddenState))
        assertEquals(0, quota.remaining())
    }
}
