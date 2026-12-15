package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ProtectionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PomodoroFailurePolicyTest {

    private val modes = ProtectionMode.values()
    private val failures = PomodoroFailure.values()

    @Test
    fun bothModesFallBackToTheOrdinaryRules() {
        for (failure in failures) {
            for (mode in modes) {
                assertEquals(
                    "$failure in $mode must keep the ordinary rules",
                    PomodoroFallback.CONTINUE_NORMAL_RULES,
                    PomodoroFailurePolicy.fallbackFor(failure, mode),
                )
            }
        }
    }

    @Test
    fun anUnreadableSnapshotNeverEscalatesToABlock() {
        val fallback = PomodoroFailurePolicy.fallbackFor(PomodoroFailure.SNAPSHOT_UNREADABLE, ProtectionMode.XPOSED)

        assertNotEquals(PomodoroFallback.BLOCK, fallback)
        assertNotEquals(PomodoroFallback.ALLOW_TEMPORARILY, fallback)
        assertEquals(PomodoroFallback.CONTINUE_NORMAL_RULES, fallback)
    }

    @Test
    fun anExpiredSnapshotNeverEscalatesToABlock() {
        val fallback = PomodoroFailurePolicy.fallbackFor(PomodoroFailure.SNAPSHOT_EXPIRED, ProtectionMode.ACCESSIBILITY)

        assertNotEquals(PomodoroFallback.BLOCK, fallback)
        assertEquals(PomodoroFallback.CONTINUE_NORMAL_RULES, fallback)
    }

    @Test
    fun clockSkewKeepsTheOrdinaryRulesAndAsksForAFreshSnapshot() {
        for (mode in modes) {
            assertEquals(
                PomodoroFallback.CONTINUE_NORMAL_RULES,
                PomodoroFailurePolicy.fallbackFor(PomodoroFailure.CLOCK_SKEW, mode),
            )
        }
        assertTrue(PomodoroFailurePolicy.requiresSnapshotRefresh(PomodoroFailure.CLOCK_SKEW))
    }

    @Test
    fun onlyClockSkewRequiresASnapshotRefresh() {
        val refreshing = failures.filter { PomodoroFailurePolicy.requiresSnapshotRefresh(it) }

        assertEquals(listOf(PomodoroFailure.CLOCK_SKEW), refreshing)
    }

    @Test
    fun noFailureEverProducesAReservedFallback() {
        val produced = mutableSetOf<PomodoroFallback>()
        for (failure in failures) {
            for (mode in modes) {
                produced.add(PomodoroFailurePolicy.fallbackFor(failure, mode))
            }
        }

        assertEquals(setOf(PomodoroFallback.CONTINUE_NORMAL_RULES), produced)
        assertFalse(PomodoroFallback.BLOCK in produced)
        assertFalse(PomodoroFallback.ALLOW_TEMPORARILY in produced)
    }

    @Test
    fun onlyAnUnreadableSnapshotIsSurfacedToTheUser() {
        assertTrue(PomodoroFailurePolicy.shouldSurfaceToUser(PomodoroFailure.SNAPSHOT_UNREADABLE))
        assertFalse(
            "an expired snapshot is our refresh debt, not a user-visible incident",
            PomodoroFailurePolicy.shouldSurfaceToUser(PomodoroFailure.SNAPSHOT_EXPIRED),
        )
        assertFalse(PomodoroFailurePolicy.shouldSurfaceToUser(PomodoroFailure.STATE_UNCONFIRMED))
        assertFalse(PomodoroFailurePolicy.shouldSurfaceToUser(PomodoroFailure.CLOCK_SKEW))
    }

    @Test
    fun anUnconfirmedPomodoroStaysSilent() {
        val surfaced = failures.filter { PomodoroFailurePolicy.shouldSurfaceToUser(it) }

        assertEquals(listOf(PomodoroFailure.SNAPSHOT_UNREADABLE), surfaced)
    }

    @Test
    fun everyFailureHasAFallbackInEveryMode() {
        val matrix = failures.map { failure ->
            modes.map { mode -> PomodoroFailurePolicy.fallbackFor(failure, mode) }
        }

        assertEquals(4, matrix.size)
        assertTrue(matrix.all { row -> row.size == modes.size })
    }
}
