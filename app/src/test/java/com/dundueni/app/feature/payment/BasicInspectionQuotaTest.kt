package com.dundueni.app.feature.payment

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dundueni.app.feature.analysis.InspectionCompletionDelivery
import com.dundueni.app.feature.analysis.deliverImageResult
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        context.getSharedPreferences("basic_inspection_quota", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun fiveCompletedInspectionsAreAllowedAndDuplicateResultDoesNotConsumeAnotherUse() {
        val quota = BasicInspectionQuota(context)
        assertTrue(quota.recordCompleted("first"))
        assertTrue(quota.recordCompleted("first"))
        assertEquals(4, quota.remaining())
        (2..5).forEach { assertTrue(quota.recordCompleted("result-$it")) }
        assertEquals(0, quota.remaining())
        assertFalse(quota.canInspect())
        assertFalse(quota.recordCompleted("sixth"))
    }

    @Test fun remainingUsesPersistAcrossInstances() {
        val firstInstance = BasicInspectionQuota(context)
        assertEquals(5, firstInstance.remaining())
        assertTrue(firstInstance.recordCompleted("result-1"))
        val restoredInstance = BasicInspectionQuota(context)
        assertEquals(4, restoredInstance.remaining())
        assertTrue(restoredInstance.recordCompleted("result-1"))
        assertEquals(4, firstInstance.remaining())
    }

    @Test fun debugManualResetRestoresAllUses() {
        val quota = BasicInspectionQuota(context)
        assertTrue(quota.recordCompleted("result-1"))
        assertEquals(4, quota.remaining())

        assertTrue(quota.resetForDebug())
        assertEquals(5, BasicInspectionQuota(context).remaining())
    }

    @Test fun monthlyBoundaryDoesNotCarryDatedUsageOrChargeDuplicateDelivery() {
        var now = ZonedDateTime.parse("2026-12-31T23:59:59+09:00")
        val quota = BasicInspectionQuota(context) { now }
        repeat(5) { assertTrue(quota.recordCompleted("december-$it")) }
        assertFalse(quota.recordCompleted("december-overflow"))
        assertEquals(BasicInspectionQuota.Usage(0, 5), BasicInspectionQuota(context) { now }.usage())

        now = now.plusSeconds(1)
        assertEquals(BasicInspectionQuota.Usage(5, 0), quota.usage())
        assertTrue(quota.recordCompleted("december-4"))
        assertFalse(quota.recordCompleted("december-overflow"))
        assertEquals(5, quota.remaining())
        assertTrue(quota.recordCompleted("january"))
        assertEquals(BasicInspectionQuota.Usage(4, 1), quota.usage())
    }

    @Test fun knownLegacyDatesAndUndatedIdsPreserveUsageWithoutInventingCompletionTimes() {
        var now = ZonedDateTime.parse("2026-12-10T12:00:00+09:00")
        val preferences = context.getSharedPreferences(BasicInspectionQuota.PREFERENCES_NAME, Context.MODE_PRIVATE)
        val times = JSONObject()
            .put("previous-month", now.minusMonths(1).toInstant().toEpochMilli())
            .put("current-month", now.toInstant().toEpochMilli())
            .put("link-phone-scan-legacy", now.toInstant().toEpochMilli())
        preferences.edit()
            .putStringSet("completed_ids", setOf("previous-month", "current-month", "undated", "link-phone-scan-legacy"))
            .putString("completion_times", times.toString())
            .commit()
        val quota = BasicInspectionQuota(context) { now }

        assertEquals(BasicInspectionQuota.Usage(3, 2), quota.usage())
        assertEquals(times.toString(), preferences.getString("completion_times", null))
        now = now.plusMonths(1)
        val reopened = BasicInspectionQuota(context) { now }
        assertEquals(BasicInspectionQuota.Usage(5, 0), reopened.usage())
        assertTrue(reopened.recordCompleted("undated"))
        assertEquals(5, reopened.remaining())
    }

    @Test fun lastUseAndLateCompletionBothReachTheResultExactlyOnce() {
        val quota = BasicInspectionQuota(context)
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
        val priorQuota = BasicInspectionQuota(context) { lastMonth }
        repeat(5) { assertTrue(priorQuota.recordCompleted("prior-$it")) }
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        try {
            val results = (1..20).map { index ->
                pool.submit<Boolean> {
                    start.await()
                    BasicInspectionQuota(appContext) { lastMonth.plusSeconds(1) }.recordCompleted("parallel-$index")
                }
            }
            start.countDown()
            assertEquals(5, results.count { it.get(10, TimeUnit.SECONDS) })
            assertEquals(0, BasicInspectionQuota(appContext) { lastMonth.plusSeconds(1) }.remaining())
        } finally {
            pool.shutdownNow()
        }
    }
}
