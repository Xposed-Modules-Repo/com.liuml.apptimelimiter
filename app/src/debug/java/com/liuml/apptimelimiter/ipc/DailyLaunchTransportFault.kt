package com.liuml.apptimelimiter.ipc

import com.liuml.apptimelimiter.data.ProtectionMode
import java.time.LocalDate

/** Debug-only, one configuration and one observed retry; all authority checks precede this policy. */
internal class DailyLaunchTransportFault {
    enum class Phase { BEFORE_DISPATCH, AFTER_COMMIT }

    data class Arm(
        val phase: Phase,
        val mode: ProtectionMode,
        val day: LocalDate,
        val ruleVersion: Long,
        val modeGeneration: Long,
        val rulesetGeneration: Long,
        val boot: Int,
        val expiresElapsed: Long,
    ) {
        internal fun matches(request: DailyLaunchTransportScope, currentBoot: Int, elapsed: Long): Boolean =
            request.packageName == TARGET && request.mode == mode && request.day == day &&
                request.ruleVersion == ruleVersion && request.modeGeneration == modeGeneration &&
                request.rulesetGeneration == rulesetGeneration && boot >= 0 && currentBoot == boot &&
                expiresElapsed - elapsed in 1L..MAX_ARM_MILLIS && request.deadlineElapsed > elapsed

        companion object {
            fun parse(line: String): Arm? = runCatching {
                val fields = line.trim().split(Regex("\\s+"))
                require(fields.size == 8)
                Arm(Phase.valueOf(fields[0]), ProtectionMode.valueOf(fields[1]), LocalDate.parse(fields[2]),
                    fields[3].toLong(), fields[4].toLong(), fields[5].toLong(), fields[6].toInt(), fields[7].toLong())
            }.getOrNull()
        }
    }

    data class Ticket(val phase: Phase, val request: DailyLaunchTransportScope)
    private var awaitingRetry: Ticket? = null
    private var inFlight: Ticket? = null

    @Synchronized fun hasPending(elapsed: Long): Boolean = pendingAt(elapsed) != null

    @Synchronized fun claim(
        request: DailyLaunchTransportScope,
        boot: Int,
        elapsed: Long,
        read: () -> Arm?,
        consume: () -> Boolean,
    ): Ticket? {
        if (inFlight != null || pendingAt(elapsed) != null) return null
        val armed = read()?.takeIf { it.matches(request, boot, elapsed) } ?: return null
        if (!consume()) return null
        return Ticket(armed.phase, request).also { inFlight = it }
    }

    @Synchronized internal fun finish(ticket: Ticket, dropped: Boolean) {
        if (inFlight !== ticket) return
        inFlight = null
        if (dropped) awaitingRetry = ticket
    }

    @Synchronized fun takeRetry(request: DailyLaunchTransportScope, elapsed: Long): Ticket? =
        pendingAt(elapsed)?.takeIf { it.request == request }?.also { awaitingRetry = null }

    private fun pendingAt(elapsed: Long): Ticket? {
        if (awaitingRetry?.request?.deadlineElapsed?.let { elapsed >= it } == true) awaitingRetry = null
        return awaitingRetry
    }

    internal inline fun <T> dispatch(
        first: Ticket?,
        normalCall: () -> T?,
        hasNewCommittedReply: (T) -> Boolean,
        dropped: (Ticket, T?) -> Unit,
    ): T? {
        if (first == null) return normalCall()
        var didDrop = false
        try {
            if (first.phase == Phase.BEFORE_DISPATCH) {
                didDrop = true
                dropped(first, null)
                return null
            }
            val result = normalCall()
            if (result != null && hasNewCommittedReply(result)) {
                didDrop = true
                dropped(first, result)
                return null
            }
            return result
        } finally {
            finish(first, didDrop)
        }
    }

    companion object {
        const val TARGET = "dev.timestop.scheduleqa"
        private const val MAX_ARM_MILLIS = 120_000L
    }
}
