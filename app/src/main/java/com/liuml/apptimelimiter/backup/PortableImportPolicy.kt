package com.liuml.apptimelimiter.backup

import com.liuml.apptimelimiter.core.DailyReductionPolicy
import com.liuml.apptimelimiter.core.ExtensionQuotaPolicy
import com.liuml.apptimelimiter.core.ImportCandidate
import com.liuml.apptimelimiter.core.ImportDisposition
import com.liuml.apptimelimiter.core.ImportDispositionPolicy
import com.liuml.apptimelimiter.core.RuleActivationPolicy
import com.liuml.apptimelimiter.data.AppRule
import com.liuml.apptimelimiter.data.AppGroup
import java.time.LocalDate

/** The configuration read back after import, including implicit rules for group-only members. */
internal object PortableImportPolicy {

    /**
     * What a portable import will actually write.
     *
     * `null` installed set means "filtering is off" and every rule is treated as installed — the
     * whole-configuration writers replace every supplied rule. The interactive import passes the real launchable set, so a rule for a
     * package that is not installed keeps its body but never joins [appliedPackages] (that set is
     * exactly what becomes `KEY_PACKAGES` and what gets the provider grant).
     */
    data class Plan(
        val rules: List<AppRule>,
        val groups: List<AppGroup>,
        val appliedPackages: Set<String>,
        val keptUninstalled: Set<String>,
        val skipped: Set<String>,
    )

    fun plan(
        backup: PortableBackupV1,
        selfPackageName: String,
        installedPackages: Set<String>?,
    ): Plan {
        val normalized = PortableBackupPolicy.normalize(backup)
        val membershipCounts = mutableMapOf<String, Int>()
        normalized.groups.forEach { group ->
            group.packageNames.forEach { pkg -> membershipCounts[pkg] = (membershipCounts[pkg] ?: 0) + 1 }
        }
        val explicit = normalized.rules.associateBy(AppRule::packageName)
        val candidates = (normalized.rules.map(AppRule::packageName) + membershipCounts.keys)
            .distinct()
            .map { pkg ->
                ImportCandidate(
                    packageName = pkg,
                    installed = installedPackages == null || pkg in installedPackages,
                    hasValidLimits = explicit[pkg]?.let {
                        PortableBackupPolicy.ruleProblem(it, selfPackageName)
                    } == null,
                    duplicatedGroupMembership = (membershipCounts[pkg] ?: 0) > 1,
                )
            }
        val applied = candidates
            .filter { ImportDispositionPolicy.dispositionFor(it) == ImportDisposition.APPLY }
            .mapTo(mutableSetOf(), ImportCandidate::packageName)
        val kept = candidates
            .filter { ImportDispositionPolicy.dispositionFor(it) == ImportDisposition.KEEP_UNINSTALLED }
            .mapTo(mutableSetOf(), ImportCandidate::packageName)
        val skipped = candidates
            .filter { ImportDispositionPolicy.dispositionFor(it) == ImportDisposition.SKIP_INVALID }
            .mapTo(mutableSetOf(), ImportCandidate::packageName)
        // A group only keeps members that actually apply; a member that is not installed must not
        // reach the scope through the group either.
        // Only surviving members are handed to the policy: a group that loses every member to the
        // filter must not masquerade as "empty" (which the policy keeps on purpose for a real
        // user-created container), so those groups are simply absent from the map.
        val groupMembers = normalized.groups.mapNotNull { group ->
            val kept = group.packageNames.filterTo(mutableSetOf()) { it in applied }
            if (kept.isEmpty()) null else group.id to kept
        }.toMap()
        val keptGroupIds = ImportDispositionPolicy.groupsToKeep(groupMembers, applied) +
            normalized.groups.filter { it.packageNames.isEmpty() }.map { it.id }
        val groups = normalized.groups
            .filter { it.id in keptGroupIds }
            .map { it.copy(packageNames = groupMembers[it.id] ?: emptySet()) }
        val rules = buildList {
            normalized.rules.forEach { rule ->
                if (rule.packageName in applied || rule.packageName in kept) add(rule)
            }
            (applied - explicit.keys).sorted().forEach { pkg -> add(AppRule(packageName = pkg)) }
        }
        return Plan(
            rules = rules,
            groups = groups,
            appliedPackages = applied,
            keptUninstalled = kept,
            skipped = skipped,
        )
    }

    /** [appliedConfiguration] after the per-candidate filter; the read-back fingerprint compares against this. */
    fun appliedConfiguration(
        backup: PortableBackupV1,
        selfPackageName: String,
        installedPackages: Set<String>?,
        today: LocalDate = LocalDate.now(),
    ): PortableBackupV1 {
        val filtered = plan(backup, selfPackageName, installedPackages)
        return appliedConfiguration(backup.copy(rules = filtered.rules, groups = filtered.groups), today)
    }

    fun appliedConfiguration(backup: PortableBackupV1, today: LocalDate = LocalDate.now()): PortableBackupV1 {
        val normalized = PortableBackupPolicy.normalize(backup)
        val members = normalized.groups.flatMap { it.packageNames }.toSet()
        val explicit = normalized.rules.map { it.packageName }.toSet()
        return normalized.copy(
            rules = (normalized.rules + (members - explicit).map { AppRule(it) }).map { rule ->
                val schedule = rule.scheduleEnabled && rule.scheduleWindows.isNotEmpty()
                rule.copy(
                    enabled = rule.enabled && RuleActivationPolicy.shouldEnablePersonalRule(
                        rule.dailyEnabled, rule.perLaunchEnabled, schedule, rule.sessionPlanningEnabled,
                        rule.preOpenWaitEnabled, rule.dailyLaunchLimitEnabled),
                    scheduleEnabled = schedule,
                    dailyReductionPlan = rule.dailyReductionPlan?.let {
                        DailyReductionPolicy.forRule(it, rule.dailyEnabled, rule.packageName in members, today)
                    },
                )
            },
            groups = normalized.groups.map { group ->
                val schedule = group.scheduleEnabled && group.scheduleWindows.isNotEmpty()
                group.copy(name = group.name.trim(), scheduleEnabled = schedule,
                    enabled = group.enabled && group.packageNames.isNotEmpty() &&
                        (group.dailyEnabled || group.perLaunchEnabled || schedule || group.preOpenGateEnabled))
            },
            // The authority derives the free count from the active daily limit; old backup
            // values are accepted for compatibility but never become device configuration.
            settings = normalized.settings.copy(extensionFreeDailyLimit = ExtensionQuotaPolicy.normalizeFreeDailyLimit(
                normalized.settings.extensionFreeDailyLimit, normalized.settings.extensionDailyLimit,
            )),
        )
    }

    /** Calendar progress can advance on read; it must not prevent recovery of a pending write. */
    fun recoveryFingerprint(backup: PortableBackupV1): String = PortableBackupDiffPolicy.fingerprint(backup.copy(
        rules = backup.rules.map { rule -> rule.copy(dailyReductionPlan = rule.dailyReductionPlan?.copy(
            checkpointDay = 0L, elapsedDays = 0L)) },
    ))
}
