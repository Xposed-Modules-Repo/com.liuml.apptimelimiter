package com.liuml.apptimelimiter.core

import java.util.Collections

/**
 * One budget shape and one formula for "how much allowance is left", shared by the Hook and the
 * accessibility controller.
 *
 * 此表是两模式共用的唯一口径，任何一侧想特例化都必须回来改这里。
 *
 * Before this table the two modes answered the same question differently: the Hook added the
 * granted extension to the base allowance and never looked at the calendar day, while the
 * accessibility controller pre-folded the grant into its allowance and could keep a grant alive
 * after the process that issued it died. Both of those are now expressed as data ([ExtensionBudget])
 * instead of as arithmetic in each caller.
 */
data class ExtensionBudget(
    /** Allowance the rule grants for the day (or for the per-launch window). */
    val baseMillis: Long,
    /** Extensions granted for [dayToken]. Not spendable outside that day or past its window. */
    val grantedMillis: Long = 0L,
    /** Allowance already consumed today, whatever funded it. */
    val usedMillis: Long = 0L,
    /**
     * Absolute end of the granted window, or null when no grant carries a persisted deadline.
     * Process memory is not authority: a grant without an absolute deadline is not spendable.
     */
    val activeWindowEndsAtMillis: Long? = null,
    /** Calendar day the budget belongs to; see [DailyUsageStatePolicy] for token arithmetic. */
    val dayToken: Int = NO_DAY_TOKEN,
) {
    companion object {
        const val NO_DAY_TOKEN: Int = Int.MIN_VALUE
    }
}

object ExtensionSemanticsPolicy {

    /**
     * Window end that means "storage carries no deadline", so the grant lives as long as the
     * process does. Callers must pass this instead of `null` when the stored state has no window;
     * `null` keeps meaning "a grant whose deadline was lost", which is never spendable.
     *
     * Formatting rule: it may only be compared, never printed. A surface that renders a deadline
     * must format only the value returned by [effectiveDeadline] when that value is non-null;
     * [PERMANENT_WINDOW_MILLIS] itself must never reach UI code, or the panel will show a date in
     * 2262 instead of "no deadline".
     */
    const val PERMANENT_WINDOW_MILLIS: Long = Long.MAX_VALUE

    /**
     * Ceiling the Hook has always applied to "base + granted" so the sum cannot approach overflow.
     * Kept here so both modes share it instead of each spelling `Long.MAX_VALUE / 2L`.
     */
    const val MAX_LIMIT_MILLIS: Long = Long.MAX_VALUE / 2L

    /**
     * Builds the budget from what storage actually holds.
     *
     * A missing window means "no deadline was ever stored" — the Hook keeps its grant in memory for
     * the life of the process — so it maps to [PERMANENT_WINDOW_MILLIS] rather than `null`. Anything
     * that *did* lose a deadline it once had must pass `null` through directly.
     */
    fun budgetFromStored(
        baseMillis: Long,
        grantedMillis: Long,
        usedMillis: Long,
        storedWindowEndsAtMillis: Long?,
        dayToken: Int,
    ): ExtensionBudget = ExtensionBudget(
        baseMillis = baseMillis,
        grantedMillis = grantedMillis,
        usedMillis = usedMillis,
        activeWindowEndsAtMillis = storedWindowEndsAtMillis ?: PERMANENT_WINDOW_MILLIS,
        dayToken = dayToken,
    )

    /**
     * The absolute allowance this budget describes, capped like the Hook always capped it.
     *
     * [graceActive] is the Hook's "an extension is running right now" state: it used to return
     * `Long.MAX_VALUE / 2` so nothing could expire mid-grace, and that is exactly what
     * [MAX_LIMIT_MILLIS] says.
     */
    fun limitMillis(budget: ExtensionBudget, nowMillis: Long, graceActive: Boolean = false): Long {
        if (graceActive) return MAX_LIMIT_MILLIS
        val allowance = UsageMath.saturatedAddMillis(budget.baseMillis, spendableGrantMillis(budget, nowMillis))
        return allowance.coerceAtMost(MAX_LIMIT_MILLIS)
    }

    /**
     * Allowance left at [nowMillis]: `max(0, base + spendableGrant - used)`.
     *
     * A grant is spendable only while its day matches the budget and its absolute window has not
     * ended, which is what keeps a killed process from carrying a grant into a later day or into a
     * clock that was moved backwards.
     */
    fun remainingMillis(budget: ExtensionBudget, nowMillis: Long): Long {
        val granted = spendableGrantMillis(budget, nowMillis)
        val allowance = UsageMath.saturatedAddMillis(budget.baseMillis.coerceAtLeast(0L), granted)
        return (allowance - budget.usedMillis.coerceAtLeast(0L)).coerceAtLeast(0L)
    }

    /**
     * Absolute moment the current allowance stops being extendable, or null when nothing is
     * active. Returned as an absolute wall-clock value so both modes can compare it without
     * re-deriving "how long is left" from a relative duration.
     */
    fun effectiveDeadline(budget: ExtensionBudget, nowMillis: Long): Long? =
        budget.activeWindowEndsAtMillis?.takeIf { nowMillis < it && spendableGrantMillis(budget, nowMillis) > 0L }

