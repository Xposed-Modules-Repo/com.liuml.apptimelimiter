package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionQuotaPolicyTest {
    @Test
    fun allDailyExtensionsAreFreeAndLegacyRewardsAreRejected() {
        val day = "2026-09-13"
        var state = ExtensionQuotaState()
        repeat(3) {
            val claim = ExtensionQuotaPolicy.claimFree(state, day, "session-$it", 10, 3, 3)
            assertTrue(claim.allowed)
            state = claim.nextState
        }
        val fourth = ExtensionQuotaPolicy.claimFree(state, day, "session-3", 10, 3, 3)
        assertTrue(fourth.allowed)
        assertFalse(fourth.requiresAd)
        assertEquals(6, fourth.remainingCount)

        val rewarded = ExtensionQuotaPolicy.claimRewarded(fourth.nextState, day, "session-3", 10, 3, 3)
        assertFalse(rewarded.allowed)
        assertEquals(6, rewarded.remainingCount)
    }

    @Test
    fun `legacy free quota cannot restrict free extensions`() {
        assertEquals(10, ExtensionQuotaPolicy.normalizeFreeDailyLimit(0, 10))
        assertEquals(10, ExtensionQuotaPolicy.normalizeFreeDailyLimit(50, 10))
        assertEquals(2, ExtensionQuotaPolicy.normalizeFreeDailyLimit(0, 2))
    }

    @Test
    fun totalDailyQuotaIsSharedAcrossApplications() {
        val day = "2026-09-13"
        val first = ExtensionQuotaPolicy.claimFree(ExtensionQuotaState(), day, "app-a", 2, 3, 2)
        val second = ExtensionQuotaPolicy.claimFree(first.nextState, day, "app-b", 2, 3, 2)
        val exhausted = ExtensionQuotaPolicy.claimRewarded(second.nextState, day, "app-c", 2, 3, 2)
        assertTrue(first.allowed)
        assertTrue(second.allowed)
        assertFalse(exhausted.allowed)
        assertFalse(exhausted.requiresAd)
        assertEquals(0, exhausted.remainingCount)
    }

    @Test
    fun sessionQuotaResetsForNewUsageRoundButNotForSameRound() {
        val day = "2026-09-13"
        val first = ExtensionQuotaPolicy.claimFree(ExtensionQuotaState(), day, "same", 10, 1, 10)
        val blocked = ExtensionQuotaPolicy.claimFree(first.nextState, day, "same", 10, 1, 10)
        val nextRound = ExtensionQuotaPolicy.claimFree(first.nextState, day, "new", 10, 1, 10)
        assertTrue(first.allowed)
        assertFalse(blocked.allowed)
        assertFalse(blocked.requiresAd)
        assertTrue(nextRound.allowed)
    }

    @Test
    fun legacySettingsKeepDailyUsageAndAllowOnlyOneExtensionInEachRound() {
        val day = "2026-09-13"
        val state = ExtensionQuotaState(day, 9, 9, "same", 2)
        val blocked = ExtensionQuotaPolicy.claimFree(state, day, "same", 50, 10, 3)
        assertFalse(blocked.allowed)
        assertEquals(state, blocked.nextState)
        assertEquals(0, blocked.remainingSessionCount)
        val last = ExtensionQuotaPolicy.claimFree(state, day, "new", 50, 10, 3)
        assertTrue(last.allowed)
        assertEquals(10, last.nextState.dailyUsedCount)
        assertEquals(0, last.remainingCount)
        assertFalse(ExtensionQuotaPolicy.claimFree(last.nextState, day, "other", 50, 10, 3).allowed)
        assertEquals(3, ExtensionQuotaPolicy.normalizeDailyLimit(3))
    }

    @Test
    fun newDayClearsBothDailyAndFreeCounters() {
        val old = ExtensionQuotaState("2026-11-17", 10, 3, "session", 3)
        val claim = ExtensionQuotaPolicy.claimFree(old, "2026-11-18", "new-session", 10, 3, 3)
        assertTrue(claim.allowed)
        assertEquals(9, claim.remainingCount)
        assertEquals(9, claim.remainingFreeCount)
    }

    @Test fun rollbackAndReturnToHighestDayDoNotReissueQuota() {
        val full = ExtensionQuotaState("2026-11-17", 10, 10, "same", 3)
        val back = ExtensionQuotaPolicy.claimFree(full, "2026-11-16", "same", 10, 3, 10)
        assertFalse(back.allowed)
        assertEquals(full, back.nextState)
        val restored = ExtensionQuotaPolicy.claimFree(back.nextState, "2026-11-17", "same", 10, 3, 10)
        assertFalse(restored.allowed)
        assertEquals(full, restored.nextState)
        assertFalse(ExtensionQuotaPolicy.claimFree(full, "2026-11-16", "new", 10, 3, 10).allowed)
    }

    @Test fun rollbackUsesRemainingQuotaWithoutLoweringHighestDay() {
        val state = ExtensionQuotaState("2026-11-17", 8, 8, "same", 1)
        val back = ExtensionQuotaPolicy.claimFree(state, "2026-11-16", "second", 10, 3, 10)
        assertTrue(back.allowed)
        assertEquals("2026-11-17", back.nextState.dayToken)
        assertEquals(9, back.nextState.dailyUsedCount)
        assertEquals(1, back.nextState.sessionUsedCount)
        val restored = ExtensionQuotaPolicy.claimFree(back.nextState, "2026-11-17", "third", 10, 3, 10)
        assertEquals(10, restored.nextState.dailyUsedCount)
        assertFalse(ExtensionQuotaPolicy.claimFree(restored.nextState, "2026-11-16", "same", 10, 3, 10).allowed)
    }

    @Test fun midnightResetsDailyQuotaButNotAnOngoingRound() {
        val full = ExtensionQuotaState("2026-12-31", 10, 10, "same", 3)
        val midnight = ExtensionQuotaPolicy.claimFree(full, "2027-01-01", "same", 10, 3, 10)
        assertFalse(midnight.allowed)
        assertEquals(0, midnight.nextState.dailyUsedCount)
        assertEquals(3, midnight.nextState.sessionUsedCount)
        val nextRound = ExtensionQuotaPolicy.claimFree(midnight.nextState, "2027-01-01", "new", 10, 3, 10)
        assertTrue(nextRound.allowed)
        assertEquals(1, nextRound.nextState.dailyUsedCount)
        assertEquals(1, nextRound.nextState.sessionUsedCount)
    }

    @Test fun invalidDateCannotResetCountersAndLegacyMissingDayKeepsUsage() {
        val full = ExtensionQuotaState("2026-11-17", 10, 10, "same", 3)
        assertFalse(ExtensionQuotaPolicy.claimFree(full, "invalid", "new", 10, 3, 10).allowed)
        val legacy = ExtensionQuotaPolicy.claimFree(full.copy(dayToken = ""), "2026-11-17", "new", 10, 3, 10)
        assertFalse(legacy.allowed)
        assertEquals(10, legacy.nextState.dailyUsedCount)
        assertEquals("2026-11-17", legacy.nextState.dayToken)
    }
}
