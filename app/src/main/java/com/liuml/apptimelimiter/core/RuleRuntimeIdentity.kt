package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.AppGroup
import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.ScheduleCodec

/**
 * Stable identity of the "control semantics" of a rule or group.
 *
 * Saving a rule bumps [AppRule.version] on every write, so anything keyed by the version resets
 * runtime state (per-launch cycle, granted extension, shared group session) whenever a display-only
 * field changes. This fingerprint only covers fields that change how usage is limited, so callers
 * can keep runtime state across theme/label/reminder edits and still reset it when quotas or
 * schedules change.
 *
 * The hash is FNV-1a over a sorted list of `name=value` lines. It must stay stable across JVM
 * versions, so [String.hashCode] is deliberately not used; the unit tests pin a few known outputs.
 */
object RuleRuntimeIdentity {
    private const val FNV_OFFSET_BASIS = -3750763034362895579L // 0xcbf29ce484222325
    private const val FNV_PRIME = 0x100000001b3L

    /**
     * Marker for "the caller never carried a runtime revision".
     *
     * Two different values mean "unset" in this codebase: this marker (a reader that never saw a
     * value) and `0L` (the historical write side — `ipc/RuleProvider.kt` wrote 0 for a rule without
     * a group, `HookRule.groupRuntimeRevision` defaulted to 0, and the read side defaulted to 0).
     * [effectiveRuntimeRevision] folds both into the rule version. Treating `0L` as a real
     * fingerprint is what sent old data into a dead branch (A-11), so it stays "unset" here.
     */
    const val UNKNOWN_REVISION = Long.MIN_VALUE

    /**
     * The one place that answers "which revision counts". 未携带 = [UNKNOWN_REVISION] 或 `0L`;
     * anything else passes through unchanged, including negative hashes.
     */
    fun effectiveRuntimeRevision(value: Long, version: Long): Long =
        if (value == UNKNOWN_REVISION || value == 0L) version else value

    /** Control-semantic fingerprint of a personal rule. Display fields are intentionally absent. */
    fun personalRevision(rule: AppRule): Long = fingerprint(
        buildList {
            add("allowOrdinaryExtension" to rule.allowOrdinaryExtension.toString())
            add("cooldownEnabled" to rule.cooldownEnabled.toString())
            add("cooldownSeconds" to rule.cooldownSeconds.toString())
            add("dailyEnabled" to rule.dailyEnabled.toString())
            add("dailyLaunchLimit" to rule.dailyLaunchLimit.toString())
            add("dailyLaunchLimitEnabled" to rule.dailyLaunchLimitEnabled.toString())
            add("dailyLimitSeconds" to rule.dailyLimitSeconds.toString())
            // Semantics only: the calendar progress of a daily reduction (checkpointDay/elapsedDays),
            // the plan id and the reminder switch are not control semantics. Using the storage
            // encoding here reset cooldowns and granted extensions every midnight (A-08).
            add("dailyReduction" to DailyReductionPolicy.encodeSemantics(rule.dailyReductionPlan))
            add("enabled" to rule.enabled.toString())
            add("perLaunchEnabled" to rule.perLaunchEnabled.toString())
            add("perLaunchLimitSeconds" to rule.perLaunchLimitSeconds.toString())
            add("preOpenGateEnabled" to rule.preOpenGateEnabled.toString())
            add("preOpenSkipAllowed" to rule.preOpenSkipAllowed.toString())
            add("preOpenWaitEnabled" to rule.preOpenWaitEnabled.toString())
            add("preOpenWaitEscalationEnabled" to rule.preOpenWaitEscalationEnabled.toString())
            add("preOpenWaitMaxSeconds" to rule.preOpenWaitMaxSeconds.toString())
            add("preOpenWaitSeconds" to rule.preOpenWaitSeconds.toString())
            add("preOpenWaitStepSeconds" to rule.preOpenWaitStepSeconds.toString())
            add("scheduleEnabled" to rule.scheduleEnabled.toString())
            add("scheduleMode" to rule.scheduleMode.name)
            add("scheduleWindows" to ScheduleCodec.encode(rule.scheduleWindows))
            add("sessionPlanningEnabled" to rule.sessionPlanningEnabled.toString())
        },
    )

    /** Control-semantic fingerprint of a group, including the member set. */
    fun groupRevision(group: AppGroup): Long = fingerprint(
        buildList {
            add("cooldownEnabled" to group.cooldownEnabled.toString())
            add("cooldownSeconds" to group.cooldownSeconds.toString())
            add("dailyEnabled" to group.dailyEnabled.toString())
            add("dailyLimitSeconds" to group.dailyLimitSeconds.toString())
            add("enabled" to group.enabled.toString())
            add("perLaunchEnabled" to group.perLaunchEnabled.toString())
            add("perLaunchLimitSeconds" to group.perLaunchLimitSeconds.toString())
            add("preOpenGateEnabled" to group.preOpenGateEnabled.toString())
            add("preOpenSkipAllowed" to group.preOpenSkipAllowed.toString())
            add("preOpenWaitEnabled" to group.preOpenWaitEnabled.toString())
            add("preOpenWaitEscalationEnabled" to group.preOpenWaitEscalationEnabled.toString())
            add("preOpenWaitMaxSeconds" to group.preOpenWaitMaxSeconds.toString())
            add("preOpenWaitSeconds" to group.preOpenWaitSeconds.toString())
            add("preOpenWaitStepSeconds" to group.preOpenWaitStepSeconds.toString())
            add("scheduleEnabled" to group.scheduleEnabled.toString())
            add("scheduleMode" to group.scheduleMode.name)
            add("scheduleWindows" to ScheduleCodec.encode(group.scheduleWindows))
            add("sessionPlanningEnabled" to group.sessionPlanningEnabled.toString())
            addAll(memberEntries(group))
        },
    )

    /**
     * Identity of the member set alone. A shared per-launch session must survive renames and quota
     * edits, so [SharedGroupSessionPolicy] restarts on this revision, not on the whole group one.
     */
    fun groupMembershipRevision(group: AppGroup): Long = fingerprint(
        buildList { addAll(memberEntries(group)) },
    )

    private fun memberEntries(group: AppGroup): List<Pair<String, String>> =
        group.packageNames.sorted().mapIndexed { index, packageName ->
            "member$index" to packageName
        }

    /** FNV-1a over [entries] sorted by name, so callers never depend on map/set iteration order. */
    fun fingerprint(entries: List<Pair<String, String>>): Long {
        var hash = FNV_OFFSET_BASIS
        entries.sortedBy { it.first }.forEach { (name, value) ->
            hash = mix(hash, name)
            hash = mix(hash, "=")
            hash = mix(hash, value)
            hash = mix(hash, "\n")
        }
        return hash
    }

    private fun mix(hash: Long, text: String): Long {
        var current = hash
        for (byte in text.toByteArray(Charsets.UTF_8)) {
            current = current xor (byte.toLong() and 0xffL)
            current *= FNV_PRIME
        }
        return current
    }
}
