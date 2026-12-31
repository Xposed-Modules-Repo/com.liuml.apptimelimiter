package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorUsagePolicyTest {

    private val now = 1_800_000_000_000L
    private val today = "2026-11-20"

    @Test
    fun aSameDayRecentMeasurementIsFresh() {
        assertTrue(MirrorUsagePolicy.isFresh(today, now - 60_000L, today, now))
        assertTrue(MirrorUsagePolicy.isFresh(today, now, today, now))
    }

    @Test
    fun aMeasurementOlderThanTenMinutesIsStale() {
        assertFalse(MirrorUsagePolicy.isFresh(today, now - MirrorUsagePolicy.MAX_AGE_MILLIS - 1L, today, now))
        assertFalse(MirrorUsagePolicy.isFresh(today, now - 60L * 60_000L, today, now))
    }

    @Test
    fun aMeasurementFromAnotherDayIsStaleEvenWhenRecent() {
        assertFalse(MirrorUsagePolicy.isFresh("2026-11-19", now - 1_000L, today, now))
        assertFalse(MirrorUsagePolicy.isFresh(null, now - 1_000L, today, now))
    }

    @Test
    fun anUnknownOrFutureMeasurementIsNotFresh() {
        assertFalse(MirrorUsagePolicy.isFresh(today, 0L, today, now))
        assertFalse(MirrorUsagePolicy.isFresh(today, -5L, today, now))
        assertFalse(MirrorUsagePolicy.isFresh(today, now + 5_000L, today, now))
    }

    @Test
    fun onlyTheThreeProjectedSuffixesBelongToTheUsageNamespace() {
        val prefix = MirrorUsagePolicy.packagePrefix("com.example.app")
        assertTrue(MirrorUsagePolicy.isUsageKey(prefix + MirrorUsagePolicy.SUFFIX_TODAY_USED_MS))
        assertTrue(MirrorUsagePolicy.isUsageKey(prefix + MirrorUsagePolicy.SUFFIX_DAY))
        assertTrue(MirrorUsagePolicy.isUsageKey(prefix + MirrorUsagePolicy.SUFFIX_MEASURED_AT_MS))
        assertFalse(MirrorUsagePolicy.isUsageKey(prefix + "limit_seconds"))
        assertFalse(MirrorUsagePolicy.isUsageKey("rule.com.example.app.today_used_ms"))
    }

    @Test
    fun groupKeysLiveUnderTheirOwnPrefix() {
        assertEquals("runtime.usage.group.g1.today_used_ms",
            MirrorUsagePolicy.groupPrefix("g1") + MirrorUsagePolicy.SUFFIX_TODAY_USED_MS)
        assertEquals("runtime.usage.com.example.app.day",
            MirrorUsagePolicy.packagePrefix("com.example.app") + MirrorUsagePolicy.SUFFIX_DAY)
    }

    @Test
    fun theMirrorWhitelistKeepsUsageKeysAndStillDropsUnknownOnes() {
        assertTrue(MirrorFieldPolicy.isAllowed("runtime.usage.com.example.app.today_used_ms"))
        assertTrue(MirrorFieldPolicy.isAllowed("runtime.usage.group.g1.measured_at_ms"))
        assertFalse(MirrorFieldPolicy.isAllowed("runtime.usage.com.example.app.something_else"))
        assertFalse(MirrorFieldPolicy.isAllowed("runtime.parent_auth.token"))
    }

    @Test
    fun aFreshReadingIsClassifiedFresh() {
        val now = 1_000_000L
        assertEquals(
            MirrorUsagePolicy.STATE_FRESH,
            MirrorUsagePolicy.stateOf(today, now - 60_000L, 600_000L, today, now),
        )
    }

    @Test
    fun aReadingOlderThanTenMinutesIsStale() {
        val now = 1_000_000L
        assertEquals(
            MirrorUsagePolicy.STATE_STALE,
            MirrorUsagePolicy.stateOf(today, now - 600_001L, 600_000L, today, now),
        )
        assertEquals(
            MirrorUsagePolicy.STATE_FRESH,
            MirrorUsagePolicy.stateOf(today, now - 599_999L, 600_000L, today, now),
        )
    }

    @Test
    fun aReadingFromAnotherDayIsStale() {
        assertEquals(
            MirrorUsagePolicy.STATE_STALE,
            MirrorUsagePolicy.stateOf("2026-11-19", 1_000_000L, 600_000L, today, 1_000_000L),
        )
    }

    @Test
    fun missingOrNegativeReadingsAreUnknown() {
        val now = 1_000_000L
        assertEquals(MirrorUsagePolicy.STATE_UNKNOWN, MirrorUsagePolicy.stateOf("", 0L, -1L, today, now))
        assertEquals(MirrorUsagePolicy.STATE_UNKNOWN, MirrorUsagePolicy.stateOf(today, 0L, 5L, today, now))
        assertEquals(MirrorUsagePolicy.STATE_UNKNOWN, MirrorUsagePolicy.stateOf(today, now, -1L, today, now))
    }

    @Test
    fun aGroupFigureIsShownAsUsedOnlyBecauseItIsPartial() {
        val groupText = MirrorUsagePolicy.summaryText(
            english = true,
            state = MirrorUsagePolicy.STATE_FRESH,
            usedMillis = 42L * 60_000L,
            dailyLimitMillis = null,
        )
        assertEquals("Used 42m today.", groupText)
        assertFalse(groupText.contains("left"))

        val personalText = MirrorUsagePolicy.summaryText(
            english = false,
            state = MirrorUsagePolicy.STATE_FRESH,
            usedMillis = 42L * 60_000L,
            dailyLimitMillis = 90L * 60_000L,
        )
        assertEquals("今日已用 42m，剩余 48m。", personalText)
    }

    @Test
    fun aStaleReadingKeepsTheHonestUnavailableSentenceAndTheKnownLimit() {
        val text = MirrorUsagePolicy.summaryText(
            english = false,
            state = MirrorUsagePolicy.STATE_STALE,
            usedMillis = 42L * 60_000L,
            dailyLimitMillis = 90L * 60_000L,
        )
        assertTrue(text.startsWith("每日上限：1h 30m。"))
        assertTrue(text.contains("暂时读不到用量"))
        assertFalse(text.contains("42m"))
    }

    @Test
    fun unavailableEnglishUsageOmitsAbsentZeroAndNegativeDailyLimits() {
        for (limit in listOf(null, 0L, -1L)) {
            for ((state, used) in listOf(MirrorUsagePolicy.STATE_UNKNOWN to -1L, MirrorUsagePolicy.STATE_STALE to 42L * 60_000L)) {
                assertEquals(
                    "Usage tracking is temporarily unavailable. Pick how long this session may last.",
                    MirrorUsagePolicy.summaryText(true, state, used, limit),
                )
            }
        }
    }

    @Test
    fun unavailableChineseUsageOmitsAbsentZeroAndNegativeDailyLimits() {
        for (limit in listOf(null, 0L, -1L)) {
            for ((state, used) in listOf(MirrorUsagePolicy.STATE_UNKNOWN to -1L, MirrorUsagePolicy.STATE_STALE to 42L * 60_000L)) {
                assertEquals(
                    "暂时读不到用量。请选择本次可以使用多久。",
                    MirrorUsagePolicy.summaryText(false, state, used, limit),
                )
            }
        }
    }

    @Test
    fun unavailableUsagePreservesPositiveDailyLimitInBothLanguages() {
        val limit = 90L * 60_000L
        assertEquals(
            "Daily limit: 1h 30m.  Usage tracking is temporarily unavailable. Pick how long this session may last.",
            MirrorUsagePolicy.summaryText(true, MirrorUsagePolicy.STATE_UNKNOWN, -1L, limit),
        )
        assertEquals(
            "每日上限：1h 30m。 暂时读不到用量。请选择本次可以使用多久。",
            MirrorUsagePolicy.summaryText(false, MirrorUsagePolicy.STATE_UNKNOWN, -1L, limit),
        )
    }

    @Test
    fun freshUsageKeepsExistingUsedAndRemainingTextInBothLanguages() {
        val state = MirrorUsagePolicy.STATE_FRESH
        val used = 42L * 60_000L
        val limit = 90L * 60_000L
        assertEquals("Used 42m today.", MirrorUsagePolicy.summaryText(true, state, used, 0L))
        assertEquals("今日已用 42m。", MirrorUsagePolicy.summaryText(false, state, used, null))
        assertEquals("Used 42m today, 48m left.", MirrorUsagePolicy.summaryText(true, state, used, limit))
        assertEquals("今日已用 42m，剩余 48m。", MirrorUsagePolicy.summaryText(false, state, used, limit))
    }

}
