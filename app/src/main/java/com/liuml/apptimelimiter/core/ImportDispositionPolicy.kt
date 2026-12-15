package com.liuml.apptimelimiter.core

/**
 * What a portable import does with one candidate rule, and which groups survive it.
 *
 * 此表是两模式共用的唯一口径，任何一侧想特例化都必须回来改这里。
 *
 * The import used to be a pile of per-field writes inside the repository, so a forgotten key
 * (daily launch limits, for instance) only showed up when someone compared the file by hand. This
 * policy takes decided facts — installed? limits in range? member of one group only? — and returns
 * the disposition. It never reads [android.content.pm.PackageManager], a JSON file, or preferences:
 * the caller decides what "installed" or "valid" means, and `RulePersistenceCompletenessTest`
 * owns the key question.
 *
 * 与 `backup.PortableImportPolicy` 的分工：那个对象回答"备份文件如何归一化并落库"（补隐式规则、
 * 收敛递减计划、算恢复指纹）；这个对象只回答"一条候选规则该应用、保留还是拒绝"。前者是文件级
 * 变换，后者是逐条判定，两者不互相调用，也不得合并成一个类。
 */
enum class ImportDisposition {
    /** Copy the rule in and let it take part in enforcement. */
    APPLY,

    /** Keep the rule for a package that is not installed; it stays out of scope until it is. */
    KEEP_UNINSTALLED,

    /** Refuse the rule: its limits are out of range or it belongs to two groups at once. */
    SKIP_INVALID,
}

data class ImportCandidate(
    val packageName: String,
    val installed: Boolean,
    val hasValidLimits: Boolean = true,
    val duplicatedGroupMembership: Boolean = false,
)

data class ImportPreview(
    val apply: Int,
    val keepUninstalled: Int,
    val skip: Int,
) {
    val total: Int get() = apply + keepUninstalled + skip
}

object ImportDispositionPolicy {

    /**
     * Install state is checked first: a package that is not installed cannot be applied no matter
     * what its limits say, and its rule is preserved data for a later install rather than junk.
     *
     * 这个顺序是有意的，别为“非法一律 SKIP”而交换：未安装包的规则体要留给以后装上用，判 SKIP
     * 会丢用户配置；非法只在“已安装且即将进入作用域”时才必须拒绝。
     */
    fun dispositionFor(candidate: ImportCandidate): ImportDisposition = when {
        !candidate.installed -> ImportDisposition.KEEP_UNINSTALLED
        !candidate.hasValidLimits -> ImportDisposition.SKIP_INVALID
        candidate.duplicatedGroupMembership -> ImportDisposition.SKIP_INVALID
        else -> ImportDisposition.APPLY
    }

    fun preview(candidates: List<ImportCandidate>): ImportPreview {
        var apply = 0
        var keep = 0
        var skip = 0
        for (candidate in candidates) {
            when (dispositionFor(candidate)) {
                ImportDisposition.APPLY -> apply++
                ImportDisposition.KEEP_UNINSTALLED -> keep++
                ImportDisposition.SKIP_INVALID -> skip++
            }
        }
        return ImportPreview(apply = apply, keepUninstalled = keep, skip = skip)
    }

    /**
     * Groups that still mean something after the import.
     *
     * [groupMembers] maps a group id to the package names the file says belong to it; only
     * [appliedPackages] (the [ImportDisposition.APPLY] ones) can keep a group alive, because a
     * group whose every member was skipped would enforce nothing. A group that arrives empty is
     * kept anyway: dropping a user-created container is destructive, and it contributes no member.
     */
    fun groupsToKeep(groupMembers: Map<String, Set<String>>, appliedPackages: Set<String>): Set<String> =
        groupMembers
            .filterValues { members -> members.isEmpty() || members.any { it in appliedPackages } }
            .keys
            .toSet()
}
