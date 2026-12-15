package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageMilestonePolicyTest {
    @Test
    fun `half hour nodes are calculated without early reminders`() {
        assertEquals(0, UsageMilestonePolicy.reachedIndex(minutes(29)))
        assertEquals(1, UsageMilestonePolicy.reachedIndex(minutes(30)))
        assertEquals(2, UsageMilestonePolicy.reachedIndex(minutes(60)))
        assertEquals(3, UsageMilestonePolicy.reachedIndex(minutes(90)))
        assertEquals(minutes(1), UsageMilestonePolicy.nextDelayMillis(minutes(29)))
    }

    @Test
    fun `usage is bounded to the local day milestones`() {
        assertEquals(48, UsageMilestonePolicy.reachedIndex(Long.MAX_VALUE))
        assertNull(UsageMilestonePolicy.nextDelayMillis(minutes(24 * 60)))
        assertTrue(UsageMilestonePolicy.isValidMilestoneIndex(1))
        assertTrue(UsageMilestonePolicy.isValidMilestoneIndex(48))
        assertFalse(UsageMilestonePolicy.isValidMilestoneIndex(0))
        assertFalse(UsageMilestonePolicy.isValidMilestoneIndex(49))
    }

    @Test
    fun `event identity is stable for one package day and node`() {
        assertEquals(
            UsageMilestonePolicy.eventId("com.example.app", "2026-09-13", 1),
            UsageMilestonePolicy.eventId("com.example.app", "2026-09-13", 1),
        )
    }

    private fun minutes(value: Int): Long = value * 60_000L

    @Test
    fun `only continuous foreground use offers the next milestone`() {
        val tracker = UsageMilestonePolicy.Tracker()
        fun sample(active: Long, used: Long) =
            tracker.observe(UsageMilestonePolicy.Sample("first", "provider", active, used)).index
        assertNull(sample(0, minutes(30) - 10_000))
        assertEquals(1, sample(10_000, minutes(30)))
        assertNull(sample(10_000, minutes(30)))
        assertNull(sample(11_000, minutes(65)))
        assertEquals(3, sample(11_000 + minutes(25), minutes(90)))
    }

    @Test
    fun `new segment day or source establishes a baseline`() {
        val tracker = UsageMilestonePolicy.Tracker()
        assertNull(tracker.observe(UsageMilestonePolicy.Sample("first", "local", 0, minutes(29))).index)
        assertNull(tracker.observe(UsageMilestonePolicy.Sample("first", "system", minutes(1), minutes(30))).index)
        assertNull(tracker.observe(UsageMilestonePolicy.Sample("second", "system", 0, minutes(32))).index)
        assertEquals(2, tracker.observe(UsageMilestonePolicy.Sample("second", "system", minutes(28), minutes(60))).index)
        assertNull(tracker.observe(UsageMilestonePolicy.Sample("next day", "system", 0, 0)).index)
        assertEquals(1, tracker.observe(UsageMilestonePolicy.Sample("next day", "system", minutes(30), minutes(30))).index)
    }
}
