package com.liuml.apptimelimiter.core

/** Pure calculations for the process-local, foreground-only session plan. */
object SessionPlanPolicy {
    const val MIN_DURATION_MILLIS = 60_000L
    const val MAX_DURATION_MILLIS = SessionPlanDurationPolicy.MAX_TOTAL_MILLIS
    const val WARNING_LEAD_MILLIS = 5_000L
    const val MAX_PROMPT_ATTEMPTS = 3

    fun sanitizeDurationMillis(durationMillis: Long): Long =
        durationMillis.coerceIn(MIN_DURATION_MILLIS, MAX_DURATION_MILLIS)

    /** Provider-confirmed remainder must never be rounded up to a full minute. */
    fun authorizedDurationMillis(durationMillis: Long): Long? =
        durationMillis.takeIf { it in 1L..MAX_DURATION_MILLIS }

    fun selectedDurationMillis(
        requestedDurationMillis: Long?,
        allowDebugShortChoice: Boolean = false,
    ): Long? = requestedDurationMillis?.let { requested ->
        if (allowDebugShortChoice && requested == DEBUG_DURATION_MILLIS) {
            requested
        } else {
            sanitizeDurationMillis(requested)
        }
    }

    fun remainingMillis(
        committedRemainingMillis: Long,
        foregroundStartedAtElapsedMillis: Long?,
        nowElapsedMillis: Long,
    ): Long {
        val elapsed = foregroundStartedAtElapsedMillis
            ?.let { (nowElapsedMillis - it).coerceAtLeast(0L) }
            ?: 0L
        return (committedRemainingMillis - elapsed).coerceAtLeast(0L)
    }

    /** The plan owns the warning only when it expires strictly before another timed rule. */
    fun isEarliest(planRemainingMillis: Long, otherRemainingMillis: Long?): Boolean =
        otherRemainingMillis == null || planRemainingMillis < otherRemainingMillis

    /**
     * A session plan is optional freedom within the user's existing allowance, never a way to
     * bypass the earliest app or group time quota.
     */
    fun fitsWithinQuota(
        requestedDurationMillis: Long,
        earliestQuotaRemainingMillis: Long?,
    ): Boolean = earliestQuotaRemainingMillis == null ||
        requestedDurationMillis <= earliestQuotaRemainingMillis.coerceAtLeast(0L)

    /** A plan may be offered when no timed quota exists or the earliest quota still has time left. */
    fun canOfferPlan(earliestQuotaRemainingMillis: Long?): Boolean =
        earliestQuotaRemainingMillis == null || earliestQuotaRemainingMillis > 0L

    /** The same quota and prohibition boundary constrain both the choices and confirmation. */
    data class ReplanCap(val quotaMillis: Long?, val untilProhibitionMillis: Long?) {
        val millis: Long? get() = listOfNotNull(quotaMillis, untilProhibitionMillis).minOrNull()

        fun needsConfirmationAgain(shown: ReplanCap): Boolean {
            val now = millis ?: return false
            val before = shown.millis ?: MAX_DURATION_MILLIS
            if (now >= before) return false
            if (SessionPlanDurationPolicy.maxSelectableMinutes(now) <
                SessionPlanDurationPolicy.maxSelectableMinutes(before)) return true
            // The sub-minute action explicitly chooses the remainder. Its live wall-clock
            // countdown can tick between rendering and tapping, but a newly lower quota requotes.
            return now < MIN_DURATION_MILLIS && now == quotaMillis
        }
    }

    fun shouldRetryPrompt(failedAttempts: Int): Boolean =
        failedAttempts in 1 until MAX_PROMPT_ATTEMPTS

    data class ExpiryEffects(
        val startsCooldown: Boolean,
        val limitHitIncrement: Int,
    )

    val EXPIRY_EFFECTS = ExpiryEffects(
        startsCooldown = false,
        limitHitIncrement = 0,
    )

    private const val DEBUG_DURATION_MILLIS = 10_000L
}
