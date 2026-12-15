package com.dundueni.app.feature.home

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dundueni.app.feature.history.HistoryRecord
import com.dundueni.app.feature.history.HistoryType
import com.dundueni.app.feature.analysisresult.RiskLevel
import com.dundueni.app.ui.theme.DundueniFETheme
import org.junit.Rule
import com.dundueni.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HomeNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun recentHistoryDistinguishesLoadingFailureEmptyAndFreshRecords() {
        val history = mutableStateOf<Result<List<HistoryRecord>>?>(null)
        var opened: String? = null
        var retries = 0
        compose.setContent {
            DundueniFETheme {
                RecentHistoryCard(history.value, { opened = it }, { retries++; history.value = null })
            }
        }
        compose.onNodeWithText("최근 검사 기록을 불러오는 중이에요").assertIsDisplayed()
        compose.runOnIdle { history.value = Result.failure(IllegalStateException("synthetic failure")) }
        compose.onNodeWithText("최근 검사 기록을 불러오지 못했어요").assertIsDisplayed()
        compose.onNodeWithText("아직 저장된 검사 기록이 없어요").assertDoesNotExist()
        compose.onNodeWithText("다시 시도").performClick()
        compose.onNodeWithText("최근 검사 기록을 불러오는 중이에요").assertIsDisplayed()
        assertEquals(1, retries)
        compose.runOnIdle { history.value = Result.success(emptyList()) }
        compose.onNodeWithText("아직 저장된 검사 기록이 없어요").assertIsDisplayed()

        val queued = HistoryRecord("queued", RiskLevel.SAFE, 10, HistoryType.TEXT, status = "QUEUED")
        val failed = HistoryRecord("failed", RiskLevel.SAFE, 20, HistoryType.IMAGE, status = "FAILED")
        compose.runOnIdle { history.value = Result.success(listOf(queued)) }
        compose.onNodeWithText("분석 중").assertIsDisplayed()
        compose.onNodeWithText("안전").assertDoesNotExist()
        compose.onNodeWithText(queued.title).performClick()
        assertEquals("queued", opened)

        compose.runOnIdle { history.value = Result.success(listOf(failed, queued)) }
        compose.onNodeWithText("분석 실패").assertIsDisplayed()
        compose.onNodeWithText(failed.title).performClick()
        assertEquals("failed", opened)
    }

    @Test fun returnToHomeClearsScanStackAndFinishesCurrentActivity() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()

        activity.returnToHome()

        val intent = shadowOf(activity).nextStartedActivity
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertTrue(intent.getBooleanExtra(MainActivity.EXTRA_OPEN_HOME, false))
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        assertTrue(activity.isFinishing)
    }
}
