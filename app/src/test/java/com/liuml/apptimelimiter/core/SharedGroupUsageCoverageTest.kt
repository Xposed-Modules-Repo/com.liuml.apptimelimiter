package com.liuml.apptimelimiter.core

import org.junit.Assert.*
import org.junit.Test

class SharedGroupUsageCoverageTest {
    private val group = setOf("A", "B", "C")
    private val partialSystem = mapOf("A" to 20_000L, "C" to 0L)
    private val dailyLimit = 120_000L

    @Test fun synthesizedZeroCannotTurnMissingMemberIntoAnAllowance() {
        val usage = GroupUsagePolicy.coverage(group, partialSystem, mapOf("B" to 0L))
        assertEquals(setOf("B"), usage.unverifiedPackages)
        assertEquals(20_000L, usage.lowerBoundMillis)
        assertNull(usage.remainingMillis(dailyLimit))
        assertNull(usage.extensionMinutes(dailyLimit, 60L, 0L))
    }

    @Test fun currentSystemZeroRestoresBothPlanCapAndExtension() {
        val usage = GroupUsagePolicy.coverage(group, partialSystem + ("B" to 0L), emptyMap())
        assertTrue(usage.complete)
        assertEquals(100_000L, usage.remainingMillis(dailyLimit))
        assertEquals(1, usage.extensionMinutes(dailyLimit, 60L, 0L))
        assertEquals(0, usage.extensionMinutes(dailyLimit, 60L, 41_000L))
    }

    @Test fun moduleAndOlderSystemIncreaseOnlyTheLowerBound() {
        val usage = GroupUsagePolicy.coverage(group, partialSystem,
            mapOf("A" to 25_000L, "B" to 30_000L, "outside" to Long.MAX_VALUE),
            mapOf("A" to 80_000L, "B" to 80_000L, "C" to 80_000L))
        assertEquals(105_000L, usage.lowerBoundMillis)
        assertEquals(setOf("B"), usage.unverifiedPackages)
        assertNull(usage.remainingMillis(dailyLimit))
        assertEquals(0L, usage.remainingMillis(105_000L))
        assertEquals(0, usage.extensionMinutes(105_000L, 60L, 0L))
    }

    @Test fun emptySourceKeepsTheGroupPendingWhileIndependentCapCanStillBeProven() {
        val usage = GroupUsagePolicy.coverage(group, emptyMap(), emptyMap())
        assertEquals(group, usage.unverifiedPackages)
        assertNull(usage.remainingMillis(dailyLimit))
        assertEquals(0L, usage.remainingMillis(0L))
    }
}
