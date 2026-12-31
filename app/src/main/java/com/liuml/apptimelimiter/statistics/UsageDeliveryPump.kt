package com.liuml.apptimelimiter.statistics

/** Drain bounded independent routes. An unavailable date or incident remains queued. */
internal class UsageDeliveryPump {
    private data class Delay(val due: Long, val failures: Int)
    private val sparseDelays = mutableMapOf<String, Delay>()
    private val ordinaryDelays = mutableMapOf<String, Delay>()

    fun drain(
        now: Long,
        sparseItems: List<String>,
        outbox: UsageReportOutbox,
        today: String,
        attemptSparse: (String) -> Boolean,
        attemptOrdinary: (String) -> Boolean,
    ) {
        sparseDelays.keys.retainAll(sparseItems.toSet())
        sparseItems.asSequence().filter { ready(sparseDelays, it, now) }.take(MAX_PER_ROUTE).forEach { item ->
            record(sparseDelays, item, now, attemptSparse(item))
        }
        ordinaryDelays.keys.retainAll(outbox.pendingDays())
        val excluded = ordinaryDelays.filterValues { it.due > now }.keys.toMutableSet()
        repeat(MAX_PER_ROUTE) {
            val day = outbox.nextDay(today, excluded) ?: return
            val accepted = attemptOrdinary(day)
            record(ordinaryDelays, day, now, accepted)
            if (!accepted) excluded.add(day)
        }
    }

    fun nextDelay(now: Long, sparseItems: Collection<String>, days: Collection<String>): Long? {
        return (sparseItems.mapNotNull { key -> delay(sparseDelays[key], now) } +
            days.mapNotNull { key -> delay(ordinaryDelays[key], now) }).minOrNull()
    }

    private fun ready(delays: Map<String, Delay>, key: String, now: Long) = (delays[key]?.due ?: 0L) <= now

    private fun record(delays: MutableMap<String, Delay>, key: String, now: Long, accepted: Boolean) {
        if (accepted) {
            delays.remove(key)
            return
        }
        val failures = ((delays[key]?.failures ?: 0) + 1).coerceAtMost(RETRY_DELAYS.size + 1)
        delays[key] = Delay(now + RETRY_DELAYS.getOrElse(failures - 1) { PASSIVE_RETRY_DELAY }, failures)
    }

    private fun delay(value: Delay?, now: Long): Long? = when {
        value == null -> DRAIN_YIELD
        value.failures <= RETRY_DELAYS.size -> (value.due - now).coerceAtLeast(DRAIN_YIELD)
        else -> null
    }

    private companion object {
        const val MAX_PER_ROUTE = 8
        const val DRAIN_YIELD = 100L
        const val PASSIVE_RETRY_DELAY = 60_000L
        val RETRY_DELAYS = longArrayOf(1_000L, 5_000L, 15_000L)
    }
}
