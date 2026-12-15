package com.liuml.apptimelimiter.core

/**
 * `-1` from the control provider means **unknown**, not zero.
 *
 * Treating it as zero flips the launch gate from "failed closed" to "open": a build that cannot
 * measure today's launches would read as "none used yet". Every consumer must therefore keep the
 * unknown value out of the comparison and out of the displayed count instead of clamping it.
 */
object DailyLaunchCountPolicy {
    const val UNKNOWN = -1

    fun isUnknown(raw: Int): Boolean = raw < 0

    /** A measured count, clamped into `0..limit`; `null` when the raw value is unknown. */
    fun measured(raw: Int, limit: Int): Int? =
        if (isUnknown(raw)) null else raw.coerceIn(0, limit.coerceIn(1, MAX_LIMIT))

    /** The gate may only fire on a measured count — unknown never counts as "reached". */
    fun reached(enabled: Boolean, raw: Int, limit: Int): Boolean {
        if (!enabled || isUnknown(raw)) return false
        // Compare the raw count against the configured limit: clamping the limit down would turn a
        // large allowance into a false "already reached" the moment the count happened to be big.
        return raw.coerceAtLeast(0) >= limit.coerceAtLeast(1)
    }

    /** Displayed count; [fallback] is the last value this process trusted, never a fabricated 0. */
    fun displayUsed(raw: Int, fallback: Int): Int = if (isUnknown(raw)) fallback else raw.coerceAtLeast(0)

    private const val MAX_LIMIT = 50
}
