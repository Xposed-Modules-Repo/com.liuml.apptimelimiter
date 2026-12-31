package com.liuml.apptimelimiter.core

import org.junit.Assert.*
import org.junit.Test

class IndependentExtensionPresentationTest {
    private val binding = IndependentExtensionBinding("attempt-a", "frame-a", 2118, 2117)
    private val identity = SharedExtensionIdentity("target.a", "234-7", "quota", "round", "4|9|1", 2117, "handoff")
    private val deadline = 56_474_445L
    private val owner = "target.a|234-7:1"
    private val before = SharedGroupSessionRecord(groupVersion = 9, bootCount = 3,
        sessionId = identity.round, activeOwnerId = owner, ownerLastSeenElapsedMillis = 1_000, memberSetRevision = 47)

    @Test fun timeoutFirstDeniesEvenATrueEarlyObservationWhileAnOpenAttemptCanAcceptIt() {
        assertFalse(acceptIndependentExtensionVisibility(binding, "attempt-a", 2117,
            deadline - 1, deadline, deadline + 55, attemptOpen = false))
        assertTrue(acceptIndependentExtensionVisibility(binding, "attempt-a", 2117,
            deadline - 1, deadline, deadline + 1, attemptOpen = true))
    }

    @Test fun noImplicitTimestampAtOrAfterCutoffOrInTheFuture() {
        for (observed in listOf(0, deadline, deadline + 1, deadline + 3)) {
            assertFalse(acceptIndependentExtensionVisibility(binding, "attempt-a", 2117,
                observed, deadline, deadline + 2, attemptOpen = true))
        }
    }

    @Test fun exactTaskAndPageAndAttemptAreRequired() {
        assertFalse(acceptIndependentExtensionVisibility(binding, "other-attempt", 2117,
            deadline - 1, deadline, deadline - 1, attemptOpen = true))
        assertFalse(acceptIndependentExtensionVisibility(binding, "attempt-a", 2119,
            deadline - 1, deadline, deadline - 1, attemptOpen = true))
        assertFalse(acceptIndependentExtensionVisibility(binding.copy(pageTask = 2117), "attempt-a", 2117,
            deadline - 1, deadline, deadline - 1, attemptOpen = true))
        val proof = IndependentExtensionPresentation(binding)
        assertFalse(proof.acknowledge(binding.copy(presentation = "other-page")))
        assertFalse(proof.acknowledge(binding.copy(pageTask = 2119)))
        assertFalse(proof.acknowledge(binding.copy(originalTask = 2120)))
        assertFalse(proof.acknowledge(binding.copy(attempt = "new-process-attempt")))
        assertFalse(proof.isAcknowledged())
    }

    @Test fun liveBinderWithRemovedTaskDoesNotAdmitNewClaim() {
        val presentation = IndependentExtensionPresentation(binding)
        assertTrue(presentation.acknowledge(binding))
        val proof = SharedExtensionPageProof(identity, "page", presentation) { true }
        presentation.updateEntry(10_000)
        assertTrue(presentation.entryIsCurrent(10_002))
        presentation.invalidateProbes()
        var writes = 0
        val denial = assertThrows(SharedExtensionRejected::class.java) {
            proof.commitIfPresented({ presentation.claimIsCurrent("request-a", 10_003) }) { ++writes; true }
        }
        assertEquals("original_task_proof_expired", denial.reason)
        assertEquals(0, writes)
        assertTrue(proof.isLive())
    }

    @Test fun probeMustMatchRequestAndStillBeFreshAtCommitAdmission() {
        val presentation = IndependentExtensionPresentation(binding)
        val proof = SharedExtensionPageProof(identity, "page", presentation) { true }
        presentation.updateEntry(10_000)
        presentation.updateClaim("request-a", 10_000)
        assertFalse(presentation.entryIsCurrent(10_000))
        assertTrue(presentation.acknowledge(binding))
        assertTrue(presentation.claimIsCurrent("request-a", 11_499))
        assertFalse(presentation.claimIsCurrent("request-b", 11_499))
        assertFalse(presentation.entryIsCurrent(11_500))
        var writes = 0
        assertThrows(SharedExtensionRejected::class.java) {
            proof.commitIfPresented({ presentation.claimIsCurrent("request-a", 11_500) }) { ++writes; true }
        }
        assertEquals(0, writes)
        presentation.updateClaim("request-a", 11_500)
        assertTrue(proof.commitIfPresented({ presentation.claimIsCurrent("request-a", 11_500) }) { ++writes; true })
        assertEquals(1, writes)
    }

    @Test fun twoIndependentInputsMayArriveInEitherOrderButBothAreRequired() {
        val left = SharedGroupSessionPolicy.update(before, SharedGroupSessionAction.LEAVE, 9, 3, owner,
            identity.round, "new-round", "segment", 60_000, 62_000, 30_000, 47)
        val settlement = SharedExtensionHandoffPolicy.settle(
            identity, SharedGroupSessionAction.LEAVE, owner, identity.round, before, left,
        )
        assertNotNull(settlement)
        fun rejection(current: SharedGroupSessionRecord, page: SharedExtensionIdentity?, leave: SharedExtensionSettlement?) =
            SharedExtensionHandoffPolicy.rejection(current, identity.packageName, identity.processSession,
                identity.incident, identity.round, identity.authorityIdentity, page, leave, requireSettled = true)
        assertEquals("leave_not_verified", rejection(before, identity, null))
        assertEquals("visible_page_unverified", rejection(left.record, null, settlement))
        assertNull(rejection(left.record, identity, settlement))
        assertEquals("settlement_mismatch", rejection(left.record, identity.copy(handoffId = "new"), settlement))
        assertNull(SharedExtensionHandoffPolicy.rejection(before, identity.packageName, identity.processSession,
            identity.incident, identity.round, identity.authorityIdentity, identity, null))
    }
}
