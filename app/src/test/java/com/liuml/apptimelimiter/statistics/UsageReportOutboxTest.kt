package com.liuml.apptimelimiter.statistics

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class UsageReportOutboxTest {
    private val firstDay = "2026-12-29"
    private val secondDay = "2026-12-30"

    @Test fun restartRetainsBothExactPayloadsSequencesAndProcessStream() {
        val process = UsageReportOutbox()
        process.queued[firstDay] = UsageReportOutbox.Batch(17_500L, 1)
        process.queued[secondDay] = UsageReportOutbox.Batch(500L)
        val first = checkNotNull(process.prepare(firstDay) { true })
        val second = checkNotNull(process.prepare(secondDay) { true })
        val cold = UsageReportOutbox()
        assertNotEquals(process.stream, cold.stream)
        cold.restore(process.stream, process.savedSequences.toMap(), process.savedDeliveries.values.toList())
        assertEquals(process.stream, cold.stream)
        assertEquals(first, cold.prepare(firstDay) { true })
        assertEquals(second, cold.prepare(secondDay) { true })
        assertEquals(1L, first.sequence)
        assertEquals(1L, second.sequence)
    }

    @Test fun failedPersistenceDoesNotSendAndNewAccrualRemainsQueuedDuringRetry() {
        val process = UsageReportOutbox()
        process.queued[firstDay] = UsageReportOutbox.Batch(17_500L)
        assertNull(process.prepare(firstDay) { false })
        val pending = checkNotNull(process.savedDeliveries[firstDay])
        process.queued[firstDay] = UsageReportOutbox.Batch(2_500L)
        assertEquals(pending, process.prepare(firstDay) { true })
        assertFalse(process.acknowledge(pending.copy(durationMillis = 1)))
        assertTrue(process.acknowledge(pending))
        val next = checkNotNull(process.prepare(firstDay) { true })
        assertEquals(2L, next.sequence)
        assertEquals(2_500L, next.durationMillis)
    }

    @Test fun freshDayDoesNotChangeOldPayloadAndPruningCannotForgetPendingDate() {
        val process = UsageReportOutbox()
        process.queued[firstDay] = UsageReportOutbox.Batch(17_500L)
        val first = checkNotNull(process.prepare(firstDay) { true })
        process.queued[firstDay] = UsageReportOutbox.Batch(1_000L)
        process.queued[secondDay] = UsageReportOutbox.Batch(1_200L)
        assertEquals(first, process.prepare(firstDay) { true })
        assertEquals(secondDay, process.nextDay(secondDay, emptySet()))
        val next = checkNotNull(process.prepare(secondDay) { true })
        assertEquals(1L, next.sequence)
        assertTrue(process.acknowledge(next, LocalDate.parse(secondDay).toEpochDay()))
        assertEquals(mapOf(secondDay to 1L), process.savedSequences)
        assertEquals(first, process.savedDeliveries[firstDay])
        assertTrue(process.acknowledge(first))
        assertEquals(2L, process.prepare(firstDay) { true }?.sequence)
    }

    @Test fun emptyReportsDoNotConsumeThePositiveBatchSequence() {
        val process = UsageReportOutbox()
        process.queued[firstDay] = UsageReportOutbox.Batch()
        assertNull(process.prepare(firstDay) { true })
        assertFalse(process.hasWork())
        assertTrue(process.savedSequences.isEmpty())
        process.queued[firstDay] = UsageReportOutbox.Batch(1_000L)
        assertEquals(1L, process.prepare(firstDay) { true }?.sequence)
    }
}
