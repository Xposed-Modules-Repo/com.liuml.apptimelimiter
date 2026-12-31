package com.liuml.apptimelimiter.core

import org.junit.Assert.*
import org.junit.Test

class SharedExtensionHandoffPolicyTest {
    private val page = SharedExtensionIdentity("target.a", "234-12-7", "quota:case23", "round-a", "4|9|1", 2115, "visible-a")
    private val ownerId = "${page.packageName}|${page.processSession}:1"
    private val before = SharedGroupSessionRecord(
        groupVersion = 9, bootCount = 3, sessionId = page.round, activeOwnerId = ownerId,
        ownerLastSeenElapsedMillis = 1000, memberSetRevision = 47,
    )

    private fun update(
        state: SharedGroupSessionRecord = before, owner: String = ownerId,
        action: SharedGroupSessionAction = SharedGroupSessionAction.LEAVE, segment: String = "segment-a",
    ) = SharedGroupSessionPolicy.update(state, action, 9, 3, owner, page.round, "new-round",
        segment, 60_185, 62_186, 30_000, 47)

    private val left = update()
    private val settlement = SharedExtensionHandoffPolicy.settle(
        page, SharedGroupSessionAction.LEAVE, ownerId, page.round, before, left,
    )

    private fun reject(
        current: SharedGroupSessionRecord = left.record, presented: SharedExtensionIdentity? = page,
        settled: SharedExtensionSettlement? = settlement, authority: String = page.authorityIdentity,
        pkg: String = page.packageName, process: String = page.processSession, incident: String = page.incident,
        round: String = page.round,
    ) = SharedExtensionHandoffPolicy.rejection(current, pkg, process, incident, round, authority, presented, settled)

    @Test fun confirmedStandaloneRestrictionKeepsOneExtensionAfterNormalLeave() {
        assertTrue(left.segmentAccepted)
        assertEquals(60_185L, left.record.usedMillis)
        assertTrue(left.record.activeOwnerId.isEmpty())
        assertEquals(62_186L, left.record.inactiveSinceElapsedMillis)
        assertNull("the same visible manager page must retain the shared offer after LEAVE", reject())
        val state = ExtensionOpportunity(untimedChoice = true)
            .advance("read", 62_282, 3)
            .advance("reserve", 62_283, 3)
            .advance("start_entry", 62_295, 3, presentedAt = 62_294)
            .advance("open", 63_000, 3)
            .advance("select", 64_000, 3, selected = 2)
        assertEquals(ExtensionOpportunity.Phase.CHOOSING, state.phase)
        assertEquals(2, state.minutes)
        assertTrue(state.accepts(64_100, 64_150, 2, 3))
        assertFalse(state.accepts(64_100, 64_150, 2, 0))
        val closed = state.advance("close", 64_150, 3)
        assertFalse(closed.accepts(64_100, 64_151, 2, 3))
        assertEquals(closed, closed.advance("reserve", 64_200, 3))
        assertEquals(ExtensionOpportunity.Phase.CLOSED, state.advance("forfeit", 64_150, 3).phase)
    }

    @Test fun leaveCanFinishBeforeFirstFrameButNoPageCannotUseIt() {
        assertNotNull(settlement)
        assertEquals("visible_page_unverified", reject(presented = null))
        // The accepted target LEAVE and the manager first frame supply independent inputs.
        assertNull(reject(presented = page.copy()))
        assertEquals("settlement_mismatch", reject(presented = page.copy(handoffId = "another-opening")))
    }

    @Test fun targetPauseUsesDispatchedOpeningWithoutDependingOnDeliveryOfThePageCallback() {
        val candidate = SharedExtensionDepartureCandidate(page, "group-a", 1, visibilityDeadline = 62_000L)
        assertNull(candidate.rejection(2115, "group-a", page.round, page.incident, 1, 61_999L))
        // Finalizing LEAVE may be delayed, but the real pause must be in the original opening window.
        assertTrue(left.record.inactiveSinceElapsedMillis > candidate.visibilityDeadline)
        assertEquals("visible_page_unverified", reject(presented = null))
        assertNull(reject(presented = candidate.identity))
        assertEquals("settlement_mismatch", reject(presented = page.copy(handoffId = "unrelated-page")))
    }

