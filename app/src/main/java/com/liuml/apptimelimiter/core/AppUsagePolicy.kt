package com.liuml.apptimelimiter.core

/**
 * Picks the authoritative today total for a single package.
 *
 * The system UsageStats figure and the module's own foreground accounting can disagree (system
 * buckets update late, module totals include the running segment). The documented rule is "take the
 * larger of the two", mirroring [GroupUsagePolicy] for groups; an unknown (-1) side simply loses so
 * a single readable source is still usable.
 */
object AppUsagePolicy {

    /**
     * The usable total, or `null` when **no** source could report usage.
     *
     * The old [authoritativeTotalMillis] answers `0` for that case, which reads as "this app used
     * nothing today" and hands the app a full fresh allowance (fail-open). Callers that can say
     * "usage unavailable" should use this overload and keep the previous authoritative number.
     */
    fun authoritativeTotal(systemMillis: Long, moduleMillis: Long): Long? {
        val system = systemMillis.takeIf { it >= 0L }
        val module = moduleMillis.takeIf { it >= 0L }
        if (system == null && module == null) return null
        return maxOf(system ?: 0L, module ?: 0L)
    }

    /** @return 0 when both sources are unknown; prefer [authoritativeTotal] when that matters. */
    fun authoritativeTotalMillis(systemMillis: Long, moduleMillis: Long): Long {
        val system = systemMillis.takeIf { it >= 0L }
        val module = moduleMillis.takeIf { it >= 0L }
        if (system == null && module == null) return 0L
        return maxOf(system ?: 0L, module ?: 0L)
    }
}
