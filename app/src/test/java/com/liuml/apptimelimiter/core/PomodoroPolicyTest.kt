package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PomodoroPolicyTest {
    @Test fun rebootAfterSeveralStagesMatchesUninterruptedCycle() {
        val config = PomodoroConfig(focusMinutes = 1, shortBreakMinutes = 1, longBreakMinutes = 2, longBreakInterval = 4)
        val start = PomodoroPolicy.start(config, PomodoroClock(10_000, 1_000_000, 1), 0)
        for (elapsed in listOf(65_000L, 185_000L, 425_000L, 1_865_000L, 50_000_000L)) {
            val uninterrupted = PomodoroPolicy.reconcile(start, PomodoroClock(10_000 + elapsed, 1_000_000 + elapsed, 1)).state
            val rebooted = PomodoroPolicy.reconcile(start, PomodoroClock(2_000, 1_000_000 + elapsed, 2)).state
            assertEquals("phase at $elapsed", uninterrupted.phase, rebooted.phase)
            assertEquals("rounds at $elapsed", uninterrupted.completedFocusRounds, rebooted.completedFocusRounds)
            assertEquals(uninterrupted.phaseEndWall, rebooted.phaseEndWall)
            assertEquals(uninterrupted.phaseEndElapsed - (10_000 + elapsed), rebooted.phaseEndElapsed - 2_000)
        }
    }

    @Test fun catchUpFromEveryPhaseMatchesIncrementalAdvancement() {
        val config = PomodoroConfig(focusMinutes = 1, shortBreakMinutes = 2, longBreakMinutes = 3, longBreakInterval = 3)
        var stage = PomodoroPolicy.start(config, PomodoroClock(0, 1_000_000, 1), 0)
        repeat(8) {
            val finish = stage.phaseStartElapsed + 23_456_789L
            var incremental = stage
            while (incremental.phaseEndElapsed <= finish) {
                incremental = PomodoroPolicy.reconcile(incremental, PomodoroClock(incremental.phaseEndElapsed, incremental.phaseEndWall, 1)).state
            }
            val fast = PomodoroPolicy.reconcile(stage, PomodoroClock(finish, 1_000_000 + finish, 1)).state
            assertEquals(incremental.phase, fast.phase)
            assertEquals(incremental.completedFocusRounds, fast.completedFocusRounds)
            assertEquals(incremental.phaseEndElapsed, fast.phaseEndElapsed)
            stage = PomodoroPolicy.reconcile(stage, PomodoroClock(stage.phaseEndElapsed, stage.phaseEndWall, 1)).state
        }
    }
    @Test fun defaultsAndBoundsAreValidated() {
        assertTrue(PomodoroConfig().isValid())
        assertEquals(25, PomodoroConfig().focusMinutes)
        assertEquals(5, PomodoroConfig().shortBreakMinutes)
        assertEquals(15, PomodoroConfig().longBreakMinutes)
        assertEquals(4, PomodoroConfig().longBreakInterval)
        assertFalse(PomodoroConfig(focusMinutes = 181).isValid())
        assertFalse(PomodoroConfig(shortBreakMinutes = 0).isValid())
        assertFalse(PomodoroConfig(longBreakMinutes = 121).isValid())
        assertFalse(PomodoroConfig(longBreakInterval = 13).isValid())
    }

    @Test fun completesFocusThenShortAndFourthRoundLongBreak() {
        val config = PomodoroConfig(focusMinutes = 1, shortBreakMinutes = 1, longBreakMinutes = 2, longBreakInterval = 4)
        var clock = PomodoroClock(0, 10_000, 1)
        var state = PomodoroPolicy.start(config, clock, 0)
        clock = clock.copy(elapsedMillis = 60_000, wallMillis = 70_000)
        var transition = PomodoroPolicy.reconcile(state, clock)
        state = transition.state
        assertEquals(PomodoroPhase.SHORT_BREAK, state.phase)
        assertEquals(1, state.completedFocusRounds)
        clock = clock.copy(elapsedMillis = 120_000, wallMillis = 130_000)
        state = PomodoroPolicy.reconcile(state, clock).state
        assertEquals(PomodoroPhase.FOCUS, state.phase)
        clock = clock.copy(elapsedMillis = 420_000, wallMillis = 430_000)
        state = PomodoroPolicy.reconcile(state, clock).state
        assertEquals(PomodoroPhase.LONG_BREAK, state.phase)
        assertEquals(4, state.completedFocusRounds)
    }

    @Test fun catchUpReturnsOnlyLatestStageAfterMultipleElapsedPhases() {
        val config = PomodoroConfig(focusMinutes = 1, shortBreakMinutes = 1, longBreakMinutes = 2, longBreakInterval = 2)
        val start = PomodoroPolicy.start(config, PomodoroClock(0, 1_000, 3), 7)
        val result = PomodoroPolicy.reconcile(start, PomodoroClock(182_000, 183_000, 3))
        assertTrue(result.changedStages > 1)
        assertEquals(PomodoroPhase.LONG_BREAK, result.state.phase)
        assertEquals(2, result.state.completedFocusRounds)
    }

    @Test fun catchUpSkipsManyWholeCyclesAndKeepsCurrentFocusBoundary() {
        val config = PomodoroConfig(focusMinutes = 1, shortBreakMinutes = 1, longBreakMinutes = 2, longBreakInterval = 4)
        val start = PomodoroPolicy.start(config, PomodoroClock(0, 1_000, 3), 0)
        val result = PomodoroPolicy.reconcile(start, PomodoroClock(50_000_000, 50_001_000, 3))
        assertEquals(PomodoroPhase.SHORT_BREAK, result.state.phase)
        assertTrue(result.changedStages > 10)
        assertTrue(result.state.phaseEndElapsed > 50_000_000L)
        assertTrue(result.state.generation >= 20L)
    }

    @Test fun sameBootUsesMonotonicTimeAndRebootUsesWallDeadline() {
        val config = PomodoroConfig(focusMinutes = 1)
        val start = PomodoroPolicy.start(config, PomodoroClock(10_000, 100_000, 1), 0)
        assertEquals(30_000L, PomodoroPolicy.remainingMillis(start, PomodoroClock(40_000, 500_000, 1)))
        assertEquals(30_000L, PomodoroPolicy.remainingMillis(start, PomodoroClock(9_000, 130_000, 2)))
        val rollback = PomodoroPolicy.reconcile(start, PomodoroClock(1_000, 90_000, 2))
        assertTrue(rollback.clockRollback)
        assertEquals(start.config.focusMinutes * 60_000L, rollback.state.phaseEndElapsed - 1_000L)
    }

    @Test fun sameBootReadsDoNotMutatePersistentCheckpoint() {
        val start = PomodoroPolicy.start(PomodoroConfig(), PomodoroClock(10_000, 100_000, 5), 0)
        val read = PomodoroPolicy.reconcile(start, PomodoroClock(20_000, 110_000, 5))
        assertEquals(0, read.changedStages)
        assertEquals(start, read.state)
    }

    @Test fun observedForwardJumpDoesNotAddRoundsAfterReboot() {
        val initial = PomodoroPolicy.start(PomodoroConfig(), PomodoroClock(1_000, 10_000_000, 1), 0)
        val shortBreak = PomodoroPolicy.reconcile(initial, PomodoroClock(1_501_000, 13_900_000, 1)).state
        assertEquals(PomodoroPhase.SHORT_BREAK, shortBreak.phase)
        val boot = PomodoroClock(1_000, 13_960_000, 2)
        val recovered = PomodoroPolicy.reconcile(shortBreak, boot)
        assertFalse(recovered.clockRollback)
        assertEquals(PomodoroPhase.SHORT_BREAK, recovered.state.phase)
        assertEquals(1, recovered.state.completedFocusRounds)
        assertEquals(240_000L, PomodoroPolicy.remainingMillis(recovered.state, boot))
    }

    @Test fun wallAdjustmentsInEveryPhasePreserveElapsedAndRebootRemainder() {
        val initial = PomodoroPolicy.start(PomodoroConfig(), PomodoroClock(1_000, 10_000_000, 1), 0)
        // Focus, short break, next focus and the fourth round's long break.
        for (progress in listOf(60_000L, 1_560_000L, 1_860_000L, 6_960_000L)) {
            val baselineClock = PomodoroClock(1_000 + progress, 10_000_000 + progress, 1)
            val baseline = PomodoroPolicy.reconcile(initial, baselineClock).state
            for (shift in listOf(-2_400_000L, 2_400_000L)) {
                // Include both a jump during stage advancement and a read within a stage.
                for (source in listOf(initial, baseline)) {
                    val shiftedClock = baselineClock.copy(wallMillis = baselineClock.wallMillis + shift)
                    val shifted = PomodoroPolicy.reconcile(source, shiftedClock).state
                    assertEquals(baseline.phase, shifted.phase)
                    assertEquals(baseline.completedFocusRounds, shifted.completedFocusRounds)
                    assertEquals(baseline.phaseStartElapsed, shifted.phaseStartElapsed)
                    assertEquals(baseline.phaseEndElapsed, shifted.phaseEndElapsed)
                    assertEquals(baseline.generation, shifted.generation)
                    assertEquals(baseline.phaseEndWall + shift, shifted.phaseEndWall)
                    val reboot = PomodoroClock(500, shiftedClock.wallMillis + 20_000, 2)
                    val restored = PomodoroPolicy.reconcile(shifted, reboot)
                    assertFalse(restored.clockRollback)
                    assertEquals(shifted.phase, restored.state.phase)
                    assertEquals(shifted.completedFocusRounds, restored.state.completedFocusRounds)
                    assertEquals(PomodoroPolicy.remainingMillis(baseline, baselineClock) - 20_000,
                        PomodoroPolicy.remainingMillis(restored.state, reboot))
                }
            }
        }
    }

    @Test fun adjustedWallCheckpointDoesNotTurnLaterNormalReadsIntoWrites() {
        val initial = PomodoroPolicy.start(PomodoroConfig(), PomodoroClock(1_000, 10_000_000, 1), 0)
        val adjusted = PomodoroPolicy.reconcile(initial, PomodoroClock(2_000, 12_401_000, 1)).state
        assertEquals(adjusted, PomodoroPolicy.reconcile(adjusted, PomodoroClock(3_000, 12_402_000, 1)).state)
        assertEquals(adjusted, PomodoroPolicy.reconcile(adjusted, PomodoroClock(3_000, 12_402_001, 1)).state)
    }

    @Test fun rebootUsesSavedWallBoundaryAndRejectsKnownRollback() {
        val start = PomodoroPolicy.start(PomodoroConfig(focusMinutes = 25), PomodoroClock(0, 1_000_000, 5), 0)
        val afterElapsedWall = PomodoroPolicy.reconcile(start, PomodoroClock(0, 1_600_000, 6))
        assertEquals(15 * 60_000L, PomodoroPolicy.remainingMillis(afterElapsedWall.state, PomodoroClock(0, 1_600_000, 6)))

        val knownRollback = PomodoroPolicy.reconcile(start, PomodoroClock(0, 900_000, 6))
        assertTrue(knownRollback.clockRollback)
        assertEquals(25 * 60_000L, PomodoroPolicy.remainingMillis(knownRollback.state, PomodoroClock(0, 900_000, 6)))
    }

    @Test fun earlyStopDisablesTemporaryBlockAndExclusionsPersistInSnapshot() {
        val config = PomodoroConfig(excludedPackages = setOf("com.example.keep"))
        val state = PomodoroPolicy.start(config, PomodoroClock(1, 100, 1), 0)
        assertTrue(PomodoroPolicy.blocksApps(state, "com.example.block", true))
        assertFalse(PomodoroPolicy.blocksApps(state, "com.example.keep", true))
        assertFalse(PomodoroPolicy.blocksApps(state, "com.example.block", false))
        assertFalse(PomodoroPolicy.stop(state).active)
    }
}
