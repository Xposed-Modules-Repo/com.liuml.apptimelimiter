package com.liuml.apptimelimiter.statistics

data class UsageTransition(
    val packageName: String,
    override val timestampMillis: Long,
    val foreground: Boolean,
    val activityClass: String? = null,
    val stopped: Boolean = false,
) : UsageTimelineEvent

data class ScreenInteractiveTransition(
    override val timestampMillis: Long,
    val interactive: Boolean,
) : UsageTimelineEvent

/** Changes only accounting; it must never synthesize an Activity pause/resume or a launch. */
private data class ControlVisibilityTransition(
    val packageName: String,
    override val timestampMillis: Long,
    val visible: Boolean,
) : UsageTimelineEvent

sealed interface UsageTimelineEvent {
    val timestampMillis: Long
}

data class CalculatedUsageSummary(
    val durationMillis: Long,
    val launchCount: Int,
    val lastUsedAtMillis: Long,
)

data class CalculatedUsageSnapshot(
    val summaries: Map<String, CalculatedUsageSummary> = emptyMap(),
    val totalDurationMillis: Long = 0L,
    val queryWindow: StatisticsSystemQueryWindow? = null,
)

/** Calculates durations strictly inside [startMillis, endMillis]. */
object UsageEventDurationCalculator {
    fun calculate(
        packageNames: Collection<String>,
        startMillis: Long,
        endMillis: Long,
        transitions: List<UsageTimelineEvent>,
        exclusions: Map<String, List<ControlUsageInterval>> = emptyMap(),
    ): Map<String, Long> = calculateSummaries(
        packageNames = packageNames,
        startMillis = startMillis,
        endMillis = endMillis,
        transitions = transitions,
        exclusions = exclusions,
    ).mapValues { it.value.durationMillis }

    fun calculateSummaries(
        packageNames: Collection<String>,
        startMillis: Long,
        endMillis: Long,
        transitions: List<UsageTimelineEvent>,
        exclusions: Map<String, List<ControlUsageInterval>> = emptyMap(),
    ): Map<String, CalculatedUsageSummary> = calculateSnapshot(
        packageNames = packageNames,
        startMillis = startMillis,
        endMillis = endMillis,
        transitions = transitions,
        exclusions = exclusions,
    ).summaries

