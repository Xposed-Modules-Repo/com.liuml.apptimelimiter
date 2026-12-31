package com.liuml.apptimelimiter.statistics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageSummaryMergePolicyTest {
    @Test
    fun `zero system launches do not erase a hook launch`() {
        assertEquals(
            1,
            UsageSummaryMergePolicy.authoritativeLaunchCount(
                moduleLaunchCount = 1,
                systemLaunchCount = 0,
            ),
        )
    }

    @Test
    fun `larger system launch count remains authoritative`() {
        assertEquals(
            3,
            UsageSummaryMergePolicy.authoritativeLaunchCount(
                moduleLaunchCount = 1,
                systemLaunchCount = 3,
            ),
        )
    }

    @Test
    fun `system interval union prevents overlapping apps from inflating total`() {
        assertEquals(
            6_000L,
            UsageSummaryMergePolicy.authoritativeTotalDuration(
                appDurationsMillis = listOf(4_000L, 4_000L, 3_000L),
                systemUnionDurationMillis = 6_000L,
                maximumDayDurationMillis = 10_000L,
            ),
        )
    }

    @Test
    fun `fallback total never exceeds elapsed part of current day`() {
        assertEquals(
            8_000L,
            UsageSummaryMergePolicy.authoritativeTotalDuration(
                appDurationsMillis = listOf(7_000L, 6_000L),
                systemUnionDurationMillis = null,
                maximumDayDurationMillis = 8_000L,
            ),
        )
    }

    @Test
    fun `system total remains at least the longest authoritative app duration`() {
        assertEquals(
            7_000L,
            UsageSummaryMergePolicy.authoritativeTotalDuration(
                appDurationsMillis = listOf(7_000L, 2_000L),
                systemUnionDurationMillis = 5_000L,
                maximumDayDurationMillis = 10_000L,
            ),
        )
    }

    @Test
    fun `duration and use sessions keep independent source inputs`() {
        val result = UsageSummaryMergePolicy.forDisplay(
            module = AppUsageSummary("sample.app", 4_000L, 5, 3, 20L, extensionCount = 2),
            system = CalculatedUsageSummary(8_000L, 2, 30L),
        )

        assertEquals(8_000L, result.durationMillis)
        assertEquals(5, result.launchCount)
        assertEquals(30L, result.lastUsedAtMillis)
        assertEquals(3, result.limitHitCount)
        assertEquals(2, result.extensionCount)
        assertEquals(StatisticsAppSources(4_000L, 5, 8_000L, 2), result.displaySources)
    }

    @Test
    fun `unavailable app query is distinct from successful read without recorded events`() {
        val module = AppUsageSummary("sample.app", 4_000L, 5, 3, 20L)

        val unavailable = UsageSummaryMergePolicy.forDisplay(module, system = null)
        val emptyRead = UsageSummaryMergePolicy.forDisplay(module, CalculatedUsageSummary(0L, 0, 0L))
        assertEquals(unavailable.durationMillis, emptyRead.durationMillis)
        assertEquals(unavailable.launchCount, emptyRead.launchCount)
        assertEquals(StatisticsAppSources(4_000L, 5, null, null), unavailable.displaySources)
        assertEquals(StatisticsAppSources(4_000L, 5, 0L, 0), emptyRead.displaySources)
    }

    @Test
    fun `total with overlapping apps displays event union without summing apps`() {
        val window = StatisticsSystemQueryWindow(5_000L, 15_000L)
        val system = CalculatedUsageSnapshot(
            summaries = mapOf(
                "sample.app" to CalculatedUsageSummary(4_000L, 1, 0L),
                "other.app" to CalculatedUsageSummary(4_000L, 1, 0L),
            ),
            totalDurationMillis = 6_000L,
            queryWindow = window,
        )

        val result = UsageSummaryMergePolicy.describeTotal(listOf(4_000L, 4_000L), system, true, 10_000L)
        assertEquals(StatisticsTotalDisplay(6_000L, StatisticsTotalSource.SYSTEM_EVENT_UNION, 6_000L, window), result)
    }

    @Test
    fun `failed event read retains original lower bound without reporting a measured zero`() {
        val result = UsageSummaryMergePolicy.describeTotal(
            listOf(6_000L, 5_000L), CalculatedUsageSnapshot(), true, 10_000L,
        )

        assertEquals(6_000L, result.displayedMillis)
        assertEquals(StatisticsTotalSource.LONGEST_APP_LOWER_BOUND, result.source)
        assertNull(result.systemEventUnionMillis)
        assertNull(result.systemQueryWindow)
    }

    @Test
    fun `successful read with fewer events than a module record exposes both estimates`() {
        val window = StatisticsSystemQueryWindow(5_000L, 15_000L)
        val system = CalculatedUsageSnapshot(
            summaries = mapOf("sample.app" to CalculatedUsageSummary(0L, 0, 0L)),
            queryWindow = window,
        )

        val result = UsageSummaryMergePolicy.describeTotal(listOf(6_000L), system, true, 10_000L)
        assertEquals(StatisticsTotalDisplay(6_000L, StatisticsTotalSource.LONGEST_APP_LOWER_BOUND, 0L, window), result)
    }

    @Test
    fun `permission denied sum is an estimate and keeps the elapsed day cap`() {
        val result = UsageSummaryMergePolicy.describeTotal(
            listOf(8_000L, 7_000L), CalculatedUsageSnapshot(), false, 10_000L,
        )

        assertEquals(StatisticsTotalDisplay(10_000L, StatisticsTotalSource.SUMMED_ESTIMATE, null, null), result)
    }
}
