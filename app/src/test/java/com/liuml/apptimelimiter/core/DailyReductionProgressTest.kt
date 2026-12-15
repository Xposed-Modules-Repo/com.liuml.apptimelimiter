package com.liuml.apptimelimiter.core

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class DailyReductionProgressTest {
    private val start = LocalDate.of(2026, 11, 24)
    private val plan = DailyReductionPolicy.create(7200, 1800, 300, 1, start, 9000, start)

    @Test fun staleEditorCannotRestoreAlreadyReducedAllowanceWhenClockRollsBack() {
        val saved = DailyReductionPolicy.advance(plan, start.plusDays(4))
        val draft = plan.copy(notifyChanges = false)
        val updated = DailyReductionPolicy.forSave(draft, saved, true, false, start.plusDays(2))
        assertEquals(6000L, DailyReductionPolicy.view(updated, start.plusDays(2)).limitSeconds)
        assertEquals(start.plusDays(4).toEpochDay(), updated.checkpointDay)
        assertFalse(updated.notifyChanges)
    }

    @Test fun resumingFromAStaleDraftDoesNotAccruePausedDays() {
        val paused = DailyReductionPolicy.pause(plan, setOf(ReductionPause.MANUAL), start.plusDays(2))
        val updated = DailyReductionPolicy.forSave(plan, paused, true, false, start.plusDays(8))
        assertEquals(6600L, DailyReductionPolicy.view(updated, start.plusDays(8)).limitSeconds)
        assertEquals(6300L, DailyReductionPolicy.view(updated, start.plusDays(9)).limitSeconds)
    }

    @Test fun offlineProgressDoesNotMergeInconsistentCheckpointAndElapsedDays() {
        val confirmed = DailyReductionPolicy.advance(plan, start.plusDays(2))
        val possible = DailyReductionPolicy.advance(plan, start.plusDays(5))
        assertEquals(possible, DailyReductionPolicy.mergeConfirmedProgress(confirmed, possible))
        assertEquals(confirmed, DailyReductionPolicy.mergeConfirmedProgress(confirmed, possible.copy(elapsedDays = 6)))
        assertEquals(confirmed, DailyReductionPolicy.mergeConfirmedProgress(confirmed, possible.copy(checkpointDay = confirmed.checkpointDay)))
    }

    @Test fun offlineProgressDoesNotCrossPauseOrPlanIdentity() {
        val confirmed = DailyReductionPolicy.pause(plan, setOf(ReductionPause.GROUP), start.plusDays(2))
        val possible = DailyReductionPolicy.advance(confirmed, start.plusDays(5))
        assertEquals(possible, DailyReductionPolicy.mergeConfirmedProgress(confirmed, possible))
        assertEquals(confirmed, DailyReductionPolicy.mergeConfirmedProgress(confirmed, possible.copy(pauses = emptySet())))
        assertEquals(confirmed, DailyReductionPolicy.mergeConfirmedProgress(confirmed, possible.copy(elapsedDays = 3)))
        assertEquals(confirmed, DailyReductionPolicy.mergeConfirmedProgress(confirmed, possible.copy(id = "different")))
    }

    @Test fun storageFailureCanKeepTheLastConfirmedAllowance() {
        val future = DailyReductionPolicy.create(7200, 1800, 300, 1, start.plusDays(3), 9000, start)
        assertEquals(9000L, DailyReductionPolicy.confirmedLimitSeconds(future))
        assertEquals(6000L, DailyReductionPolicy.confirmedLimitSeconds(DailyReductionPolicy.advance(plan, start.plusDays(4))))
    }
}