    fun calculateSnapshot(
        packageNames: Collection<String>,
        startMillis: Long,
        endMillis: Long,
        transitions: List<UsageTimelineEvent>,
        exclusions: Map<String, List<ControlUsageInterval>> = emptyMap(),
    ): CalculatedUsageSnapshot {
        val tracked = packageNames.toSet()
        if (tracked.isEmpty() || endMillis <= startMillis) {
            return CalculatedUsageSnapshot(
                summaries = tracked.associateWith {
                    CalculatedUsageSummary(0L, 0, 0L)
                },
            )
        }
        // The public event stream identifies a class, not its instances. If a package has
        // unnamed lifecycle events, don't guess which class they started or closed.
        val packageFallback = transitions.asSequence().filterIsInstance<UsageTransition>()
            .filter { it.timestampMillis <= endMillis && it.activityClass.isNullOrBlank() }
            .mapTo(mutableSetOf(), UsageTransition::packageName)
        val activeClasses = mutableMapOf<String, MutableSet<String>>()
        val durationForeground = mutableSetOf<String>()
        val legacyForeground = tracked.associateWith { false }.toMutableMap()
        val controlDepth = mutableMapOf<String, Int>()
        // Track intervals admitted by the OS event stream separately from control suppression.
        // A hide must not revive an Activity whose resume happened while the screen was off.
        val countingEligible = mutableSetOf<String>()
        val startedAt = mutableMapOf<String, Long>()
        val durations = tracked.associateWith { 0L }.toMutableMap()
        val launchCounts = tracked.associateWith { 0 }.toMutableMap()
        val lastUsedAt = tracked.associateWith { 0L }.toMutableMap()
        var totalStartedAt: Long? = null
        var totalDuration = 0L
        var interactive = true
        var boundaryInitialized = false

        fun startCounting(packageName: String, timestampMillis: Long) {
            if (controlDepth.getOrDefault(packageName, 0) > 0) return
            if (startedAt.isEmpty()) totalStartedAt = timestampMillis
            startedAt[packageName] = timestampMillis
        }

        fun stopTotalCounting(timestampMillis: Long) {
            val started = totalStartedAt ?: return
            totalDuration += (timestampMillis - started).coerceAtLeast(0L)
            totalStartedAt = null
        }

        fun initializeBoundary() {
            if (boundaryInitialized) return
            if (interactive) {
                durationForeground.forEach { packageName ->
                    countingEligible.add(packageName)
                    startCounting(packageName, startMillis)
                }
                legacyForeground.filterValues { it }.keys.forEach { packageName ->
                    // A session carried across midnight still contributes one use session today.
                    launchCounts[packageName] = 1
                    lastUsedAt[packageName] = startMillis
                }
            }
            boundaryInitialized = true
        }

        fun stopCounting(packageName: String, timestampMillis: Long) {
            val started = startedAt.remove(packageName) ?: return
            durations[packageName] = durations.getValue(packageName) +
                (timestampMillis - started).coerceAtLeast(0L)
            if (startedAt.isEmpty()) stopTotalCounting(timestampMillis)
        }

        fun applyTransition(transition: UsageTimelineEvent, beforeBoundary: Boolean) {
            when (transition) {
                is ControlVisibilityTransition -> {
                    val packageName = transition.packageName
                    val depth = controlDepth.getOrDefault(packageName, 0)
                    val nextDepth = (depth + if (transition.visible) 1 else -1).coerceAtLeast(0)
                    controlDepth[packageName] = nextDepth
                    if (!beforeBoundary) {
                        if (depth == 0 && nextDepth > 0) {
                            stopCounting(packageName, transition.timestampMillis)
                        } else if (depth > 0 && nextDepth == 0 && interactive && packageName in countingEligible) {
                            startCounting(packageName, transition.timestampMillis)
                        }
                    }
                }

                is UsageTransition -> {
                    val packageName = transition.packageName
                    if (packageName !in tracked) return
                    // Keep launch counts and last-used on exactly the old package event path.
                    if (!transition.stopped) {
                        if (transition.foreground && legacyForeground[packageName] != true) {
                            legacyForeground[packageName] = true
                            if (!beforeBoundary && interactive) {
                                val started = transition.timestampMillis.coerceAtLeast(startMillis)
                                launchCounts[packageName] = launchCounts.getValue(packageName) + 1
                                lastUsedAt[packageName] = maxOf(lastUsedAt.getValue(packageName), started)
                            }
                        } else if (!transition.foreground) {
                            legacyForeground[packageName] = false
                        }
                    }
                    val cls = transition.activityClass
                    val isForeground = if (packageName in packageFallback || cls.isNullOrBlank()) {
                        // Older platforms retain their existing package-level behaviour.
                        if (transition.stopped) return
                        transition.foreground
                    } else {
                        val byClass = activeClasses.getOrPut(packageName, ::mutableSetOf)
                        if (transition.foreground) {
                            if (interactive) byClass.add(cls)
                        } else {
                            if (!byClass.remove(cls)) return
                        }
                        byClass.isNotEmpty()
                    }
                    if (isForeground && durationForeground.add(packageName)) {
                        if (!beforeBoundary && interactive) {
                            countingEligible.add(packageName)
                            startCounting(packageName, transition.timestampMillis.coerceAtLeast(startMillis))
                        }
                    } else if (!isForeground && durationForeground.remove(packageName)) {
                        countingEligible.remove(packageName)
                        if (!beforeBoundary) stopCounting(packageName, transition.timestampMillis)
                    }
                }

                is ScreenInteractiveTransition -> {
                    if (interactive == transition.interactive) return
                    if (!beforeBoundary) {
                        if (transition.interactive) {
                            // Do not revive packages that were foreground before screen-off.
                            // Some ROMs omit their pause event, which otherwise makes every
                            // previously opened app count the same future screen-on intervals.
                        } else {
                            durationForeground.forEach { packageName ->
                                stopCounting(packageName, transition.timestampMillis)
                            }
                        }
                    }
                    if (!transition.interactive) {
                        countingEligible.clear()
                        legacyForeground.keys.forEach { legacyForeground[it] = false }
                        durationForeground.clear()
                        activeClasses.clear()
                        startedAt.clear()
                        totalStartedAt = null
                    }
                    interactive = transition.interactive
                }
            }
        }

        val controlTransitions = exclusions.asSequence()
            .filter { (packageName, _) -> packageName in tracked }
            .flatMap { (packageName, intervals) ->
                intervals.asSequence().flatMap { interval ->
                    val start = maxOf(startMillis, interval.startWall)
                    val end = minOf(endMillis, interval.endWall)
                    if (end <= start) emptySequence() else sequenceOf(
                        ControlVisibilityTransition(packageName, start, true),
                        ControlVisibilityTransition(packageName, end, false),
                    )
                }
            }
        (transitions.asSequence() + controlTransitions)
            .sortedBy(UsageTimelineEvent::timestampMillis)
            .forEach { transition ->
                if (transition.timestampMillis < startMillis) {
                    applyTransition(transition, beforeBoundary = true)
                    return@forEach
                }
                initializeBoundary()
                if (transition.timestampMillis > endMillis) return@forEach
                applyTransition(transition, beforeBoundary = false)
            }

        initializeBoundary()
        startedAt.keys.toList().forEach { packageName ->
            val started = startedAt[packageName] ?: startMillis
            durations[packageName] = durations.getValue(packageName) +
                (endMillis - started).coerceAtLeast(0L)
        }
        stopTotalCounting(endMillis)
        val maxDuration = endMillis - startMillis
        return CalculatedUsageSnapshot(
            summaries = tracked.associateWith { packageName ->
                val duration = durations.getValue(packageName).coerceIn(0L, maxDuration)
                CalculatedUsageSummary(
                    durationMillis = duration,
                    // Legacy counting increments whenever its old duration could be positive.
                    launchCount = launchCounts.getValue(packageName),
                    lastUsedAtMillis = lastUsedAt.getValue(packageName),
                )
            },
            totalDurationMillis = totalDuration.coerceIn(0L, maxDuration),
        )
    }
}
