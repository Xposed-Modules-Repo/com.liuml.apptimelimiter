package com.liuml.apptimelimiter.core

import java.time.LocalDate

/** Pure rules for the independent per-app daily open quota. */
object DailyLaunchQuotaPolicy {
    const val MIN_LIMIT = 1
    const val MAX_LIMIT = 50
    const val DEFAULT_LIMIT = 5
    const val RESERVATION_TTL_MILLIS = 120_000L

    /** A successful open remains admitted until its foreground entry or rule identity changes. */
    data class Admission(val entryId: String, val ruleVersion: Long, val modeGeneration: Long, val day: LocalDate)

    fun isCurrentAdmission(admission: Admission?, entryId: String, ruleVersion: Long,
        modeGeneration: Long, day: LocalDate): Boolean = admission != null &&
        admission.entryId == entryId && admission.ruleVersion == ruleVersion &&
        admission.modeGeneration == modeGeneration && admission.day == day

    data class State(
        val day: LocalDate,
        val used: Int,
        val reservations: Map<String, Long> = emptyMap(),
        val committedRequestIds: Set<String> = emptySet(),
    )

    sealed interface Decision {
        data class Reserved(val state: State) : Decision
        data class Committed(val state: State, val duplicate: Boolean) : Decision
        data class Denied(val reason: String, val used: Int? = null) : Decision
    }

    fun reserve(state: State?, today: LocalDate, nowElapsed: Long, requestId: String, limit: Int,
        distinguishReservations: Boolean = false): Decision {
        if (!validId(requestId) || nowElapsed < 0L) return Decision.Denied("invalid_request")
        val current = normalized(state, today, nowElapsed)
        if (requestId in current.committedRequestIds || requestId in current.reservations) {
            return Decision.Reserved(current)
        }
        val cap = limit.coerceIn(MIN_LIMIT, MAX_LIMIT)
        if (current.used >= cap) return Decision.Denied(DailyLaunchAdmissionPolicy.EXHAUSTED, current.used)
        if (current.reservations.size >= cap - current.used) {
            val reason = if (distinguishReservations) DailyLaunchAdmissionPolicy.RESERVATIONS_FULL
                else DailyLaunchAdmissionPolicy.EXHAUSTED
            return Decision.Denied(reason, current.used)
        }
        return Decision.Reserved(current.copy(reservations = current.reservations + (requestId to nowElapsed)))
    }

    fun commit(state: State?, today: LocalDate, nowElapsed: Long, requestId: String, limit: Int): Decision {
        if (!validId(requestId) || nowElapsed < 0L) return Decision.Denied("invalid_request")
        val current = normalized(state, today, nowElapsed)
        if (requestId in current.committedRequestIds) return Decision.Committed(current, duplicate = true)
        if (requestId !in current.reservations) return Decision.Denied("reservation_missing")
        val pending = current.reservations - requestId
        if (current.used >= limit.coerceIn(MIN_LIMIT, MAX_LIMIT)) {
            return Decision.Denied("daily_launch_limit")
        }
        return Decision.Committed(
            current.copy(used = current.used + 1, reservations = pending,
                committedRequestIds = (current.committedRequestIds + requestId).toList().takeLast(MAX_DEDUP_IDS).toSet()),
            duplicate = false,
        )
    }

    fun release(state: State?, today: LocalDate, nowElapsed: Long, requestId: String): State =
        normalized(state, today, nowElapsed).copy(reservations = normalized(state, today, nowElapsed).reservations - requestId)

    private fun normalized(state: State?, today: LocalDate, nowElapsed: Long): State {
        val effectiveDay = if (state != null && state.day.isAfter(today)) state.day else today
        if (state == null || state.day != effectiveDay) return State(effectiveDay, 0)
        val liveReservations = state.reservations.filterValues { created ->
            nowElapsed >= created && nowElapsed - created < RESERVATION_TTL_MILLIS
        }
        return state.copy(used = state.used.coerceIn(0, MAX_LIMIT), reservations = liveReservations,
            committedRequestIds = state.committedRequestIds.toList().takeLast(MAX_DEDUP_IDS).toSet())
    }

    private fun validId(value: String): Boolean = value.length in 8..128 && value.all { it.isLetterOrDigit() || it in "-_:" }
    private const val MAX_DEDUP_IDS = 128
}
