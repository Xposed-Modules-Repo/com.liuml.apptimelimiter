package com.liuml.apptimelimiter.core

/**
 * One rule for "this balance is not a real number, do not print it".
 *
 * The hook models "no per-launch ceiling" as [ExtensionQuotaScopePolicy.UNLIMITED] (and during a
 * granted grace window the remaining balance is that sentinel minus whatever was already used), so
 * a sentinel can arrive as any huge value just below the constant. Printing it produced the device
 * report's 「还剩 24 小时」: the value passed the old `remaining < Long.MAX_VALUE / 2` filter and the
 * formatter clamped it to one day (BUG-2).
 *
 * A sentinel is not a quota, so it must produce **no line at all** — printing "unlimited" would read
 * as "no control at all" to the parent who wrote the rule.
 */
object QuotaDisplayPolicy {

    /**
     * Half of the "no ceiling" sentinel. Real configured allowances are hours, at most a few days;
     * anything this large can only be the sentinel minus a little usage, so it has no display value.
     */
    const val UNLIMITED_THRESHOLD: Long = ExtensionQuotaScopePolicy.UNLIMITED / 2L

    /** The longest span the UI ever prints; longer real values are capped instead of overflowing. */
    const val MAX_DISPLAY_MILLIS: Long = 7L * 24L * 60L * 60L * 1000L

    private const val MINUTE_MILLIS = 60_000L
    private const val DAY_MILLIS = 24L * 60L * 60L * 1000L

    /**
     * `null` means "nothing to show" here as well: every caller already treats a missing balance as
     * "unknown", so it can never be a number worth printing.
     */
    fun isUnlimited(remainingMillis: Long?): Boolean =
        remainingMillis == null || remainingMillis >= UNLIMITED_THRESHOLD

    /**
     * Human duration for a real balance. Days appear from 24 h on ("1 天" for 24–48 h, "N 天"
     * afterwards, capped at [MAX_DISPLAY_MILLIS]); below that the old hours/minutes wording is kept,
     * so an ordinary 30-minute balance still reads 「30 分钟」.
     */
    fun duration(millis: Long, english: Boolean): String {
        val clamped = millis.coerceIn(0L, MAX_DISPLAY_MILLIS)
        val days = clamped / DAY_MILLIS
        if (days > 0L) return if (english) "$days d" else "$days 天"
        val minutes = clamped / MINUTE_MILLIS
        val hours = minutes / 60L
        val rest = minutes % 60L
        return when {
            minutes == 0L -> if (english) "less than 1 min" else "不足 1 分钟"
            hours == 0L -> if (english) "$rest min" else "$rest 分钟"
            rest == 0L -> if (english) "$hours h" else "$hours 小时"
            else -> if (english) "$hours h $rest min" else "$hours 小时 $rest 分钟"
        }
    }
}
