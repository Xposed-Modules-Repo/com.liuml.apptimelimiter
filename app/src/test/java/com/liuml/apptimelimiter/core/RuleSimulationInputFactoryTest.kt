package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class RuleSimulationInputFactoryTest {
    private val now = ZonedDateTime.of(2026, 11, 19, 10, 0, 0, 0, ZoneId.of("Asia/Shanghai"))

    private fun group(vararg packages: String, daily: Boolean = true, perLaunch: Boolean = false) = AppGroup(
        id = "g1",
        name = "Group",
        enabled = true,
        dailyEnabled = daily,
        perLaunchEnabled = perLaunch,
        packageNames = packages.toSet(),
    )

    @Test fun `personal rule reads the personal daily usage`() {
        val rule = AppRule(packageName = "demo", dailyEnabled = true, dailyLimitSeconds = 600)
        val build = RuleSimulationInputFactory.build(
            rule,
            group = null,
            usage = SimulationInputs(dailyUsedMillis = 300_000L),
            now = now,
        )

        assertEquals(300_000L, build.input.dailyUsedMillis)
        assertEquals(0L, build.input.groupDailyUsedMillis)
        assertNull(build.input.group)
        assertTrue(build.unknown.isEmpty())
        assertTrue(build.isComplete)
        assertFalse(build.mayOverestimateAvailability)
        assertEquals(300_000L, RuleSimulationPolicy.evaluate(build.input).remainingMillis)
    }

    @Test fun `group member fills the group bucket and pauses the personal one`() {
        val rule = AppRule(packageName = "demo", dailyEnabled = true, dailyLimitSeconds = 60)
        val build = RuleSimulationInputFactory.build(
            rule,
            group = group("demo"),
            usage = SimulationInputs(dailyUsedMillis = 5_000_000L, groupDailyUsedMillis = 120_000L),
            now = now,
        )

        assertEquals(0L, build.input.dailyUsedMillis)
        assertEquals(120_000L, build.input.groupDailyUsedMillis)
        assertEquals("g1", build.input.group?.id)
        assertTrue(build.unknown.isEmpty())
        assertEquals(3_480_000L, RuleSimulationPolicy.evaluate(build.input).remainingMillis)
    }

    @Test fun `unknown daily usage is flagged instead of counted as free time`() {
        val rule = AppRule(packageName = "demo", dailyEnabled = true, dailyLimitSeconds = 600)
        val build = RuleSimulationInputFactory.build(rule, group = null, usage = null, now = now)

        // The placeholder is zero so the policy can still run, but the caller is told that the
        // verdict is optimistic: the same rule with real usage may well be exhausted by now.
        assertEquals(0L, build.input.dailyUsedMillis)
        assertEquals(setOf(SimulationField.DAILY_USAGE), build.unknown)
        assertFalse(build.isComplete)
        assertTrue(build.mayOverestimateAvailability)
        assertTrue(RuleSimulationPolicy.evaluate(build.input).allowed)
    }

    @Test fun `unknown usage for a disabled capability is not reported`() {
        val rule = AppRule(packageName = "demo")
        val build = RuleSimulationInputFactory.build(rule, group = null, usage = null, now = now)

        assertTrue(build.unknown.isEmpty())
        assertEquals(0L, build.input.dailyUsedMillis)
        assertTrue(RuleSimulationPolicy.evaluate(build.input).allowed)
    }

    @Test fun `snapshot evidence becomes simulation inputs`() {
        val snapshot = RuleDecisionSnapshot(
            appDailyRemainingMillis = 600_000L,
            appDailyMeasurement = RuleUsageMeasurement.fromProvider(300_000L, 900L, 1L, 100_000L),
            groupDailyRemainingMillis = 120_000L,
            groupDailyMeasurement = RuleUsageMeasurement(240_000L, 360_000L),
            cooldownRemainingMillis = 0L,
            dailyLaunchUsed = 2,
            dailyLaunchLimit = 5,
            planRemainingMillis = 90_000L,
        )

        val inputs = SimulationInputs.fromSnapshot(snapshot)

        assertEquals(300_000L, inputs.dailyUsedMillis)
        assertEquals(240_000L, inputs.groupDailyUsedMillis)
        assertEquals(2, inputs.dailyLaunchUsed)
        assertEquals(0L, inputs.cooldownRemainingMillis)
        assertEquals(90_000L, inputs.planRemainingMillis)
        assertNull(inputs.sessionUsedMillis)
        assertNull(inputs.groupSessionUsedMillis)
    }

    @Test fun `known zero cooldown is not an unknown`() {
        val rule = AppRule(packageName = "demo", cooldownEnabled = true)
        val build = RuleSimulationInputFactory.build(
            rule,
            group = null,
            usage = SimulationInputs.fromSnapshot(RuleDecisionSnapshot(cooldownRemainingMillis = 0L)),
            now = now,
        )

        assertEquals(0L, build.input.cooldownRemainingMillis)
        assertTrue(build.unknown.isEmpty())
    }

    @Test fun `saved numbers are carried through and clamped`() {
        val rule = AppRule(packageName = "demo", cooldownEnabled = true, dailyLaunchLimitEnabled = true, dailyLaunchLimit = 5)
        val build = RuleSimulationInputFactory.build(
            rule,
            group = null,
            usage = SimulationInputs(
                dailyLaunchUsed = 4,
                cooldownRemainingMillis = 90_000L,
                planRemainingMillis = 30_000L,
            ),
            now = now,
        )

        assertEquals(4, build.input.dailyLaunchUsed)
        assertEquals(5, build.input.dailyLaunchLimit)
        assertEquals(90_000L, build.input.cooldownRemainingMillis)
        assertEquals(30_000L, build.input.planRemainingMillis)
        assertTrue(build.unknown.isEmpty())

        val clamped = RuleSimulationInputFactory.build(
            rule,
            group = null,
            usage = SimulationInputs(cooldownRemainingMillis = -1L, planRemainingMillis = -5L),
            now = now,
        )
        assertEquals(0L, clamped.input.cooldownRemainingMillis)
        assertEquals(0L, clamped.input.planRemainingMillis)
    }

    @Test fun `a disabled or foreign group is not applied`() {
        val rule = AppRule(packageName = "demo", dailyEnabled = true, dailyLimitSeconds = 600)
        val disabled = AppGroup(id = "g1", name = "Group", enabled = false, packageNames = setOf("demo"))
        val foreign = group("other")

        assertNull(RuleSimulationInputFactory.build(rule, disabled, null, now).input.group)
        assertNull(RuleSimulationInputFactory.build(rule, foreign, null, now).input.group)
    }

    @Test fun `group cooldown counts as configured`() {
        val rule = AppRule(packageName = "demo")
        val build = RuleSimulationInputFactory.build(
            rule,
            group = AppGroup(
                id = "g1",
                name = "Group",
                dailyEnabled = false,
                cooldownEnabled = true,
                packageNames = setOf("demo"),
            ),
            usage = null,
            now = now,
        )

        assertEquals(setOf(SimulationField.COOLDOWN), build.unknown)
    }

    @Test fun `group member ignores the paused personal launch cap`() {
        val rule = AppRule(packageName = "demo", dailyLaunchLimitEnabled = true, dailyLaunchLimit = 5)
        val build = RuleSimulationInputFactory.build(
            rule,
            group = group("demo", daily = false),
            usage = SimulationInputs(dailyLaunchUsed = 5),
            now = now,
        )

        assertEquals(false, build.input.dailyLaunchLimitEnabled)
        assertEquals(0, build.input.dailyLaunchUsed)
        assertTrue(build.unknown.isEmpty())
    }
}
