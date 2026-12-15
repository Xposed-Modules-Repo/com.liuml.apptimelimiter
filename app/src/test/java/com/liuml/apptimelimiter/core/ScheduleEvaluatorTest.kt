package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ScheduleMode
import com.liuml.apptimelimiter.data.ScheduleWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleEvaluatorTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun overlappingProhibitionsKeepTheOriginalIntervalAcrossMidnight() {
        val base = ZonedDateTime.of(2026, 7, 13, 22, 0, 0, 0, zone)
        val constraints = listOf(
            ScheduleConstraint(ScheduleMode.BLOCK_DURING, listOf(ScheduleWindow(setOf(1), 1320, 60))),
            ScheduleConstraint(ScheduleMode.BLOCK_DURING, listOf(ScheduleWindow(setOf(2), 0, 120))),
        )
        assertEquals(base.toInstant().toEpochMilli(), ScheduleEvaluator.currentBlockedInterval(constraints, base.plusHours(3)))
        assertEquals(null, ScheduleEvaluator.currentBlockedInterval(constraints, base.plusHours(4)))
        assertEquals(base.toInstant().toEpochMilli(), ScheduleEvaluator.currentBlockedInterval(
            constraints, base.plusHours(3).withZoneSameInstant(zone),
        ))
    }

    @Test
    fun `allow-only mode denies outside and allows inside window`() {
        val window = ScheduleWindow(setOf(1, 2, 3, 4, 5), 18 * 60, 22 * 60)

        assertFalse(ScheduleEvaluator.evaluate(ScheduleMode.ALLOW_ONLY, listOf(window), at(17, 0)).allowed)
        assertTrue(ScheduleEvaluator.evaluate(ScheduleMode.ALLOW_ONLY, listOf(window), at(19, 0)).allowed)
    }

    @Test
    fun `blocked cross-midnight window continues into next day`() {
        val window = ScheduleWindow(setOf(1), 22 * 60, 7 * 60)

        assertFalse(ScheduleEvaluator.evaluate(ScheduleMode.BLOCK_DURING, listOf(window), at(23, 0)).allowed)
        assertFalse(
            ScheduleEvaluator.evaluate(
                ScheduleMode.BLOCK_DURING,
                listOf(window),
                ZonedDateTime.of(2026, 7, 14, 6, 30, 0, 0, zone),
            ).allowed,
        )
        assertTrue(
            ScheduleEvaluator.evaluate(
                ScheduleMode.BLOCK_DURING,
                listOf(window),
                ZonedDateTime.of(2026, 7, 14, 7, 0, 0, 0, zone),
            ).allowed,
        )
    }

    @Test
    fun `overlapping windows transition only when effective access changes`() {
        val windows = listOf(
            ScheduleWindow(setOf(1), 18 * 60, 20 * 60),
            ScheduleWindow(setOf(1), 19 * 60, 22 * 60),
        )

        val decision = ScheduleEvaluator.evaluate(ScheduleMode.ALLOW_ONLY, windows, at(18, 30))

        assertTrue(decision.allowed)
        assertEquals(22, decision.nextTransition?.hour)
        assertEquals(0, decision.nextTransition?.minute)
    }

    @Test
    fun `denied state reports next allowed boundary`() {
        val window = ScheduleWindow(setOf(1), 22 * 60, 7 * 60)
        val decision = ScheduleEvaluator.evaluate(ScheduleMode.BLOCK_DURING, listOf(window), at(23, 0))

        assertFalse(decision.allowed)
        assertEquals(7, decision.nextTransition?.hour)
        assertEquals(14, decision.nextTransition?.dayOfMonth)
    }

    @Test
    fun `repeated denied evaluations keep the same next allowed boundary`() {
        val windows = listOf(
            ScheduleWindow(setOf(1), 20 * 60, 23 * 60),
            ScheduleWindow(setOf(1), 22 * 60, 7 * 60),
        )
        val first = ZonedDateTime.of(2026, 7, 13, 22, 15, 1, 0, zone)
        val second = first.plusSeconds(37)

        val firstDecision = ScheduleEvaluator.evaluate(ScheduleMode.BLOCK_DURING, windows, first)
        val secondDecision = ScheduleEvaluator.evaluate(ScheduleMode.BLOCK_DURING, windows, second)

        assertFalse(firstDecision.allowed)
        assertFalse(secondDecision.allowed)
        assertEquals(firstDecision.nextTransition, secondDecision.nextTransition)
        assertEquals(7, firstDecision.nextTransition?.hour)
        assertEquals(14, firstDecision.nextTransition?.dayOfMonth)
    }

    @Test
    fun `adjacent blocked windows do not expose a false available boundary`() {
        val windows = listOf(
            ScheduleWindow(setOf(1), 18 * 60, 20 * 60),
            ScheduleWindow(setOf(1), 20 * 60, 22 * 60),
        )

        val decision = ScheduleEvaluator.evaluate(ScheduleMode.BLOCK_DURING, windows, at(19, 30))

        assertFalse(decision.allowed)
        assertEquals(22, decision.nextTransition?.hour)
        assertEquals(0, decision.nextTransition?.minute)
    }

    @Test
    fun `app and group allow-only schedules use their intersection`() {
        val decision = ScheduleEvaluator.evaluateAll(
            constraints = listOf(
                ScheduleConstraint(
                    ScheduleMode.ALLOW_ONLY,
                    listOf(ScheduleWindow(setOf(1), 8 * 60, 22 * 60)),
                ),
                ScheduleConstraint(
                    ScheduleMode.ALLOW_ONLY,
                    listOf(ScheduleWindow(setOf(1), 18 * 60, 20 * 60)),
                ),
            ),
            now = at(17, 0),
        )

        assertFalse(decision.allowed)
        assertEquals(18, decision.nextTransition?.hour)
    }

    @Test
    fun `overlapping app and group blocks report the final available boundary`() {
        val decision = ScheduleEvaluator.evaluateAll(
            constraints = listOf(
                ScheduleConstraint(
                    ScheduleMode.BLOCK_DURING,
                    listOf(ScheduleWindow(setOf(1), 18 * 60, 20 * 60)),
                ),
                ScheduleConstraint(
                    ScheduleMode.BLOCK_DURING,
                    listOf(ScheduleWindow(setOf(1), 19 * 60, 22 * 60)),
                ),
            ),
            now = at(19, 30),
        )

        assertFalse(decision.allowed)
        assertEquals(22, decision.nextTransition?.hour)
        assertEquals(0, decision.nextTransition?.minute)
    }

    @Test fun repeatedHourIncludesOffsetRollbackAndBothWindowStarts() {
        val windows = listOf(ScheduleWindow(setOf(7), 90, 120))
        val first = ZonedDateTime.parse("2026-11-01T01:45:00-04:00[America/New_York]")
        val rollback = ZonedDateTime.parse("2026-11-01T01:00:00-05:00[America/New_York]")
        val second = ZonedDateTime.parse("2026-11-01T01:15:00-05:00[America/New_York]")
        for (mode in ScheduleMode.entries) {
            assertEquals(rollback, ScheduleEvaluator.evaluate(mode, windows, first).nextTransition)
            assertEquals(second.plusMinutes(15), ScheduleEvaluator.evaluate(mode, windows, second).nextTransition)
            assertEquals(rollback, ScheduleEvaluator.evaluateAll(listOf(ScheduleConstraint(mode, windows)), first).nextTransition)
            assertEquals(second.plusMinutes(15), ScheduleEvaluator.evaluateAll(listOf(ScheduleConstraint(mode, windows)), second).nextTransition)
        }
    }

    @Test fun repeatedHourIncludesBothWindowEnds() {
        val windows = listOf(ScheduleWindow(setOf(7), 90, 105))
        for (offset in listOf("-04:00", "-05:00")) {
            val now = ZonedDateTime.parse("2026-11-01T01:40:00${offset}[America/New_York]")
            assertEquals(now.plusMinutes(5), ScheduleEvaluator.evaluate(ScheduleMode.ALLOW_ONLY, windows, now).nextTransition)
        }
    }

    @Test fun springGapUsesRealTransitionInsteadOfShiftingMissingBoundary() {
        val now = ZonedDateTime.parse("2026-03-08T01:45:00-05:00[America/New_York]")
        val jump = ZonedDateTime.parse("2026-03-08T03:00:00-04:00[America/New_York]")
        for (windows in listOf(
            listOf(ScheduleWindow(setOf(7), 150, 240)), // missing 02:30 start
            listOf(ScheduleWindow(setOf(7), 90, 150)), // missing 02:30 end
        )) {
            for (mode in ScheduleMode.entries) {
                assertEquals(jump, ScheduleEvaluator.evaluate(mode, windows, now).nextTransition)
                assertEquals(jump, ScheduleEvaluator.evaluateAll(listOf(ScheduleConstraint(mode, windows)), now).nextTransition)
            }
        }
    }

    @Test fun entirelySkippedWindowDoesNotCreateAnArtificialOpening() {
        val now = ZonedDateTime.parse("2026-03-08T01:45:00-05:00[America/New_York]")
        val nextWeek = ZonedDateTime.parse("2026-03-15T02:10:00-04:00[America/New_York]")
        val result = ScheduleEvaluator.evaluate(ScheduleMode.ALLOW_ONLY, listOf(ScheduleWindow(setOf(7), 130, 170)), now)
        assertFalse(result.allowed)
        assertEquals(nextWeek, result.nextTransition)
    }

    @Test fun secondHourAvailabilityUsesIntersectionInTheSameDay() {
        val now = ZonedDateTime.parse("2026-11-01T01:15:00-05:00[America/New_York]")
        val schedules = listOf(
            ScheduleConstraint(ScheduleMode.ALLOW_ONLY, listOf(ScheduleWindow(setOf(7), 90, 120))),
            ScheduleConstraint(ScheduleMode.ALLOW_ONLY, listOf(ScheduleWindow(setOf(7), 100, 110))),
        )
        val expected = now.plusMinutes(25)
        assertEquals(expected, ScheduleEvaluator.evaluateAll(schedules, now).nextTransition)
        assertEquals(expected, RuleAvailabilityPolicy.nextAvailable(RuleDecisionSnapshot(scheduleBlocked = true), now, schedules))
    }

    @Test fun halfHourOffsetRollbackAlsoTriggersAtTheRealInstant() {
        val now = ZonedDateTime.parse("2026-04-05T01:50:00+11:00[Australia/Lord_Howe]")
        val rollback = ZonedDateTime.parse("2026-04-05T01:30:00+10:30[Australia/Lord_Howe]")
        val windows = listOf(ScheduleWindow(setOf(7), 105, 120))
        assertEquals(rollback, ScheduleEvaluator.evaluate(ScheduleMode.ALLOW_ONLY, windows, now).nextTransition)
        assertEquals(rollback.plusMinutes(15), ScheduleEvaluator.evaluate(ScheduleMode.ALLOW_ONLY, windows, rollback).nextTransition)
    }

    @Test fun dstFallBackRepeatedBoundary() {
        // Europe/Berlin 2026-10-25: 03:00 CEST falls back to 02:00 CET, so every wall time in
        // 01:30-02:10 happens twice, one hour apart. A single candidate per window edge would
        // drop the second pass and lose the boundary after the rollback.
        val windows = listOf(ScheduleWindow(setOf(7), 90, 130))
        val firstPass = ZonedDateTime.parse("2026-10-25T02:05:00+02:00[Europe/Berlin]")
        val secondPass = ZonedDateTime.parse("2026-10-25T02:05:00+01:00[Europe/Berlin]")
        val firstEnd = ZonedDateTime.parse("2026-10-25T02:10:00+02:00[Europe/Berlin]")
        val secondEnd = ZonedDateTime.parse("2026-10-25T02:10:00+01:00[Europe/Berlin]")
        assertEquals(3600L, java.time.Duration.between(firstEnd, secondEnd).seconds)
        for (mode in ScheduleMode.entries) {
            val schedule = listOf(ScheduleConstraint(mode, windows))
            assertEquals(firstEnd, ScheduleEvaluator.evaluate(mode, windows, firstPass).nextTransition)
            assertEquals(secondEnd, ScheduleEvaluator.evaluate(mode, windows, secondPass).nextTransition)
            assertEquals(firstEnd, ScheduleEvaluator.evaluateAll(schedule, firstPass).nextTransition)
            assertEquals(secondEnd, ScheduleEvaluator.evaluateAll(schedule, secondPass).nextTransition)
        }
        // Both passes are inside the window and the state only flips at each real end.
        for (mode in ScheduleMode.entries) {
            assertTrue(ScheduleEvaluator.evaluate(mode, windows, firstPass).allowed ==
                ScheduleEvaluator.evaluate(mode, windows, secondPass).allowed)
        }
    }

    private fun at(hour: Int, minute: Int): ZonedDateTime =
        ZonedDateTime.of(2026, 7, 13, hour, minute, 0, 0, zone)
}
