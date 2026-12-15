package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreOpenDecisionGatePolicyTest {
    private val planOnly = PreOpenDecisionGatePolicy.Config(true, false, 0, false, 5, 60)

    @Test fun planWithZeroWaitStillShowsAndNeedsConfirmation() {
        val state = PreOpenDecisionGatePolicy.GateState("s")
        assertTrue(PreOpenDecisionGatePolicy.canShow(planOnly, true, false, true, state))
        assertFalse(PreOpenDecisionGatePolicy.canConfirm(planOnly, false, true, false, state.copy(shown = true)))
        assertTrue(PreOpenDecisionGatePolicy.canConfirm(planOnly, false, true, true, state.copy(shown = true)))
    }

    @Test fun waitOnlyAndDisabledGateAreDistinct() {
        val waitOnly = planOnly.copy(sessionPlanningEnabled = false, preOpenWaitEnabled = true, preOpenWaitSeconds = 10)
        val state = PreOpenDecisionGatePolicy.GateState("s")
        assertTrue(waitOnly.enabled)
        assertTrue(PreOpenDecisionGatePolicy.canShow(waitOnly, true, false, true, state))
        assertFalse(PreOpenDecisionGatePolicy.Config(false, false, 0, false, 5, 60).enabled)
    }

    @Test fun escalationIsCappedAndDisabledUsesBase() {
        val config = planOnly.copy(
            preOpenWaitEnabled = true,
            preOpenWaitSeconds = 10,
            escalationEnabled = true,
            stepSeconds = 5,
            maxWaitSeconds = 20,
        )
        assertEquals(10, PreOpenDecisionGatePolicy.waitSeconds(config, 0))
        assertEquals(15, PreOpenDecisionGatePolicy.waitSeconds(config, 1))
        assertEquals(20, PreOpenDecisionGatePolicy.waitSeconds(config, 9))
        assertEquals(10, PreOpenDecisionGatePolicy.waitSeconds(config.copy(escalationEnabled = false), 9))
    }

    @Test fun blockedOrInvalidProviderNeverShows() {
        val state = PreOpenDecisionGatePolicy.GateState("s")
        assertFalse(PreOpenDecisionGatePolicy.canShow(planOnly, true, true, true, state))
        assertFalse(PreOpenDecisionGatePolicy.canShow(planOnly, true, false, false, state))
    }

    @Test fun waitDeadlineAndSessionTransitionsAreMonotonic() {
        val deadline = PreOpenWaitPolicy.deadlineElapsedMillis(1000, 5)
        assertFalse(PreOpenWaitPolicy.isComplete(deadline, 5999))
        assertTrue(PreOpenWaitPolicy.isComplete(deadline, 6000))
        assertTrue(PreOpenGateSessionPolicy.shouldStartNewRound(false, false, false))
        assertTrue(PreOpenGateSessionPolicy.shouldStartNewRound(true, false, true))
        assertFalse(PreOpenGateSessionPolicy.shouldStartNewRound(true, false, false))
    }

    @Test fun recreatedDecisionPageUsesOriginalWaitDeadline() {
        assertEquals(6L, PreOpenWaitPolicy.remainingSeconds(1_000L, 10L, 5_001L))
        assertEquals(0L, PreOpenWaitPolicy.remainingSeconds(1_000L, 10L, 11_000L))
        assertEquals(10L, PreOpenWaitPolicy.remainingSeconds(10_000L, 10L, 9_000L))
    }
}
