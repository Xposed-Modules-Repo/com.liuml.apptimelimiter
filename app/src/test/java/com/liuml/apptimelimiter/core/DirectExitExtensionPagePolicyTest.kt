package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.LimitEnforcementMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectExitExtensionPagePolicyTest {
    @Test fun unchangedForceExitKeepsTheAlreadyAuthorizedTemporaryQuotaPage() {
        assertTrue(DirectExitExtensionPagePolicy.matchesEnforcement("FORCE_EXIT", true))
        assertTrue(keep())
        assertTrue(keep(kinds = setOf(QuotaKind.GROUP_PER_LAUNCH)))
    }

    @Test fun normalPageSelectionAndActualModeChangesStayDistinct() {
        assertTrue(DirectExitExtensionPagePolicy.matchesEnforcement("EXTERNAL_BREAK_PAGE", false))
        assertFalse(DirectExitExtensionPagePolicy.matchesEnforcement("FORCE_EXIT", false))
        assertFalse(DirectExitExtensionPagePolicy.matchesEnforcement("EXTERNAL_BREAK_PAGE", true))
        assertFalse(DirectExitExtensionPagePolicy.matchesEnforcement(null, true))
        assertFalse(DirectExitExtensionPagePolicy.matchesEnforcement("unknown", false))
    }

    @Test fun launchHintDoesNotSubstituteForTheRuntimeClaimCapabilityOrIncident() {
        assertFalse(keep(owns = false))
        assertFalse(keep(hook = false))
        assertFalse(keep(bound = false))
        assertFalse(keep(incident = false))
        assertFalse(keep(round = false))
    }

    @Test fun dailyAndClockBlockersNeverBecomeATemporaryExtensionPage() {
        assertFalse(keep(kinds = emptySet()))
        for (kind in listOf(QuotaKind.APP_DAILY, QuotaKind.GROUP_DAILY, QuotaKind.APP_DAILY_LAUNCH)) {
            assertFalse(keep(kinds = setOf(kind)))
            assertFalse(keep(kinds = setOf(kind, QuotaKind.APP_PER_LAUNCH)))
        }
        assertFalse(keep(blocked = true))
    }

    @Test fun noEligibilityOrNoConfirmedBalanceCannotKeepThePage() {
        assertFalse(keep(allowed = false))
        assertFalse(keep(quotaAvailable = false))
    }

    @Test fun missingPreviewOrAnInFlightReceiptKeepsTheExistingFlowAndDoesNotStartANewOne() {
        val wait = DirectExitExtensionPagePolicy.PageDecision.WAIT
        val end = DirectExitExtensionPagePolicy.PageDecision.END
        assertEquals(wait, decision(quotaAvailable = null))
        assertEquals(wait, decision(quotaAvailable = false, submission = true))
        assertEquals(wait, decision(quotaAvailable = null, submission = true))
        assertEquals(end, decision(quotaAvailable = false))
        assertEquals(end, decision(quotaAvailable = false, submission = true, blocked = true))
    }

    @Test fun sameTaskForceExitManagerPageCanReadTheConfirmedRoundReceiptOnReturn() {
        val launch = RestrictionVisibilityDeadline.Scope(2083, 2, 1, "quota:1798499624006:0:Per launch")
        assertTrue(DirectExitExtensionPagePolicy.mayReadReturningReceipt(
            LimitEnforcementMode.FORCE_EXIT, directExtension = true, launch, launch,
        ))
    }

    @Test fun managerReceiptRouteDoesNotFollowAnEmbeddedOrStaleDirectExtension() {
        val launch = RestrictionVisibilityDeadline.Scope(2083, 2, 1, "quota:1798499624006:0:Per launch")
        for (returning in listOf(
            launch.copy(taskId = 2084), launch.copy(generation = 3), launch.copy(modeGeneration = 2),
            launch.copy(restriction = "quota:new"), launch.copy(taskId = -1),
        )) {
            assertFalse(DirectExitExtensionPagePolicy.mayReadReturningReceipt(
                LimitEnforcementMode.FORCE_EXIT, true, launch, returning,
            ))
        }
        assertFalse(DirectExitExtensionPagePolicy.mayReadReturningReceipt(
            LimitEnforcementMode.FORCE_EXIT, true, null, launch,
        ))
        assertFalse(DirectExitExtensionPagePolicy.mayReadReturningReceipt(
            LimitEnforcementMode.FORCE_EXIT, false, launch, launch,
        ))
        assertFalse(DirectExitExtensionPagePolicy.mayReadReturningReceipt(
            LimitEnforcementMode.EXTERNAL_BREAK_PAGE, true, launch, launch,
        ))
        assertTrue(DirectExitExtensionPagePolicy.mayReadReturningReceipt(
            LimitEnforcementMode.EXTERNAL_BREAK_PAGE, false, null, launch,
        ))
    }

    private fun keep(
        owns: Boolean = true, hook: Boolean = true, bound: Boolean = true,
        incident: Boolean = true, round: Boolean = true, kinds: Set<QuotaKind> = setOf(QuotaKind.APP_PER_LAUNCH),
        blocked: Boolean = false, allowed: Boolean = true, quotaAvailable: Boolean = true,
    ): Boolean = decision(owns, hook, bound, incident, round, kinds, blocked, allowed, quotaAvailable) ==
        DirectExitExtensionPagePolicy.PageDecision.KEEP

    private fun decision(
        owns: Boolean = true, hook: Boolean = true, bound: Boolean = true,
        incident: Boolean = true, round: Boolean = true, kinds: Set<QuotaKind> = setOf(QuotaKind.APP_PER_LAUNCH),
        blocked: Boolean = false, allowed: Boolean = true, quotaAvailable: Boolean? = true,
        submission: Boolean = false,
    ): DirectExitExtensionPagePolicy.PageDecision = DirectExitExtensionPagePolicy.decide(
        owns, hook, bound, incident, round, kinds, blocked, allowed, quotaAvailable, submission,
    )
}
