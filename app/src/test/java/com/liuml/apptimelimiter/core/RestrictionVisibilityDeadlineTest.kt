package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestrictionVisibilityDeadlineTest {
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
