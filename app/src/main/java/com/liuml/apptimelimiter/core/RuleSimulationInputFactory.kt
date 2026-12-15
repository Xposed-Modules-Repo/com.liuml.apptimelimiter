package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppRule
import java.time.ZonedDateTime
import java.util.Collections

/**
 * The usage a simulation may know. Null means "not observed": it is never silently stored as zero,
 * because a zero silently turns into "the whole allowance is still free".
 */
data class SimulationInputs(
    val dailyUsedMillis: Long? = null,
    val groupDailyUsedMillis: Long? = null,
    val dailyLaunchUsed: Int? = null,
    val cooldownRemainingMillis: Long? = null,
    val sessionUsedMillis: Long? = null,
    val groupSessionUsedMillis: Long? = null,
    /** Remaining plan time when the snapshot was taken; null means no plan was running. */
    val planRemainingMillis: Long? = null,
) {
    companion object {
        /**
         * Reads the evidence a [RuleDecisionSnapshot] already carries. Values the snapshot does not
         * describe (per-launch usage, plan time) stay unknown instead of becoming zero.
         */
        fun fromSnapshot(snapshot: RuleDecisionSnapshot): SimulationInputs = SimulationInputs(
            dailyUsedMillis = snapshot.appDailyMeasurement?.usedMillis,
            groupDailyUsedMillis = snapshot.groupDailyMeasurement?.usedMillis,
            dailyLaunchUsed = snapshot.dailyLaunchUsed,
            // A zero cooldown is real knowledge, not a missing measurement.
            cooldownRemainingMillis = snapshot.cooldownRemainingMillis,
            planRemainingMillis = snapshot.planRemainingMillis,
        )
    }
}

/** A cap the preview had to simulate without real usage data. */
enum class SimulationField(val labelKey: String) {
    DAILY_USAGE("simulation_unknown_daily_usage"),
    GROUP_DAILY_USAGE("simulation_unknown_group_daily_usage"),
    SESSION_USAGE("simulation_unknown_session_usage"),
    GROUP_SESSION_USAGE("simulation_unknown_group_session_usage"),
    DAILY_LAUNCH_USAGE("simulation_unknown_daily_launch_usage"),
    COOLDOWN("simulation_unknown_cooldown"),
}

/**
 * Result of the factory. [unknown] is never empty when a real cap had to be simulated with a
 * placeholder: the UI must say so instead of presenting the verdict as measured fact.
 */
data class SimulationInputBuild(
    val input: RuleSimulationInput,
    val unknown: Set<SimulationField>,
) {
    /** True only when every enabled cap was simulated with observed usage. */
    val isComplete: Boolean get() = unknown.isEmpty()

    /** A simulation with unknown usage can only be optimistic: it may allow what the gate blocks. */
    val mayOverestimateAvailability: Boolean get() = unknown.isNotEmpty()
}

/**
 * Maps the saved configuration plus the saved usage into a [RuleSimulationInput] so call sites stop
 * hand-writing the defaults. [RuleSimulationPolicy] keeps its own grouped handling; this factory only
 * decides which numbers are known, which are paused and which had to be left unknown.
 */
object RuleSimulationInputFactory {
    fun build(
        rule: AppRule,
        group: AppGroup?,
        usage: SimulationInputs?,
        now: ZonedDateTime,
    ): SimulationInputBuild {
        // Same membership rule the runtime uses: a disabled group or a foreign package is no group.
        val effectiveGroup = group?.takeIf { it.enabled && rule.packageName in it.packageNames }
        val grouped = effectiveGroup != null
        val unknown = LinkedHashSet<SimulationField>()

        fun used(value: Long?, enabled: Boolean, field: SimulationField): Long = when {
            !enabled -> 0L
            value != null -> value.coerceAtLeast(0L)
            else -> {
                unknown += field
                0L
            }
        }

        val dailyUsedMillis = used(
            usage?.dailyUsedMillis,
            enabled = rule.dailyEnabled && !grouped,
            field = SimulationField.DAILY_USAGE,
        )
        val groupDailyUsedMillis = used(
            usage?.groupDailyUsedMillis,
            enabled = effectiveGroup?.dailyEnabled == true,
            field = SimulationField.GROUP_DAILY_USAGE,
        )
        val sessionUsedMillis = used(
            usage?.sessionUsedMillis,
            enabled = rule.perLaunchEnabled && !grouped,
            field = SimulationField.SESSION_USAGE,
        )
        val groupSessionUsedMillis = used(
            usage?.groupSessionUsedMillis,
            enabled = effectiveGroup?.perLaunchEnabled == true,
            field = SimulationField.GROUP_SESSION_USAGE,
        )
        // The personal daily launch cap is paused for a group member (see RuleDecisionSnapshot).
        val launchLimitEnabled = rule.dailyLaunchLimitEnabled && !grouped
        val dailyLaunchUsed = when {
            !launchLimitEnabled -> 0
            else -> {
                val known = usage?.dailyLaunchUsed
                if (known != null) {
                    known.coerceAtLeast(0)
                } else {
                    unknown += SimulationField.DAILY_LAUNCH_USAGE
                    0
                }
            }
        }
        val cooldownEnabled = rule.cooldownEnabled || effectiveGroup?.cooldownEnabled == true
        val cooldownRemainingMillis = when {
            !cooldownEnabled -> 0L
            else -> {
                val known = usage?.cooldownRemainingMillis
                if (known != null) {
                    known.coerceAtLeast(0L)
                } else {
                    unknown += SimulationField.COOLDOWN
                    0L
                }
            }
        }

        return SimulationInputBuild(
            input = RuleSimulationInput(
                rule = rule,
                group = effectiveGroup,
                dailyUsedMillis = dailyUsedMillis,
                sessionUsedMillis = sessionUsedMillis,
                groupDailyUsedMillis = groupDailyUsedMillis,
                groupSessionUsedMillis = groupSessionUsedMillis,
                dailyLaunchLimitEnabled = launchLimitEnabled,
                dailyLaunchUsed = dailyLaunchUsed,
                dailyLaunchLimit = rule.dailyLaunchLimit,
                cooldownRemainingMillis = cooldownRemainingMillis,
                // A missing plan is a real state (no plan running), never an unknown measurement.
                planRemainingMillis = usage?.planRemainingMillis?.coerceAtLeast(0L),
                now = now,
            ),
            unknown = Collections.unmodifiableSet(unknown.toSet()),
        )
    }
}
