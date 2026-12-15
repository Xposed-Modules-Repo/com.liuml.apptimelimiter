package com.liuml.apptimelimiter.core

/** Why a claimed extension was refused. Every value is a state the user can actually reach. */
enum class ExtensionDenialReason {
    /** The rule or group does not offer extensions at all. */
    NOT_CONFIGURED,

    /** Midnight passed between the tap and the claim, so the approval belongs to yesterday's bucket. */
    DAY_CHANGED,

    /** A granted window is still running: a repeated tap must not spend a second slot. */
    ALREADY_GRANTED,

    /** The schedule closed the app while the claim was in flight. */
    SCHEDULE_BLOCKED,

    /** The cooldown started while the claim was in flight, and this rule ties extensions to it. */
    COOLDOWN_ACTIVE,

    /** Extra time cannot authorize another launch once the daily open count is exhausted. */
    DAILY_LAUNCH_LIMIT_REACHED,

    /** No allowance is left, or the daily extension cap is already reached. */
    QUOTA_EXHAUSTED,
}

sealed interface ExtensionClaimResult {
    data class Allowed(val grantMillis: Long) : ExtensionClaimResult

    data class Denied(val reason: ExtensionDenialReason) : ExtensionClaimResult
}

/**
 * The state the provider must re-check right before it grants a delay.
 *
 * All values are read at claim time, not when the user tapped: the manager may answer seconds later,
 * by which time the schedule, the cooldown, the bucket or a concurrent tap may have changed.
 */
data class ExtensionClaimInput(
    val extensionConfigured: Boolean,
    /** Today's token at claim time, `year * 1000 + dayOfYear` (see [DailyUsageStatePolicy]). */
    val dayToken: Int,
    /** Token captured when the approval was requested; null when the caller does not track it. */
    val claimedDayToken: Int? = null,
    val scheduleAllowed: Boolean = true,
    val cooldownRemainingMillis: Long = 0L,
    /** Group/rule setting: an extension is only offered once the cooldown has elapsed. */
    val extensionRequiresCooldown: Boolean = false,
    /** Remaining own allowance; null when the rule has no quota (then the request is not capped). */
    val dailyRemainingMillis: Long? = null,
    val requestedMillis: Long,
    /** Window currently running from an earlier grant in the same segment; 0 when none. */
    val activeGrantMillis: Long = 0L,
    /** Milliseconds already granted today, for the daily cap. */
    val grantedTodayMillis: Long = 0L,
    /** Daily extension cap; 0 disables the cap. */
    val maxDailyExtensionMillis: Long = 0L,
    val dailyLaunchBlocked: Boolean = false,
)

/**
 * Pure re-check for "grant a delay now that the provider has answered".
 *
 * Order matters and is part of the contract: a refusal must name the strongest reason, so the user is
 * never told "quota exhausted" when the real cause is a closed schedule.
 */
object ExtensionClaimPolicy {
    fun claim(input: ExtensionClaimInput): ExtensionClaimResult {
        if (!input.extensionConfigured || input.requestedMillis <= 0L) {
            return ExtensionClaimResult.Denied(ExtensionDenialReason.NOT_CONFIGURED)
        }
        val claimedDay = input.claimedDayToken
        if (claimedDay != null && claimedDay != input.dayToken) {
            return ExtensionClaimResult.Denied(ExtensionDenialReason.DAY_CHANGED)
        }
        if (input.dailyLaunchBlocked) {
            return ExtensionClaimResult.Denied(ExtensionDenialReason.DAILY_LAUNCH_LIMIT_REACHED)
        }
        // A running window already answers the request; granting again would double-spend the slot.
        if (input.activeGrantMillis > 0L) {
            return ExtensionClaimResult.Denied(ExtensionDenialReason.ALREADY_GRANTED)
        }
        if (!input.scheduleAllowed) {
            return ExtensionClaimResult.Denied(ExtensionDenialReason.SCHEDULE_BLOCKED)
        }
        if (input.extensionRequiresCooldown && input.cooldownRemainingMillis > 0L) {
            return ExtensionClaimResult.Denied(ExtensionDenialReason.COOLDOWN_ACTIVE)
        }

        val remaining = input.dailyRemainingMillis
        if (remaining != null && remaining <= 0L) {
            return ExtensionClaimResult.Denied(ExtensionDenialReason.QUOTA_EXHAUSTED)
        }
        var grant = if (remaining == null) input.requestedMillis else minOf(input.requestedMillis, remaining)
        if (input.maxDailyExtensionMillis > 0L) {
            val leftToday = input.maxDailyExtensionMillis - input.grantedTodayMillis
            if (leftToday <= 0L) return ExtensionClaimResult.Denied(ExtensionDenialReason.QUOTA_EXHAUSTED)
            grant = minOf(grant, leftToday)
        }
        if (grant <= 0L) return ExtensionClaimResult.Denied(ExtensionDenialReason.QUOTA_EXHAUSTED)
        return ExtensionClaimResult.Allowed(grant)
    }
}
