package com.liuml.apptimelimiter.core

/**
 * Ledger arithmetic shared by every path that ends a foreground segment.
 *
 * The rule is one-way: settling a segment may only add time. If a path resets the runtime state
 * first, the segment it should have booked is gone, so the committed total would shrink and the
 * app would look like it was used less than it really was. Keeping the arithmetic here lets the
 * callers be checked with plain unit tests instead of device runs.
 */
object SegmentSettlementPolicy {
    /** Committed total after booking [segmentMillis]; never decreases and never overflows. */
    fun committedMillisAfter(committedMillis: Long, segmentMillis: Long): Long {
        if (segmentMillis <= 0L) return committedMillis
        val sum = committedMillis + segmentMillis
        return if (sum < committedMillis) Long.MAX_VALUE else sum
    }
}
