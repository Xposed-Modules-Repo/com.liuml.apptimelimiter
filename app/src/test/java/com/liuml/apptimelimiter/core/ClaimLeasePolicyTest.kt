package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ClaimLeasePolicyTest {
    private val leaseMillis = 600_000L

    private fun decide(
        lease: ClaimLease?,
        pid: Int = 4242,
        now: Long = 10_000_000L,
        boot: Int? = 7,
    ): ClaimDecision = ClaimLeasePolicy.decide(lease, pid, now, boot, leaseMillis)

    @Test fun absentLeaseAllowsTakeOver() {
        assertEquals(ClaimDecision.TakeOver, decide(null))
    }

    @Test fun leaseFromAnotherBootAllowsTakeOver() {
        assertEquals(
            ClaimDecision.TakeOver,
            decide(ClaimLease(4242, 9_999_000L, bootCount = 6)),
        )
    }

    @Test fun holderWithAnotherPidAllowsTakeOver() {
        assertEquals(
            ClaimDecision.TakeOver,
            decide(ClaimLease(9999, 9_999_000L, bootCount = 7)),
        )
    }

    @Test fun liveLeaseOfThisProcessSuppresses() {
        assertEquals(
            ClaimDecision.Suppress,
            decide(ClaimLease(4242, 9_999_500L, bootCount = 7)),
        )
    }

    @Test fun expiredLeaseOfThisProcessAllowsTakeOver() {
        assertEquals(
            ClaimDecision.TakeOver,
            decide(ClaimLease(4242, 9_000_000L, bootCount = 7)),
        )
    }

    @Test fun ageExactlyAtLeaseLengthCountsAsExpired() {
        assertEquals(
            ClaimDecision.TakeOver,
            decide(ClaimLease(4242, 10_000_000L - leaseMillis, bootCount = 7)),
        )
    }

    @Test fun savedStampAheadOfNowIsTreatedAsStaleWithoutThrowing() {
        assertEquals(
            ClaimDecision.TakeOver,
            decide(ClaimLease(4242, 10_000_000L + 5_000L, bootCount = 7)),
        )
    }
}
