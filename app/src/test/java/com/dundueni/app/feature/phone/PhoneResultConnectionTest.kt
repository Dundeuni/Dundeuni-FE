package com.dundueni.app.feature.phone

import android.content.Context
import android.content.Intent
import android.util.Base64
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.lifecycle.ViewModelProvider
import com.dundueni.app.data.auth.AuthSession
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.data.auth.AuthSessionSource
import com.dundueni.app.data.auth.AuthSessionStore
import com.dundueni.app.data.remote.api.PhoneAnalysisResponseDto
import com.dundueni.app.feature.analysis.bindInspectionOwner
import com.dundueni.app.feature.analysisresult.AnalysisResultActivity
import com.dundueni.app.feature.analysisresult.AnalysisResultJsonAdapter
import com.dundueni.app.feature.analysisresult.RiskLevel
import com.dundueni.app.feature.history.HistoryType
import com.dundueni.app.feature.payment.BasicInspectionQuota
import com.google.gson.Gson
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneResultConnectionTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val response = Gson().fromJson(
        """{"analysisId":"d13ea8aa-9efa-4cc0-86e4-cb46e20e2bbc","status":"COMPLETED"}""",
        PhoneAnalysisResponseDto::class.java,
    )

    @Test fun phonePostRoundTripStaysNeutralWithoutInventedContent() {
        val decoded = AnalysisResultJsonAdapter.decode(Gson().toJson(response.toPb05Result()))
        assertEquals(response.analysisId, decoded.id)
        assertEquals(HistoryType.PHONE, decoded.historyType)
        assertEquals(RiskLevel.UNKNOWN, decoded.riskLevel)
        assertTrue(decoded.evidence.isEmpty())
        assertTrue(decoded.guidance.isEmpty())
        assertNull(decoded.fraudScore)
        assertNull(decoded.aiScore)
    }

    @Test fun realSuccessOpensResultWithoutConsumingQuotaAtFiveOrZero() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions("${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        val claims = Base64.encodeToString("""{"exp":4102444800}""".toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP)
        val session = AuthSession(accessToken = "synthetic.$claims.signature", source = AuthSessionSource.BACKEND, userId = "phone-result-account")
        val sessions = object : AuthSessionStore {
            private var current: AuthSession? = session
            override fun read() = current
            override fun save(session: AuthSession) { current = session }
            override fun clear() { current = null }
        }
        val runtimeStore = AuthSessionRuntime::class.java.getDeclaredField("store").apply { isAccessible = true }
        val previousStore = runtimeStore.get(AuthSessionRuntime)
        runtimeStore.set(AuthSessionRuntime, sessions)
        try {
            val quota = checkNotNull(BasicInspectionQuota.current(context))
            assertPhoneResultLeavesQuotaUnchanged(context, quota)
            repeat(BasicInspectionQuota.LIMIT) { assertTrue(quota.recordCompleted("image-$it")) }
            assertPhoneResultLeavesQuotaUnchanged(context, quota)

            sessions.clear()
            assertNull(BasicInspectionQuota.current(context))
            sessions.save(session.copy(localId = java.util.UUID.randomUUID().toString()))
            val restoredQuota = checkNotNull(BasicInspectionQuota.current(context))
            assertEquals(0, restoredQuota.remaining())
            assertPhoneResultLeavesQuotaUnchanged(context, restoredQuota)
        } finally {
            runtimeStore.set(AuthSessionRuntime, previousStore)
        }
    }

    private fun assertPhoneResultLeavesQuotaUnchanged(context: Context, quota: BasicInspectionQuota) {
        val remainingBefore = quota.remaining()
        val launch = Intent(context, PhoneInputActivity::class.java).bindInspectionOwner(context)
        ActivityScenario.launch<PhoneInputActivity>(launch).use { scenario ->
            scenario.onActivity { activity ->
                val vm = ViewModelProvider(activity)[PhoneInspectionViewModel::class.java]
                val field = PhoneInspectionViewModel::class.java.getDeclaredField("mutableUiState").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                val state = field.get(vm) as MutableStateFlow<PhoneInspectionUiState>
                state.value = PhoneInspectionUiState.Success(response)
            }
            compose.waitUntil(timeoutMillis = 5_000) {
                var started = false
                scenario.onActivity { started = shadowOf(it).peekNextStartedActivity() != null }
                started
            }
            scenario.onActivity { activity ->
                val intent = shadowOf(activity).nextStartedActivity
                assertEquals(AnalysisResultActivity::class.java.name, intent.component!!.className)
                assertFalse(intent.getBooleanExtra(AnalysisResultActivity.EXTRA_IS_DEMO, true))
                assertFalse(intent.hasExtra(AnalysisResultActivity.EXTRA_RESULT_JSON))
                val json = requireNotNull(AnalysisResultActivity.readDelivery(activity, intent)?.resultJson)
                val result = AnalysisResultJsonAdapter.decode(json)
                assertEquals(RiskLevel.UNKNOWN, result.riskLevel)
                assertEquals(HistoryType.PHONE, result.historyType)
                assertEquals(PhoneInspectionUiState.Idle, ViewModelProvider(activity)[PhoneInspectionViewModel::class.java].uiState.value)
                assertNull(shadowOf(activity).nextStartedActivity)
            }
        }
        assertEquals(remainingBefore, quota.remaining())
    }
    @Test fun pendingOrMalformedPhoneResponsesDoNotProduceCompletedResults() {
        assertThrows(IllegalArgumentException::class.java) { response.copy(status = "QUEUED").toPb05Result() }
        assertThrows(IllegalArgumentException::class.java) { response.copy(analysisId = null).toPb05Result() }
    }
}
