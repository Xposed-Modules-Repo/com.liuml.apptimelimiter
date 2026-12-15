package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.ScheduleMode
import com.liuml.apptimelimiter.data.ScheduleWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Guards the field list behind [RuleRuntimeIdentity.personalRevision].
 *
 * Dropping a control field from the fingerprint is invisible: the Hook simply stops resetting the
 * runtime state for that field. Every field therefore needs a mutation that must change the
 * fingerprint, and a new `AppRule` field fails [everyControlFieldIsCovered] until it is added here
 * **and** to the fingerprint.
 */
class RuleRuntimeIdentityCoverageTest {
    private val base = AppRule(packageName = "app.a")

    private val plan = DailyReductionPlan(
        id = "plan",
        startSeconds = 3_600L,
        targetSeconds = 1_800L,
        stepSeconds = 300L,
        intervalDays = 1,
        startDay = 20_000L,
        fallbackSeconds = 3_600L,
        checkpointDay = 20_000L,
        elapsedDays = 0L,
    )

    private val mutations: Map<String, (AppRule) -> AppRule> = mapOf(
        "enabled" to { rule -> rule.copy(enabled = !rule.enabled) },
        "sessionPlanningEnabled" to { rule -> rule.copy(sessionPlanningEnabled = !rule.sessionPlanningEnabled) },
        "preOpenWaitEnabled" to { rule -> rule.copy(preOpenWaitEnabled = !rule.preOpenWaitEnabled) },
        "preOpenWaitSeconds" to { rule -> rule.copy(preOpenWaitSeconds = rule.preOpenWaitSeconds + 1) },
        "preOpenWaitEscalationEnabled" to { rule ->
            rule.copy(preOpenWaitEscalationEnabled = !rule.preOpenWaitEscalationEnabled)
        },
        "preOpenWaitStepSeconds" to { rule -> rule.copy(preOpenWaitStepSeconds = rule.preOpenWaitStepSeconds + 1) },
        "preOpenWaitMaxSeconds" to { rule -> rule.copy(preOpenWaitMaxSeconds = rule.preOpenWaitMaxSeconds + 1) },
        "preOpenSkipAllowed" to { rule -> rule.copy(preOpenSkipAllowed = !rule.preOpenSkipAllowed) },
        "dailyEnabled" to { rule -> rule.copy(dailyEnabled = !rule.dailyEnabled) },
        "dailyLimitSeconds" to { rule -> rule.copy(dailyLimitSeconds = rule.dailyLimitSeconds + 1) },
        "perLaunchEnabled" to { rule -> rule.copy(perLaunchEnabled = !rule.perLaunchEnabled) },
        "perLaunchLimitSeconds" to { rule -> rule.copy(perLaunchLimitSeconds = rule.perLaunchLimitSeconds + 1) },
        "scheduleEnabled" to { rule -> rule.copy(scheduleEnabled = !rule.scheduleEnabled) },
        "scheduleMode" to { rule ->
            rule.copy(
                scheduleMode = if (rule.scheduleMode == ScheduleMode.ALLOW_ONLY) ScheduleMode.BLOCK_DURING
                else ScheduleMode.ALLOW_ONLY,
            )
        },
        "scheduleWindows" to { rule ->
            rule.copy(scheduleWindows = rule.scheduleWindows + ScheduleWindow(setOf(1, 2), 480, 600))
        },
        "cooldownEnabled" to { rule -> rule.copy(cooldownEnabled = !rule.cooldownEnabled) },
        "cooldownSeconds" to { rule -> rule.copy(cooldownSeconds = rule.cooldownSeconds + 1) },
        "dailyReductionPlan" to { rule -> rule.copy(dailyReductionPlan = plan) },
        "allowOrdinaryExtension" to { rule -> rule.copy(allowOrdinaryExtension = !rule.allowOrdinaryExtension) },
        "dailyLaunchLimitEnabled" to { rule ->
            rule.copy(dailyLaunchLimitEnabled = !rule.dailyLaunchLimitEnabled)
        },
        "dailyLaunchLimit" to { rule -> rule.copy(dailyLaunchLimit = rule.dailyLaunchLimit + 1) },
    )

    private val identityFields = setOf("packageName", "version", "runtimeRevision")

    @Test
    fun everyControlFieldIsCovered() {
        val declared = AppRule::class.java.declaredFields
            .filterNot { it.isSynthetic || java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .map { it.name }
            .toSet()
        assertEquals(
            "Add the new field to RuleRuntimeIdentity.personalRevision and to this table",
            mutations.keys,
            declared - identityFields,
        )
    }

    @Test
    fun everyControlFieldChangesTheFingerprint() {
        val baseRevision = RuleRuntimeIdentity.personalRevision(base)
        mutations.forEach { (field, mutate) ->
            assertNotEquals(
                "$field must be part of the runtime fingerprint",
                baseRevision,
                RuleRuntimeIdentity.personalRevision(mutate(base)),
            )
        }
    }

    @Test
    fun identityFieldsDoNotChangeTheFingerprint() {
        val baseRevision = RuleRuntimeIdentity.personalRevision(base)
        assertEquals(baseRevision, RuleRuntimeIdentity.personalRevision(base.copy(version = base.version + 1)))
        assertEquals(
            baseRevision,
            RuleRuntimeIdentity.personalRevision(base.copy(runtimeRevision = base.runtimeRevision + 1)),
        )
    }

    @Test
    fun reductionSettlementNeverMovesTheFingerprint() {
        val withPlan = base.copy(dailyReductionPlan = plan)
        val settled = withPlan.copy(
            dailyReductionPlan = plan.copy(
                id = "renamed-plan",
                checkpointDay = plan.checkpointDay + 5L,
                elapsedDays = plan.elapsedDays + 5L,
                notifyChanges = !plan.notifyChanges,
            ),
        )
        // A08: the day the plan was settled on, how many steps it already took and the reminder
        // switch are outcomes of using the rule, not of writing it. Counting them reset the
        // runtime state (and the spent allowance) once per settlement.
        assertEquals(
            RuleRuntimeIdentity.personalRevision(withPlan),
            RuleRuntimeIdentity.personalRevision(settled),
        )
        assertNotEquals(
            RuleRuntimeIdentity.personalRevision(withPlan),
            RuleRuntimeIdentity.personalRevision(
                withPlan.copy(dailyReductionPlan = plan.copy(stepSeconds = plan.stepSeconds + 60L)),
            ),
        )
        assertNotEquals(
            RuleRuntimeIdentity.personalRevision(withPlan),
            RuleRuntimeIdentity.personalRevision(
                withPlan.copy(dailyReductionPlan = plan.copy(pauses = setOf(ReductionPause.MANUAL))),
            ),
        )
    }
}
