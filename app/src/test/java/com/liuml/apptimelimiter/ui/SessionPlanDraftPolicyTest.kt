package com.liuml.apptimelimiter.ui

import com.liuml.apptimelimiter.core.SessionPlanDurationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SessionPlanDraftPolicyTest {
    @Test
    fun `rotation preserves a shorter choice within a sub-minute allowance`() {
        assertEquals(10_000L, SessionPlanDraftPolicy.restore(10_000L, 45_000L))
        assertEquals(12_345L, SessionPlanDraftPolicy.restore(12_345L, 59_999L))
    }

    @Test
    fun `new panels preserve exact positive remainder including one millisecond`() {
        listOf(1L, 999L, 59_999L).forEach { remaining ->
            assertEquals(remaining, SessionPlanDraftPolicy.restore(null, remaining))
            assertEquals(remaining, SessionPlanDraftPolicy.restore(remaining, remaining))
        }
    }

    @Test
    fun `a stale draft cannot exceed a reduced allowance`() {
        assertEquals(45_001L, SessionPlanDraftPolicy.restore(120_000L, 45_001L))
        assertEquals(60_000L, SessionPlanDraftPolicy.restore(120_000L, 60_000L))
    }

    @Test
    fun `empty allowance does not produce a submittable draft`() {
        val draft = SessionPlanDraftPolicy.restore(10_000L, 0L)
        assertFalse(SessionPlanDurationPolicy.durationAllowed(draft, 0L))
    }
}
