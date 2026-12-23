package com.liuml.apptimelimiter.core

import java.time.LocalDate

/** The daily ledger reply is the only authority for a new opening. A retry preserves its identity. */
internal object DailyLaunchAdmissionPolicy {
    const val EXHAUSTED = "daily_launch_limit"
    const val RESERVATIONS_FULL = "daily_launch_reservations_full"
    const val CONTEXT_CHANGED = "launch_context_changed"
    const val TIMEOUT_MILLIS = 2_000L
    const val UNAVAILABLE_ZH = "暂时无法确认今日启动次数，请稍后再试"
    const val UNAVAILABLE_EN = "Today's open count could not be confirmed. Try again shortly."
    const val RESERVED_ZH = "启动名额正在确认，请稍后再试"
    const val RESERVED_EN = "Open slots are temporarily reserved. Try again shortly."

    data class Request(
        val id: String, val day: LocalDate, val ruleVersion: Long, val modeGeneration: Long, val rulesetGeneration: Long,
    )
    data class Reply(val accepted: Boolean, val used: Int, val limit: Int, val reason: String)
    enum class TemporaryCause { UNCONFIRMED, RESERVATIONS_FULL }

    sealed interface Decision {
        data class Admitted(val duplicate: Boolean) : Decision
        data class Exhausted(val used: Int, val limit: Int) : Decision
        data class Retry(val afterMillis: Long) : Decision
        data class Temporary(val cause: TemporaryCause) : Decision
        data class Invalidated(val reason: String) : Decision
    }

    fun decide(reply: Reply?, attempt: Int): Decision {
        when (reply?.reason) {
            "caller_mismatch", "invalid_request", "launch_limit_inactive", CONTEXT_CHANGED,
            "gate_result_expired" -> return Decision.Invalidated(reply.reason)
        }
        if (reply != null && reply.accepted && reply.limit in 1..50 && reply.used in 1..50 &&
            reply.reason in setOf("", "duplicate")
        ) return Decision.Admitted(reply.reason == "duplicate")
        if (reply != null && !reply.accepted && reply.reason == EXHAUSTED &&
            reply.limit in 1..50 && reply.used in reply.limit..50
        ) return Decision.Exhausted(reply.used, reply.limit)
        return when (attempt) {
            1 -> Decision.Retry(150L)
            2 -> Decision.Retry(350L)
            else -> Decision.Temporary(
                if (reply?.reason == RESERVATIONS_FULL) TemporaryCause.RESERVATIONS_FULL
                else TemporaryCause.UNCONFIRMED,
            )
        }
    }
}
