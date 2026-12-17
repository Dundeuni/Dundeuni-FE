package com.dundueni.app.feature.payment

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.dundueni.app.data.auth.AuthSession
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.data.auth.AuthSessionSource
import com.dundueni.app.data.auth.AuthSessionStore
import com.dundueni.app.feature.analysis.InspectionCompletionDelivery
import com.dundueni.app.feature.analysis.deliverImageResult
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28])
class BasicInspectionQuotaTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun clearQuota() {
        context.getSharedPreferences(BasicInspectionQuota.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun fiveCompletedInspectionsAreAllowedAndDuplicateResultDoesNotConsumeAnotherUse() {
        val quota = BasicInspectionQuota(context, "account-a")
        assertTrue(quota.recordCompleted("first"))
        assertTrue(quota.recordCompleted("first"))
        assertEquals(4, quota.remaining())
        (2..5).forEach { assertTrue(quota.recordCompleted("result-$it")) }
        assertEquals(0, quota.remaining())
        assertFalse(quota.canInspect())
        assertFalse(quota.recordCompleted("sixth"))
    }

    @Test fun remainingUsesPersistAcrossInstances() {
        val firstInstance = BasicInspectionQuota(context, "account-a")
        assertEquals(5, firstInstance.remaining())
        assertTrue(firstInstance.recordCompleted("result-1"))
        val restoredInstance = BasicInspectionQuota(context, "account-a")
        assertEquals(4, restoredInstance.remaining())
        assertTrue(restoredInstance.recordCompleted("result-1"))
        assertEquals(4, firstInstance.remaining())
    }

    @Test fun debugManualResetRestoresAllUses() {
        val quota = BasicInspectionQuota(context, "account-a")
        assertTrue(quota.recordCompleted("result-1"))
        assertEquals(4, quota.remaining())

        assertTrue(quota.resetForDebug())
        assertEquals(5, BasicInspectionQuota(context, "account-a").remaining())
    }

    @Test fun monthlyBoundaryDoesNotCarryDatedUsageOrChargeDuplicateDelivery() {
        var now = ZonedDateTime.parse("2026-12-31T23:59:59+09:00")
        val quota = BasicInspectionQuota(context, "account-a") { now }
        repeat(5) { assertTrue(quota.recordCompleted("december-$it")) }
        assertFalse(quota.recordCompleted("december-overflow"))
        assertEquals(BasicInspectionQuota.Usage(0, 5), BasicInspectionQuota(context, "account-a") { now }.usage())

        now = now.plusSeconds(1)
        assertEquals(BasicInspectionQuota.Usage(5, 0), quota.usage())
        assertTrue(quota.recordCompleted("december-4"))
        assertFalse(quota.recordCompleted("december-overflow"))
        assertEquals(5, quota.remaining())
        assertTrue(quota.recordCompleted("january"))
        assertEquals(BasicInspectionQuota.Usage(4, 1), quota.usage())
    }

    @Test fun legacyDeviceUsageStaysUnassignedAndDoesNotAffectDedupe() {
        val now = ZonedDateTime.parse("2026-12-10T12:00:00+09:00")
        val preferences = context.getSharedPreferences(BasicInspectionQuota.PREFERENCES_NAME, Context.MODE_PRIVATE)
        val ids = setOf("shared-id", "undated")
        val times = JSONObject().put("shared-id", now.toInstant().toEpochMilli()).toString()
        preferences.edit()
            .putStringSet("completed_ids", ids)
            .putString("completion_times", times)
            .putString("legacy_carry_month", "2026-12")
            .commit()

        val quotaA = BasicInspectionQuota(context, "account-a") { now }
        val quotaB = BasicInspectionQuota(context, "account-b") { now }
        assertEquals(5, quotaA.remaining())
        assertEquals(5, quotaB.remaining())
        assertTrue(quotaA.recordCompleted("shared-id"))
        assertEquals(4, quotaA.remaining())
        assertEquals(5, quotaB.remaining())
        assertEquals(ids, preferences.getStringSet("completed_ids", null))
        assertEquals(times, preferences.getString("completion_times", null))
        assertEquals("2026-12", preferences.getString("legacy_carry_month", null))
    }

    @Test fun accountsKeepTheirOwnAllowanceAfterSignOutAndSignIn() = withQuotaSessions { sessions ->
        val accountA = quotaTestSession("account-a")
        val accountB = quotaTestSession("account-b")
        sessions.save(accountA)
        assertEquals(5, currentQuota().remaining())
        repeat(5) { assertTrue(currentQuota().recordCompleted("result-$it")) }
        assertEquals(0, currentQuota().remaining())
        assertFalse(currentQuota().canInspect())
        sessions.clear()
        assertNull(BasicInspectionQuota.current(context))

        sessions.save(accountB)
        assertEquals(5, currentQuota().remaining())
        assertTrue(currentQuota().canInspect())
        assertTrue(currentQuota().recordCompleted("result-0"))
        assertEquals(4, currentQuota().remaining())

        sessions.save(quotaTestSession("account-a"))
        assertEquals(0, currentQuota().remaining())
        sessions.save(quotaTestSession("account-b"))
        assertEquals(4, currentQuota().remaining())
    }

    @Test fun lateCompletionOnlyChargesTheAccountBoundAtInspectionStart() = withQuotaSessions { sessions ->
        val accountA = quotaTestSession("account-a")
        sessions.save(accountA)
        val quotaAtStart = checkNotNull(BasicInspectionQuota.current(context, accountA.localId))
        val delivery = InspectionCompletionDelivery()

        sessions.save(quotaTestSession("account-b"))
        assertNull(BasicInspectionQuota.current(context, accountA.localId))
        assertTrue(currentQuota().recordCompleted("b-result"))
        assertTrue(delivery.deliverImageResult("late-a-result", quotaAtStart) { true })
        assertEquals(4, currentQuota().remaining())

        sessions.save(quotaTestSession("account-a"))
        assertEquals(4, currentQuota().remaining())
    }

    private fun currentQuota(): BasicInspectionQuota = checkNotNull(BasicInspectionQuota.current(context))

    @Test fun lastUseAndLateCompletionBothReachTheResultExactlyOnce() {
        val quota = BasicInspectionQuota(context, "account-a")
        repeat(4) { quota.recordCompleted("earlier-$it") }
        val deliveries = InspectionCompletionDelivery()
        val presented = mutableListOf<String>()

        assertTrue(deliveries.deliverImageResult("last", quota) { presented.add("foreground") })
        assertEquals(0, quota.remaining())
        assertFalse(deliveries.deliverImageResult("last", quota) { error("Duplicate foreground delivery") })
        assertFalse(deliveries.deliverImageResult("late", quota) { false })
        assertTrue(deliveries.deliverImageResult("late", quota) { presented.add("overlay or foreground fallback") })
        assertFalse(deliveries.deliverImageResult("late", quota) { error("Duplicate late delivery") })
        assertEquals(listOf("foreground", "overlay or foreground fallback"), presented)
        assertEquals(BasicInspectionQuota.Usage(0, 5), quota.usage())
    }

    @Test fun concurrentCompletionsCannotExceedFiveUses() {
        val appContext = context
        val lastMonth = ZonedDateTime.parse("2026-12-31T23:59:59+09:00")
        val priorQuota = BasicInspectionQuota(context, "account-a") { lastMonth }
        repeat(5) { assertTrue(priorQuota.recordCompleted("prior-$it")) }
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        try {
            val results = (1..20).map { index ->
                pool.submit<Boolean> {
                    start.await()
                    BasicInspectionQuota(appContext, "account-a") { lastMonth.plusSeconds(1) }.recordCompleted("parallel-$index")
                }
            }
            start.countDown()
            assertEquals(5, results.count { it.get(10, TimeUnit.SECONDS) })
            assertEquals(0, BasicInspectionQuota(appContext, "account-a") { lastMonth.plusSeconds(1) }.remaining())
        } finally {
            pool.shutdownNow()
        }
    }
}

internal fun quotaTestSession(userId: String): AuthSession {
    val payload = Base64.encodeToString(
        """{"exp":4102444800}""".toByteArray(),
        Base64.URL_SAFE or Base64.NO_WRAP,
    )
    return AuthSession("test.$payload.signature", AuthSessionSource.BACKEND, userId = userId, localId = java.util.UUID.randomUUID().toString())
}

internal fun withQuotaSessions(block: (AuthSessionStore) -> Unit) {
    val field = AuthSessionRuntime::class.java.getDeclaredField("store").apply { isAccessible = true }
    val previous = field.get(AuthSessionRuntime)
    val sessions = object : AuthSessionStore {
        private var current: AuthSession? = null
        override fun read() = current
        override fun save(session: AuthSession) { current = session }
        override fun clear() { current = null }
    }
    field.set(AuthSessionRuntime, sessions)
    try {
        block(sessions)
    } finally {
        field.set(AuthSessionRuntime, previous)
    }
}
