package com.liuml.apptimelimiter.core

import java.time.LocalDate

data class ExtensionQuotaState(
    val dayToken: String = "",
    val dailyUsedCount: Int = 0,
    val freeUsedCount: Int = 0,
    val sessionId: String = "",
    val sessionUsedCount: Int = 0,
)

data class ExtensionQuotaDecision(
    val allowed: Boolean,
    val requiresAd: Boolean,
    val nextState: ExtensionQuotaState,
    val remainingCount: Int,
    val remainingSessionCount: Int,
    val remainingFreeCount: Int,
)

object ExtensionQuotaPolicy {
    const val DEFAULT_DAILY_LIMIT = 10
    const val DEFAULT_SESSION_LIMIT = 1
    const val DEFAULT_FREE_DAILY_LIMIT = 3
    const val MAX_DAILY_LIMIT = 10
    const val MAX_SESSION_LIMIT = DEFAULT_SESSION_LIMIT
    const val MAX_FREE_DAILY_LIMIT = 50

    fun normalizeDailyLimit(value: Int): Int =
        normalizeDailyLimit(value.toLong())

    fun normalizeDailyLimit(value: Long): Int =
        if (value <= 0) DEFAULT_DAILY_LIMIT else value.coerceAtMost(MAX_DAILY_LIMIT.toLong()).toInt()

    fun normalizeSessionLimit(@Suppress("UNUSED_PARAMETER") value: Int): Int =
        DEFAULT_SESSION_LIMIT

    /** Read-only presentation of the same decision used when consuming a slot. */
    fun preview(state: ExtensionQuotaState, day: String, session: String, dailyLimit: Int, sessionLimit: Int): ExtensionQuotaDecision {
        val result = claimFree(state, day, session, dailyLimit, sessionLimit, dailyLimit)
        return if (!result.allowed) result else result.copy(
            remainingCount = result.remainingCount + 1,
            remainingSessionCount = result.remainingSessionCount + 1,
            remainingFreeCount = result.remainingFreeCount + 1,
        )
    }

    /**
     * Free extensions are a fixed product rule, not a user preference. Retain the old
     * parameter only so restored backups and still-running Hook processes remain compatible.
     */
    fun normalizeFreeDailyLimit(@Suppress("UNUSED_PARAMETER") value: Int, dailyLimit: Int): Int =
        normalizeDailyLimit(dailyLimit)

    fun claimFree(
        state: ExtensionQuotaState,
        dayToken: String,
        sessionId: String,
        dailyLimit: Int,
    ): ExtensionQuotaDecision {
        return claim(
            state = state,
            dayToken = dayToken,
            sessionId = sessionId,
            dailyLimit = dailyLimit,
            sessionLimit = DEFAULT_SESSION_LIMIT,
            freeDailyLimit = DEFAULT_FREE_DAILY_LIMIT,
            rewarded = false,
        )
    }

    fun claimFree(
        state: ExtensionQuotaState,
        dayToken: String,
        sessionId: String,
        dailyLimit: Int,
        sessionLimit: Int,
        freeDailyLimit: Int,
    ): ExtensionQuotaDecision = claim(
        state, dayToken, sessionId, dailyLimit, sessionLimit, freeDailyLimit, rewarded = false,
    )

    fun claimRewarded(
        state: ExtensionQuotaState,
        dayToken: String,
        sessionId: String,
        dailyLimit: Int,
        sessionLimit: Int,
        freeDailyLimit: Int,
    ): ExtensionQuotaDecision = claim(
        state, dayToken, sessionId, dailyLimit, sessionLimit, freeDailyLimit, rewarded = true,
    )

    private fun claim(
        state: ExtensionQuotaState,
        dayToken: String,
        sessionId: String,
        dailyLimit: Int,
        sessionLimit: Int,
        freeDailyLimit: Int,
        rewarded: Boolean,
    ): ExtensionQuotaDecision {
        val daily = normalizeDailyLimit(dailyLimit)
        val session = normalizeSessionLimit(sessionLimit)
        val free = normalizeFreeDailyLimit(freeDailyLimit, daily)
        val today = runCatching { LocalDate.parse(dayToken) }.getOrNull()
            ?: return decision(false, false, state, daily, session, free)
        val highestDay = runCatching { LocalDate.parse(state.dayToken) }.getOrNull()
        // A rollback keeps the highest observed day and its counters. A new calendar
        // day resets only daily counters; the current usage round can cross midnight.
        val forDay = when {
            highestDay == null -> state.copy(dayToken = today.toString())
            today.isAfter(highestDay) -> state.copy(
                dayToken = today.toString(), dailyUsedCount = 0, freeUsedCount = 0,
            )
            else -> state
        }
        val current = if (forDay.sessionId == sessionId) forDay else forDay.copy(
            sessionId = sessionId,
            sessionUsedCount = 0,
        )
        if (current.dailyUsedCount >= daily || current.sessionUsedCount >= session) {
            return decision(false, false, current, daily, session, free)
        }
        // Legacy rewarded claims cannot create new allowances.
        if (rewarded) return decision(false, false, current, daily, session, free)
        val next = current.copy(
            dailyUsedCount = current.dailyUsedCount + 1,
            freeUsedCount = current.freeUsedCount + if (rewarded) 0 else 1,
            sessionUsedCount = current.sessionUsedCount + 1,
        )
        return decision(true, false, next, daily, session, free)
    }

    private fun decision(
        allowed: Boolean,
        requiresAd: Boolean,
        state: ExtensionQuotaState,
        dailyLimit: Int,
        sessionLimit: Int,
        freeLimit: Int,
    ) = ExtensionQuotaDecision(
        allowed = allowed,
        requiresAd = requiresAd,
        nextState = state,
        remainingCount = (dailyLimit - state.dailyUsedCount).coerceAtLeast(0),
        remainingSessionCount = (sessionLimit - state.sessionUsedCount).coerceAtLeast(0),
        remainingFreeCount = (freeLimit - state.freeUsedCount).coerceAtLeast(0),
    )
}
