package com.liuml.apptimelimiter.statistics

/** Only a validated live receipt proves a generation. Rejected attempts are bounded separately. */
internal class HookHeartbeatDelivery(private val minimumIntervalMillis: Long) {
    enum class Receipt { VERIFIED, UNVERIFIED, REJECTED }

    private class Attempt(var nextAt: Long = 0L, var failures: Int = 0)
    private val connections = linkedMapOf<Any, MutableMap<Long, Attempt>>()
    private var lastAcknowledgedGeneration = Long.MIN_VALUE

    fun sendIfDue(now: Long, generation: Long, connection: Any?, send: () -> Receipt): Boolean? {
        if (connection == null) return null
        val generations = connections.getOrPut(connection) { linkedMapOf() }
        if (connections.size > MAX_TRACKED_CONNECTIONS) connections.remove(connections.keys.first())
        val attempt = generations.getOrPut(generation) { Attempt() }
        if (generations.size > MAX_TRACKED_GENERATIONS) generations.remove(generations.keys.first())
        if (now < attempt.nextAt) return null
        if (send() != Receipt.VERIFIED) {
            val multiplier = 1L shl attempt.failures.coerceAtMost(4)
            attempt.nextAt = now + (minimumIntervalMillis * multiplier).coerceAtMost(MAX_REJECTION_BACKOFF_MS)
            attempt.failures = (attempt.failures + 1).coerceAtMost(4)
            return null
        }
        attempt.nextAt = now + minimumIntervalMillis
        attempt.failures = 0
        val generationChanged = generation != lastAcknowledgedGeneration
        lastAcknowledgedGeneration = generation
        return generationChanged
    }

    companion object {
        private const val MAX_TRACKED_CONNECTIONS = 4
        private const val MAX_TRACKED_GENERATIONS = 8
        private const val MAX_REJECTION_BACKOFF_MS = 5_000L

        fun canReportLive(currentResumed: Boolean, exitScheduled: Boolean, degradedSnapshot: Boolean, xposedMode: Boolean): Boolean =
            currentResumed && !exitScheduled && !degradedSnapshot && xposedMode

        fun receipt(accepted: Boolean, ackProtocol: Int?, echoedGeneration: Long?, sentGeneration: Long): Receipt =
            when {
                !accepted -> Receipt.REJECTED
                ackProtocol == 1 && echoedGeneration == sentGeneration -> Receipt.VERIFIED
                else -> Receipt.UNVERIFIED
            }
    }
}
