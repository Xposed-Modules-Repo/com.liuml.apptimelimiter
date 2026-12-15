package com.liuml.apptimelimiter.core

/** Which measurement produced the authoritative "used today" value, for diagnostics only. */
enum class UsageSource {
    /** Only the system UsageStats total was readable. */
    SYSTEM,

    /** Only this module's own ledger (last bucket + running segment) was readable. */
    MODULE,

    /** Both sources answered the same number; neither had to win. */
    BOTH,

    /** Neither source answered: the caller must render "unavailable", never zero. */
    UNKNOWN,
}

/**
 * One number for "how much of today's allowance is gone", plus what is left of it.
 *
 * [usedMillis] is null exactly when both inputs were unknown. A null there means "could not be
 * read", never "nothing was used": every caller that renders it must say so (see the fail-open
 * notes in `docs/analysis/20261119/core/fail-open-sweep.md`).
 */
data class UsageDisplay(
    val usedMillis: Long?,
    val remainingMillis: Long?,
    val source: UsageSource,
    /** Diagnostic only: the bucket day the caller measured in (`year*1000+dayOfYear` style). */
    val dayToken: String? = null,
    /** Millis of extension already granted today; see [UsageDisplayPolicy] for why it is not added. */
    val extensionSpentMillis: Long = 0L,
) {
    /** `used + extension`, saturated, for diagnostics; never the basis of [remainingMillis]. */
    val usedPlusExtensionMillis: Long?
        get() = usedMillis?.let { UsageMath.saturatedAddMillis(it, extensionSpentMillis) }
}

/**
 * The single display口径 for "used today" and "left today" (BUG-6).
 *
 * Four surfaces used to answer this question with three different formulas, so one screenshot could
 * show 1h30 on the top card and 46m13 on the limit page at the same instant. Every surface now calls
 * [of] with the two raw measurements it has and renders the result.
 *
 * Rules, in order:
 *
 * 1. **A source only counts when it answered.** `null` and any negative value mean "unreadable" and
 *    step aside; `0` is a real measurement of zero usage.
 * 2. **[UsageDisplay.usedMillis] is the larger of the readable sources.** The module ledger knows
 *    about the current foreground segment the system total has not seen yet, and the system total
 *    survives process restarts the ledger may have missed. Taking the max can only over-count, and
 *    over-counting is the fail-closed direction for an enforcement app.
 * 3. **Extension time is not usage.** A granted extension says "you may keep playing", not "you have
 *    played": [UsageDisplay.usedMillis] never includes it, and [UsageDisplay.remainingMillis] is
 *    `limit - used` where `limit` is the ceiling the caller already widened by the grant. Consequence
 *    the next reader must accept: while an extension is running the page shows a *larger* remaining
 *    number that shrinks in real time, which reads like "plenty left" even though the wall-clock is
 *    the only thing paying for it. Folding the grant into `used` would instead show "used" jumping by
 *    the grant the moment it is granted — two wrong answers, and this one lies about the user's past
 *    behaviour, so the choice above is deliberate. Do not "fix" it back.
 * 4. **Remaining is clamped at zero, not at the limit.** `limit - used` below zero means the cap was
 *    passed (launch caps, clock rollbacks, a grant that expired mid-segment); it is reported as `0`.
 *    A null limit means "no ceiling is configured", so remaining is null and must render as "no cap",
 *    not as "0 left".
 */
object UsageDisplayPolicy {

    fun of(
        systemMillis: Long?,
        moduleMillis: Long?,
        limitMillis: Long?,
        extensionSpentMillis: Long = 0L,
        dayToken: String? = null,
    ): UsageDisplay {
        val system = readable(systemMillis)
        val module = readable(moduleMillis)
        val source = when {
            system == null && module == null -> UsageSource.UNKNOWN
            module == null -> UsageSource.SYSTEM
            system == null -> UsageSource.MODULE
            system == module -> UsageSource.BOTH
            module > system -> UsageSource.MODULE
            else -> UsageSource.SYSTEM
        }
        val used = when {
            system == null -> module
            module == null -> system
            else -> maxOf(system, module)
        }
        val limit = readable(limitMillis)
        val remaining = if (used != null && limit != null) {
            (limit - used).coerceAtLeast(0L)
        } else {
            null
        }
        return UsageDisplay(
            usedMillis = used,
            remainingMillis = remaining,
            source = source,
            dayToken = dayToken,
            extensionSpentMillis = extensionSpentMillis.coerceAtLeast(0L),
        )
    }

    /** `null` and negatives mean "not measured"; every other value, including zero, counts. */
    private fun readable(value: Long?): Long? = value?.takeIf { it >= 0L }
}