    /**
     * The one entry a host may call when it needs a ceiling.
     *
     * Hosts never hold `base` and `granted` separately: they hand over the [ExtensionBudget] they
     * persisted and get back the number to compare against usage. This exists so the three legacy
     * call shapes — `base + granted`, `base + granted - used`, and "subtract the personal grant
     * from a group total" — cannot reappear as host arithmetic.
     *
     * Contract, all three decidable through [violations]:
     *
     * 1. `effectiveLimitMillis >= budget.baseMillis` whenever no grace window is running. Grace is
     *    the one documented exception: it reports [MAX_LIMIT_MILLIS] so nothing expires mid-session.
     * 2. `effectiveRemainingMillis <= effectiveLimitMillis - used`. The two agree term for term; they
     *    only part company when `base + granted` saturates above [MAX_LIMIT_MILLIS], where the ceiling
     *    is capped but the remaining allowance keeps saturating (see [violations] for how that case is
     *    checked rather than reported as a breach).
     * 3. [PERMANENT_WINDOW_MILLIS] is only ever compared, never added: any host number reaching it
     *    means someone did arithmetic with the sentinel and must be reported, not displayed.
     */
    fun effectiveLimitMillis(
        budget: ExtensionBudget,
        nowMillis: Long,
        graceActive: Boolean = false,
    ): Long = limitMillis(budget, nowMillis, graceActive)

    /**
     * The one entry a host may call when it needs "how much is left".
     *
     * Same budget, same [nowMillis] as [effectiveLimitMillis]; a caller that pairs the two entries
     * with different clocks gets a forecast that contradicts itself at the boundary.
     */
    fun effectiveRemainingMillis(budget: ExtensionBudget, nowMillis: Long): Long =
        remainingMillis(budget, nowMillis)

    /**
     * Whether any granted time is still spendable at [nowMillis].
     *
     * A grant counts only while it is positive, carries an absolute window, and that window has not
     * ended. Hosts that keep a grant in memory (see [budgetFromStored] and the permanent window) lose
     * it when the process dies, which is the intended fail-closed direction.
     */
    fun grantIsSpendable(budget: ExtensionBudget, nowMillis: Long): Boolean =
        spendableGrantMillis(budget, nowMillis) > 0L

    /**
     * Reports every way a host's numbers disagree with this contract, instead of trusting them.
     *
     * Pass the values the host is about to act on. An empty list means the host used
     * [effectiveLimitMillis] / [effectiveRemainingMillis] and did not touch the sentinel or the
     * grant arithmetic itself; anything else names the breach so a diagnostic can carry it.
     */
    fun violations(
        budget: ExtensionBudget,
        nowMillis: Long,
        graceActive: Boolean = false,
        limitMillis: Long = effectiveLimitMillis(budget, nowMillis, graceActive),
        remainingMillis: Long = effectiveRemainingMillis(budget, nowMillis),
    ): List<String> {
        val base = budget.baseMillis.coerceAtLeast(0L)
        val used = budget.usedMillis.coerceAtLeast(0L)
        val contractLimit = effectiveLimitMillis(budget, nowMillis, graceActive)
        val contractRemaining = effectiveRemainingMillis(budget, nowMillis)
        val breaches = mutableListOf<String>()
        if (limitMillis != contractLimit) {
            breaches += "LIMIT_NOT_FROM_CONTRACT expected=$contractLimit actual=$limitMillis"
        }
        if (remainingMillis != contractRemaining) {
            breaches += "REMAINING_NOT_FROM_CONTRACT expected=$contractRemaining actual=$remainingMillis"
        }
        if (!graceActive && limitMillis < base) {
            breaches += "LIMIT_BELOW_BASE base=$base limit=$limitMillis"
        }
        if (remainingMillis < 0L) {
            breaches += "NEGATIVE_REMAINING remaining=$remainingMillis"
        }
        // Reported against the uncapped allowance on purpose: `limit - used` is identical unless the
        // sum saturated above MAX_LIMIT_MILLIS, and flagging the contract's own number there would be
        // a false alarm instead of a host bug.
        val allowance = UsageMath.saturatedAddMillis(
            budget.baseMillis.coerceAtLeast(0L),
            spendableGrantMillis(budget, nowMillis),
        )
        val ceiling = (allowance - used).coerceAtLeast(0L)
        if (remainingMillis > ceiling) {
            breaches += "REMAINING_ABOVE_ALLOWANCE_MINUS_USED remaining=$remainingMillis allowance=$allowance used=$used"
        }
        if (limitMillis >= PERMANENT_WINDOW_MILLIS) {
            breaches += "SENTINEL_IN_ARITHMETIC limit=$limitMillis sentinel=$PERMANENT_WINDOW_MILLIS"
        }
        return Collections.unmodifiableList(breaches)
    }

    /**
     * Re-anchors a budget to [currentDayToken].
     *
     * Only a strictly later day keeps the grant: a rollback or an unrelated day voids it, matching
     * [DailyUsageStatePolicy.DayChange] where a rolled-back date must never reopen spent allowance.
     * The returned budget is the only thing callers may persist.
     */
    fun rollToDay(budget: ExtensionBudget, currentDayToken: Int): ExtensionBudget {
        if (budget.dayToken == ExtensionBudget.NO_DAY_TOKEN || currentDayToken == ExtensionBudget.NO_DAY_TOKEN) {
            return budget
        }
        if (budget.dayToken == currentDayToken) return budget
        return budget.copy(grantedMillis = 0L, activeWindowEndsAtMillis = null, dayToken = currentDayToken)
    }

    private fun spendableGrantMillis(budget: ExtensionBudget, nowMillis: Long): Long {
        if (budget.grantedMillis <= 0L) return 0L
        val endsAt = budget.activeWindowEndsAtMillis ?: return 0L
        return if (nowMillis < endsAt) budget.grantedMillis else 0L
    }
}
