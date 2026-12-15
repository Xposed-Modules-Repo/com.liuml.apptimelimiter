package com.liuml.apptimelimiter.core

/**
 * Compatibility shim for the two numbers the Hook and the block page still ask for by hand.
 *
 * Kept only for the call sites listed in `docs/analysis/20261119/core/extension-semantics-wiring.md`
 * (#16). **Do not add callers**: everything new goes through
 * [ExtensionSemanticsPolicy.effectiveLimitMillis] / [effectiveRemainingMillis], which carry the day
 * token and the absolute window that this object cannot see.
 *
 * The daily allowance is a hard cap: an extension buys time in the current launch only, so a user
 * who stacks "extend 15 minutes" three times must still run out at the original daily limit. Only
 * the per-launch ceiling grows (and while a granted grace window is open the segment is allowed to
 * run past any per-launch ceiling, because the grant already paid for that time).
 *
 * Since BUG-7 this object delegates its arithmetic instead of keeping a second copy of it: the old
 * `base + granted` was an ordinary addition, so `Long.MAX_VALUE - 1 + Long.MAX_VALUE - 1` wrapped
 * to a negative number and `coerceAtMost` then returned that negative ceiling.
 */
object ExtensionQuotaScopePolicy {

    /** Sentinel the hook uses for "no ceiling for this segment"; kept below MAX to stay addable. */
    const val UNLIMITED = Long.MAX_VALUE / 2L

    fun perLaunchLimitMillis(
        baseLimitMillis: Long,
        grantedExtensionMs: Long,
        graceActive: Boolean,
    ): Long {
        // An in-process grant carries no stored deadline; the permanent window is exactly the
        // "still spendable while this process lives" it has always meant.
        val delegated = ExtensionSemanticsPolicy.limitMillis(
            budget = ExtensionBudget(
                baseMillis = baseLimitMillis,
                grantedMillis = grantedExtensionMs,
                usedMillis = 0L,
                activeWindowEndsAtMillis = ExtensionSemanticsPolicy.PERMANENT_WINDOW_MILLIS,
                dayToken = ExtensionBudget.NO_DAY_TOKEN,
            ),
            nowMillis = 0L,
            graceActive = graceActive,
        )
        if (graceActive) return delegated
        // A ceiling below the base would read as "already over the limit" for a rule nobody touched.
        // Only reachable when the base itself sits above the addable sentinel, i.e. never in practice,
        // but the old formula answered a negative number there and callers subtract it.
        return maxOf(baseLimitMillis.coerceAtLeast(0L), delegated)
    }

    fun dailyLimitMillis(baseLimitMillis: Long): Long = baseLimitMillis
}
