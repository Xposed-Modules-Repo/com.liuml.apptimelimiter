package com.liuml.apptimelimiter.security

import java.time.LocalDate
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 账本窗口语义：31 天（含今天）、跨月跨年、时区不搬家、未知不当 0。 */
class ParentAuthLedgerPolicyTest {

    private val today = LocalDate.of(2026, 11, 20)

    private fun report(
        requests: Map<String, Int> = emptyMap(),
        requestsStart: String? = null,
        approvals: Map<String, Int> = emptyMap(),
    ) = ParentAuthLedgerPolicy.report(today, requests, requestsStart, approvals)

    @Test
    fun dayThirtyOneAgoIsInsideTheWindow() {
        val report = report(
            requests = mapOf("2026-10-21" to 2),
            requestsStart = "2026-10-21",
        )
        assertEquals(2, report.requests)
        assertEquals(0, report.unknownRequestDays)
        assertFalse(report.requestsAreLowerBound)
    }

    @Test
    fun dayThirtyTwoAgoIsOutsideTheWindow() {
        val report = report(
            requests = mapOf("2026-10-20" to 5, "2026-10-21" to 1),
            requestsStart = "2026-10-20",
        )
        assertEquals(1, report.requests)
    }

    @Test
    fun windowCrossesMonthAndYearBoundaries() {
        val newYear = LocalDate.of(2027, 1, 5)
        val report = ParentAuthLedgerPolicy.report(
            newYear,
            requestsByDay = mapOf("2026-12-06" to 1, "2026-12-05" to 9),
            requestsStartDay = "2026-12-05",
            approvalsByDay = emptyMap(),
        )
        // 2026-12-06 恰好是 31 天窗口的第一天，12-05 已经出去了。
        assertEquals(1, report.requests)
        assertEquals(31, report.windowDays)
    }

    @Test
    fun timeZoneChangesDoNotMoveRecordedDays() {
        val requests = mapOf("2026-11-19" to 3, "2026-11-20" to 1)
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati")) // UTC+14
            val east = report(requests = requests, requestsStart = "2026-11-19")
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Midway")) // UTC-11
            val west = report(requests = requests, requestsStart = "2026-11-19")
            assertEquals(4, east.requests)
            assertEquals(east.requests, west.requests)
            assertEquals(east.unknownRequestDays, west.unknownRequestDays)
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test
    fun aMissingHistoryStartIsUnknownNotZero() {
        val report = report(requests = emptyMap(), requestsStart = null)
        assertEquals(0, report.requests)
        assertEquals(ParentAuthLedgerPolicy.WINDOW_DAYS, report.unknownRequestDays)
        assertTrue(report.requestsAreLowerBound)
    }

    @Test
    fun approvalsAreKnownOnlyFromTheirEarliestRecordedDay() {
        val report = report(approvals = mapOf("2026-11-10" to 2, "2026-11-20" to 1))
        assertEquals(3, report.approvals)
        // 10-21 .. 11-09 共 20 天没有依据。
        assertEquals(20, report.unknownApprovalDays)
        assertTrue(report.approvalsAreLowerBound)
        // 申请侧完全没有记录，整窗都是未知。
        assertEquals(ParentAuthLedgerPolicy.WINDOW_DAYS, report.unknownRequestDays)
    }

    @Test
    fun requestsAndApprovalsAreCountedSeparately() {
        val report = report(
            requests = mapOf("2026-11-18" to 4),
            requestsStart = "2026-11-01",
            approvals = mapOf("2026-11-18" to 1),
        )
        assertEquals(4, report.requests)
        assertEquals(1, report.approvals)
        // 11-01 起有申请记录 → 10-21..10-31 共 11 天未知。
        assertEquals(11, report.unknownRequestDays)
        assertEquals(28, report.unknownApprovalDays)
    }

    @Test
    fun anEmptyLedgerIsAnEmptyLowerBound() {
        val report = report()
        assertEquals(0, report.requests)
        assertEquals(0, report.approvals)
        assertTrue(report.requestsAreLowerBound)
        assertTrue(report.approvalsAreLowerBound)
    }

    @Test
    fun corruptDayKeysAreIgnoredInsteadOfCrashing() {
        val report = report(
            requests = mapOf("not-a-date" to 7, "2026-11-20" to 1),
            requestsStart = "2026-11-20",
        )
        assertEquals(1, report.requests)
        assertNull(ParentAuthLedgerPolicy.parseDay("not-a-date"))
        assertEquals(LocalDate.of(2026, 11, 20), ParentAuthLedgerPolicy.parseDay("2026-11-20"))
    }

    @Test
    fun negativeCountsAreClampedToZero() {
        val report = report(
            requests = mapOf("2026-11-20" to -5),
            requestsStart = "2026-11-20",
        )
        assertEquals(0, report.requests)
    }
}
