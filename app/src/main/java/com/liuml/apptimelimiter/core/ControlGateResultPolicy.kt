package com.liuml.apptimelimiter.core

/** A readable saved outcome is only applicable to the exact current control session. */
object ControlGateResultPolicy {
    enum class ResumeSource { BRIDGED, PROVIDER, REJECT }

    /** A resumed target can recover an issued v2 decision even if the page never reached its Binder. */
    internal fun resumeSource(openingMatches: Boolean, hasBridgedReceipt: Boolean,
        hasIssuedV2Ticket: Boolean): ResumeSource = when {
        !openingMatches -> ResumeSource.REJECT
        hasBridgedReceipt -> ResumeSource.BRIDGED
        hasIssuedV2Ticket -> ResumeSource.PROVIDER
        else -> ResumeSource.REJECT
    }

    /** Only committed admissions allow returning to the target for a durable receipt read. */
    fun isAdmission(action: String?, planMillis: Long): Boolean = when (action) {
        "CONFIRM" -> planMillis in 1L..SessionPlanPolicy.MAX_DURATION_MILLIS
        "SKIP" -> planMillis == 0L
        else -> false
    }

    fun accepts(expected: ControlSessionIdentity, actual: ControlSessionIdentity,
        action: String?, planMillis: Long): Boolean = expected == actual &&
        (isAdmission(action, planMillis) || action == "CANCEL" && planMillis == 0L)
}
