package com.liuml.apptimelimiter.core

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class PreOpenGateTransactionPolicyTest {
    private fun confirm(duration: Long, cap: Long?) = PreOpenGateTransactionPolicy.actionResult(
        "CONFIRM", duration, true, false, true, cap, null)

    @Test fun exactSubMinuteRemainderIsAdmitted() {
        assertEquals(ControlActionResult.SUCCESS, confirm(20_001L, 20_001L))
        assertEquals(ControlActionResult.SUCCESS, confirm(1L, 1L))
        assertEquals(ControlActionResult.STATE_CHANGED, confirm(10_000L, 20_001L))
    }

    @Test fun newAuthoritativeQuotaOverridesAnEarlierLargeSelection() {
        assertEquals(ControlActionResult.QUOTA_EXHAUSTED, confirm(60_000L, 30_000L))
        assertEquals(ControlActionResult.QUOTA_EXHAUSTED, confirm(60_000L, 0L))
        assertEquals(ControlActionResult.STATE_CHANGED, confirm(0L, 30_000L))
        assertEquals(ControlActionResult.STATE_CHANGED, confirm(3_600_001L, null))
    }

    @Test fun normalMinimumAndCallerCapRemainBounded() {
        assertEquals(ControlActionResult.STATE_CHANGED, confirm(59_999L, null))
        assertEquals(ControlActionResult.SUCCESS, confirm(60_000L, null))
        assertEquals(12_000L, PreOpenGateTransactionPolicy.effectiveCap(30_000L, 12_000L))
        assertEquals(3_600_000L, PreOpenGateTransactionPolicy.effectiveCap(Long.MAX_VALUE, Long.MAX_VALUE))
    }

    @Test fun useRemainderIgnoresStaleSelectedDurationButRequiresAKnownPositiveCap() {
        assertEquals(ControlActionResult.SUCCESS, PreOpenGateTransactionPolicy.actionResult(
            "USE_REMAINDER", 20_000L, true, false, true, 17_123L, 20_000L))
        assertEquals(ControlActionResult.QUOTA_EXHAUSTED, PreOpenGateTransactionPolicy.actionResult(
            "USE_REMAINDER", 20_000L, true, false, true, 0L, 20_000L))
        assertEquals(ControlActionResult.UNAVAILABLE, PreOpenGateTransactionPolicy.actionResult(
            "USE_REMAINDER", 0L, true, false, true, null, null))
    }

    @Test fun waitingAndCancellationCannotGrantQuota() {
        assertEquals(ControlActionResult.WAIT_PENDING, PreOpenGateTransactionPolicy.actionResult(
            "SKIP", 0L, false, true, false, null, null))
        assertEquals(ControlActionResult.SUCCESS, PreOpenGateTransactionPolicy.actionResult(
            "CANCEL", 0L, false, false, false, 0L, null))
        assertEquals(ControlActionResult.STATE_CHANGED, PreOpenGateTransactionPolicy.actionResult(
            "SKIP", 0L, true, false, true, null, null))
    }

    @Test fun bootAndMonotonicDeadlineAreBothMandatory() {
        assertTrue(PreOpenGateTransactionPolicy.live(100, 500, 499, 2, 2))
        assertFalse(PreOpenGateTransactionPolicy.live(100, 500, 500, 2, 2))
        assertFalse(PreOpenGateTransactionPolicy.live(100, 500, 99, 2, 2))
        assertFalse(PreOpenGateTransactionPolicy.live(100, 500, 101, 2, 3))
        assertFalse(PreOpenGateTransactionPolicy.live(100, 500, 101, -1, -1))
    }

    @Test fun requestIdsAreBoundedAndUnambiguous() {
        assertTrue(PreOpenGateTransactionPolicy.validRequestId("request_1:owner-2"))
        listOf("", "short", "a".repeat(129), "bad\nrequest", "request/1").forEach {
            assertFalse(PreOpenGateTransactionPolicy.validRequestId(it))
        }
    }

    @Test fun invalidActionCannotBecomeAnUnboundedReceipt() {
        listOf("", "confirm", "SKIP\n", "x".repeat(500_000)).forEach {
            assertFalse(PreOpenGateTransactionPolicy.validAction(it))
        }
        listOf("CONFIRM", "USE_REMAINDER", "SKIP", "CANCEL").forEach {
            assertTrue(PreOpenGateTransactionPolicy.validAction(it))
        }
    }

    @Test fun endedGroupSessionStopsReducingTheNextPlanAtTheRestBoundary() {
        val record = SharedGroupSessionRecord(4, 9, "group-session", 90_000L,
            ownerLastSeenElapsedMillis = 1_000L, inactiveSinceElapsedMillis = 1_000L)
        assertEquals(90_000L, PreOpenGateTransactionPolicy.groupUsedMillisAtEntry(record, 4, 9, 60_999L, 60_000L))
        assertEquals(0L, PreOpenGateTransactionPolicy.groupUsedMillisAtEntry(record, 4, 9, 61_000L, 60_000L))
        assertEquals(90_000L, record.usedMillis) // Projection must not mutate shared authority.
    }

    @Test fun activeGroupSessionIsPreservedAndStaleBootOrVersionIsNotReused() {
        val record = SharedGroupSessionRecord(4, 9, "group-session", 90_000L,
            activeOwnerId = "test.gate|owner", ownerLastSeenElapsedMillis = 1_000L)
        assertEquals(90_000L, PreOpenGateTransactionPolicy.groupUsedMillisAtEntry(record, 4, 9, 100_000L, 60_000L))
        assertEquals(0L, PreOpenGateTransactionPolicy.groupUsedMillisAtEntry(record, 5, 9, 2_000L, 60_000L))
        assertEquals(0L, PreOpenGateTransactionPolicy.groupUsedMillisAtEntry(record, 4, 10, 2_000L, 60_000L))
    }

    @Test fun expiryAfterFiveMinuteWaitRequiresFreshLaunchReservation() {
        val day = LocalDate.of(2026, 11, 17)
        val initial = DailyLaunchQuotaPolicy.reserve(null, day, 1_000L, "gate0001-launch", 1)
            as DailyLaunchQuotaPolicy.Decision.Reserved
        assertTrue(DailyLaunchQuotaPolicy.commit(initial.state, day, 301_000L, "gate0001-launch", 1)
            is DailyLaunchQuotaPolicy.Decision.Denied)
        val reserved = DailyLaunchQuotaPolicy.reserve(initial.state, day, 301_000L, "gate0001-launch", 1)
            as DailyLaunchQuotaPolicy.Decision.Reserved
        val committed = DailyLaunchQuotaPolicy.commit(reserved.state, day, 301_000L, "gate0001-launch", 1)
            as DailyLaunchQuotaPolicy.Decision.Committed
        assertEquals(1, committed.state.used)
    }

    @Test fun competingLaunchWinsExpiredReservationWithoutMutatingOldState() {
        val day = LocalDate.of(2026, 11, 17)
        val expired = DailyLaunchQuotaPolicy.State(day, 0, mapOf("gate0001-launch" to 0L))
        val other = DailyLaunchQuotaPolicy.reserve(expired, day, 150_000L, "other001-launch", 1)
            as DailyLaunchQuotaPolicy.Decision.Reserved
        val committed = DailyLaunchQuotaPolicy.commit(other.state, day, 150_000L, "other001-launch", 1)
            as DailyLaunchQuotaPolicy.Decision.Committed
        assertTrue(DailyLaunchQuotaPolicy.reserve(committed.state, day, 300_000L, "gate0001-launch", 1)
            is DailyLaunchQuotaPolicy.Decision.Denied)
        assertEquals(1, committed.state.used)
        assertTrue(committed.state.reservations.isEmpty())
    }
}
