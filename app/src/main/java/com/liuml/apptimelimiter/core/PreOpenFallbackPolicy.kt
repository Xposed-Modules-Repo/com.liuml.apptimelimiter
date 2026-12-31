package com.liuml.apptimelimiter.core

/**
 * What the pre-open gate does when the provider cannot hand out a ticket.
 *
 * Closing the target app is only acceptable when the gate actually decided something. A ticket we
 * never received is evidence of a broken channel, not of a declined request, so the decision page
 * falls back to the local dialog instead of exiting — the user keeps a way to open the app.
 */
object PreOpenFallbackPolicy {
    const val PROVIDER_UNREACHABLE = "provider_unreachable"
    const val TICKET_REJECTED = "ticket_rejected"
    const val DEGRADE_FAILED = "degrade_failed"

    enum class BackAction { SKIP, WAIT, PLAN_REQUIRED, IN_PROGRESS }

    /**
     * Back can request the same skip as the visible action only after the original wait and
     * when the page permits skipping. It never grants admission or closes the target by itself.
     */
    fun backAction(remainingWaitMillis: Long, allowSkip: Boolean, actionInProgress: Boolean): BackAction =
        when {
            actionInProgress -> BackAction.IN_PROGRESS
            remainingWaitMillis > 0L -> BackAction.WAIT
            !allowSkip -> BackAction.PLAN_REQUIRED
            else -> BackAction.SKIP
        }

    enum class Surface { TICKET, LOCAL_DIALOG }

    data class Decision(val surface: Surface, val reason: String)

    fun decide(ticketObtained: Boolean, threw: Boolean): Decision =
        when {
            ticketObtained -> Decision(Surface.TICKET, "")
            threw -> Decision(Surface.LOCAL_DIALOG, PROVIDER_UNREACHABLE)
            else -> Decision(Surface.LOCAL_DIALOG, TICKET_REJECTED)
        }

    /** Every way the gate can fail *before* a page exists; each one has exactly one follow-up. */
    enum class Failure { PROVIDER_UNREACHABLE, TICKET_REJECTED, DEGRADE_FAILED }

    /**
     * @property degrade render the local dialog instead of closing the app
     * @property recordSkipped log `PRE_OPEN_GATE_SKIPPED` — only true when nothing was shown at all
     */
    data class FailureDecision(val degrade: Boolean, val recordSkipped: Boolean, val reason: String)

    /**
     * A missing ticket means the gate's channel broke, never that the user declined: degrade first.
     * Only a failed degradation leaves the user without any page, and that is the one case allowed
     * to report the prompt as skipped.
     */
    fun decideAfterFailure(failure: Failure): FailureDecision = when (failure) {
        Failure.PROVIDER_UNREACHABLE -> FailureDecision(degrade = true, recordSkipped = false, reason = PROVIDER_UNREACHABLE)
        Failure.TICKET_REJECTED -> FailureDecision(degrade = true, recordSkipped = false, reason = TICKET_REJECTED)
        Failure.DEGRADE_FAILED -> FailureDecision(degrade = false, recordSkipped = true, reason = DEGRADE_FAILED)
    }
}
