package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PomodoroAlarmKeyTest {
    private val start = PomodoroPolicy.start(
        PomodoroConfig(focusMinutes = 1), PomodoroClock(10_000L, 100_000L, 7), 0L,
    )

    @Test
    fun deliveredAlarmCannotAffectNewerPhaseOrStoppedSession() {
        val key = PomodoroAlarmKey.from(start)
        assertTrue(key.matches(start))
        val next = PomodoroPolicy.reconcile(start, PomodoroClock(70_000L, 160_000L, 7)).state
        assertFalse(key.matches(next))
        assertFalse(key.matches(PomodoroPolicy.stop(start)))
    }

    @Test
    fun sameGenerationFromDifferentRunOrAlarmDeadlineCannotBeApplied() {
        val key = PomodoroAlarmKey.from(start)
        assertFalse(key.matches(start.copy(runId = "another-run")))
        assertFalse(key.matches(start.copy(phaseEndElapsed = 71_000L)))
    }

    @Test
    fun wallClockCheckpointKeepsElapsedAlarmCurrent() {
        val adjusted = PomodoroPolicy.reconcile(start, PomodoroClock(12_000L, 500_000L, 7)).state
        assertEquals(70_000L, adjusted.phaseEndElapsed)
        assertTrue(PomodoroAlarmKey.from(start).matches(adjusted))
    }
}
