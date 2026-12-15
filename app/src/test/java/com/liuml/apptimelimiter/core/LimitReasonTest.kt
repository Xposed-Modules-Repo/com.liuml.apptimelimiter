package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LimitReasonTest {
    @Test fun reasonAndReachedKindsSameSource() {
        val snapshot = RuleDecisionSnapshot(
            scheduleBlocked = true, cooldownRemainingMillis = 1L,
            appDailyRemainingMillis = 0L, appPerLaunchRemainingMillis = 0L,
            planRemainingMillis = 0L,
            dailyLaunchLimitReached = true, dailyLaunchUsed = 5, dailyLaunchLimit = 5,
        )
        val limit = checkNotNull(snapshot.limitReason)
        // The page title and the detail main reason read the same value ...
        assertEquals(RestrictionReason.SCHEDULE, snapshot.displayReason)
        assertEquals(snapshot.displayReason, limit.primary)
        assertTrue(RestrictionReasonText.details(snapshot, true)
            .startsWith("Main reason: " + RestrictionReasonText.label(limit.primary, true)))
        // ... and the ledger attribution is derived from that object, not from a second list.
        assertEquals(limit.reachedKinds, snapshot.reachedKinds)
        assertEquals(snapshot.reasons.mapNotNull { it.quotaKind }.toSet(), limit.reachedKinds)
        assertEquals(
            listOf(RestrictionReason.COOLDOWN, RestrictionReason.APP_DAILY,
                RestrictionReason.APP_PER_LAUNCH, RestrictionReason.APP_DAILY_LAUNCH_LIMIT,
                RestrictionReason.SESSION_PLAN),
            limit.alsoActive,
        )
        assertFalse(limit.alsoActive.contains(limit.primary))
    }

    @Test fun dailyAllowanceOutranksCooldownForTheTitle() {
        val snapshot = RuleDecisionSnapshot(cooldownRemainingMillis = 1L, appDailyRemainingMillis = 0L)
        assertEquals(RestrictionReason.COOLDOWN, snapshot.firstReason)
        assertEquals(RestrictionReason.APP_DAILY, snapshot.displayReason)
        assertEquals(RestrictionReason.APP_DAILY, snapshot.limitReason?.primary)
        // The cooldown is not dropped: it stays listed as also active and keeps its own attribution.
        assertEquals(setOf(RestrictionReason.COOLDOWN), snapshot.limitReason?.alsoActive?.toSet())
    }

    @Test fun noReasonsMeansNoLimitReason() {
        val empty = RuleDecisionSnapshot()
        assertNull(empty.limitReason)
        assertNull(empty.displayReason)
        assertTrue(empty.reachedKinds.isEmpty())
        assertFalse(RestrictionReasonText.details(empty, false).contains("主要原因"))
    }

    @Test fun ledgerNeverAttributesAPausedPersonalQuota() {
        val member = RuleDecisionSnapshot(
            appDailyRemainingMillis = 0L, appPerLaunchRemainingMillis = 0L,
            groupDailyRemainingMillis = 0L, grouped = true,
            dailyLaunchLimitReached = true, dailyLaunchUsed = 9, dailyLaunchLimit = 5,
        )
        assertEquals(setOf(QuotaKind.GROUP_DAILY), member.reachedKinds)
        assertEquals(member.reasons.mapNotNull { it.quotaKind }.toSet(), member.limitReason?.reachedKinds)
        assertEquals(RestrictionReason.GROUP_DAILY, member.displayReason)
    }

    @Test fun singleActiveReasonHasNoAlsoActiveEntries() {
        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 0L)
        val limit = checkNotNull(snapshot.limitReason)
        assertEquals(RestrictionReason.APP_DAILY, limit.primary)
        assertTrue(limit.alsoActive.isEmpty())
        assertEquals(setOf(QuotaKind.APP_DAILY), limit.reachedKinds)
    }
}
