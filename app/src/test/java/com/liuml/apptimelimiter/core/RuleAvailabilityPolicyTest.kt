package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ScheduleMode
import com.liuml.apptimelimiter.data.ScheduleWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * The daily bucket keeps the day the clock cannot unwind, so "next available" has to advance from
 * that stored day instead of from whatever "today" the device now reports.
 */
class RuleAvailabilityPolicyTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.parse("2026-11-19T10:00:00+08:00[Asia/Shanghai]")

    private fun midnight(day: String): ZonedDateTime = LocalDate.parse(day).atStartOfDay(zone)

    @Test fun clockRollbackNextAvailable() {
        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 0L)
        // Without the stored day the forecast assumes the bucket is today's.
        assertEquals(midnight("2026-11-20"), RuleAvailabilityPolicy.nextAvailable(snapshot, now, emptyList()))
        // The device clock rolled back three days while the bucket stayed on 2026-11-22, so the
        // next reset is the midnight after that day, not tomorrow.
        val rolledBackDay = LocalDate.parse("2026-11-22")
        assertEquals(3L, ChronoUnit.DAYS.between(now.toLocalDate(), rolledBackDay))
        val available = RuleAvailabilityPolicy.nextAvailable(
            snapshot, now, emptyList(), dailyDay = rolledBackDay,
        )
        assertEquals(midnight("2026-11-23"), available)
        assertNotEquals(RuleAvailabilityPolicy.nextAvailable(snapshot, now, emptyList()), available)
    }

    @Test fun staleBucketDayNeverMovesTheForecastBackwards() {
        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 0L)
        assertEquals(
            midnight("2026-11-20"),
            RuleAvailabilityPolicy.nextAvailable(snapshot, now, emptyList(), dailyDay = LocalDate.parse("2026-10-01")),
        )
    }

    @Test fun launchLimitUsesTheStoredDayToo() {
        val snapshot = RuleDecisionSnapshot(
            dailyLaunchLimitReached = true, dailyLaunchUsed = 5, dailyLaunchLimit = 5,
        )
        assertEquals(
            midnight("2026-11-26"),
            RuleAvailabilityPolicy.nextAvailable(
                snapshot, now, emptyList(), dailyDay = LocalDate.parse("2026-11-25"),
            ),
        )
    }

    @Test fun storedDayDoesNotOpenAClosedSchedule() {
        val snapshot = RuleDecisionSnapshot(scheduleBlocked = true, appDailyRemainingMillis = 0L)
        val schedules = listOf(
            ScheduleConstraint(ScheduleMode.ALLOW_ONLY, listOf(ScheduleWindow((1..7).toSet(), 9 * 60, 12 * 60))),
        )
        val available = RuleAvailabilityPolicy.nextAvailable(
            snapshot, now, schedules, dailyDay = LocalDate.parse("2026-11-22"),
        )
        assertEquals(ZonedDateTime.parse("2026-11-23T09:00:00+08:00[Asia/Shanghai]"), available)
    }

    // --- BUG-5: the forecast must name the blocker, and a running cooldown is one of them ---

    @Test fun onlyACooldownForecastsTheCooldownEnd() {
        val snapshot = RuleDecisionSnapshot(cooldownRemainingMillis = 600_000L)
        val forecast = RuleAvailabilityPolicy.forecast(snapshot, now, emptyList())
        assertEquals(now.plusMinutes(10), forecast?.availableAt)
        assertEquals(AvailabilityReason.COOLDOWN, forecast?.reason)
        // The legacy entry point keeps returning the same instant.
        assertEquals(now.plusMinutes(10), RuleAvailabilityPolicy.nextAvailable(snapshot, now, emptyList()))
    }

    @Test fun anAbsoluteCooldownEndWinsOverAStaleRemainingCount() {
        val snapshot = RuleDecisionSnapshot(cooldownRemainingMillis = 60_000L)
        val storedEnd = now.plusMinutes(30).toInstant().toEpochMilli()
        val forecast = RuleAvailabilityPolicy.forecast(
            snapshot, now, emptyList(), cooldownEndsAtMillis = storedEnd,
        )
        // The page snapshot said "1 more minute", the stored deadline says half an hour: the later
        // deadline is what the cooldown actually enforces.
        assertEquals(now.plusMinutes(30), forecast?.availableAt)
        assertEquals(AvailabilityReason.COOLDOWN, forecast?.reason)
    }

    @Test fun aCooldownThatEndsBeforeMidnightStillWaitsForTheDailyReset() {
        val snapshot = RuleDecisionSnapshot(cooldownRemainingMillis = 2 * 60 * 60 * 1000L, appDailyRemainingMillis = 0L)
        val forecast = RuleAvailabilityPolicy.forecast(snapshot, now, emptyList())
        // Both blockers must clear. Opening at 12:00 would promise a reopening while the daily
        // bucket is still empty, so the later of the two wins and the reason names it.
        assertEquals(midnight("2026-11-20"), forecast?.availableAt)
        assertEquals(AvailabilityReason.DAILY_RESET, forecast?.reason)
    }

    @Test fun aCooldownThatOutlastsMidnightIsTheLongerWait() {
        val snapshot = RuleDecisionSnapshot(cooldownRemainingMillis = 30 * 60 * 60 * 1000L, appDailyRemainingMillis = 0L)
        val forecast = RuleAvailabilityPolicy.forecast(snapshot, now, emptyList())
        assertEquals(ZonedDateTime.parse("2026-11-20T16:00:00+08:00[Asia/Shanghai]"), forecast?.availableAt)
        assertEquals(AvailabilityReason.COOLDOWN, forecast?.reason)
    }

    @Test fun nothingBlockingProducesNoForecastAtAll() {
        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 600_000L)
        assertEquals(null, RuleAvailabilityPolicy.forecast(snapshot, now, emptyList()))
        assertEquals(null, RuleAvailabilityPolicy.nextAvailable(snapshot, now, emptyList()))
    }

    @Test fun theDailyOpenLimitAloneForecastsTheNextMidnight() {
        val snapshot = RuleDecisionSnapshot(
            dailyLaunchLimitReached = true, dailyLaunchUsed = 5, dailyLaunchLimit = 5,
        )
        val forecast = RuleAvailabilityPolicy.forecast(snapshot, now, emptyList())
        assertEquals(midnight("2026-11-20"), forecast?.availableAt)
        assertEquals(AvailabilityReason.DAILY_RESET, forecast?.reason)
        // A group member's personal open limit is paused, so it must not produce a forecast.
        assertEquals(null, RuleAvailabilityPolicy.forecast(snapshot.copy(grouped = true), now, emptyList()))
    }

    @Test fun aLateCooldownStillOutranksTheOpenLimitReset() {
        val snapshot = RuleDecisionSnapshot(
            cooldownRemainingMillis = 30 * 60 * 60 * 1000L,
            dailyLaunchLimitReached = true, dailyLaunchUsed = 5, dailyLaunchLimit = 5,
        )
        val forecast = RuleAvailabilityPolicy.forecast(snapshot, now, emptyList())
        assertEquals(ZonedDateTime.parse("2026-11-20T16:00:00+08:00[Asia/Shanghai]"), forecast?.availableAt)
        assertEquals(AvailabilityReason.COOLDOWN, forecast?.reason)
    }

    @Test fun everyAvailabilityReasonHandsTheUiOneStableUniqueKey() {
        val keys = AvailabilityReason.values().map { it.messageKey }
        assertEquals(
            listOf(
                "availability_cooldown",
                "availability_daily_reset",
                "availability_session_reset",
                "availability_schedule",
            ),
            keys,
        )
        // No key may collide, otherwise two different blockers would render the same sentence.
        assertEquals(keys.size, keys.toSet().size)
        // Every reason declared in the enum is in the table above (catches a value added later).
        assertEquals(AvailabilityReason.values().size, keys.size)
    }

    @Test fun theForecastCarriesTheKeyOfItsOwnReason() {
        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 0L)
        val forecast = RuleAvailabilityPolicy.forecast(snapshot, now, emptyList())
        assertEquals(AvailabilityReason.DAILY_RESET, forecast?.reason)
        assertEquals("availability_daily_reset", forecast?.messageKey)
        // The key travels with the reason, not with the snapshot: a cooldown-only forecast differs.
        val cooldown = RuleAvailabilityPolicy.forecast(
            RuleDecisionSnapshot(cooldownRemainingMillis = 600_000L), now, emptyList(),
        )
        assertEquals("availability_cooldown", cooldown?.messageKey)
    }

    @Test fun aClosedWindowIsTheLastObstacleEvenAfterTheCooldown() {
        val snapshot = RuleDecisionSnapshot(cooldownRemainingMillis = 3 * 60 * 60 * 1000L, scheduleBlocked = true)
        val schedules = listOf(
            ScheduleConstraint(ScheduleMode.ALLOW_ONLY, listOf(ScheduleWindow((1..7).toSet(), 9 * 60, 12 * 60))),
        )
        val forecast = RuleAvailabilityPolicy.forecast(snapshot, now, schedules)
        assertEquals(ZonedDateTime.parse("2026-11-20T09:00:00+08:00[Asia/Shanghai]"), forecast?.availableAt)
        assertEquals(AvailabilityReason.SCHEDULE, forecast?.reason)
    }
}
