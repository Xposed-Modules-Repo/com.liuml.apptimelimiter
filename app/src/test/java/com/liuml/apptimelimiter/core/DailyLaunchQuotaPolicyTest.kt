package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DailyLaunchQuotaPolicyTest {
    private val day = LocalDate.parse("2026-10-15")

    @Test fun lastSuccessfulOpenStaysAdmittedButNewEntryAndRuleChangesDoNot() {
        val reserved = DailyLaunchQuotaPolicy.reserve(null, day, 10, "last-open", 1)
            as DailyLaunchQuotaPolicy.Decision.Reserved
        val committed = DailyLaunchQuotaPolicy.commit(reserved.state, day, 20, "last-open", 1)
            as DailyLaunchQuotaPolicy.Decision.Committed
        assertEquals(1, committed.state.used)
        val admission = DailyLaunchQuotaPolicy.Admission("entry-1", 3, 5, day)
        assertTrue(DailyLaunchQuotaPolicy.isCurrentAdmission(admission, "entry-1", 3, 5, day))
        org.junit.Assert.assertFalse(DailyLaunchQuotaPolicy.isCurrentAdmission(admission, "entry-2", 3, 5, day))
        org.junit.Assert.assertFalse(DailyLaunchQuotaPolicy.isCurrentAdmission(admission, "entry-1", 4, 5, day))
        org.junit.Assert.assertFalse(DailyLaunchQuotaPolicy.isCurrentAdmission(admission, "entry-1", 3, 6, day))
        org.junit.Assert.assertFalse(DailyLaunchQuotaPolicy.isCurrentAdmission(admission, "entry-1", 3, 5, day.plusDays(1)))
        assertTrue(DailyLaunchQuotaPolicy.reserve(committed.state, day, 30, "next-open", 1)
            is DailyLaunchQuotaPolicy.Decision.Denied)
    }

    @Test fun reservationCommitsExactlyOnce() {
        val id = "request-0001"
        val reserved = DailyLaunchQuotaPolicy.reserve(null, day, 100L, id, 1) as DailyLaunchQuotaPolicy.Decision.Reserved
        val committed = DailyLaunchQuotaPolicy.commit(reserved.state, day, 200L, id, 1) as DailyLaunchQuotaPolicy.Decision.Committed
        assertEquals(1, committed.state.used)
        val repeated = DailyLaunchQuotaPolicy.commit(committed.state, day, 300L, id, 1) as DailyLaunchQuotaPolicy.Decision.Committed
        assertTrue(repeated.duplicate)
        assertEquals(1, repeated.state.used)
    }

    @Test fun concurrentReservationsCannotExceedLimit() {
        val one = DailyLaunchQuotaPolicy.reserve(null, day, 10L, "request-0001", 1) as DailyLaunchQuotaPolicy.Decision.Reserved
        assertTrue(DailyLaunchQuotaPolicy.reserve(one.state, day, 11L, "request-0002", 1) is DailyLaunchQuotaPolicy.Decision.Denied)
    }

    @Test fun expiredReservationDoesNotConsumeNextDay() {
        val reserved = DailyLaunchQuotaPolicy.reserve(null, day, 10L, "request-0001", 1) as DailyLaunchQuotaPolicy.Decision.Reserved
        val nextDay = day.plusDays(1)
        val decision = DailyLaunchQuotaPolicy.reserve(reserved.state, nextDay, 20L, "request-0002", 1) as DailyLaunchQuotaPolicy.Decision.Reserved
        assertEquals(nextDay, decision.state.day)
        assertEquals(0, decision.state.used)
        assertEquals(setOf("request-0002"), decision.state.reservations.keys)
    }

    @Test fun releaseReturnsAnUnconfirmedGateSlot() {
        val reserved = DailyLaunchQuotaPolicy.reserve(null, day, 10L, "gate-token-1", 1)
            as DailyLaunchQuotaPolicy.Decision.Reserved
        val released = DailyLaunchQuotaPolicy.release(reserved.state, day, 20L, "gate-token-1")
        val next = DailyLaunchQuotaPolicy.reserve(released, day, 30L, "gate-token-2", 1)
        assertTrue(next is DailyLaunchQuotaPolicy.Decision.Reserved)
        assertEquals(0, (next as DailyLaunchQuotaPolicy.Decision.Reserved).state.used)
    }

    @Test fun maximumDailyLimitAllowsFiftyCommittedOpens() {
        var state: DailyLaunchQuotaPolicy.State? = null
        repeat(50) { index ->
            val id = "open-request-${index.toString().padStart(3, '0')}"
            val reserved = DailyLaunchQuotaPolicy.reserve(state, day, index.toLong(), id, 50)
                as DailyLaunchQuotaPolicy.Decision.Reserved
            state = (DailyLaunchQuotaPolicy.commit(reserved.state, day, index.toLong(), id, 50)
                as DailyLaunchQuotaPolicy.Decision.Committed).state
        }
        assertEquals(50, state?.used)
        assertTrue(DailyLaunchQuotaPolicy.reserve(state, day, 100L, "open-request-051", 50)
            is DailyLaunchQuotaPolicy.Decision.Denied)
    }

    @Test fun clockRollbackCannotResetDay() {
        val state = DailyLaunchQuotaPolicy.State(day.plusDays(1), 1)
        assertTrue(DailyLaunchQuotaPolicy.reserve(state, day, 10L, "request-0001", 1) is DailyLaunchQuotaPolicy.Decision.Denied)
    }
}
