package com.liuml.apptimelimiter.core

import java.util.Collections

/**
 * [usedMillis] plus the members whose usage no source could report.
 *
 * A missing member used to be folded in as `0`, which silently *understates* the shared total and
 * therefore hands the group more allowance than it configured (fail-open). The number is still
 * reported so callers keep working, but [complete] tells them whether they may trust it as the
 * whole group's usage.
 */
data class GroupUsageTotal(
    val usedMillis: Long,
    val missingPackages: Set<String>,
) {
    val complete: Boolean get() = missingPackages.isEmpty()
}

object GroupUsagePolicy {
    /**
     * Used total plus coverage. Prefer this over [authoritativeTotalMillis] when the caller can
     * surface "we could not read every member" instead of pretending the missing ones used nothing.
     */
    fun total(
        packageNames: Collection<String>,
        systemDurations: Map<String, Long>,
        moduleDurations: Map<String, Long>,
    ): GroupUsageTotal {
        val missing = LinkedHashSet<String>()
        val total = packageNames.fold(0L) { total, packageName ->
            val system = systemDurations[packageName]?.takeIf { it >= 0L }
            val module = moduleDurations[packageName]?.takeIf { it >= 0L }
            if (system == null && module == null) {
                missing += packageName
                total
            } else {
                saturatedAdd(total, maxOf(system ?: 0L, module ?: 0L))
            }
        }
        return GroupUsageTotal(total, Collections.unmodifiableSet(missing))
    }

    /** The number alone, for callers that cannot report coverage yet (see [total]). */
    fun authoritativeTotalMillis(
        packageNames: Collection<String>,
        systemDurations: Map<String, Long>,
        moduleDurations: Map<String, Long>,
    ): Long = packageNames.fold(0L) { total, packageName ->
        val used = maxOf(
            systemDurations[packageName]?.coerceAtLeast(0L) ?: 0L,
            moduleDurations[packageName]?.coerceAtLeast(0L) ?: 0L,
        )
        saturatedAdd(total, used)
    }

    private fun saturatedAdd(current: Long, increment: Long): Long =
        if (increment > Long.MAX_VALUE - current) Long.MAX_VALUE else current + increment
}
