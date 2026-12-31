package com.liuml.apptimelimiter.core

/** The original session Binder and its matching snapshot are the only authority for retiring a task page. */
internal object TaskLocalPlanLifetimePolicy {
    fun matchesLease(
        sessionMatches: Boolean,
        incarnationMatches: Boolean,
        originalTargetMatches: Boolean,
        created: Long,
        expires: Long,
        now: Long,
    ): Boolean = sessionMatches && incarnationMatches && originalTargetMatches &&
        created >= 0L && now >= created && expires > created && expires - created == LocalPlanSessionPolicy.TTL_MILLIS

    // Transport errors and owner mismatch do not, on their own, prove an abandoned session.
    fun isTerminalSessionReason(reason: String): Boolean =
        reason == "expired" || reason == "state_changed" || reason == "presentation_closed"

    fun canRetryRead(reason: String): Boolean =
        reason == "timeout" || reason == "transport_failed" || reason == "busy"

    fun matchesReceipt(
        session: String, receivedSession: String?,
        boot: String?, receivedBoot: String?,
        owner: Long, receivedOwner: Long,
        requestId: String, receivedRequestId: String?,
        action: String, receivedAction: String?,
    ): Boolean = session == receivedSession && !boot.isNullOrBlank() && boot == receivedBoot &&
        owner > 0L && owner == receivedOwner && LocalPlanSessionPolicy.validRequestId(requestId) &&
        requestId == receivedRequestId && action == receivedAction

    fun isCurrentCallback(expected: Long, generation: Long, originalBinder: Boolean, resumed: Boolean): Boolean =
        expected == generation && originalBinder && resumed
}
