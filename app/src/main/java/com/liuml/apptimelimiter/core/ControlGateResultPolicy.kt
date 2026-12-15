package com.liuml.apptimelimiter.core

/** A readable saved outcome is only applicable to the exact current control session. */
object ControlGateResultPolicy {
    fun accepts(expected: ControlSessionIdentity, actual: ControlSessionIdentity,
        action: String?, planMillis: Long): Boolean = expected == actual && when (action) {
        "CONFIRM" -> planMillis in 1L..SessionPlanPolicy.MAX_DURATION_MILLIS
        "SKIP", "CANCEL" -> planMillis == 0L
        else -> false
    }
}
