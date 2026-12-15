package com.liuml.apptimelimiter.statistics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlUsageLedgerPolicyTest {
    private val anchor = ControlUsageClock(10_000L, 1_000_000L, 3)

    @Test fun leaseNeverExtendsPastFiveSecondsOrQueryTime() {
        assertEquals(1_002_000L, ControlUsageLedgerPolicy.leaseEndWall(
            anchor.wall, anchor.elapsed, anchor.copy(elapsed = 12_000L, wall = 1_002_000L)))
        assertEquals(1_005_000L, ControlUsageLedgerPolicy.leaseEndWall(
            anchor.wall, anchor.elapsed, anchor.copy(elapsed = 15_000L, wall = 1_005_000L)))
        assertEquals(1_005_000L, ControlUsageLedgerPolicy.leaseEndWall(
            anchor.wall, anchor.elapsed, anchor.copy(elapsed = 80_000L, wall = 1_070_000L)))
        assertEquals(1_001_999L, ControlUsageLedgerPolicy.leaseEndWall(
            anchor.wall, anchor.elapsed, anchor.copy(elapsed = 12_000L, wall = 1_001_999L)))
    }

    @Test fun wallRollbackAndElapsedRollbackInvalidateHistory() {
        assertTrue(ControlUsageLedgerPolicy.clockDiscontinuity(anchor, anchor,
            anchor.copy(elapsed = 10_001L, wall = 999_999L)))
        assertTrue(ControlUsageLedgerPolicy.clockDiscontinuity(anchor, anchor,
            anchor.copy(elapsed = 9_999L, wall = 1_000_001L)))
        assertTrue(ControlUsageLedgerPolicy.clockDiscontinuity(anchor, anchor,
            anchor.copy(elapsed = 12_000L, wall = 1_062_000L)))
        // Wall time can still increase after a backwards adjustment; compare elapsed deltas.
        assertTrue(ControlUsageLedgerPolicy.clockDiscontinuity(anchor, anchor,
            anchor.copy(elapsed = 20_000L, wall = 1_002_000L)))
    }

    @Test fun slowDriftIsMeasuredAgainstOriginalAnchor() {
        val previous = anchor.copy(elapsed = 12_000L, wall = 1_001_400L)
        assertFalse(ControlUsageLedgerPolicy.clockDiscontinuity(anchor, anchor, previous))
        assertTrue(ControlUsageLedgerPolicy.clockDiscontinuity(previous, anchor,
            anchor.copy(elapsed = 14_000L, wall = 1_002_800L)))
    }

    @Test fun rebootCanPreserveConfirmedHistoryButNotBackwardsWallTime() {
        assertFalse(ControlUsageLedgerPolicy.clockDiscontinuity(anchor, anchor,
            ControlUsageClock(50L, 1_060_000L, 4)))
        assertTrue(ControlUsageLedgerPolicy.clockDiscontinuity(anchor, anchor,
            ControlUsageClock(50L, 999_999L, 4)))
    }

    @Test fun unknownBootNegativeTimeAndOverflowingLeaseAreRejected() {
        assertTrue(ControlUsageLedgerPolicy.validClock(anchor))
        assertFalse(ControlUsageLedgerPolicy.validClock(anchor.copy(boot = -1)))
        assertFalse(ControlUsageLedgerPolicy.validClock(anchor.copy(elapsed = -1L)))
        assertFalse(ControlUsageLedgerPolicy.validClock(anchor.copy(wall = -1L)))
        assertFalse(ControlUsageLedgerPolicy.validClock(anchor.copy(wall = Long.MAX_VALUE)))
    }
}
