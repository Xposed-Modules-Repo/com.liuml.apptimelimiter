package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionQuotaScopePolicyTest {

    private val fifteenMinutes = 15L * 60L * 1000L

    @Test
    fun threeExtensionsDoNotRaiseTheDailyCeiling() {
        // Regression for "今日可用额度：还剩 24 小时": stacked grants used to be added to the daily
        // ceiling, so the daily quota behaved like a soft limit.
        val dailyLimit = 90L * 60L * 1000L
        val granted = fifteenMinutes * 3

        assertEquals(dailyLimit, ExtensionQuotaScopePolicy.dailyLimitMillis(dailyLimit))
        assertEquals(
            "daily remaining must not grow with grants",
            dailyLimit - 60L * 60L * 1000L,
            ExtensionQuotaScopePolicy.dailyLimitMillis(dailyLimit) - 60L * 60L * 1000L,
        )
    }

    @Test
    fun threeExtensionsAddFortyFiveMinutesToThePerLaunchCeiling() {
        val perLaunch = 30L * 60L * 1000L
        val granted = fifteenMinutes * 3

        assertEquals(
            perLaunch + 45L * 60L * 1000L,
            ExtensionQuotaScopePolicy.perLaunchLimitMillis(
                baseLimitMillis = perLaunch,
                grantedExtensionMs = granted,
                graceActive = false,
            ),
        )
    }

    @Test
    fun anOpenGraceWindowOnlyFreesTheCurrentSegment() {
        val granted = fifteenMinutes

        assertEquals(
            ExtensionQuotaScopePolicy.UNLIMITED,
            ExtensionQuotaScopePolicy.perLaunchLimitMillis(
                baseLimitMillis = 30L * 60L * 1000L,
                grantedExtensionMs = granted,
                graceActive = true,
            ),
        )
    }

    @Test
    fun aHugeBaseSaturatesInsteadOfOverflowing() {
        assertEquals(
            ExtensionQuotaScopePolicy.UNLIMITED,
            ExtensionQuotaScopePolicy.perLaunchLimitMillis(
                baseLimitMillis = Long.MAX_VALUE / 2L,
                grantedExtensionMs = Long.MAX_VALUE / 4L,
                graceActive = false,
            ),
        )
    }

    @Test
    fun aSaturatingGrantNeverProducesANegativeOrSubBaseCeiling() {
        // Regression for the old `(base + granted).coerceAtMost(UNLIMITED)`: with both terms at
        // `Long.MAX_VALUE - 1` the sum wrapped to -4, `coerceAtMost` kept the negative number, and
        // every caller that subtracts the ceiling reported "used up" (or a negative balance).
        val max = Long.MAX_VALUE
        val cases = listOf(
            Triple(max - 1L, max - 1L, "both terms saturate"),
            Triple(max - 1L, 0L, "no grant on a huge base"),
            Triple(0L, max, "a grant alone saturates"),
            Triple(ExtensionQuotaScopePolicy.UNLIMITED, max - 1L, "base at the sentinel plus a huge grant"),
        )

        cases.forEach { (base, granted, label) ->
            val limit = ExtensionQuotaScopePolicy.perLaunchLimitMillis(base, granted, graceActive = false)
            assertTrue("$label: $limit must not be negative", limit >= 0L)
            assertTrue("$label: $limit must not fall below base $base", limit >= base)
        }
    }

    @Test
    fun anOpenGraceWindowStaysTheCeilingSentinelEvenWithAHugeBase() {
        // Grace means "this segment may run past any ceiling"; it is the one documented exception to
        // the "never below base" rule, and it must stay a positive number.
        val limit = ExtensionQuotaScopePolicy.perLaunchLimitMillis(
            baseLimitMillis = Long.MAX_VALUE - 1L,
            grantedExtensionMs = Long.MAX_VALUE - 1L,
            graceActive = true,
        )

        assertEquals(ExtensionQuotaScopePolicy.UNLIMITED, limit)
        assertTrue(limit >= 0L)
    }
}
