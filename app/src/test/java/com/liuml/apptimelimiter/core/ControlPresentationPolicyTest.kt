package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.ipc.PomodoroSnapshotCodec
import org.junit.Assert.*
import org.junit.Test

class ControlPresentationPolicyTest {
    @Test fun onlyOneReattachAndOneWayFallbackWithinTheSession() {
        val initial = ControlPresentationState("one")
        val retry = initial.reattach()
        assertEquals(1, retry.reattachCount)
        assertFalse(retry.external)
        assertTrue(retry.reattach().external)
        assertTrue(initial.fallback().reattach().external)
        assertFalse(ControlPresentationState("two").external)
    }

    @Test fun backgroundAndVerificationNeverSpendVisibilityTimeout() {
        val p = ControlVisibilityPolicy
        assertEquals(ControlVisibilityPolicy.Decision.SUSPEND, p.decide(false, false, true, false, true, 0, 99_000))
        assertEquals(ControlVisibilityPolicy.Decision.SUSPEND, p.decide(true, true, true, false, true, 0, 99_000))
        assertEquals(ControlVisibilityPolicy.Decision.WAIT, p.decide(true, false, true, false, true, 0, 1_999))
        assertEquals(ControlVisibilityPolicy.Decision.FALLBACK, p.decide(true, false, true, false, true, 0, 2_000))
        assertEquals(ControlVisibilityPolicy.Decision.REATTACH, p.decide(true, false, false, false, true, 0, 0))
        assertEquals(ControlVisibilityPolicy.Decision.FALLBACK, p.decide(true, false, false, false, true, 1, 0))
    }

    @Test fun offlineFocusCannotSurviveLeaseOrAdvanceToANewStage() {
        val p = PomodoroSnapshotLeasePolicy
        assertTrue(p.valid(120_999, 1_000, 7, 7, 999_000))
        assertFalse(p.valid(121_000, 1_000, 7, 7, 999_000))
        assertTrue(p.valid(59_999, 1_000, 7, 7, 60_000))
        assertFalse(p.valid(60_000, 1_000, 7, 7, 60_000))
        assertFalse(p.valid(2_000, 1_000, 7, 8, 60_000))
        assertFalse(p.valid(999, 1_000, 7, 7, 60_000))
        assertFalse(p.valid(2_000, -1, -1, 7, 60_000))
        assertEquals(Long.MAX_VALUE, p.deadline(Long.MAX_VALUE - 10, Long.MAX_VALUE))
    }

    @Test fun cacheRoundTripNeverRenewsFocusConfirmation() {
        val original = PomodoroPolicy.start(PomodoroConfig(), PomodoroClock(1_000, 1_700_000_000_000, 7), 0)
            .copy(snapshotConfirmedElapsed = 1_000, snapshotConfirmedBoot = 7)
        val copied = PomodoroSnapshotCodec.decode(PomodoroSnapshotCodec.encode(original, "test.app"), "test.app")!!
        assertEquals(original.snapshotConfirmedElapsed, copied.snapshotConfirmedElapsed)
        assertEquals(original.snapshotConfirmedBoot, copied.snapshotConfirmedBoot)
        assertFalse(PomodoroSnapshotLeasePolicy.valid(121_000, copied.snapshotConfirmedElapsed,
            copied.snapshotConfirmedBoot, 7, copied.phaseEndElapsed))
    }

    @Test fun successfulDailyGateCountResetsOnlyOnForwardDate() {
        val p = DailyGateCountPolicy
        val one = p.completed(null, "2026-11-17")
        assertEquals(1L, one.count)
        assertEquals(2L, p.completed(one, "2026-11-17").count)
        assertEquals(one, p.current(one, "2026-11-16"))
        assertEquals(DailyGateCountPolicy.State("2026-11-18", 0), p.current(one, "2026-11-18"))
        assertEquals(1L, p.completed(one, "2026-11-18").count)
        assertEquals(Int.MAX_VALUE.toLong(), p.completed(DailyGateCountPolicy.State("2026-11-17", Long.MAX_VALUE), "2026-11-17").count)
    }

    @Test fun authorityConfirmedRemainderIsNeverIncreased() {
        assertNull(SessionPlanPolicy.authorizedDurationMillis(0))
        for (value in listOf(1L, 1_000L, 59_000L, 59_999L, 60_000L)) {
            assertEquals(value, SessionPlanPolicy.authorizedDurationMillis(value))
        }
        assertNull(SessionPlanPolicy.authorizedDurationMillis(Long.MAX_VALUE))
    }
}
