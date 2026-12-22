package com.liuml.apptimelimiter.data

import com.liuml.apptimelimiter.core.DailyReductionPolicy
import com.liuml.apptimelimiter.core.ReductionPause
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class RuleConfigurationTest {
    private val day = LocalDate.of(2026, 12, 16)
    private val base = AppRule("dev.timestop.fixture", enabled = true)

    @Test fun roundTripIgnoresRuntimeIdentityAndChecksActivationAndUserFields() {
        val window = ScheduleWindow(setOf(3, 1), 60, 120)
        val normalized = RuleConfiguration.normalize(base.copy(scheduleEnabled = true,
            scheduleWindows = listOf(window, window.copy(endMinute = 60)), dailyLaunchLimit = 100,
            preOpenWaitMaxSeconds = 400), null, false, day)
        assertTrue(normalized.enabled)
        assertEquals(listOf(window), normalized.scheduleWindows)
        assertEquals(50, normalized.dailyLaunchLimit)
        assertEquals(300L, normalized.preOpenWaitMaxSeconds)
        assertTrue(RuleConfiguration.matches(normalized, normalized.copy(version = 300, runtimeRevision = 42)))
        assertFalse(RuleConfiguration.matches(normalized, normalized.copy(enabled = false)))
        assertFalse(RuleConfiguration.matches(normalized, normalized.copy(scheduleWindows = listOf(window.copy(endMinute = 121)))))
        assertFalse(RuleConfiguration.matches(normalized, normalized.copy(dailyLaunchLimit = 49)))
    }

    @Test fun reductionReusesCalendarProgressAndStillChecksManualPauseAndReminder() {
        val draft = DailyReductionPolicy.create(1800, 600, 60, 1, day, 1800, day)
        val recorded = DailyReductionPolicy.advance(draft, day.plusDays(2))
        val desired = RuleConfiguration.normalize(base.copy(dailyEnabled = true,
            dailyReductionPlan = draft.copy(pauses = setOf(ReductionPause.MANUAL), notifyChanges = false)),
            recorded, false, day.plusDays(2))
        val reduced = requireNotNull(desired.dailyReductionPlan)
        assertEquals(2L, reduced.elapsedDays)
        assertEquals(setOf(ReductionPause.MANUAL), reduced.pauses)
        assertFalse(reduced.notifyChanges)
        assertFalse(RuleConfiguration.matches(desired, desired.copy(dailyReductionPlan = reduced.copy(notifyChanges = true))))
        assertFalse(RuleConfiguration.matches(desired, desired.copy(dailyReductionPlan = reduced.copy(pauses = emptySet()))))
    }
}
