package com.liuml.apptimelimiter.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionPlanDialogGatePolicyTest {
    @Test
    fun anInitialPromptOnAHealthyActivityIsAllowed() {
        assertTrue(SessionPlanDialogGatePolicy.shouldShow(activityFinishing = false, activityDestroyed = false))
    }

    @Test
    fun aReplanPromptOnAHealthyActivityIsAllowedTheSameWay() {
        // The mode must not change the verdict: INITIAL is the degraded-provider path.
        assertTrue(
            SessionPlanDialogGatePolicy.shouldShow(
                mode = "REPLAN",
                activityFinishing = false,
                activityDestroyed = false,
            ),
        )
    }

    @Test
    fun aFinishingActivityBlocksTheDialog() {
        assertFalse(SessionPlanDialogGatePolicy.shouldShow(activityFinishing = true, activityDestroyed = false))
    }

    @Test
    fun aDestroyedActivityBlocksTheDialog() {
        assertFalse(SessionPlanDialogGatePolicy.shouldShow(activityFinishing = false, activityDestroyed = true))
    }
}
