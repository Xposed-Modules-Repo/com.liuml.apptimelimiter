package com.liuml.apptimelimiter.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Hook used to reset the per-launch cycle on every rule write because it compared the monotonic
 * version. These tests pin the replacement contract: only control-semantic changes reset, and the
 * running segment is settled before the reset but never twice.
 */
class RuleVersionChangeTest {
    @Test
    fun `display only edit keeps the runtime state`() {
        val decision = decide(previousRevision = 41L, currentRevision = 41L, segmentActive = true)

        assertFalse(decision.resetRuntime)
        assertFalse(decision.commitSegmentFirst)
    }

    @Test
    fun `quota edit resets after settling the running segment`() {
        val decision = decide(previousRevision = 41L, currentRevision = 42L, segmentActive = true)

        assertTrue(decision.runtimeRevisionChanged)
        assertTrue(decision.resetRuntime)
        assertTrue(decision.commitSegmentFirst)
    }

    @Test
    fun `segment is settled once across consecutive refreshes`() {
        val changed = decide(previousRevision = 41L, currentRevision = 42L, segmentActive = true)
        assertTrue(changed.commitSegmentFirst)

        // Applying the change stops the clock, so the next refresh sees no running segment even
        // though the rule object is re-applied.
        val unchanged = decide(previousRevision = 42L, currentRevision = 42L, segmentActive = false)
        assertFalse(unchanged.commitSegmentFirst)
        assertFalse(unchanged.resetRuntime)
    }

    @Test
    fun `group membership changes restart the shared session only`() {
        val decision = decide(
            previousRevision = 41L,
            currentRevision = 41L,
            previousMembership = 7L,
            currentMembership = 8L,
            segmentActive = false,
        )

        assertTrue(decision.memberSetChanged)
        assertTrue(decision.resetGroupSession)
        assertFalse(decision.commitSegmentFirst)
    }

    @Test
    fun `switching into a group drops the old shared session`() {
        val decision = decide(
            previousRevision = 41L,
            currentRevision = 41L,
            previousGroupId = "",
            currentGroupId = "group-1",
            segmentActive = false,
        )

        assertTrue(decision.resetGroupSession)
        assertTrue(decision.resetRuntime)
    }

    private fun decide(
        previousRevision: Long,
        currentRevision: Long,
        previousGroup: Long = 5L,
        currentGroup: Long = 5L,
        previousMembership: Long = 7L,
        currentMembership: Long = 7L,
        previousGroupId: String = "",
        currentGroupId: String = "",
        segmentActive: Boolean,
    ) = RuntimeChangePolicy.decide(
        previousRuntimeRevision = previousRevision,
        currentRuntimeRevision = currentRevision,
        previousGroupRevision = previousGroup,
        currentGroupRevision = currentGroup,
        previousMembershipRevision = previousMembership,
        currentMembershipRevision = currentMembership,
        previousGroupId = previousGroupId,
        currentGroupId = currentGroupId,
        segmentActive = segmentActive,
    )
}
