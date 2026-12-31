package com.liuml.apptimelimiter.statistics

import com.liuml.apptimelimiter.data.ProtectionMode

/** Each producer has one unacknowledged sequence per day. No watermark is evicted early. */
internal object UsageReportStreamPolicy {
    // Bound the number of distinct installations and private process streams, not batch frequency.
    const val MAX_STREAMS_PER_PACKAGE_DAY = 64
    private val streamPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    fun acceptsLiveHeartbeat(mode: ProtectionMode, currentGeneration: Long, reportedGeneration: Long): Boolean =
        mode == ProtectionMode.XPOSED && currentGeneration == reportedGeneration

    fun validStream(value: String): Boolean = value.length == 36 && streamPattern.matches(value)

    enum class Status {
        APPLIED, DUPLICATE, EXPIRED, RETRY, INVALID, OUT_OF_ORDER, STREAM_CAPACITY,
    }

    data class Result(val status: Status, val retentionFloor: Long? = null) {
        val settlesDelivery: Boolean get() = status in setOf(Status.APPLIED, Status.DUPLICATE, Status.EXPIRED)
    }

    data class Admission(val status: Status, val updated: Set<String>? = null)

    fun admit(entries: Set<String>, stream: String, sequence: Long): Admission {
        if (!validStream(stream) || sequence < 1L) return Admission(Status.INVALID)
        val existing = entries.firstOrNull { it.startsWith("$stream:") }
        val watermark = existing?.substringAfter(':')?.toLongOrNull() ?: 0L
        if (existing != null && watermark <= 0L) return Admission(Status.INVALID)
        if (sequence <= watermark) return Admission(Status.DUPLICATE)
        if (watermark == Long.MAX_VALUE || sequence != watermark + 1L) return Admission(Status.OUT_OF_ORDER)
        if (existing == null && entries.size >= MAX_STREAMS_PER_PACKAGE_DAY) return Admission(Status.STREAM_CAPACITY)
        val remaining = if (existing == null) entries else entries - existing
        return Admission(Status.APPLIED, remaining + "$stream:$sequence")
    }
}
