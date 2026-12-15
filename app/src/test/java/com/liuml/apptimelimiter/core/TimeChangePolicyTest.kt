package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.core.DailyUsageStatePolicy.DayChange
import com.liuml.apptimelimiter.core.TimeChangeAction.REEVALUATE_COOLDOWN
import com.liuml.apptimelimiter.core.TimeChangeAction.REEVALUATE_DAY_BUCKET
import com.liuml.apptimelimiter.core.TimeChangeAction.REEVALUATE_SCHEDULE
import com.liuml.apptimelimiter.core.TimeChangeAction.REFRESH_RULE_SNAPSHOT
import com.liuml.apptimelimiter.core.TimeChangeAction.RESET_TRANSIENT_WARNINGS
import com.liuml.apptimelimiter.core.TimeChangeEvent.BOOT_COMPLETED
import com.liuml.apptimelimiter.core.TimeChangeEvent.DATE_CHANGED
import com.liuml.apptimelimiter.core.TimeChangeEvent.TIMEZONE_CHANGED
import com.liuml.apptimelimiter.core.TimeChangeEvent.TIME_CHANGED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The clock table from `docs/时停_开发任务书_20261118.md` §7 T16, expressed without Android types.
 * Day tokens follow the hook's `YEAR * 1000 + DAY_OF_YEAR` encoding.
 */
class TimeChangePolicyTest {

    private fun actions(
        event: TimeChangeEvent,
        dayChange: DayChange?,
        lastDay: Int = PREVIOUS_DAY,
        now: Long = NOW_MILLIS,
    ): Set<TimeChangeAction> = TimeChangePolicy.actionsFor(event, dayChange, now, lastDay)

    @Test
    fun dateChangeForwardOpensTheBucketAndRechecksTheDeadlines() {
        val result = actions(DATE_CHANGED, DayChange.Reset)

        assertEquals(listOf(REEVALUATE_DAY_BUCKET, REEVALUATE_SCHEDULE, REEVALUATE_COOLDOWN), result.toList())
        assertEquals(setOf(REEVALUATE_DAY_BUCKET, REEVALUATE_SCHEDULE, REEVALUATE_COOLDOWN), result)
    }

    /** The headline invariant: pushing the date back must never hand out a fresh allowance. */
    @Test
    fun dateChangeBackwardsKeepsTheBucketButRechecksTheDeadlines() {
        val result = actions(DATE_CHANGED, DayChange.Rollback)

        assertFalse(REEVALUATE_DAY_BUCKET in result)
        assertEquals(setOf(REEVALUATE_SCHEDULE, REEVALUATE_COOLDOWN), result)
    }

    @Test
    fun dateChangeOnTheSameDayOnlyRechecksTheDeadlines() {
        assertEquals(setOf(REEVALUATE_SCHEDULE, REEVALUATE_COOLDOWN), actions(DATE_CHANGED, DayChange.Keep))
    }

    @Test
    fun timezoneChangeForwardAlsoOpensTheBucket() {
        val result = actions(TIMEZONE_CHANGED, DayChange.Reset)

        assertEquals(setOf(REEVALUATE_DAY_BUCKET, REEVALUATE_SCHEDULE, REEVALUATE_COOLDOWN), result)
    }

    @Test
    fun timezoneChangeBackwardsKeepsTheBucket() {
        val result = actions(TIMEZONE_CHANGED, DayChange.Rollback)

        assertFalse(REEVALUATE_DAY_BUCKET in result)
        assertEquals(setOf(REEVALUATE_SCHEDULE, REEVALUATE_COOLDOWN), result)
    }

    @Test
    fun timezoneChangeOnTheSameDayOnlyRechecksWallTime() {
        assertEquals(setOf(REEVALUATE_SCHEDULE, REEVALUATE_COOLDOWN), actions(TIMEZONE_CHANGED, DayChange.Keep))
    }

    /** Minutes moved: every deadline is stale, and the bucket is re-compared (a rollback still keeps). */
    @Test
    fun timeChangeRechecksEveryDeadlineAndTheBucket() {
        assertEquals(
            setOf(REEVALUATE_DAY_BUCKET, REEVALUATE_SCHEDULE, REEVALUATE_COOLDOWN),
            actions(TIME_CHANGED, DayChange.Keep),
        )
        assertEquals(
            setOf(REEVALUATE_DAY_BUCKET, REEVALUATE_SCHEDULE, REEVALUATE_COOLDOWN),
            actions(TIME_CHANGED, DayChange.Rollback),
        )
    }

