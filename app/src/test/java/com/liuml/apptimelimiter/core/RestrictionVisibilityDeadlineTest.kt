package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestrictionVisibilityDeadlineTest {
    @Test fun independentQuotaRetryReservesACompleteLegBeforeTheHardDeadline() {
        val scope = RestrictionVisibilityDeadline.Scope(2184, 4, 2, "quota")
        val initialDeadline = 102_500L
        val retryDeadline = RestrictionVisibilityDeadline.independentRetryDeadline(
            scope, scope, 101_900L, initialDeadline, 2_500L, alreadyRetried = false,
        )!!
        assertEquals(104_400L, retryDeadline)
        assertFalse(RestrictionVisibilityDeadline.onTime(103_400L, initialDeadline, 103_600L))
        assertTrue(RestrictionVisibilityDeadline.onTime(103_400L, retryDeadline, 103_600L))
        assertFalse(RestrictionVisibilityDeadline.onTime(retryDeadline, retryDeadline, retryDeadline))
        assertTrue(retryDeadline <= initialDeadline + 2_500L)
    }

    @Test fun independentQuotaRetryCannotRenewOrCrossARestrictionIdentity() {
        val scope = RestrictionVisibilityDeadline.Scope(2184, 4, 2, "quota")
        val initialDeadline = 102_500L
        for (current in listOf(scope.copy(taskId = 2186), scope.copy(generation = 5),
            scope.copy(modeGeneration = 3), scope.copy(restriction = "another_quota"))) {
            assertEquals(null, RestrictionVisibilityDeadline.independentRetryDeadline(
                scope, current, 101_900L, initialDeadline, 2_500L, alreadyRetried = false,
            ))
        }
        assertEquals(null, RestrictionVisibilityDeadline.independentRetryDeadline(
            scope, scope, 101_900L, initialDeadline, 2_500L, alreadyRetried = true,
        ))
        assertEquals(null, RestrictionVisibilityDeadline.independentRetryDeadline(
            scope, scope, initialDeadline, initialDeadline, 2_500L, alreadyRetried = false,
        ))
    }

    @Test fun frozenTargetCanReceiveAnOnTimeFrameAfterThaw() {
        assertTrue(RestrictionVisibilityDeadline.onTime(2_499L, 2_500L, 8_000L))
    }

    @Test fun deadlineBoundaryAndFutureFrameCannotAdmitLatePage() {
        assertFalse(RestrictionVisibilityDeadline.onTime(2_500L, 2_500L, 2_500L))
        assertFalse(RestrictionVisibilityDeadline.onTime(2_501L, 2_500L, 8_000L))
        assertFalse(RestrictionVisibilityDeadline.onTime(9_000L, 2_500L, 8_000L))
        assertFalse(RestrictionVisibilityDeadline.onTime(0L, 2_500L, 2_500L))
    }

    @Test fun compatLaunchAndForegroundReentryShareOriginalDeadline() {
        val pending = RestrictionVisibilityDeadline.Scope(2087, 5, 2, "quota")
        val originalDeadline = 2_500L
        assertEquals(RestrictionVisibilityDeadline.Reentry.KEEP_WAITING,
            RestrictionVisibilityDeadline.onReentry(pending, pending, 2_499L, originalDeadline))
        assertEquals(RestrictionVisibilityDeadline.Reentry.RUN_TIMEOUT,
            RestrictionVisibilityDeadline.onReentry(pending, pending, 2_500L, originalDeadline))
        assertEquals(RestrictionVisibilityDeadline.Reentry.RUN_TIMEOUT,
            RestrictionVisibilityDeadline.onReentry(pending, pending, 4_200L, originalDeadline))
    }

    @Test fun differentTaskRoundModeOrRestrictionUsesNormalRouting() {
        val pending = RestrictionVisibilityDeadline.Scope(2087, 5, 2, "quota")
        for (current in listOf(pending.copy(taskId = 2088), pending.copy(generation = 6),
            pending.copy(modeGeneration = 3), pending.copy(restriction = "schedule"))) {
            assertEquals(RestrictionVisibilityDeadline.Reentry.EVALUATE,
                RestrictionVisibilityDeadline.onReentry(pending, current, 2_500L, 2_500L))
        }
        assertEquals(RestrictionVisibilityDeadline.Reentry.EVALUATE,
            RestrictionVisibilityDeadline.onReentry(null, pending, 2_500L, 2_500L))
    }

}
