package com.liuml.apptimelimiter.core

/** Ordinary prompts use one draw per 24 hours and a 14-day interval after a prompt. */
internal object SupportPromptPolicy {
    private const val DAY_MILLIS = 24 * 60 * 60 * 1_000L

    fun canDraw(now: Long, lastPromptAt: Long, lastDrawAt: Long): Boolean =
        lastPromptAt > 0L &&
            now - lastPromptAt >= 14 * DAY_MILLIS &&
            now - lastDrawAt >= DAY_MILLIS
}
