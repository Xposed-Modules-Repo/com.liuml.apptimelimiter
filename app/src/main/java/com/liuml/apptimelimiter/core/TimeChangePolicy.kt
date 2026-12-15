package com.liuml.apptimelimiter.core

import java.util.Collections

/**
 * What the wall clock did, as far as the process can tell. The platform reports these through
 * `ACTION_DATE_CHANGED` / `ACTION_TIME_CHANGED` / `ACTION_TIMEZONE_CHANGED` / `ACTION_BOOT_COMPLETED`,
 * but this enum is deliberately transport free: the accessibility service and the LSPosed hook feed
 * the same table.
 */
enum class TimeChangeEvent {
    DATE_CHANGED,
    TIME_CHANGED,
    TIMEZONE_CHANGED,
    BOOT_COMPLETED,
}

/** The recomputations a clock event invalidates. Nothing here touches storage or the UI by itself. */
enum class TimeChangeAction {
    /** Re-run the calendar-day comparison so today's bucket starts fresh when the date really moved on. */
    REEVALUATE_DAY_BUCKET,

    /** Re-run schedule windows: local wall time decided whether the app was allowed to run. */
    REEVALUATE_SCHEDULE,

    /** Recompute the remaining cooldown. The deadline is an absolute epoch millis, the remaining part is not. */
    REEVALUATE_COOLDOWN,

    /** Drop the cached rule/group snapshot so the next evaluation reads the current rules again. */
    REFRESH_RULE_SNAPSHOT,

    /** Clear one-shot warning flags, which only make sense within the day they were raised. */
    RESET_TRANSIENT_WARNINGS,
}

/**
 * The clock-semantics table shared by every enforcement path.
 *
 * The policy answers one question — *what must be recomputed* — and never reads a clock, a
 * preference or a broadcast, so both the accessibility coordinator and the LSPosed hook can consult
 * it without dragging Android types into `core`.
 *
 * Two invariants are load-bearing and tested:
 *
 * 1. A clock that moves backwards never clears an exhausted day bucket. Rolling the date back is
 *    exactly how a child would try to buy a fresh allowance, so [DailyUsageStatePolicy.DayChange.Rollback]
 *    keeps the spent millis; only [DailyUsageStatePolicy.DayChange.Reset] opens a new bucket.
 * 2. Cooldown and schedule are re-read for *every* event. Their deadlines are absolute epoch millis,
 *    so a moved clock changes the remaining time and the local window even when the day bucket
 *    must stay untouched.
 */
object TimeChangePolicy {

    private val CLOCK_ONLY = setOf(
        TimeChangeAction.REEVALUATE_SCHEDULE,
        TimeChangeAction.REEVALUATE_COOLDOWN,
    )

    /**
     * @param event what the platform reported.
     * @param dayChange the caller's own calendar comparison ([DailyUsageStatePolicy.dayChange]);
     *   `null` means "could not tell" and is handled conservatively.
     * @param nowMillis the wall clock the caller observed. Kept for the caller's diagnostics — this
     *   policy never reads a clock itself, it only classifies the caller's observation.
     * @param lastKnownDayToken the bucket token that was stored before the event, again for the
     *   caller's log line rather than for the decision.
     */
    @Suppress("UNUSED_PARAMETER")
    fun actionsFor(
        event: TimeChangeEvent,
        dayChange: DailyUsageStatePolicy.DayChange?,
        nowMillis: Long,
        lastKnownDayToken: Int,
    ): Set<TimeChangeAction> {
        val actions = when (event) {
            // A new date normally opens a new bucket. A rolled-back date must not: keep the spent
            // millis and only recheck the two absolute deadlines. An unchanged token has nothing to
            // derive, and an unknown comparison is handled conservatively.
            TimeChangeEvent.DATE_CHANGED -> if (dayChange == DailyUsageStatePolicy.DayChange.Rollback ||
                dayChange == DailyUsageStatePolicy.DayChange.Keep
            ) {
                CLOCK_ONLY
            } else {
                CLOCK_ONLY + TimeChangeAction.REEVALUATE_DAY_BUCKET
            }
            // The zone moved, so local wall time changed under an identical instant: the schedule
            // must be re-read. The bucket only moves when the local date actually advanced.
            TimeChangeEvent.TIMEZONE_CHANGED ->
                if (dayChange == DailyUsageStatePolicy.DayChange.Reset ||
                    dayChange == null
                ) {
                    CLOCK_ONLY + TimeChangeAction.REEVALUATE_DAY_BUCKET
                } else {
                    CLOCK_ONLY
                }

            // Minutes and seconds moved: every deadline and window is stale, and the bucket is
            // re-compared (a rollback still keeps its millis inside DailyUsageStatePolicy).
            TimeChangeEvent.TIME_CHANGED -> CLOCK_ONLY + TimeChangeAction.REEVALUATE_DAY_BUCKET

            // Nothing is running yet: rebuild from scratch so a boot cannot inherit half a state.
            TimeChangeEvent.BOOT_COMPLETED -> TimeChangeAction.values().toSet()
        }
        return ordered(actions)
    }

    /**
     * Whether the caller must pull its evaluation loop up now instead of waiting for the next
     * foreground transition. Plain recomputation never needs that: the next evaluation reads the
     * same table. Only an event that rebuilds the whole state ([TimeChangeEvent.BOOT_COMPLETED])
     * asks for it.
     *
     * A user-visible refresh — a cooldown that just ran out while the block page is on screen — is
     * a UI decision the caller makes; this policy does not guess it from a set of actions.
     */
    fun shouldWakeFor(event: TimeChangeEvent, actions: Set<TimeChangeAction>): Boolean =
        TimeChangeAction.REFRESH_RULE_SNAPSHOT in actions ||
            TimeChangeAction.RESET_TRANSIENT_WARNINGS in actions

    /** Enum-declaration order so logs and tests compare stably. */
    private fun ordered(actions: Set<TimeChangeAction>): Set<TimeChangeAction> =
        Collections.unmodifiableSet(
            TimeChangeAction.values().filterTo(LinkedHashSet()) { it in actions },
        )
}
