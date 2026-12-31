package com.liuml.apptimelimiter.statistics

/**
 * Inputs to the displayed app summary. Module values are accumulated statistics, never
 * the currently enforced quota. A null system value means there was no usable event read.
 */
data class StatisticsAppSources(
    val moduleRecordedMillis: Long,
    val moduleRecordedLaunches: Int,
    val systemEventMillis: Long?,
    val systemEventLaunches: Int?,
)

/** Wall-clock range used by the successful Android event query after lookback reconstruction. */
data class StatisticsSystemQueryWindow(val startMillis: Long, val endMillis: Long)

enum class StatisticsTotalSource {
    SYSTEM_EVENT_UNION,
    LONGEST_APP_LOWER_BOUND,
    SUMMED_ESTIMATE,
}

data class StatisticsTotalDisplay(
    val displayedMillis: Long,
    val source: StatisticsTotalSource,
    val systemEventUnionMillis: Long?,
    val systemQueryWindow: StatisticsSystemQueryWindow?,
)

object UsageSummaryMergePolicy {
    /**
     * Keeps the existing per-app display merge, including independent duration and launch
     * winners. The source values are presentation metadata, never used by enforcement.
     */
    fun forDisplay(
        module: AppUsageSummary,
        system: CalculatedUsageSummary?,
        includeSystemDuration: Boolean = true,
    ): AppUsageSummary {
        val systemDuration = system?.durationMillis?.takeIf { includeSystemDuration }
        return module.copy(
            durationMillis = maxOf(module.durationMillis, systemDuration ?: 0L),
            launchCount = authoritativeLaunchCount(module.launchCount, system?.launchCount),
            lastUsedAtMillis = maxOf(module.lastUsedAtMillis, system?.lastUsedAtMillis ?: 0L),
            displaySources = StatisticsAppSources(
                moduleRecordedMillis = module.durationMillis,
                moduleRecordedLaunches = module.launchCount,
                systemEventMillis = systemDuration,
                systemEventLaunches = system?.launchCount,
            ),
        )
    }

    /**
     * Describes the existing total without treating unavailable event data as measured zero.
     * A granted permission does not guarantee a successful event query. Keep the existing
     * total calculation in that case, and identify the longest app as the observed lower bound.
     */
    fun describeTotal(
        appDurationsMillis: Collection<Long>,
        systemSnapshot: CalculatedUsageSnapshot,
        usageAccessGranted: Boolean,
        maximumDayDurationMillis: Long,
    ): StatisticsTotalDisplay {
        val unionUsedByExistingMerge = systemSnapshot.totalDurationMillis.takeIf { usageAccessGranted }
        val observedUnion = unionUsedByExistingMerge?.takeIf { systemSnapshot.summaries.isNotEmpty() }
        val longestApp = appDurationsMillis.maxOrNull()?.coerceAtLeast(0L) ?: 0L
        val source = when {
            unionUsedByExistingMerge == null -> StatisticsTotalSource.SUMMED_ESTIMATE
            observedUnion == null || longestApp > observedUnion -> StatisticsTotalSource.LONGEST_APP_LOWER_BOUND
            else -> StatisticsTotalSource.SYSTEM_EVENT_UNION
        }
        return StatisticsTotalDisplay(
            displayedMillis = authoritativeTotalDuration(
                appDurationsMillis, unionUsedByExistingMerge, maximumDayDurationMillis,
            ),
            source = source,
            systemEventUnionMillis = observedUnion,
            systemQueryWindow = systemSnapshot.queryWindow?.takeIf { observedUnion != null },
        )
    }

    fun authoritativeLaunchCount(
        moduleLaunchCount: Int,
        systemLaunchCount: Int?,
    ): Int = maxOf(
        moduleLaunchCount.coerceAtLeast(0),
        systemLaunchCount?.coerceAtLeast(0) ?: 0,
    )

    /**
     * Per-app foreground intervals can overlap in split-screen or when a ROM omits a pause event.
     * Prefer the system-event interval union for the dashboard total. Without usage access, use
     * the module sum as a fallback but never exceed the elapsed part of the current day.
     */
    fun authoritativeTotalDuration(
        appDurationsMillis: Collection<Long>,
        systemUnionDurationMillis: Long?,
        maximumDayDurationMillis: Long,
    ): Long {
        val maximum = maximumDayDurationMillis.coerceAtLeast(0L)
        val normalized = appDurationsMillis.map { it.coerceAtLeast(0L) }
        val rawTotal = if (systemUnionDurationMillis != null) {
            maxOf(
                systemUnionDurationMillis.coerceAtLeast(0L),
                normalized.maxOrNull() ?: 0L,
            )
        } else {
            normalized.fold(0L) { total, duration ->
                if (duration > Long.MAX_VALUE - total) Long.MAX_VALUE else total + duration
            }
        }
        return rawTotal.coerceAtMost(maximum)
    }
}
