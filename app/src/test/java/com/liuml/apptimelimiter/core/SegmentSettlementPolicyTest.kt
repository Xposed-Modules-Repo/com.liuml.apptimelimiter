package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SegmentSettlementPolicyTest {
    @Test
    fun settlingAddsTheWholeSegment() {
        assertEquals(90_000L, SegmentSettlementPolicy.committedMillisAfter(60_000L, 30_000L))
    }

    @Test
    fun committedTotalNeverDecreases() {
        var committed = 0L
        listOf(15_000L, 0L, -1L, 45_000L, 1L).forEach { segment ->
            val next = SegmentSettlementPolicy.committedMillisAfter(committed, segment)
            assertEquals(true, next >= committed)
            committed = next
        }
        assertEquals(60_001L, committed)
    }

    @Test
    fun emptyOrNegativeSegmentKeepsTheLedger() {
        assertEquals(45_000L, SegmentSettlementPolicy.committedMillisAfter(45_000L, 0L))
        assertEquals(45_000L, SegmentSettlementPolicy.committedMillisAfter(45_000L, -2_000L))
    }

    @Test
    fun overflowSaturatesInsteadOfWrapping() {
        assertEquals(
            Long.MAX_VALUE,
            SegmentSettlementPolicy.committedMillisAfter(Long.MAX_VALUE - 10L, 20L),
        )
    }
}
