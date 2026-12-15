package com.liuml.apptimelimiter.statistics

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class ControlUsageExclusionTest {
    private val app = "video.app"

    private fun snapshot(
        transitions: List<UsageTimelineEvent>,
        intervals: List<ControlUsageInterval>,
        start: Long = 0L,
        end: Long = 10_000L,
    ) = UsageEventDurationCalculator.calculateSnapshot(listOf(app), start, end, transitions, mapOf(app to intervals))

    @Test fun excludesOnlyIntersectionWithRealForeground() {
        val events = listOf(UsageTransition(app, 1_000L, true), UsageTransition(app, 3_000L, false),
            UsageTransition(app, 7_000L, true), UsageTransition(app, 9_000L, false))
        val result = snapshot(events, listOf(ControlUsageInterval(2_000L, 8_000L)))
        assertEquals(2_000L, result.summaries.getValue(app).durationMillis)
        assertEquals(2_000L, result.totalDurationMillis)
        assertEquals(2, result.summaries.getValue(app).launchCount)
        assertEquals(7_000L, result.summaries.getValue(app).lastUsedAtMillis)
    }

    @Test fun backgroundOnlyExclusionDoesNotSubtractOtherUsage() {
        val result = snapshot(listOf(UsageTransition(app, 1_000L, true), UsageTransition(app, 3_000L, false)),
            listOf(ControlUsageInterval(4_000L, 9_000L)))
        assertEquals(2_000L, result.totalDurationMillis)
    }

    @Test fun fullSuppressionPreservesLaunchesAndLastUse() {
        val events = listOf(UsageTransition(app, 1_000L, true), UsageTransition(app, 2_000L, false),
            UsageTransition(app, 5_000L, true), UsageTransition(app, 6_000L, true))
        val baseline = UsageEventDurationCalculator.calculateSnapshot(listOf(app), 0L, 10_000L, events)
        val result = snapshot(events, listOf(ControlUsageInterval(-10L, 20_000L)))
        assertEquals(0L, result.totalDurationMillis)
        assertEquals(baseline.summaries.getValue(app).copy(durationMillis = 0L), result.summaries.getValue(app))
    }

    @Test fun overlappingDuplicateAdjacentAndMalformedIntervalsDoNotDoubleSubtract() {
        val result = snapshot(listOf(UsageTransition(app, 0L, true)), listOf(
            ControlUsageInterval(2_000L, 5_000L), ControlUsageInterval(4_000L, 7_000L),
            ControlUsageInterval(2_000L, 5_000L), ControlUsageInterval(7_000L, 8_000L),
            ControlUsageInterval(8_000L, 8_000L), ControlUsageInterval(9_000L, 1_000L),
        ))
        assertEquals(4_000L, result.totalDurationMillis)
        assertEquals(1, result.summaries.getValue(app).launchCount)
    }

    @Test fun midnightClipsBothForegroundAndControlWithoutAddingLaunches() {
        val result = snapshot(listOf(UsageTransition(app, 500L, true), UsageTransition(app, 4_000L, false)),
            listOf(ControlUsageInterval(800L, 2_500L)), start = 1_000L, end = 5_000L)
        assertEquals(1_500L, result.totalDurationMillis)
        assertEquals(1, result.summaries.getValue(app).launchCount)
        assertEquals(1_000L, result.summaries.getValue(app).lastUsedAtMillis)
        val fullyBlocked = snapshot(listOf(UsageTransition(app, 500L, true)),
            listOf(ControlUsageInterval(800L, 8_000L)), start = 1_000L, end = 5_000L)
        assertEquals(0L, fullyBlocked.totalDurationMillis)
        assertEquals(1, fullyBlocked.summaries.getValue(app).launchCount)
    }

    @Test fun screenOffAndHideNeverReviveStaleForeground() {
        val result = snapshot(listOf(UsageTransition(app, 1_000L, true),
            ScreenInteractiveTransition(3_000L, false), ScreenInteractiveTransition(5_000L, true),
            UsageTransition(app, 8_000L, true)), listOf(ControlUsageInterval(2_000L, 6_000L)))
        assertEquals(3_000L, result.totalDurationMillis)
        assertEquals(2, result.summaries.getValue(app).launchCount)
    }

    @Test fun hideAfterWakeDoesNotStartCountingAnOffscreenResume() {
        val result = snapshot(listOf(ScreenInteractiveTransition(1_000L, false),
            UsageTransition(app, 2_000L, true), ScreenInteractiveTransition(4_000L, true)),
            listOf(ControlUsageInterval(3_000L, 5_000L)))
        assertEquals(0L, result.totalDurationMillis)
        assertEquals(0, result.summaries.getValue(app).launchCount)
    }

    @Test fun splitScreenUnionKeepsUnblockedAppWhileOtherAppIsControlled() {
        val other = "other.app"
        val events = listOf(UsageTransition(app, 0L, true), UsageTransition(other, 2_000L, true),
            UsageTransition(other, 8_000L, false))
        val result = UsageEventDurationCalculator.calculateSnapshot(listOf(app, other), 0L, 10_000L,
            events, mapOf(app to listOf(ControlUsageInterval(1_000L, 9_000L))))
        assertEquals(2_000L, result.summaries.getValue(app).durationMillis)
        assertEquals(6_000L, result.summaries.getValue(other).durationMillis)
        assertEquals(8_000L, result.totalDurationMillis)
    }

    @Test fun splitScreenUnionExcludesOnlyWhenEveryForegroundAppIsControlled() {
        val other = "other.app"
        val result = UsageEventDurationCalculator.calculateSnapshot(listOf(app, other), 0L, 10_000L,
            listOf(UsageTransition(app, 0L, true), UsageTransition(other, 0L, true)),
            mapOf(app to listOf(ControlUsageInterval(2_000L, 7_000L)),
                other to listOf(ControlUsageInterval(4_000L, 9_000L))))
        assertEquals(5_000L, result.summaries.getValue(app).durationMillis)
        assertEquals(5_000L, result.summaries.getValue(other).durationMillis)
        assertEquals(7_000L, result.totalDurationMillis)
    }

    @Test fun untrackedAndOutOfRangeExclusionsHaveNoEffect() {
        val events = listOf(UsageTransition(app, 1_000L, true))
        val baseline = UsageEventDurationCalculator.calculateSnapshot(listOf(app), 0L, 10_000L, events)
        val result = UsageEventDurationCalculator.calculateSnapshot(listOf(app), 0L, 10_000L, events,
            mapOf("untracked.app" to listOf(ControlUsageInterval(0L, 10_000L)),
                app to listOf(ControlUsageInterval(-10_000L, 0L), ControlUsageInterval(10_000L, 20_000L))))
        assertEquals(baseline, result)
    }

    @Test fun generatedEventStreamsMatchDiscreteIntersectionOracle() {
        val random = Random(7421)
        val packages = listOf(app, "split.app", "third.app")
        repeat(200) {
            val events = (0L until 120L).mapNotNull { time ->
                when (random.nextInt(5)) {
                    0 -> ScreenInteractiveTransition(time, random.nextBoolean())
                    1, 2 -> UsageTransition(packages.random(random), time, random.nextBoolean())
                    else -> null
                }
            }
            val exclusions = packages.associateWith {
                List(10) { ControlUsageInterval(random.nextLong(-20L, 140L), random.nextLong(-20L, 140L)) }
            }
            val result = UsageEventDurationCalculator.calculateSnapshot(packages, 20L, 100L, events, exclusions)
            val baseline = UsageEventDurationCalculator.calculateSnapshot(packages, 20L, 100L, events)
            val foreground = mutableSetOf<String>()
            val eligible = mutableSetOf<String>()
            val durations = packages.associateWith { 0L }.toMutableMap()
            var total = 0L
            var interactive = true
            for (time in 0L until 100L) {
                if (time == 20L && interactive) eligible.addAll(foreground)
                events.filter { it.timestampMillis == time }.forEach { event ->
                    when (event) {
                        is UsageTransition -> if (event.foreground) {
                            if (foreground.add(event.packageName) && interactive) eligible.add(event.packageName)
                        } else {
                            foreground.remove(event.packageName)
                            eligible.remove(event.packageName)
                        }
                        is ScreenInteractiveTransition -> {
                            if (interactive && !event.interactive) {
                                foreground.clear()
                                eligible.clear()
                            }
                            interactive = event.interactive
                        }
                        else -> error("Unexpected generated event")
                    }
                }
                if (time < 20L || !interactive) continue
                val counted = eligible.filter { pkg -> exclusions.getValue(pkg).none {
                    time >= it.startWall && time < it.endWall
                } }
                counted.forEach { durations[it] = durations.getValue(it) + 1L }
                if (counted.isNotEmpty()) total++
            }
            assertEquals(durations, result.summaries.mapValues { it.value.durationMillis })
            assertEquals(total, result.totalDurationMillis)
            packages.forEach { pkg ->
                assertEquals(baseline.summaries.getValue(pkg).launchCount, result.summaries.getValue(pkg).launchCount)
                assertEquals(baseline.summaries.getValue(pkg).lastUsedAtMillis, result.summaries.getValue(pkg).lastUsedAtMillis)
            }
        }
    }
}
