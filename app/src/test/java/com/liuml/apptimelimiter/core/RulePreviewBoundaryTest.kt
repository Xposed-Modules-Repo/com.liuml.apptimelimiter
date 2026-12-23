package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.ScheduleMode
import com.liuml.apptimelimiter.data.ScheduleWindow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class RulePreviewBoundaryTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val start = ZonedDateTime.of(2026, 9, 5, 12, 0, 0, 0, zone)
    private val saved = AppRule(packageName = "demo", enabled = true, dailyEnabled = true, dailyLimitSeconds = 600)
    private val draft = saved.copy(
        dailyLimitSeconds = 420,
        scheduleEnabled = true,
        scheduleMode = ScheduleMode.BLOCK_DURING,
        scheduleWindows = listOf(ScheduleWindow(setOf(6), 12 * 60, 13 * 60)),
    )
    private val usage = SimulationInputs(dailyUsedMillis = 60_000L)

    private fun preview(rule: AppRule, now: ZonedDateTime): RuleSimulationResult =
        RuleSimulationPolicy.evaluate(RuleSimulationInputFactory.build(rule, null, usage, now).input)

    @Test fun unchangedDraftUpdatesAtStartAndEndWhileSavedRuleKeepsItsOwnResult() = runBlocking {
        var wall = start.minusSeconds(15).toInstant().toEpochMilli()
        val waits = mutableListOf<Long>()
        fun date() = ZonedDateTime.ofInstant(Instant.ofEpochMilli(wall), zone)
        suspend fun awaitBoundary(current: RuleSimulationResult) {
            awaitRulePreviewBoundary(requireNotNull(current.nextScheduleTransition).toInstant().toEpochMilli(), { wall }) {
                waits += it
                wall += it
            }
        }
        val before = preview(draft, date())
        assertEquals(RuleSimulationReason.ALLOWED, before.reason)
        assertEquals(360_000L, before.remainingMillis)
        awaitBoundary(before)
        val blocked = preview(draft, date())
        assertEquals(RuleSimulationReason.SCHEDULE, blocked.reason)
        assertEquals(540_000L, preview(saved, date()).remainingMillis)
        awaitBoundary(blocked)
        assertEquals(before.remainingMillis, preview(draft, date()).remainingMillis)
        assertEquals(listOf(15_000L, 3_600_000L), waits)
    }

    @Test fun lateRefreshUsesWallTimeWithoutWaitingForAnAlreadyPassedBoundary() = runBlocking {
        val previous = preview(draft, start.minusSeconds(5))
        val resumed = start.plusMinutes(8)
        awaitRulePreviewBoundary(requireNotNull(previous.nextScheduleTransition).toInstant().toEpochMilli(),
            { resumed.toInstant().toEpochMilli() }) { error("An overdue boundary cannot schedule a new delay") }
        assertEquals(RuleSimulationReason.SCHEDULE, preview(draft, resumed).reason)
    }

    @Test fun whenClockMovesBackItStillWaitsForTheSameBoundary() = runBlocking {
        var wall = 1_000L
        val waits = mutableListOf<Long>()
        awaitRulePreviewBoundary(2_000L, { wall }) { remaining ->
            waits += remaining
            wall += if (waits.size == 1) 500L else remaining
        }
        assertEquals(listOf(1_000L, 500L), waits)
        assertEquals(2_000L, wall)
    }

    @Test fun sameFormAtSameInstantUsesTheNewZoneAfterAClockRefresh() {
        val activeHere = start.plusMinutes(15)
        val utc = activeHere.withZoneSameInstant(ZoneId.of("UTC"))
        val first = preview(draft, activeHere)
        val after = preview(draft, utc)
        assertEquals(RuleSimulationReason.SCHEDULE, first.reason)
        assertEquals(RuleSimulationReason.ALLOWED, after.reason)
        assertNotEquals(first.nextScheduleTransition?.toInstant(), after.nextScheduleTransition?.toInstant())
    }
}
