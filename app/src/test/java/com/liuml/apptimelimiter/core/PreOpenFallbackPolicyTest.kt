package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A missing ticket means "we do not know what the user decided", so the decision page must degrade to
 * the local dialog. Exiting the target app on a broken channel is the regression this guards.
 */
class PreOpenFallbackPolicyTest {
    @Test
    fun backOnlyRequestsSkipWhenTheExistingWaitIsCompleteAndSkipIsAllowed() {
        val action = PreOpenFallbackPolicy::backAction
        assertEquals(PreOpenFallbackPolicy.BackAction.WAIT, action(1L, true, false))
        assertEquals(PreOpenFallbackPolicy.BackAction.WAIT, action(1L, false, false))
        assertEquals(PreOpenFallbackPolicy.BackAction.PLAN_REQUIRED, action(0L, false, false))
        assertEquals(PreOpenFallbackPolicy.BackAction.SKIP, action(0L, true, false))
        assertEquals(PreOpenFallbackPolicy.BackAction.IN_PROGRESS, action(0L, true, true))
    }

    @Test
    fun aTicketKeepsTheCurrentSurface() {
        val decision = PreOpenFallbackPolicy.decide(ticketObtained = true, threw = false)

        assertEquals(PreOpenFallbackPolicy.Surface.TICKET, decision.surface)
    }

    @Test
    fun aRejectedTicketFallsBackToTheLocalDialogInsteadOfExit() {
        val decision = PreOpenFallbackPolicy.decide(ticketObtained = false, threw = false)

        assertEquals(PreOpenFallbackPolicy.Surface.LOCAL_DIALOG, decision.surface)
        assertEquals(PreOpenFallbackPolicy.TICKET_REJECTED, decision.reason)
    }

    @Test
    fun anUnreachableProviderFallsBackWithItsOwnReason() {
        val decision = PreOpenFallbackPolicy.decide(ticketObtained = false, threw = true)

        assertEquals(PreOpenFallbackPolicy.Surface.LOCAL_DIALOG, decision.surface)
        assertEquals(PreOpenFallbackPolicy.PROVIDER_UNREACHABLE, decision.reason)
    }

    @Test
    fun aTicketAlwaysWinsOverTheFailureFlag() {
        val decision = PreOpenFallbackPolicy.decide(ticketObtained = true, threw = true)

        assertEquals(PreOpenFallbackPolicy.Surface.TICKET, decision.surface)
    }

    @Test
    fun anUnreachableProviderDegradesAndIsNotReportedAsSkipped() {
        val decision = PreOpenFallbackPolicy.decideAfterFailure(
            PreOpenFallbackPolicy.Failure.PROVIDER_UNREACHABLE,
        )

        assertEquals(true, decision.degrade)
        assertEquals("a degraded panel was shown, so nothing was skipped", false, decision.recordSkipped)
        assertEquals(PreOpenFallbackPolicy.PROVIDER_UNREACHABLE, decision.reason)
    }

    @Test
    fun aRejectedTicketDegradesWithItsOwnReason() {
        val decision = PreOpenFallbackPolicy.decideAfterFailure(
            PreOpenFallbackPolicy.Failure.TICKET_REJECTED,
        )

        assertEquals(true, decision.degrade)
        assertEquals(false, decision.recordSkipped)
        assertEquals(PreOpenFallbackPolicy.TICKET_REJECTED, decision.reason)
    }

    @Test
    fun onlyAFailedDegradationIsReportedAsSkipped() {
        val decision = PreOpenFallbackPolicy.decideAfterFailure(
            PreOpenFallbackPolicy.Failure.DEGRADE_FAILED,
        )

        assertEquals(false, decision.degrade)
        assertEquals(true, decision.recordSkipped)
        assertEquals(PreOpenFallbackPolicy.DEGRADE_FAILED, decision.reason)
    }
}
