package com.liuml.apptimelimiter.statistics

import java.time.LocalDate
import java.util.UUID

/** Each date in this process has one unacknowledged report; other dates can progress independently. */
internal class UsageReportOutbox {
    data class Batch(
        var durationMillis: Long = 0L,
        var launches: Int = 0,
        var limitHits: Int = 0,
        var reminders: Int = 0,
    ) {
        fun hasIncrements(): Boolean = durationMillis > 0L || launches > 0 || limitHits > 0 || reminders > 0
    }

    data class Delivery(
        val day: String,
        val sequence: Long,
        val durationMillis: Long,
        val launches: Int,
        val limitHits: Int,
        val reminders: Int,
    )

    var stream: String = UUID.randomUUID().toString()
        private set
    val queued = linkedMapOf<String, Batch>()
    private val acknowledged = linkedMapOf<String, Long>()
    val savedSequences: Map<String, Long> get() = acknowledged
    private val inFlight = linkedMapOf<String, Delivery>()
    val savedDeliveries: Map<String, Delivery> get() = inFlight

    fun restore(stream: String, sequences: Map<String, Long>, deliveries: Collection<Delivery>) {
        require(UsageReportStreamPolicy.validStream(stream) && sequences.values.all { it > 0L })
        require(deliveries.map(Delivery::day).distinct().size == deliveries.size)
        require(deliveries.all { it.sequence > 0L && it.sequence - 1L == (sequences[it.day] ?: 0L) })
        this.stream = stream
        acknowledged.putAll(sequences)
        deliveries.associateByTo(inFlight, Delivery::day)
    }

    fun hasWork(): Boolean = inFlight.isNotEmpty() || queued.values.any(Batch::hasIncrements)

    fun discardEmpty(day: String) {
        if (queued[day]?.hasIncrements() == false) queued.remove(day)
    }

    fun pendingDays(): Set<String> = inFlight.keys + queued.filterValues(Batch::hasIncrements).keys

    fun nextDay(today: String, excluded: Set<String>): String? =
        pendingDays()
            .filterNot(excluded::contains)
            .minWithOrNull(compareBy<String> { it != today }.thenBy { it })

    fun prepare(day: String, persist: () -> Boolean): Delivery? {
        val delivery = inFlight[day] ?: queued[day]?.takeIf(Batch::hasIncrements)?.let { batch ->
            val last = acknowledged[day] ?: 0L
            if (last == Long.MAX_VALUE) return null
            val selected = Delivery(day, last + 1L, batch.durationMillis, batch.launches,
                batch.limitHits, batch.reminders)
            queued.remove(day)
            inFlight[day] = selected
            selected
        } ?: return null
        // Save the complete frozen payload, sequence and stream before every attempted send.
        return delivery.takeIf { persist() }
    }

    fun acknowledge(delivery: Delivery, retentionFloor: Long? = null): Boolean {
        if (inFlight[delivery.day] != delivery) return false
        acknowledged[delivery.day] = delivery.sequence
        inFlight.remove(delivery.day)
        if (retentionFloor != null) acknowledged.keys.removeAll {
            it !in inFlight && LocalDate.parse(it).toEpochDay() < retentionFloor
        }
        return true
    }
}
