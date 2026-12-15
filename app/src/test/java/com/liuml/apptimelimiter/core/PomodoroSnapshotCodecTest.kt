package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.ipc.PomodoroSnapshotCodec
import org.junit.Assert.*
import org.junit.Test

class PomodoroSnapshotCodecTest {
    @Test fun targetSnapshotAdvancesWithoutReadingTargetPrivateDatabase() {
        val clock = PomodoroClock(1_000L, 1_700_000_000_000L, 7)
        val state = PomodoroPolicy.start(PomodoroConfig(1, 1, 2, 4,
            setOf("other.private.app")), clock, 0)
        val raw = PomodoroSnapshotCodec.encode(state, "example.target")
        assertFalse(raw.contains("other.private.app"))
        val restored = PomodoroSnapshotCodec.decode(raw, "example.target")!!
        assertTrue(PomodoroPolicy.blocksApps(restored, "example.target", true))
        val breakState = PomodoroPolicy.reconcile(restored, clock.copy(
            elapsedMillis = clock.elapsedMillis + 60_000, wallMillis = clock.wallMillis + 60_000)).state
        assertEquals(PomodoroPhase.SHORT_BREAK, breakState.phase)
        assertFalse(PomodoroPolicy.blocksApps(breakState, "example.target", true))
        val next = PomodoroPolicy.reconcile(restored, clock.copy(
            elapsedMillis = clock.elapsedMillis + 120_000, wallMillis = clock.wallMillis + 120_000)).state
        assertTrue(PomodoroPolicy.blocksApps(next, "example.target", true))
        assertEquals(state.runId, next.runId)
    }

    @Test fun exclusionIsCallerScopedAndMalformedSnapshotsAreRejected() {
        val state = PomodoroPolicy.start(PomodoroConfig(excludedPackages = setOf("example.target", "other.app")),
            PomodoroClock(1_000, 1_700_000_000_000, 7), 0)
        val restored = PomodoroSnapshotCodec.decode(PomodoroSnapshotCodec.encode(state, "example.target"), "example.target")!!
        assertEquals(setOf("example.target"), restored.config.excludedPackages)
        assertFalse(PomodoroPolicy.blocksApps(restored, "example.target", true))
        assertNull(PomodoroSnapshotCodec.decode("{}", "example.target"))
        assertNull(PomodoroSnapshotCodec.decode("bad", "example.target"))
    }
}