    @Test fun onlyTheOriginalTaskRuleScopeAndActualInWindowPauseMatchTheDeparture() {
        val candidate = SharedExtensionDepartureCandidate(page, "group-a", 1, visibilityDeadline = 62_000L)
        assertEquals("task_changed", candidate.rejection(2116, "group-a", page.round, page.incident, 1, 61_900L))
        assertEquals("round_changed", candidate.rejection(2115, "group-b", page.round, page.incident, 1, 61_900L))
        assertEquals("round_changed", candidate.rejection(2115, "group-a", "round-b", page.incident, 1, 61_900L))
        assertEquals("restriction_changed", candidate.rejection(2115, "group-a", page.round, null, 1, 61_900L))
        assertEquals("restriction_changed", candidate.rejection(2115, "group-a", page.round, page.incident, 2, 61_900L))
        assertEquals("pause_outside_opening", candidate.rejection(2115, "group-a", page.round, page.incident, 1, 0L))
        assertEquals("pause_outside_opening", candidate.rejection(2115, "group-a", page.round, page.incident, 1, 62_000L))
    }

    @Test fun firstFrameCanArriveBeforeLeaveAndKeepItsIdentityAfterward() {
        val confirmedPage = page.copy()
        assertNull(reject(presented = confirmedPage, current = before, settled = null))
        assertNull(reject(presented = confirmedPage))
    }

    @Test fun afterAnotherMemberEntersItsLeaveCannotResurrectTheFirstSettlement() {
        val ownerB = "target.b|345-12-5:1"
        val enteredB = update(left.record, ownerB, SharedGroupSessionAction.ENTER, "")
        val afterEnter = SharedExtensionHandoffPolicy.afterUpdate(
            settlement, null, SharedGroupSessionAction.ENTER, ownerB, page.round, left.record, enteredB,
        )
        assertNull(afterEnter)
        val leftB = update(enteredB.record, ownerB, segment = "leave-b")
        assertTrue(leftB.segmentAccepted)
        assertTrue(leftB.record.activeOwnerId.isEmpty())
        // Even an identical inactivity timestamp cannot make A's old proof current again.
        assertEquals(left.record.inactiveSinceElapsedMillis, leftB.record.inactiveSinceElapsedMillis)
        val afterLeave = SharedExtensionHandoffPolicy.afterUpdate(
            afterEnter, page, SharedGroupSessionAction.LEAVE, ownerB, page.round, enteredB.record, leftB,
        )
        assertEquals("leave_not_verified", reject(current = leftB.record, settled = afterLeave))
        val lateA = update(leftB.record, ownerId, segment = "late-a")
        assertNull(SharedExtensionHandoffPolicy.afterUpdate(
            afterLeave, page, SharedGroupSessionAction.LEAVE, ownerId, page.round, leftB.record, lateA,
        ))
    }

    @Test fun externalAndUnsubstantiatedEmptyOwnerCannotUseHandoff() {
        assertEquals("visible_page_unverified", reject(presented = null))
        assertEquals("leave_not_verified", reject(settled = null))
        assertNull(reject(current = before, presented = null, settled = null))
        assertNull(SharedExtensionHandoffPolicy.settle(
            null, SharedGroupSessionAction.LEAVE, ownerId, page.round, before, left,
        ))
    }

