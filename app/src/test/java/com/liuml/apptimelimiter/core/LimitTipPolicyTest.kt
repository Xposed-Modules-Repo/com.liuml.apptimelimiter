package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LimitTipPolicyTest {
    @Test
    fun selectsEarliestBoundaryWithHardRuleTies() {
        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 20_000, appPerLaunchRemainingMillis = 20_000,
            planRemainingMillis = 20_000)
        assertEquals(RestrictionReason.SCHEDULE, LimitTipPolicy.earliest(snapshot, 20_000)?.reason)
        assertEquals(RestrictionReason.APP_DAILY, LimitTipPolicy.earliest(snapshot, 25_000)?.reason)
        assertEquals(RestrictionReason.SESSION_PLAN,
            LimitTipPolicy.earliest(snapshot.copy(planRemainingMillis = 15_000), null)?.reason)
    }

    @Test
    fun groupUsesSharedAllowanceAndSuppressesBlockedSessions() {
        val snapshot = RuleDecisionSnapshot(grouped = true, appDailyRemainingMillis = 500,
            groupPerLaunchRemainingMillis = 28_100)
        assertEquals("分组本轮还可用 29 秒", LimitTipPolicy.earliest(snapshot, null)?.text(false))
        assertNull(LimitTipPolicy.earliest(snapshot.copy(cooldownRemainingMillis = 1_000), null))
    }
}
