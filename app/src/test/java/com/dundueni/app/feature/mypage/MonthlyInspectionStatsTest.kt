package com.dundueni.app.feature.mypage

import com.dundueni.app.feature.analysisresult.RiskLevel
import com.dundueni.app.feature.history.HistoryRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MonthlyInspectionStatsTest {
    private fun record(id: String, time: String, status: String = "COMPLETED") =
        HistoryRecord(id, RiskLevel.UNKNOWN, Instant.parse(time).toEpochMilli(), status = status)

    private fun period(zone: String, date: LocalDate): LongRange {
        val timezone = ZoneId.of(zone)
        return date.withDayOfMonth(1).atStartOfDay(timezone).toInstant().toEpochMilli() until
            date.plusDays(1).atStartOfDay(timezone).toInstant().toEpochMilli()
    }

    @Test fun countsCompletedAtTheCreatedTimeAcrossMonthAndZoneBoundaries() {
        val records = listOf(
            record("next-day", "2026-12-01T15:00:00Z"),
            record("failed", "2026-12-01T11:00:00Z", "FAILED"),
            record("analyzing", "2026-12-01T10:00:00Z", "ANALYZING"),
            record("queued", "2026-12-01T09:00:00Z", "QUEUED"),
            record("month-start", "2026-11-30T15:00:00Z"),
            record("older", "2026-11-30T14:59:59Z"),
        )
        val day = LocalDate.of(2026, 12, 1)
        assertEquals(1, monthlyCompletedCount(records, false, period("Asia/Seoul", day)))
        assertEquals(1, monthlyCompletedCount(records, false, period("UTC", day)))
        assertEquals(2, monthlyCompletedCount(records, false, period("Asia/Seoul", day.plusDays(1))))
        assertEquals(0, monthlyCompletedCount(records, false, period("Asia/Seoul", day.plusMonths(1))))
        assertEquals(1, monthlyCompletedCount(records, true, period("Asia/Seoul", day)))
    }

    @Test fun aFullPageInsideTheMonthIsIndeterminateButACompleteEmptyPageIsZero() {
        val december = period("UTC", LocalDate.of(2026, 12, 15))
        val page = List(100) { record(it.toString(), "2026-12-01T00:00:00Z") }
        assertNull(monthlyCompletedCount(page, true, december))
        assertEquals(100, monthlyCompletedCount(page, false, december))
        assertEquals(0, monthlyCompletedCount(emptyList(), false, december))
        assertNull(monthlyCompletedCount(listOf(page.first(), page.first()), false, december))
    }

    @Test fun guardianCountUsesTheSameNumberValidationAsDialing() {
        assertEquals(1, guardianCount(listOf(
            "guardian" to "010-0000-1234",
            "sample" to "010-****-1234",
            "bad" to "invalid 123",
            "emergency" to "112",
        )))
        assertNull(guardianCount(listOf("sample" to "010-****-1234")))
        assertNull(guardianCount(null))
    }
}