    @Test fun aDifferentActiveOwnerWinsEvenIfOldPageIsStillVisible() {
        val ownerB = "target.b|345-12-5:1"
        val switched = update(left.record, ownerB, SharedGroupSessionAction.ENTER, "")
        assertEquals("other_active_owner", reject(switched.record))
        val late = update(switched.record, ownerId, segment = "late-a")
        assertEquals(ownerB, late.record.activeOwnerId)
        assertNull(SharedExtensionHandoffPolicy.settle(
            page, SharedGroupSessionAction.LEAVE, ownerId, page.round, switched.record, late,
        ))
    }

    @Test fun changedTaskProcessPresentationIncidentOrPackageDoesNotInherit() {
        assertTrue(page.matchesTargetCaller(234, 2115))
        assertFalse(page.matchesTargetCaller(234, 2116))
        assertFalse(page.matchesTargetCaller(235, 2115))
        assertFalse(page.matchesTargetCaller(0, 2115))
        for (different in listOf(page.copy(packageName = "target.b"), page.copy(processSession = "235-12-7"),
            page.copy(incident = "quota:other"), page.copy(originalTaskId = 2116), page.copy(handoffId = "second"))) {
            assertEquals("settlement_mismatch", reject(presented = different))
        }
        assertEquals("settlement_mismatch", reject(pkg = "target.b"))
        assertEquals("settlement_mismatch", reject(process = "235-12-7"))
        assertEquals("settlement_mismatch", reject(incident = "quota:other"))
        assertEquals("settlement_mismatch", reject(round = "round-b"))
    }

    @Test fun roundBootRuleModeGroupMembershipAndInactiveMarkerStayBound() {
        for (different in listOf(left.record.copy(sessionId = "round-b"), left.record.copy(bootCount = 4),
            left.record.copy(groupVersion = 10), left.record.copy(memberSetRevision = 48),
            left.record.copy(inactiveSinceElapsedMillis = 62_187))) {
            assertEquals("settlement_mismatch", reject(different))
        }
        assertEquals("settlement_mismatch", reject(authority = "5|9|1"))
        assertEquals("settlement_mismatch", reject(authority = "4|9|2"))
    }

    @Test fun duplicateLateAndNonLeaveUpdatesCannotMintSettlement() {
        assertFalse(update(left.record).segmentAccepted)
        assertNull(SharedExtensionHandoffPolicy.settle(
            page, SharedGroupSessionAction.LEAVE, ownerId, page.round, left.record, update(left.record),
        ))
        assertNull(SharedExtensionHandoffPolicy.settle(
            page, SharedGroupSessionAction.COMMIT, ownerId, page.round, before, left,
        ))
        assertNull(SharedExtensionHandoffPolicy.settle(
            page, SharedGroupSessionAction.LEAVE, ownerId, "", before, left,
        ))
        assertNull(SharedExtensionHandoffPolicy.settle(
            page, SharedGroupSessionAction.LEAVE, ownerId, page.round, before, left.copy(staleRequest = true),
        ))
    }

