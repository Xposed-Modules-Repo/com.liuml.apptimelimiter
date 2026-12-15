package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AppUsagePolicyTest {

    private val m46 = 46L * 60L * 1000L
    private val m85 = 85L * 60L * 1000L

    @Test
    fun moduleLargerWins() {
        assertEquals(m85, AppUsagePolicy.authoritativeTotalMillis(systemMillis = m46, moduleMillis = m85))
    }

    @Test
    fun systemLargerWins() {
        assertEquals(m85, AppUsagePolicy.authoritativeTotalMillis(systemMillis = m85, moduleMillis = m46))
    }

    @Test
    fun anUnknownSideLosesInsteadOfZeroingTheOther() {
        assertEquals(m46, AppUsagePolicy.authoritativeTotalMillis(systemMillis = m46, moduleMillis = -1L))
        assertEquals(m85, AppUsagePolicy.authoritativeTotalMillis(systemMillis = -1L, moduleMillis = m85))
    }

    @Test
    fun bothUnknownIsZeroAndDoesNotThrow() {
        assertEquals(0L, AppUsagePolicy.authoritativeTotalMillis(-1L, -1L))
        assertEquals(0L, AppUsagePolicy.authoritativeTotalMillis(Long.MIN_VALUE, Long.MIN_VALUE))
    }

    @Test
    fun theNullableOverloadRefusesToCallAnUnknownDayZero() {
        // Fail-open sweep: -1/-1 means "nobody could tell us", not "this app used nothing today".
        assertEquals(null, AppUsagePolicy.authoritativeTotal(-1L, -1L))
        assertEquals(null, AppUsagePolicy.authoritativeTotal(Long.MIN_VALUE, -1L))
        // One readable source still answers, and the unknown side never wins the max().
        assertEquals(m46, AppUsagePolicy.authoritativeTotal(m46, -1L))
        assertEquals(m85, AppUsagePolicy.authoritativeTotal(-1L, m85))
        assertEquals(m85, AppUsagePolicy.authoritativeTotal(m46, m85))
        // A real zero is a real answer, not an unknown.
        assertEquals(0L, AppUsagePolicy.authoritativeTotal(0L, -1L))
        assertEquals(0L, AppUsagePolicy.authoritativeTotal(-1L, 0L))
    }
}
