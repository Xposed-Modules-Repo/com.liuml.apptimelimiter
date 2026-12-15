package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Test

class GroupUsagePolicyTest {
    @Test
    fun `uses the stronger source independently for every member`() {
        val total = GroupUsagePolicy.authoritativeTotalMillis(
            packageNames = listOf("a", "b"),
            systemDurations = mapOf("a" to 10_000L, "b" to 2_000L),
            moduleDurations = mapOf("a" to 8_000L, "b" to 7_000L),
        )

        assertEquals(17_000L, total)
    }

    @Test
    fun `negative and overflowing values are safe`() {
        assertEquals(
            Long.MAX_VALUE,
            GroupUsagePolicy.authoritativeTotalMillis(
                packageNames = listOf("a", "b"),
                systemDurations = mapOf("a" to Long.MAX_VALUE, "b" to 1L),
                moduleDurations = mapOf("a" to -1L),
            ),
        )
    }

    @Test
    fun `a member nobody could measure is reported instead of counted as zero`() {
        val total = GroupUsagePolicy.total(
            packageNames = listOf("a", "b", "c"),
            systemDurations = mapOf("a" to 10_000L),
            moduleDurations = mapOf("b" to 4_000L),
        )

        // The number stays the same (callers keep working), but the gap is no longer silent.
        assertEquals(14_000L, total.usedMillis)
        assertEquals(setOf("c"), total.missingPackages)
        assertEquals(false, total.complete)
    }

    @Test
    fun `a fully readable group is complete and ignores negative-only members`() {
        val complete = GroupUsagePolicy.total(
            packageNames = listOf("a", "b"),
            systemDurations = mapOf("a" to 1_000L, "b" to -1L),
            moduleDurations = mapOf("a" to -1L, "b" to 2_000L),
        )
        assertEquals(3_000L, complete.usedMillis)
        assertEquals(emptySet<String>(), complete.missingPackages)
        assertEquals(true, complete.complete)

        // A member present with only -1 in both maps is unmeasured, not zero.
        val gap = GroupUsagePolicy.total(
            packageNames = listOf("a"),
            systemDurations = mapOf("a" to -1L),
            moduleDurations = mapOf("a" to -1L),
        )
        assertEquals(0L, gap.usedMillis)
        assertEquals(setOf("a"), gap.missingPackages)
    }
}
