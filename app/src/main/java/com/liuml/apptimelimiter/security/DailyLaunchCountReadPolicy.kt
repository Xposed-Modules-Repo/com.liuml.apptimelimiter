package com.liuml.apptimelimiter.security

import com.liuml.apptimelimiter.core.DailyLaunchQuotaPolicy
import java.time.LocalDate

/**
 * Read-side rules for the manager-private daily launch counter.
 *
 * The read path used to abort with `IllegalStateException("daily_launch_state_corrupt")` when a
 * single row could not be decoded. `ipc/RuleProvider.query` calls this for every rule, so one
 * corrupt row failed the whole binder query and the target process received no rules at all —
 * a local data problem turned into a global loss of control.
 *
 * The read path therefore never throws: it reports [DailyLaunchCountRead.Unknown] and the caller
 * emits a rate-limited diagnostic. `UNKNOWN_COUNT` is deliberately `-1` and not `0`, because `0`
 * is a legitimate value ("used zero launches today") and would silently loosen the limit.
 *
 * Write paths keep failing loudly (`state_corrupt` in `reserveDailyLaunch`/`recordDailyLaunch`):
 * a write must not overwrite a row it could not understand.
 */
object DailyLaunchCountReadPolicy {
    /** Sentinel for "the stored row cannot be decoded"; never a real launch count. */
    const val UNKNOWN_COUNT: Int = -1

    const val CORRUPT_REASON_DECODE: String = "decode_failed"

    fun evaluate(
        raw: String?,
        day: LocalDate,
        parse: (String) -> DailyLaunchQuotaPolicy.State?,
    ): DailyLaunchCountRead {
        if (raw == null) return DailyLaunchCountRead.Measured(0)
        val state = parse(raw)?.takeIf { it.used in 0..DailyLaunchQuotaPolicy.MAX_LIMIT }
            ?: return DailyLaunchCountRead.Unknown(CORRUPT_REASON_DECODE)
        // A row written for a later day (clock moved backwards) still belongs to the newest
        // known counter; a row from an earlier day has no launches left for the queried day.
        val count = when {
            state.day.isAfter(day) -> state.used
            state.day == day -> state.used
            else -> 0
        }
        return DailyLaunchCountRead.Measured(count)
    }

    /** Convenience for callers that only need the number; unknown rows collapse to `-1`. */
    fun count(
        raw: String?,
        day: LocalDate,
        parse: (String) -> DailyLaunchQuotaPolicy.State?,
    ): Int = evaluate(raw, day, parse).countOrUnknown

    fun isUnknown(count: Int): Boolean = count == UNKNOWN_COUNT
}

/** Result of reading one package's daily launch counter without ever throwing. */
sealed interface DailyLaunchCountRead {
    data class Measured(val count: Int) : DailyLaunchCountRead

    data class Unknown(val reason: String) : DailyLaunchCountRead

    /** The number a caller may store or display after checking [isUnknown] on the policy. */
    val countOrUnknown: Int
        get() = when (this) {
            is Measured -> count
            is Unknown -> DailyLaunchCountReadPolicy.UNKNOWN_COUNT
        }
}
