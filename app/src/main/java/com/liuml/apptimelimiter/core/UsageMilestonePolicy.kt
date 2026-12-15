package com.liuml.apptimelimiter.core

/**
 * Keeps milestone arithmetic independent from UI and process lifetime. A day has at most
 * forty-eight half-hour milestones, so corrupt or unusually large usage values stay bounded.
 */
object UsageMilestonePolicy {
    const val INTERVAL_MILLIS = 30L * 60L * 1000L
    const val MAX_MILESTONE_INDEX = 48
    const val MIN_DISPLAY_WINDOW_MILLIS = 5_000L

    data class Sample(
        val scope: String,
        val source: String,
        val activeMillis: Long,
        val usedMillis: Long,
    )

    data class Observation(val index: Int?, val change: String?)

    /** Offers only a crossing explainable by the same foreground segment's elapsed time. */
    class Tracker {
        private var previous: Sample? = null
        private var consumedThrough = 0

        fun observe(sample: Sample): Observation {
            val prior = previous
            previous = sample
            val reached = reachedIndex(sample.usedMillis)
            if (prior == null || prior.scope != sample.scope) {
                consumedThrough = reached
                return Observation(null, "baseline")
            }
            val activeDelta = sample.activeMillis - prior.activeMillis
            val usageDelta = sample.usedMillis - prior.usedMillis
            val corrected = prior.source != sample.source || activeDelta < 0L ||
                usageDelta < 0L || usageDelta > activeDelta + 100L
            val crossed = reached > consumedThrough && reached > reachedIndex(prior.usedMillis)
            consumedThrough = maxOf(consumedThrough, reached)
            return when {
                corrected -> Observation(null, "correction")
                crossed && usageDelta > 0L && activeDelta > 0L &&
                    reached == reachedIndex(prior.usedMillis) + 1 -> Observation(reached, "crossed")
                else -> Observation(null, null)
            }
        }

        fun clear() {
            previous = null
            consumedThrough = 0
        }
    }

    fun reachedIndex(usedMillis: Long): Int =
        (usedMillis.coerceAtLeast(0L) / INTERVAL_MILLIS)
            .coerceAtMost(MAX_MILESTONE_INDEX.toLong())
            .toInt()

    fun nextDelayMillis(usedMillis: Long): Long? {
        val reached = reachedIndex(usedMillis)
        if (reached >= MAX_MILESTONE_INDEX) return null
        val nextBoundary = (reached + 1L) * INTERVAL_MILLIS
        return (nextBoundary - usedMillis.coerceAtLeast(0L)).coerceAtLeast(1L)
    }

    fun isValidMilestoneIndex(index: Int): Boolean = index in 1..MAX_MILESTONE_INDEX

    fun eventId(packageName: String, dayToken: String, index: Int): String =
        "usage_milestone:$dayToken:${packageName.take(120)}:$index"
}
