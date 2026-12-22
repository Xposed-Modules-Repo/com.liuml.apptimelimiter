package com.liuml.apptimelimiter.data

import com.liuml.apptimelimiter.core.CooldownPolicy
import com.liuml.apptimelimiter.core.DailyReductionPlan
import com.liuml.apptimelimiter.core.DailyReductionPolicy
import com.liuml.apptimelimiter.core.RuleActivationPolicy
import java.time.LocalDate

/** Canonical personal configuration used by both the writer and the post-save read. */
internal object RuleConfiguration {
    fun normalize(
        rule: AppRule, storedReduction: DailyReductionPlan?, grouped: Boolean, today: LocalDate,
    ): AppRule {
        val windows = ScheduleCodec.decode(ScheduleCodec.encode(rule.scheduleWindows))
        val scheduleEnabled = rule.scheduleEnabled && windows.isNotEmpty()
        return rule.copy(
            version = 0L, runtimeRevision = 0L,
            enabled = rule.enabled && RuleActivationPolicy.shouldEnablePersonalRule(
                rule.dailyEnabled, rule.perLaunchEnabled, scheduleEnabled, rule.sessionPlanningEnabled,
                rule.preOpenWaitEnabled, rule.dailyLaunchLimitEnabled,
            ),
            scheduleWindows = windows, scheduleEnabled = scheduleEnabled,
            cooldownEnabled = rule.cooldownEnabled && CooldownPolicy.canEnable(rule.dailyEnabled, rule.perLaunchEnabled),
            dailyLimitSeconds = rule.dailyLimitSeconds.coerceIn(RuleRepository.MIN_LIMIT_SECONDS, RuleRepository.MAX_LIMIT_SECONDS),
            perLaunchLimitSeconds = rule.perLaunchLimitSeconds.coerceIn(RuleRepository.MIN_LIMIT_SECONDS, RuleRepository.MAX_LIMIT_SECONDS),
            cooldownSeconds = rule.cooldownSeconds.coerceIn(RuleRepository.MIN_COOLDOWN_SECONDS, RuleRepository.MAX_COOLDOWN_SECONDS),
            preOpenWaitSeconds = rule.preOpenWaitSeconds.coerceIn(0L, 300L),
            preOpenWaitStepSeconds = rule.preOpenWaitStepSeconds.coerceIn(0L, 300L),
            preOpenWaitMaxSeconds = rule.preOpenWaitMaxSeconds.coerceIn(0L, 300L),
            dailyLaunchLimit = rule.dailyLaunchLimit.coerceIn(1, 50),
            dailyReductionPlan = rule.dailyReductionPlan?.let { plan ->
                DailyReductionPolicy.forSave(plan, storedReduction, rule.dailyEnabled, grouped, today)
            },
        )
    }

    // The read already reflects persistence normalization. Do not normalize it against the draft,
    // which could hide a missed user field or inactive persisted rule.
    fun matches(normalized: AppRule, read: AppRule): Boolean =
        normalized.copy(version = 0L, runtimeRevision = 0L) == read.copy(version = 0L, runtimeRevision = 0L)
}
