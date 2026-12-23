package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.ScheduleMode
import com.liuml.apptimelimiter.data.ScheduleWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class RuleSimulationPolicyTest {
    private val now = ZonedDateTime.of(2026, 9, 5, 12, 0, 0, 0, ZoneId.of("Asia/Shanghai"))

    @Test fun `remaining quota is shown without changing the rule`() {
        val rule = AppRule(packageName = "demo", dailyEnabled = true, dailyLimitSeconds = 600)
        val result = RuleSimulationPolicy.evaluate(RuleSimulationInput(rule, dailyUsedMillis = 120_000, now = now))
        assertTrue(result.allowed)
        assertEquals(480_000L, result.remainingMillis)
    }

    @Test fun `schedule and cooldown take precedence over quota`() {
        val rule = AppRule(
            packageName = "demo",
            scheduleEnabled = true,
            scheduleMode = ScheduleMode.BLOCK_DURING,
            scheduleWindows = listOf(ScheduleWindow(setOf(6), 11 * 60, 13 * 60)),
            dailyEnabled = true,
            dailyLimitSeconds = 1,
        )
        val scheduled = RuleSimulationPolicy.evaluate(RuleSimulationInput(rule, now = now))
        assertFalse(scheduled.allowed)
        assertEquals(RuleSimulationReason.SCHEDULE, scheduled.reason)
        val cooldown = RuleSimulationPolicy.evaluate(RuleSimulationInput(rule, cooldownRemainingMillis = 3_000, now = now.withHour(15)))
        assertFalse(cooldown.allowed)
        assertEquals(RuleSimulationReason.COOLDOWN, cooldown.reason)
    }

    @Test fun `saved personal and group previews update at both boundaries without changing measured use`() {
        val window = listOf(ScheduleWindow(setOf(6), 12 * 60, 13 * 60))
        val personal = AppRule(
            packageName = "demo",
            dailyEnabled = true,
            dailyLimitSeconds = 600,
            scheduleEnabled = true,
            scheduleMode = ScheduleMode.BLOCK_DURING,
            scheduleWindows = window,
        )
        val group = AppGroup(
            id = "g",
            name = "Group",
            enabled = true,
            dailyEnabled = true,
            dailyLimitSeconds = 600,
            packageNames = setOf("demo"),
            scheduleEnabled = true,
            scheduleMode = ScheduleMode.BLOCK_DURING,
            scheduleWindows = window,
        )
        val before = now.minusNanos(1)
        val samples = listOf(
            RuleSimulationInput(personal, dailyUsedMillis = 120_000, now = before),
            RuleSimulationInput(
                AppRule(packageName = "demo"),
                group,
                groupDailyUsedMillis = 120_000,
                now = before,
            ),
        )

        for (sample in samples) {
            val allowed = RuleSimulationPolicy.evaluate(sample)
            assertEquals(RuleSimulationReason.ALLOWED, allowed.reason)
            assertEquals(480_000L, allowed.remainingMillis)
            assertEquals(now, allowed.nextScheduleTransition)

            val blocked = RuleSimulationPolicy.evaluate(sample.copy(now = now))
            assertEquals(RuleSimulationReason.SCHEDULE, blocked.reason)
            assertEquals(now.plusHours(1), blocked.nextScheduleTransition)

            val restored = RuleSimulationPolicy.evaluate(sample.copy(now = now.plusHours(1)))
            assertEquals(RuleSimulationReason.ALLOWED, restored.reason)
            assertEquals(allowed.remainingMillis, restored.remainingMillis)
        }
    }

    @Test fun `daily launch quota is reflected in the settings preview`() {
        val rule = AppRule(packageName = "demo")
        val result = RuleSimulationPolicy.evaluate(
            RuleSimulationInput(
                rule = rule,
                dailyLaunchLimitEnabled = true,
                dailyLaunchUsed = 5,
                dailyLaunchLimit = 5,
                now = now,
            ),
        )
        assertFalse(result.allowed)
        assertEquals(RuleSimulationReason.DAILY_LAUNCH_QUOTA, result.reason)
    }

    @Test fun `group member ignores its personal quota in the preview`() {
        val rule = AppRule(packageName = "demo", dailyEnabled = true, dailyLimitSeconds = 600)
        val group = AppGroup(
            id = "g",
            name = "Group",
            dailyEnabled = true,
            dailyLimitSeconds = 1_200,
            packageNames = setOf("demo"),
        )
        val result = RuleSimulationPolicy.evaluate(
            RuleSimulationInput(
                rule = rule,
                group = group,
                dailyUsedMillis = 600_000,
                groupDailyUsedMillis = 60_000,
                now = now,
            ),
        )

        assertTrue(result.allowed)
        assertEquals(1_140_000L, result.remainingMillis)
    }
}
