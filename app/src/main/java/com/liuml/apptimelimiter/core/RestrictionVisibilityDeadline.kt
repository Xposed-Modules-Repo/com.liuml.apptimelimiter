package com.liuml.apptimelimiter.core

internal object RestrictionVisibilityDeadline {
    data class Scope(val taskId: Int, val generation: Long, val modeGeneration: Long, val restriction: String)

    enum class Reentry { EVALUATE, KEEP_WAITING, RUN_TIMEOUT }

    /** An accepted launch owns presentation until the same restriction is confirmed or timed out. */
    fun onReentry(pending: Scope?, current: Scope, nowElapsed: Long, deadlineElapsed: Long): Reentry =
        when {
            pending != current -> Reentry.EVALUATE
            nowElapsed < deadlineElapsed -> Reentry.KEEP_WAITING
            else -> Reentry.RUN_TIMEOUT
        }

    /** One independent QUOTA handoff may use one more leg, bounded by the original deadline. */
    fun independentRetryDeadline(
        pending: Scope,
        current: Scope,
        nowElapsed: Long,
        initialDeadlineElapsed: Long,
        attemptBudgetMillis: Long,
        alreadyRetried: Boolean,
    ): Long? {
        if (pending != current || alreadyRetried || nowElapsed >= initialDeadlineElapsed) return null
        val hardDeadline = initialDeadlineElapsed + attemptBudgetMillis
        return minOf(nowElapsed + attemptBudgetMillis, hardDeadline)
    }

    /** A frozen target may handle a report after the producer recorded visible UI. */
    fun onTime(reportedElapsed: Long, deadlineElapsed: Long, receivedElapsed: Long): Boolean =
        (if (reportedElapsed in 1L..receivedElapsed) reportedElapsed else receivedElapsed) < deadlineElapsed
}
