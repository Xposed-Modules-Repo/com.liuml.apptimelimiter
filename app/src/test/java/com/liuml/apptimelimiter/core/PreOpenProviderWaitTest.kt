package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreOpenProviderWaitTest {
    @Test
    fun earlyBootFirstTicketCanRetryAcrossLateBroadcastWithinOneDeadline() {
        val started = 53_000L
        assertTrue(PreOpenProviderWait.useEarlyBootBudget(started, true, true))
        assertFalse(PreOpenProviderWait.useEarlyBootBudget(started, false, true))
        assertFalse(PreOpenProviderWait.useEarlyBootBudget(started, true, false))
        assertFalse(PreOpenProviderWait.useEarlyBootBudget(121_000L, true, true))
        val deadline = PreOpenProviderWait.deadline(0, started, earlyBoot = true)
        assertEquals(83_000L, deadline)
        assertEquals(deadline, PreOpenProviderWait.deadline(deadline, 70_000L, earlyBoot = true))
        assertEquals(2_000L, PreOpenProviderWait.retryDelay(4, deadline, 72_000L, false, earlyBoot = true))
        assertNull(PreOpenProviderWait.retryDelay(8, deadline, 81_000L, false, earlyBoot = true))
        assertNull(PreOpenProviderWait.retryDelay(2, deadline, 72_000L, false))
    }
    @Test fun onlyAnExplicitSubmissionSurvivesABriefDeparture() {
        assertTrue(PreOpenProviderWait.recoverSubmittedDecision(true, 1_000L, 3_000L, 60_000L))
        assertFalse(PreOpenProviderWait.recoverSubmittedDecision(false, 1_000L, 3_000L, 60_000L))
        assertFalse(PreOpenProviderWait.recoverSubmittedDecision(true, 1_000L, 61_000L, 60_000L))
        assertFalse(PreOpenProviderWait.recoverSubmittedDecision(true, -1L, 3_000L, 60_000L))
    }
    @Test fun coldTicketUnavailableKeepsTheSameWaitEligibleForBridgeRetry() {
        val deadline = PreOpenProviderWait.deadline(0L, 1_000L)
        assertTrue(PreOpenProviderWait.retryableReply("UNAVAILABLE", null, initialTicket = true))
        assertEquals(0L, PreOpenProviderWait.retryDelay(2, deadline, 1_875L, bridgeReady = true))
        assertEquals(null, PreOpenProviderWait.retryDelay(3, deadline, 1_875L, bridgeReady = true))
        assertFalse(PreOpenProviderWait.retryableReply("QUOTA_EXHAUSTED", null, initialTicket = true))
        assertFalse(PreOpenProviderWait.retryableReply("STATE_CHANGED", null, initialTicket = true))
        assertFalse(PreOpenProviderWait.retryableReply("EXPIRED", null, initialTicket = true))
    }

    @Test fun ambiguousReplyAfterTicketIssueNeedsAnExplicitReadinessReason() {
        assertFalse(PreOpenProviderWait.retryableReply("UNAVAILABLE", null, initialTicket = false))
        assertTrue(PreOpenProviderWait.retryableReply("UNAVAILABLE", "migration_not_ready", initialTicket = false))
        assertTrue(PreOpenProviderWait.retryableReply("UNAVAILABLE", "authority_not_ready", initialTicket = false))
        assertFalse(PreOpenProviderWait.retryableReply("DENIED", "authority_not_ready", initialTicket = false))
        assertFalse(PreOpenProviderWait.retryableReply("WAIT_PENDING", null, initialTicket = false))
    }
    @Test fun pendingGateStartsBridgeBeforeTheRequestBudgetIsSpent() {
        val deadline = PreOpenProviderWait.deadline(0L, 1_000L)
        val bridgeDelay = PreOpenProviderWait.bridgeDelay(deadline, 1_000L)
        assertEquals(350L, bridgeDelay)
        assertEquals(null, PreOpenProviderWait.bridgeDelay(deadline, deadline))
    }

    @Test fun bridgeCanAdvanceTheRetryAndCannotSpendItTwice() {
        val deadline = PreOpenProviderWait.deadline(0L, 1_000L)
        assertEquals(450L, PreOpenProviderWait.retryDelay(0, deadline, 1_000L, false))
        assertEquals(null, PreOpenProviderWait.retryDelay(1, deadline, deadline - 1_000L, false))
        assertEquals(0L, PreOpenProviderWait.retryDelay(2, deadline, deadline - 1L, true))
        assertEquals(null, PreOpenProviderWait.retryDelay(2, deadline, deadline, true))
        assertEquals(null, PreOpenProviderWait.retryDelay(3, deadline, 3_000L, true))
    }

    @Test fun verifiedBridgeLateInTheFirstWindowLeavesTimeForAuthorityToFinish() {
        val initial = PreOpenProviderWait.deadline(0L, 1_000L)
        val readyAt = initial - 732L
        val deadline = PreOpenProviderWait.deadlineAfterBridge(initial, readyAt)
        assertEquals(5_000L, PreOpenProviderWait.remaining(deadline, readyAt))
        assertEquals(0L, PreOpenProviderWait.retryDelay(2, deadline, initial + 1_452L, true))
        assertEquals(null, PreOpenProviderWait.retryDelay(2, deadline, deadline, true))
    }

    @Test fun verifiedBridgeCanRecoverJustAfterTheOriginalWaitButOnlyWithinItsCallbackLifetime() {
        val initial = PreOpenProviderWait.deadline(0L, 1_000L)
        assertEquals(initial + 5_350L, PreOpenProviderWait.deadlineAfterBridge(initial, initial + 350L))
        assertEquals(initial, PreOpenProviderWait.deadlineAfterBridge(initial, initial + 351L))
        assertEquals(0L, PreOpenProviderWait.deadlineAfterBridge(0L, initial))
    }
    @Test
    fun transferringTheWaitingWindowDoesNotRestartTheDeadline() {
        val first = PreOpenProviderWait.deadline(0L, 1_000L)
        assertEquals(first, PreOpenProviderWait.deadline(first, 3_000L))
        assertEquals(6_000L, PreOpenProviderWait.remaining(first, 3_000L))
    }

    @Test
    fun queuedProviderReplyAtTheDeadlineCannotKeepTheWaitOpen() {
        val deadline = PreOpenProviderWait.deadline(0L, 1_000L)
        assertEquals(1L, PreOpenProviderWait.remaining(deadline, deadline - 1L))
        assertEquals(0L, PreOpenProviderWait.remaining(deadline, deadline))
        assertEquals(0L, PreOpenProviderWait.remaining(deadline, deadline + 3_000L))
    }
}
