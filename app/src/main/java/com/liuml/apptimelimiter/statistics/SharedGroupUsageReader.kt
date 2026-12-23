package com.liuml.apptimelimiter.statistics

import android.content.Context
import com.liuml.apptimelimiter.core.GroupUsagePolicy
import com.liuml.apptimelimiter.core.SharedGroupUsage
import java.time.LocalDate
import java.time.ZoneId

/** Fresh authority read. The result is unusable across a local-day or zone change during the read. */
internal object SharedGroupUsageReader {
    fun read(context: Context, packages: Set<String>, day: LocalDate, statisticsEnabled: Boolean): SharedGroupUsage {
        val zone = ZoneId.systemDefault()
        val system = runCatching {
            DeviceUsageStatsRepository(context).usageSnapshot(packages, day, reuseCached = false)
                .summaries.mapValues { it.value.durationMillis }
        }.getOrDefault(emptyMap())
        val module = if (statisticsEnabled) runCatching {
            UsageStatsRepository(context).recordedDurationsForDay(packages, day)
        }.getOrDefault(emptyMap()) else emptyMap()
        return if (LocalDate.now() == day && ZoneId.systemDefault() == zone) GroupUsagePolicy.coverage(packages, system, module)
        else GroupUsagePolicy.coverage(packages, emptyMap(), emptyMap())
    }
}
