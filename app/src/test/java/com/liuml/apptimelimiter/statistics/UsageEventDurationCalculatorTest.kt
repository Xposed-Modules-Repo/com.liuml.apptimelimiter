package com.liuml.apptimelimiter.statistics

import org.junit.Assert.assertEquals
import org.junit.Test

class UsageEventDurationCalculatorTest {
    private fun lifecycle(at: Long, cls: String?, resume: Boolean, pkg: String = "a", stop: Boolean = false) =
        UsageTransition(pkg, at, resume, cls, stop)

    private fun classSnapshot(vararg events: UsageTimelineEvent, start: Long = 0, end: Long = 50) =
        UsageEventDurationCalculator.calculateSnapshot(listOf("a", "b"), start, end, events.toList())

    @Test
    fun `distinct resumed classes in one package continue past the first pause without changing count`() {
        val result = classSnapshot(lifecycle(5, "A", true), lifecycle(10, "B", true),
            lifecycle(20, "A", false), lifecycle(40, "B", false))
        assertEquals(CalculatedUsageSummary(35L, 1, 5L), result.summaries["a"])
        assertEquals(35L, result.totalDurationMillis)
    }

    @Test
    fun `repeat resume and stop after pause do not double count`() {
        val result = classSnapshot(lifecycle(5, "A", true), lifecycle(10, "A", true),
            lifecycle(20, "A", false), lifecycle(40, "A", false, stop = true))
        assertEquals(CalculatedUsageSummary(15L, 1, 5L), result.summaries["a"])
    }

    @Test
    fun `matching stop can close a missing pause without altering launch or last used`() {
        val result = classSnapshot(lifecycle(5, "A", true), lifecycle(10, "other", false, stop = true),
            lifecycle(25, "A", false, stop = true))
        assertEquals(CalculatedUsageSummary(20L, 1, 5L), result.summaries["a"])
    }

    @Test
    fun `right-truncated query keeps a second class open after the first paused`() {
        val prefix = arrayOf(lifecycle(5, "A", true), lifecycle(10, "B", true), lifecycle(20, "A", false))
        val realtime = classSnapshot(*prefix, end = 30)
        val historicalViewAtSameEnd = classSnapshot(*prefix, lifecycle(40, "B", false), end = 30)
        assertEquals(CalculatedUsageSummary(25L, 1, 5L), realtime.summaries["a"])
        assertEquals(realtime, historicalViewAtSameEnd)
        assertEquals(25L, realtime.totalDurationMillis)
    }

    @Test
    fun `right-truncated class closes on screen off even if no pause arrives`() {
        val result = classSnapshot(lifecycle(5, "A", true), lifecycle(10, "B", true),
            lifecycle(20, "A", false), ScreenInteractiveTransition(25, false))
        assertEquals(CalculatedUsageSummary(20L, 1, 5L), result.summaries["a"])
    }

    @Test
    fun `package-only fallback keeps screen and control suppression semantics`() {
        val result = UsageEventDurationCalculator.calculateSnapshot(
            listOf("a", "b"), 0, 60,
            listOf(lifecycle(5, null, true), lifecycle(10, null, true, "b"),
                ScreenInteractiveTransition(21, false), lifecycle(24, null, true),
                ScreenInteractiveTransition(32, true), lifecycle(35, null, true, "b"),
                lifecycle(40, null, false), lifecycle(50, null, false, "b")),
            exclusions = mapOf("a" to listOf(ControlUsageInterval(8, 14)),
                "b" to listOf(ControlUsageInterval(35, 37))),
        )
        assertEquals(CalculatedUsageSummary(10L, 1, 5L), result.summaries["a"])
        assertEquals(CalculatedUsageSummary(24L, 2, 35L), result.summaries["b"])
        assertEquals(27L, result.totalDurationMillis)
    }

    @Test
    fun `missing class falls back to package events for that package only`() {
        val result = classSnapshot(lifecycle(5, "A", true), lifecycle(8, null, false),
            lifecycle(10, "B", true), lifecycle(20, "C", true), lifecycle(30, "B", false),
            lifecycle(40, "C", false), lifecycle(0, "D", true, "b"), lifecycle(6, "E", true, "b"),
            lifecycle(9, "D", false, "b"), lifecycle(15, "E", false, "b"))
        assertEquals(CalculatedUsageSummary(23L, 2, 10L), result.summaries["a"])
        assertEquals(CalculatedUsageSummary(15L, 1, 0L), result.summaries["b"])
        assertEquals(30L, result.totalDurationMillis)
    }

    @Test
    fun `older package-only events retain original durations and launch metadata`() {
        val result = classSnapshot(lifecycle(5, null, true), lifecycle(10, null, true),
            lifecycle(20, null, false), lifecycle(40, null, false))
        assertEquals(CalculatedUsageSummary(15L, 1, 5L), result.summaries["a"])
    }

    @Test
    fun `screen off closes every active class and late awake alone does not restart it`() {
        val result = classSnapshot(lifecycle(5, "A", true), lifecycle(10, "B", true),
            ScreenInteractiveTransition(20, false), lifecycle(25, "C", true),
            ScreenInteractiveTransition(30, true), lifecycle(35, "A", false), lifecycle(40, "D", true),
            lifecycle(45, "D", false))
        assertEquals(CalculatedUsageSummary(20L, 2, 40L), result.summaries["a"])
    }