    @Test fun standaloneSurvivesSameOwnerBounceAfterRejectedTaskPageInEitherVisibilityOrder() {
        // t2095: first pause 49668637, same-task denial 49668771, standalone
        // accepted 49668821, original onResume finished 49669031, next pause 49669038.
        // The first pause to reported resume is 394 ms; no assumption about when a
        // queued main-thread grace callback actually ran is needed.
        val acceptedStandalone = SharedExtensionDepartureCandidate(page, "group-a", 1, 49_671_287)
        val active = before.copy(ownerLastSeenElapsedMillis = 49_607_150)
        val entered = SharedGroupSessionPolicy.update(active, SharedGroupSessionAction.ENTER,
            9, 3, ownerId, page.round, "new-round", "", 0, 49_669_020, 30_000, 47)
        assertTrue(entered.sameOwnerEnter)
        assertFalse("ENTER is not a segment commit", entered.segmentAccepted)
        assertFalse(entered.restarted)
        assertFalse(entered.ownerTransferred)
        assertTrue(acceptedStandalone.survivesSameOwnerEnter(2115, "group-a", page.round,
            entered.record.sessionId, page.incident, 1, page.authorityIdentity, 49_669_028, entered.sameOwnerEnter))
        assertNull(acceptedStandalone.rejection(2115, "group-a", page.round, page.incident, 1, 49_669_038))

        val leave = SharedGroupSessionPolicy.update(entered.record, SharedGroupSessionAction.LEAVE,
            9, 3, ownerId, page.round, "new-round", "last-a", 60_242, 49_669_740, 30_000, 47)
        assertEquals(60_242L, leave.record.usedMillis)
        assertTrue(leave.segmentAccepted)
        assertEquals("leave_not_verified", reject(leave.record, settled = null))
        val proof = SharedExtensionHandoffPolicy.afterUpdate(
            null, acceptedStandalone.identity, SharedGroupSessionAction.LEAVE, ownerId, page.round, entered.record, leave)
        assertNotNull(proof)
        // Leave first: no grant without actual presentation. Frame first: active owner can
        // still read, and the matching settlement remains valid when the owner then clears.
        assertEquals("visible_page_unverified", reject(leave.record, presented = null, settled = proof))
        assertNull(reject(entered.record, presented = page, settled = null))
        assertNull(reject(leave.record, presented = page, settled = proof))
        assertEquals("settlement_mismatch",
            reject(leave.record, presented = page.copy(handoffId = "not-the-dispatched-page"), settled = proof))
    }

    @Test fun ordinaryOwnerAcquisitionTransferRestartAndUnknownRoundAreNotSameOwnerReceipts() {
        fun enter(state: SharedGroupSessionRecord, owner: String = ownerId, expected: String = page.round,
                  groupVersion: Long = 9, members: Long = 47, boot: Int = 3) =
            SharedGroupSessionPolicy.update(state, SharedGroupSessionAction.ENTER, groupVersion, boot, owner,
                expected, "new-round", "", 0, 62_186, 30_000, members)
        assertTrue(enter(before).sameOwnerEnter)
        assertFalse(enter(left.record).sameOwnerEnter)
        val other = before.copy(activeOwnerId = "target.b|235-12-7:1", ownerLastSeenElapsedMillis = 62_100)
        assertTrue(enter(other).ownerTransferred)
        assertFalse(enter(other).sameOwnerEnter)
        assertFalse(enter(before, expected = "").sameOwnerEnter)
        assertFalse(enter(before, expected = "other-round").sameOwnerEnter)
        assertFalse(enter(before, groupVersion = 10).sameOwnerEnter)
        assertFalse(enter(before, members = 48).sameOwnerEnter)
        assertFalse(enter(before, boot = 4).sameOwnerEnter)
        assertFalse(update().sameOwnerEnter)
        assertFalse(update(action = SharedGroupSessionAction.COMMIT).sameOwnerEnter)
    }

    @Test fun reentryCannotCarryDepartureAcrossTaskRoundRuleIncidentDeadlineOrMissingReceipt() {
        val candidate = SharedExtensionDepartureCandidate(page, "group-a", 1, 62_000)
        fun survives(task: Int = 2115, group: String = "group-a", oldRound: String = page.round,
                     round: String = page.round, incident: String? = page.incident, cycle: Long = 1,
                     authority: String = page.authorityIdentity, elapsed: Long = 61_999, verified: Boolean = true) =
            candidate.survivesSameOwnerEnter(task, group, oldRound, round, incident, cycle, authority, elapsed, verified)
        assertTrue(survives())
        assertFalse(survives(task = 2116))
        assertFalse(survives(group = "other-group"))
        assertFalse(survives(oldRound = "late-previous-round"))
        assertFalse(survives(round = "new-round"))
        assertFalse(survives(incident = "other-opening"))
        assertFalse(survives(cycle = 2))
        assertFalse(survives(authority = "5|9|1"))
        assertFalse(survives(authority = "4|9|2"))
        assertFalse(survives(elapsed = 62_000))
        assertFalse(survives(verified = false))
    }
}
