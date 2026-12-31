package com.liuml.apptimelimiter.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskLocalPlanLifetimePolicyTest {
    private val original = LocalPlanSessionPolicy(1000L, null, true)

    @Test fun onlyTheMatchingOriginalLeaseCanProveTerminalState() {
        val expires = original.expiresElapsed
        fun matches(session: Boolean = true, boot: Boolean = true, target: Boolean = true,
            end: Long = expires, now: Long = expires) =
            TaskLocalPlanLifetimePolicy.matchesLease(session, boot, target, original.createdElapsed, end, now)
        assertTrue(matches())
        assertFalse(matches(session = false))
        assertFalse(matches(boot = false))
        assertFalse(matches(target = false))
        assertFalse(matches(end = expires - 1L))
        assertFalse(matches(end = Long.MIN_VALUE))
        assertFalse(matches(now = original.createdElapsed - 1L))
    }

    @Test fun expiryAndExplicitlyClosedStatesAreTerminalButLostRepliesCanBeRetried() {
        val expires = original.expiresElapsed
        assertTrue(original.read(expires - 1, true).ok)
        assertTrue(TaskLocalPlanLifetimePolicy.isTerminalSessionReason(original.read(expires, true).reason))
        val invalidated = LocalPlanSessionPolicy(1000L, null, false)
        invalidated.invalidate()
        assertTrue(TaskLocalPlanLifetimePolicy.isTerminalSessionReason(invalidated.read(1000L, true).reason))
        val closed = LocalPlanSessionPolicy(1000L, null, false)
        assertTrue(closed.dismissPresentation())
        assertTrue(TaskLocalPlanLifetimePolicy.isTerminalSessionReason(closed.read(1000L, true).reason))
        for (reason in listOf("timeout", "transport_failed", "busy")) {
            assertFalse(TaskLocalPlanLifetimePolicy.isTerminalSessionReason(reason))
            assertTrue(TaskLocalPlanLifetimePolicy.canRetryRead(reason))
        }
        for (reason in listOf("owner_changed", "delivery_failed", "session_changed", "invalid_request")) {
            assertFalse(TaskLocalPlanLifetimePolicy.isTerminalSessionReason(reason))
        }
    }

    @Test fun aReadAfterLosingTheSubmitReplyNeverIssuesAnotherSelection() {
        val owner = original.claim(1001L, true).owner
        val admitted = original.submit(owner, "request-id", "SKIP", 0L, 1002L, true)
        assertTrue(admitted.deliver)
        val receipt = original.read(1003L, true)
        assertTrue(receipt.ok && receipt.completedAction == "SKIP")
        assertFalse(original.submit(owner, "request-id", "SKIP", 0L, 1004L, true).deliver)
        assertFalse(original.submit(owner, "different-id", "SKIP", 0L, 1004L, true).deliver)
    }

    @Test fun lateExitReceiptCannotBeClaimedByANewTaskOrManagerGeneration() {
        val session = "original-session"
        val boot = "original-process"
        val id = "original-request"
        fun matches(receivedSession: String = session, receivedBoot: String = boot,
            receivedOwner: Long = 2L, receivedId: String = id, receivedAction: String = "EXIT") =
            TaskLocalPlanLifetimePolicy.matchesReceipt(session, receivedSession, boot, receivedBoot,
                2L, receivedOwner, id, receivedId, "EXIT", receivedAction)
        assertTrue(matches())
        assertFalse(matches(receivedSession = "new-session-same-task"))
        assertFalse(matches(receivedBoot = "restarted-target"))
        assertFalse(matches(receivedOwner = 3L))
        assertFalse(matches(receivedId = "new-request"))
        assertFalse(matches(receivedAction = "SKIP"))
        assertTrue(TaskLocalPlanLifetimePolicy.isCurrentCallback(3L, 3L, true, true))
        assertFalse(TaskLocalPlanLifetimePolicy.isCurrentCallback(3L, 4L, true, true))
        assertFalse(TaskLocalPlanLifetimePolicy.isCurrentCallback(3L, 3L, false, true))
        assertFalse(TaskLocalPlanLifetimePolicy.isCurrentCallback(3L, 3L, true, false))
    }
}
