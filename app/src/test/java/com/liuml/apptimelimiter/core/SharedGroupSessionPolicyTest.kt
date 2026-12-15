package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedGroupSessionPolicyTest {
    @Test
    fun `member handoff keeps the same shared allowance`() {
        val first = enter(SharedGroupSessionRecord(), "app-a", now = 1_000L)
        val committed = update(
            first.record,
            SharedGroupSessionAction.COMMIT,
            owner = "app-a",
            expected = first.record.sessionId,
            segmentId = "a-1",
            segmentMillis = 600_000L,
            now = 601_000L,
        )
        val handedOff = enter(committed.record, "app-b", now = 602_000L)

        assertEquals(first.record.sessionId, handedOff.record.sessionId)
        assertEquals(600_000L, handedOff.record.usedMillis)
        assertTrue(handedOff.ownerTransferred)
        assertFalse(handedOff.restarted)
    }

    @Test
    fun `sufficient rest starts a new group session`() {
        val entered = enter(SharedGroupSessionRecord(), "app-a", now = 1_000L)
        val left = update(
            entered.record,
            SharedGroupSessionAction.LEAVE,
            owner = "app-a",
            expected = entered.record.sessionId,
            segmentId = "a-end",
            segmentMillis = 900_000L,
            now = 901_000L,
        )
        val resumed = enter(left.record, "app-b", now = 2_101_000L, gap = 1_200_000L)

        assertTrue(resumed.restarted)
        assertEquals("generated-app-b", resumed.record.sessionId)
        assertEquals(0L, resumed.record.usedMillis)
    }

    @Test
    fun `previous owner can finish its segment after another member takes over`() {
        val entered = enter(SharedGroupSessionRecord(), "app-a", now = 1_000L)
        val handedOff = enter(entered.record, "app-b", now = 2_000L)
        val lateCommit = update(
            handedOff.record,
            SharedGroupSessionAction.COMMIT,
            owner = "app-a",
            expected = entered.record.sessionId,
            segmentId = "late-a",
            segmentMillis = 10_000L,
            now = 3_000L,
        )

        assertFalse(lateCommit.staleRequest)
        assertTrue(lateCommit.segmentAccepted)
        assertEquals(10_000L, lateCommit.record.usedMillis)
        assertEquals("app-b", lateCommit.record.activeOwnerId)
        assertEquals(2_000L, lateCommit.record.ownerLastSeenElapsedMillis)
    }

    @Test
    fun `dead active owner expires after the configured rest`() {
        val entered = enter(SharedGroupSessionRecord(), "app-a", now = 1_000L, gap = 30_000L)
        val resumed = enter(entered.record, "app-b", now = 31_000L, gap = 30_000L)

        assertTrue(resumed.restarted)
        assertEquals("generated-app-b", resumed.record.sessionId)
    }

    @Test
    fun `duplicate segment is idempotent`() {
        val entered = enter(SharedGroupSessionRecord(), "app-a", now = 1_000L)
        val first = update(
            entered.record,
            SharedGroupSessionAction.COMMIT,
            owner = "app-a",
            expected = entered.record.sessionId,
            segmentId = "segment",
            segmentMillis = 5_000L,
            now = 6_000L,
        )
        val duplicate = update(
            first.record,
            SharedGroupSessionAction.COMMIT,
            owner = "app-a",
            expected = first.record.sessionId,
            segmentId = "segment",
            segmentMillis = 5_000L,
            now = 7_000L,
        )

        assertFalse(duplicate.segmentAccepted)
        assertEquals(5_000L, duplicate.record.usedMillis)
    }

    @Test
    fun `boot change resets session`() {
        val entered = enter(SharedGroupSessionRecord(), "app-a", now = 1_000L)
        val bootReset = SharedGroupSessionPolicy.update(
            existing = entered.record,
            action = SharedGroupSessionAction.ENTER,
            groupVersion = 7L,
            bootCount = 10,
            ownerId = "app-a",
            expectedSessionId = "",
            generatedSessionId = "new-boot",
            segmentId = "",
            segmentMillis = 0L,
            nowElapsedMillis = 2_000L,
            resetGapMillis = 30_000L,
            memberSetRevision = MEMBER_SET,
        )

        assertTrue(bootReset.restarted)
        assertEquals("new-boot", bootReset.record.sessionId)
    }

    @Test
    fun `renaming a group keeps the shared session`() {
        val entered = enter(SharedGroupSessionRecord(), "app-a", now = 1_000L)
        val committed = update(
            record = entered.record,
            action = SharedGroupSessionAction.COMMIT,
            owner = "app-a",
            expected = entered.record.sessionId,
            segmentId = "segment-1",
            segmentMillis = 60_000L,
            now = 61_000L,
        )
        // Editing a group bumps its version; the members and their spent balance stay the same.
        val renamed = SharedGroupSessionPolicy.update(
            existing = committed.record,
            action = SharedGroupSessionAction.ENTER,
            groupVersion = 8L,
            bootCount = 9,
            ownerId = "app-a",
            expectedSessionId = "",
            generatedSessionId = "must-not-be-used",
            segmentId = "",
            segmentMillis = 0L,
            nowElapsedMillis = 62_000L,
            resetGapMillis = 1_200_000L,
            memberSetRevision = MEMBER_SET,
        )

        assertFalse(renamed.restarted)
        assertEquals(committed.record.sessionId, renamed.record.sessionId)
        assertEquals(60_000L, renamed.record.usedMillis)
        assertEquals(8L, renamed.record.groupVersion)
    }

    @Test
    fun `changing the member set restarts the session`() {
        val entered = enter(SharedGroupSessionRecord(), "app-a", now = 1_000L)
        val committed = update(
            record = entered.record,
            action = SharedGroupSessionAction.COMMIT,
            owner = "app-a",
            expected = entered.record.sessionId,
            segmentId = "segment-1",
            segmentMillis = 60_000L,
            now = 61_000L,
        )
        val extended = SharedGroupSessionPolicy.update(
            existing = committed.record,
            action = SharedGroupSessionAction.ENTER,
            groupVersion = 7L,
            bootCount = 9,
            ownerId = "app-b",
            expectedSessionId = "",
            generatedSessionId = "new-members",
            segmentId = "",
            segmentMillis = 0L,
            nowElapsedMillis = 62_000L,
            resetGapMillis = 1_200_000L,
            memberSetRevision = MEMBER_SET + 1,
        )

        assertTrue(extended.restarted)
        assertEquals("new-members", extended.record.sessionId)
        assertEquals(0L, extended.record.usedMillis)
    }

    @Test
    fun `record written before member revisions keeps its usage`() {
        val legacy = SharedGroupSessionRecord(
            groupVersion = 7L,
            memberSetRevision = Long.MIN_VALUE,
            bootCount = 9,
            sessionId = "legacy-session",
            usedMillis = 30_000L,
            activeOwnerId = "app-a",
            ownerLastSeenElapsedMillis = 1_000L,
        )
        val adopted = SharedGroupSessionPolicy.update(
            existing = legacy,
            action = SharedGroupSessionAction.COMMIT,
            groupVersion = 7L,
            bootCount = 9,
            ownerId = "app-a",
            expectedSessionId = "legacy-session",
            generatedSessionId = "unused",
            segmentId = "segment-1",
            segmentMillis = 10_000L,
            nowElapsedMillis = 50_000L,
            resetGapMillis = 1_200_000L,
            memberSetRevision = MEMBER_SET,
        )

        assertFalse(adopted.restarted)
        assertEquals("legacy-session", adopted.record.sessionId)
        assertEquals(40_000L, adopted.record.usedMillis)
        assertEquals(MEMBER_SET, adopted.record.memberSetRevision)
    }

    @Test
    fun `expired session with a changed member set restarts as a member switch`() {
        // Both conditions hold at once: the previous owner has been gone longer than the rest gap,
        // and the group now covers a different member set. The member switch must win, because the
        // spent balance belonged to the old set and reporting this as a plain expiry would lose
        // that distinction for callers that diagnose restarts.
        val stale = SharedGroupSessionRecord(
            groupVersion = 7L,
            memberSetRevision = MEMBER_SET,
            bootCount = 9,
            sessionId = "old-session",
            usedMillis = 45_000L,
            activeOwnerId = "app-a",
            ownerLastSeenElapsedMillis = 1_000L,
        )
        val restarted = SharedGroupSessionPolicy.update(
            existing = stale,
            action = SharedGroupSessionAction.ENTER,
            groupVersion = 8L,
            bootCount = 9,
            ownerId = "app-c",
            expectedSessionId = "",
            generatedSessionId = "new-members",
            segmentId = "",
            segmentMillis = 0L,
            nowElapsedMillis = 10_000_000L,
            resetGapMillis = 1_200_000L,
            memberSetRevision = MEMBER_SET + 1,
        )

        assertTrue(restarted.restarted)
        assertEquals(SharedGroupSessionRestart.MEMBER_SET_CHANGE, restarted.restartReason)
        assertEquals("new-members", restarted.record.sessionId)
        assertEquals(0L, restarted.record.usedMillis)
    }

    @Test
    fun `expired session with the same members restarts as an expiry`() {
        val stale = SharedGroupSessionRecord(
            groupVersion = 7L,
            memberSetRevision = MEMBER_SET,
            bootCount = 9,
            sessionId = "old-session",
            usedMillis = 45_000L,
            activeOwnerId = "app-a",
            ownerLastSeenElapsedMillis = 1_000L,
        )
        val restarted = SharedGroupSessionPolicy.update(
            existing = stale,
            action = SharedGroupSessionAction.ENTER,
            groupVersion = 7L,
            bootCount = 9,
            ownerId = "app-b",
            expectedSessionId = "",
            generatedSessionId = "next-round",
            segmentId = "",
            segmentMillis = 0L,
            nowElapsedMillis = 10_000_000L,
            resetGapMillis = 1_200_000L,
            memberSetRevision = MEMBER_SET,
        )

        assertTrue(restarted.restarted)
        assertEquals(SharedGroupSessionRestart.EXPIRED, restarted.restartReason)
        assertEquals(0L, restarted.record.usedMillis)
    }

    @Test
    fun `member switch and expiry settle one complete persisted record`() {
        // The caller stores `record` in a single transaction, so a restart must hand back every
        // field already moved to the new session. A half-updated record (old owner, old member
        // revision, or a non-zero balance) would be persisted as-is and misattribute the next
        // segment to the previous member set.
        val stale = SharedGroupSessionRecord(
            groupVersion = 7L,
            memberSetRevision = MEMBER_SET,
            bootCount = 9,
            sessionId = "old-session",
            usedMillis = 45_000L,
            activeOwnerId = "app-a",
            ownerLastSeenElapsedMillis = 1_000L,
            inactiveSinceElapsedMillis = 1_000L,
            handledSegmentIds = listOf("old-segment"),
        )
        val restarted = SharedGroupSessionPolicy.update(
            existing = stale,
            action = SharedGroupSessionAction.ENTER,
            groupVersion = 8L,
            bootCount = 9,
            ownerId = "app-c",
            expectedSessionId = "",
            generatedSessionId = "new-members",
            segmentId = "fresh-segment",
            segmentMillis = 0L,
            nowElapsedMillis = 10_000_000L,
            resetGapMillis = 1_200_000L,
            memberSetRevision = MEMBER_SET + 1,
        )
        val record = restarted.record

        assertTrue(restarted.restarted)
        assertEquals(SharedGroupSessionRestart.MEMBER_SET_CHANGE, restarted.restartReason)
        assertEquals("new-members", record.sessionId)
        assertEquals(MEMBER_SET + 1, record.memberSetRevision)
        assertEquals(8L, record.groupVersion)
        assertEquals(9, record.bootCount)
        assertEquals("app-c", record.activeOwnerId)
        // ENTER starts the round; usage is booked by the following COMMIT, so the restart record
        // itself must carry a zero balance and no handled segment.
        assertEquals(0L, record.usedMillis)
        assertEquals(10_000_000L, record.ownerLastSeenElapsedMillis)
        assertEquals(emptyList<String>(), record.handledSegmentIds)
        assertFalse(record.inactiveSinceElapsedMillis > 0L)
    }

    @Test
    fun `sub second remainder is treated as reached`() {
        assertEquals(0L, QuotaBoundaryPolicy.normalizeRemainingMillis(16L))
        assertEquals(251L, QuotaBoundaryPolicy.normalizeRemainingMillis(251L))
    }

    private fun enter(
        record: SharedGroupSessionRecord,
        owner: String,
        now: Long,
        gap: Long = 1_200_000L,
    ) = SharedGroupSessionPolicy.update(
        existing = record,
        action = SharedGroupSessionAction.ENTER,
        groupVersion = 7L,
        bootCount = 9,
        ownerId = owner,
        expectedSessionId = "",
        generatedSessionId = "generated-$owner",
        segmentId = "",
        segmentMillis = 0L,
        nowElapsedMillis = now,
        resetGapMillis = gap,
        memberSetRevision = MEMBER_SET,
    )

    private fun update(
        record: SharedGroupSessionRecord,
        action: SharedGroupSessionAction,
        owner: String,
        expected: String,
        segmentId: String,
        segmentMillis: Long,
        now: Long,
    ) = SharedGroupSessionPolicy.update(
        existing = record,
        action = action,
        groupVersion = 7L,
        bootCount = 9,
        ownerId = owner,
        expectedSessionId = expected,
        generatedSessionId = "unused",
        segmentId = segmentId,
        segmentMillis = segmentMillis,
        nowElapsedMillis = now,
        resetGapMillis = 1_200_000L,
        memberSetRevision = MEMBER_SET,
    )

    private companion object {
        const val MEMBER_SET = -6071214009430320481L
    }
}