    @Test
    fun `same package overlap carries past midnight without recasting legacy launch metadata`() {
        val result = classSnapshot(lifecycle(5, "A", true), lifecycle(10, "B", true),
            lifecycle(20, "A", false), lifecycle(40, "B", false), start = 25)
        assertEquals(CalculatedUsageSummary(15L, 0, 0L), result.summaries["a"])
    }

    @Test
    fun `different packages each keep their duration while the total is their union`() {
        val result = classSnapshot(lifecycle(5, "A", true), lifecycle(15, "A", true, "b"),
            lifecycle(25, "A", false), lifecycle(35, "A", false, "b"))
        assertEquals(CalculatedUsageSummary(20L, 1, 5L), result.summaries["a"])
        assertEquals(CalculatedUsageSummary(20L, 1, 15L), result.summaries["b"])
        assertEquals(30L, result.totalDurationMillis)
    }

    @Test
    fun `usage crossing midnight only counts time after midnight`() {
        val result = UsageEventDurationCalculator.calculateSummaries(
            packageNames = listOf("video.app"),
            startMillis = 1_000L,
            endMillis = 5_000L,
            transitions = listOf(
                UsageTransition("video.app", 500L, true),
                UsageTransition("video.app", 2_500L, false),
            ),
        )

        assertEquals(1_500L, result["video.app"]?.durationMillis)
        assertEquals(1, result["video.app"]?.launchCount)
    }

    @Test
    fun `foreground session still active is counted through query time`() {
        val result = UsageEventDurationCalculator.calculate(
            packageNames = listOf("video.app"),
            startMillis = 1_000L,
            endMillis = 5_000L,
            transitions = listOf(UsageTransition("video.app", 2_000L, true)),
        )

        assertEquals(3_000L, result["video.app"])
    }

    @Test
    fun `duplicate foreground events do not double count`() {
        val result = UsageEventDurationCalculator.calculateSummaries(
            packageNames = listOf("video.app"),
            startMillis = 1_000L,
            endMillis = 5_000L,
            transitions = listOf(
                UsageTransition("video.app", 1_500L, true),
                UsageTransition("video.app", 2_000L, true),
                UsageTransition("video.app", 3_000L, false),
            ),
        )

        assertEquals(1_500L, result["video.app"]?.durationMillis)
        assertEquals(1, result["video.app"]?.launchCount)
    }

    @Test
    fun `untracked packages are ignored`() {
        val result = UsageEventDurationCalculator.calculate(
            packageNames = listOf("video.app"),
            startMillis = 1_000L,
            endMillis = 5_000L,
            transitions = listOf(
                UsageTransition("other.app", 1_500L, true),
                UsageTransition("other.app", 3_000L, false),
            ),
        )

        assertEquals(0L, result["video.app"])
    }

    @Test
    fun `screen off clears foreground until a new resume event arrives`() {
        val result = UsageEventDurationCalculator.calculate(
            packageNames = listOf("video.app"),
            startMillis = 1_000L,
            endMillis = 7_000L,
            transitions = listOf(
                UsageTransition("video.app", 1_500L, true),
                ScreenInteractiveTransition(3_000L, false),
                ScreenInteractiveTransition(5_000L, true),
                UsageTransition("video.app", 6_000L, false),
            ),
        )

        assertEquals(1_500L, result["video.app"])
    }

    @Test
    fun `screen off clears stale foreground packages instead of reviving all on wake`() {
        val result = UsageEventDurationCalculator.calculate(
            packageNames = listOf("first.app", "second.app"),
            startMillis = 0L,
            endMillis = 100_000L,
            transitions = listOf(
                UsageTransition("first.app", 10_000L, true),
                // Simulate a vendor ROM omitting first.app's pause event.
                UsageTransition("second.app", 20_000L, true),
                ScreenInteractiveTransition(30_000L, false),
                ScreenInteractiveTransition(50_000L, true),
                UsageTransition("second.app", 55_000L, true),
                UsageTransition("second.app", 80_000L, false),
            ),
        )

        assertEquals(20_000L, result["first.app"])
        assertEquals(35_000L, result["second.app"])
    }

    @Test
    fun `total duration uses the union of overlapping app intervals`() {
        val result = UsageEventDurationCalculator.calculateSnapshot(
            packageNames = listOf("first.app", "second.app"),
            startMillis = 0L,
            endMillis = 10_000L,
            transitions = listOf(
                UsageTransition("first.app", 1_000L, true),
                UsageTransition("second.app", 2_000L, true),
                UsageTransition("second.app", 4_000L, false),
                UsageTransition("first.app", 5_000L, false),
            ),
        )

        assertEquals(4_000L, result.summaries["first.app"]?.durationMillis)
        assertEquals(2_000L, result.summaries["second.app"]?.durationMillis)
        assertEquals(4_000L, result.totalDurationMillis)
    }

    @Test
    fun `separate foreground sessions count as separate launches`() {
        val result = UsageEventDurationCalculator.calculateSummaries(
            packageNames = listOf("video.app"),
            startMillis = 1_000L,
            endMillis = 8_000L,
            transitions = listOf(
                UsageTransition("video.app", 1_500L, true),
                UsageTransition("video.app", 3_000L, false),
                UsageTransition("video.app", 5_000L, true),
                UsageTransition("video.app", 7_000L, false),
            ),
        )

        assertEquals(3_500L, result["video.app"]?.durationMillis)
        assertEquals(2, result["video.app"]?.launchCount)
        assertEquals(5_000L, result["video.app"]?.lastUsedAtMillis)
    }
}
