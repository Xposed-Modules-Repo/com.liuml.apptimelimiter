package com.liuml.apptimelimiter.core

/**
 * Fallback used when the cooldown store cannot be read.
 *
 * The previous fallback returned the configured duration on every call, which turned any
 * storage failure into a permanent "full cooldown" gate. The remaining time must instead be
 * anchored once per identity and then decay with the wall clock.
 */
object CooldownFallbackPolicy {
    /** Absolute end for a fresh anchor; 0 means "no cooldown configured". */
    fun anchorEndMillis(nowWallMillis: Long, configuredMillis: Long): Long {
        if (configuredMillis <= 0L) return 0L
        val now = nowWallMillis.coerceAtLeast(0L)
        return if (configuredMillis > Long.MAX_VALUE - now) Long.MAX_VALUE else now + configuredMillis
    }

    /**
     * Prefers an absolute deadline handed over by the rule/snapshot; otherwise uses the
     * process-first anchor. The result only shrinks as [nowWallMillis] advances.
     */
    fun remainingMillis(
        absoluteEndMillis: Long,
        anchorEndMillis: Long,
        nowWallMillis: Long,
    ): Long {
        val now = nowWallMillis.coerceAtLeast(0L)
        // An absolute deadline handed over by the rule/snapshot is authoritative, even when it
        // is earlier than our local anchor; only fall back to the anchor when none was given.
        val end = if (absoluteEndMillis > 0L) absoluteEndMillis else anchorEndMillis
        if (end <= 0L) return 0L
        return (end - now).coerceAtLeast(0L)
    }
}
