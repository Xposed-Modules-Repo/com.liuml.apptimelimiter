package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppRule

/** Keeps the definition of an actively managed package identical across all protection engines. */
object RuleActivationPolicy {
    fun shouldEnablePersonalRule(
        dailyEnabled: Boolean,
        perLaunchEnabled: Boolean,
        scheduleEnabled: Boolean,
        sessionPlanningEnabled: Boolean,
        preOpenWaitEnabled: Boolean,
        // No default: a forgotten argument here silently marks "daily launch limit only" rules as
        // inactive, which disables enforcement instead of reporting the mistake.
        dailyLaunchLimitEnabled: Boolean,
    ): Boolean = dailyEnabled || perLaunchEnabled || scheduleEnabled ||
        sessionPlanningEnabled || preOpenWaitEnabled || dailyLaunchLimitEnabled

    fun hasEffectiveRule(
        rule: AppRule,
        assignedGroup: AppGroup?,
    ): Boolean = assignedGroup?.let { group ->
        group.enabled &&
            rule.packageName in group.packageNames &&
            (group.dailyEnabled || group.perLaunchEnabled || group.scheduleEnabled || group.preOpenGateEnabled)
    } ?: rule.enabled
}