    @Test
    fun repeatedTimeChangeOnTheSameDayNeverResetsTwice() {
        val first = actions(TIME_CHANGED, DayChange.Keep, now = NOW_MILLIS)
        val second = actions(TIME_CHANGED, DayChange.Keep, now = NOW_MILLIS + 45_000L)

        assertEquals(first, second)
        assertTrue(REEVALUATE_DAY_BUCKET in first)
        // Re-evaluating is safe because the bucket policy answers Keep for the same token.
        assertEquals(DayChange.Keep, DailyUsageStatePolicy.dayChange(TODAY, TODAY))
    }

    @Test
    fun bootRebuildsEverything() {
        val result = actions(BOOT_COMPLETED, null)

        assertEquals(TimeChangeAction.values().toSet(), result)
        assertEquals(5, result.size)
        assertTrue(REEVALUATE_DAY_BUCKET in result)
        assertTrue(REEVALUATE_SCHEDULE in result)
        assertTrue(REEVALUATE_COOLDOWN in result)
        assertTrue(REFRESH_RULE_SNAPSHOT in result)
        assertTrue(RESET_TRANSIENT_WARNINGS in result)
    }

    /** Plain recomputation never pulls the UI up; only a full rebuild asks for it. */
    @Test
    fun onlyBootAsksForAWakeUp() {
        assertTrue(TimeChangePolicy.shouldWakeFor(BOOT_COMPLETED, actions(BOOT_COMPLETED, null)))

        listOf(
            DATE_CHANGED to DayChange.Reset,
            DATE_CHANGED to DayChange.Rollback,
            TIME_CHANGED to DayChange.Keep,
            TIMEZONE_CHANGED to DayChange.Reset,
            TIMEZONE_CHANGED to DayChange.Rollback,
        ).forEach { (event, change) ->
            val result = actions(event, change)
            assertFalse("$event $change", TimeChangePolicy.shouldWakeFor(event, result))
        }
    }

    /** "Could not tell" is not "the same day": re-compare instead of silently keeping a stale bucket. */
    @Test
    fun unknownDayChangeIsHandledConservatively() {
        assertTrue(REEVALUATE_DAY_BUCKET in actions(DATE_CHANGED, null))
        assertTrue(REEVALUATE_DAY_BUCKET in actions(TIMEZONE_CHANGED, null))
    }

    @Test
    fun midnightCrossingIsClassifiedAsResetBeforeTheBucketMoves() {
        val change = DailyUsageStatePolicy.dayChange(PREVIOUS_DAY, TODAY)

        assertEquals(DayChange.Reset, change)
        assertTrue(REEVALUATE_DAY_BUCKET in actions(DATE_CHANGED, change))
        // And the token the caller persists afterwards only moves forward.
        assertEquals(TODAY, DailyUsageStatePolicy.savedDayTokenAfter(PREVIOUS_DAY, TODAY))
    }

    @Test
    fun actionsAreImmutableAndFollowTheDeclarationOrder() {
        val result = TimeChangePolicy.actionsFor(DATE_CHANGED, DayChange.Reset, NOW_MILLIS, PREVIOUS_DAY)

        assertEquals(
            listOf(REEVALUATE_DAY_BUCKET, REEVALUATE_SCHEDULE, REEVALUATE_COOLDOWN),
            result.toList(),
        )
        try {
            @Suppress("UNCHECKED_CAST")
            (result as MutableSet<TimeChangeAction>).add(REFRESH_RULE_SNAPSHOT)
            fail("the action set must not be mutable for callers")
        } catch (_: UnsupportedOperationException) {
            // expected
        }
    }

    private companion object {
        /** `YEAR * 1000 + DAY_OF_YEAR`, the hook's encoding: 2026-11-18 / 2026-11-19. */
        const val PREVIOUS_DAY = 2026322
        const val TODAY = 2026323
        const val NOW_MILLIS = 1_763_500_000_000L
    }
}
