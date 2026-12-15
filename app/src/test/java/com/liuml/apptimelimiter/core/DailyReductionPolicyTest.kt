package com.liuml.apptimelimiter.core

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class DailyReductionPolicyTest {
    private val start = LocalDate.of(2026, 10, 13)
    private fun plan(interval: Int = 1, step: Long = 300) = DailyReductionPolicy.create(
        7200, 1800, step, interval, start, 9000, start)
    @Test fun firstDayUsesStartAndTargetIsDayNineteen() {
        assertEquals(7200L, DailyReductionPolicy.view(plan(), start).limitSeconds)
        assertEquals(6900L, DailyReductionPolicy.view(plan(), start.plusDays(1)).limitSeconds)
        assertEquals(5400L, DailyReductionPolicy.view(plan(), start.plusDays(6)).limitSeconds)
        assertEquals(1800L, DailyReductionPolicy.view(plan(), start.plusDays(18)).limitSeconds)
        assertEquals(ReductionStage.MAINTENANCE, DailyReductionPolicy.view(plan(), start.plusDays(100)).stage)
        assertEquals(start.plusDays(18), DailyReductionPolicy.view(plan(), start).targetDay)
    }
    @Test fun nonDivisibleStepClampsAtTarget() {
        assertEquals(2300L, DailyReductionPolicy.view(plan(step = 700), start.plusDays(7)).limitSeconds)
        assertEquals(1800L, DailyReductionPolicy.view(plan(step = 700), start.plusDays(8)).limitSeconds)
    }
    @Test fun intervalRequiresFullDays() {
        assertEquals(7200L, DailyReductionPolicy.view(plan(3), start.plusDays(2)).limitSeconds)
        assertEquals(6900L, DailyReductionPolicy.view(plan(3), start.plusDays(3)).limitSeconds)
    }
    @Test fun futureDateUsesPreviousFixedAllowance() {
        val p = DailyReductionPolicy.create(7200, 1800, 300, 1, start.plusDays(3), 9000, start)
        assertEquals(9000L, DailyReductionPolicy.view(p, start.plusDays(2)).limitSeconds)
        assertEquals(7200L, DailyReductionPolicy.view(p, start.plusDays(3)).limitSeconds)
    }
    @Test fun pausePreservesRemainingNaturalDaysAndDoesNotCatchUp() {
        val paused = DailyReductionPolicy.pause(plan(3), setOf(ReductionPause.MANUAL), start.plusDays(2))
        val resumed = DailyReductionPolicy.pause(paused, emptySet(), start.plusDays(50))
        assertEquals(7200L, DailyReductionPolicy.view(resumed, start.plusDays(50)).limitSeconds)
        assertEquals(6900L, DailyReductionPolicy.view(resumed, start.plusDays(51)).limitSeconds)
    }
    @Test fun pauseReasonsAreIndependent() {
        // The repository must reconcile with the REAL group state on save: passing grouped = false
        // drops GROUP here, and the next advance then counts days that were meant to be frozen.
        val frozen = DailyReductionPolicy.pause(plan(), setOf(ReductionPause.GROUP), start)
        val reconciledInGroup = DailyReductionPolicy.forRule(frozen, dailyEnabled = true, grouped = true)
        assertTrue(ReductionPause.GROUP in reconciledInGroup.pauses)
        assertEquals(frozen.elapsedDays, reconciledInGroup.elapsedDays)
        val reconciledOutsideGroup = DailyReductionPolicy.forRule(frozen, dailyEnabled = true, grouped = false)
        assertFalse(ReductionPause.GROUP in reconciledOutsideGroup.pauses)

        val p = DailyReductionPolicy.pause(plan(), setOf(ReductionPause.MANUAL, ReductionPause.GROUP), start)
        val stillPaused = DailyReductionPolicy.pause(p, setOf(ReductionPause.MANUAL), start.plusDays(9))
        assertEquals(7200L, DailyReductionPolicy.view(stillPaused, start.plusDays(20)).limitSeconds)
        assertEquals(ReductionStage.PAUSED, DailyReductionPolicy.view(stillPaused, start.plusDays(20)).stage)
    }
    @Test fun rollbackCannotRaiseLimitOrRecountDays() {
        val future = DailyReductionPolicy.advance(plan(), start.plusDays(10))
        assertEquals(4200L, DailyReductionPolicy.view(future, start.minusDays(5)).limitSeconds)
        assertEquals(4200L, DailyReductionPolicy.view(future, start.plusDays(10)).limitSeconds)
        assertEquals(3900L, DailyReductionPolicy.view(future, start.plusDays(11)).limitSeconds)
    }
    @Test fun pausedBeforeStartPreservesDelay() {
        val p = DailyReductionPolicy.create(7200, 1800, 300, 1, start.plusDays(2), 9000, start)
        val paused = DailyReductionPolicy.pause(p, setOf(ReductionPause.DAILY_DISABLED), start)
        val resumed = DailyReductionPolicy.pause(paused, emptySet(), start.plusDays(10))
        assertEquals(9000L, DailyReductionPolicy.view(resumed, start.plusDays(11)).limitSeconds)
        assertEquals(7200L, DailyReductionPolicy.view(resumed, start.plusDays(12)).limitSeconds)
    }
    @Test fun codecRoundTripsAndRejectsInvalidParameters() {
        val original = plan()
        assertEquals(original, DailyReductionPolicy.decode(DailyReductionPolicy.encode(original)))
        assertNull(DailyReductionPolicy.decode("bad"))
        assertFalse(DailyReductionPolicy.valid(plan().copy(stepSeconds = Long.MAX_VALUE)))
        assertFalse(DailyReductionPolicy.valid(plan().copy(targetSeconds = 0)))
        assertFalse(DailyReductionPolicy.valid(plan().copy(intervalDays = 366)))
    }
    @Test fun dateSkippingAndHugeIntervalsRemainBounded() {
        assertEquals(1800L, DailyReductionPolicy.view(plan(365), LocalDate.of(2500, 1, 1)).limitSeconds)
        val december = LocalDate.of(2026, 12, 31)
        val p = DailyReductionPolicy.create(7200, 1800, 300, 1, december, 7200, december)
        assertEquals(6900L, DailyReductionPolicy.view(p, LocalDate.of(2027, 1, 1)).limitSeconds)
    }

    @Test fun groupRemovalDoesNotResumeManuallyPausedOrDisabledDailyLimit() {
        val grouped = DailyReductionPolicy.forRule(plan(3), true, true, start.plusDays(2))
        val manual = DailyReductionPolicy.pause(grouped, grouped.pauses + ReductionPause.MANUAL, start.plusDays(3))
        val removed = DailyReductionPolicy.forRule(manual, false, false, start.plusDays(20))
        assertEquals(setOf(ReductionPause.MANUAL, ReductionPause.DAILY_DISABLED), removed.pauses)
        val enabled = DailyReductionPolicy.forRule(removed, true, false, start.plusDays(25))
        assertEquals(setOf(ReductionPause.MANUAL), enabled.pauses)
        assertEquals(7200L, DailyReductionPolicy.view(enabled, start.plusDays(40)).limitSeconds)
        val resumed = DailyReductionPolicy.pause(enabled, emptySet(), start.plusDays(40))
        assertEquals(6900L, DailyReductionPolicy.view(resumed, start.plusDays(41)).limitSeconds)
    }

    @Test fun quotaEvaluationUsesSnapshotDateAndRetainsUsage() {
        val p = plan()
        val rule = com.liuml.apptimelimiter.data.AppRule("com.example.app", enabled = true,
            dailyEnabled = true, perLaunchEnabled = false, dailyReductionPlan = p)
        val input = RuleSimulationInput(rule, dailyUsedMillis = 7000_000,
            now = start.atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")))
        assertTrue(RuleSimulationPolicy.evaluate(input).allowed)
        assertEquals(RuleSimulationReason.DAILY_QUOTA,
            RuleSimulationPolicy.evaluate(input.copy(now = input.now.plusDays(1))).reason)
        assertEquals(7000_000L, input.dailyUsedMillis)
    }
}
