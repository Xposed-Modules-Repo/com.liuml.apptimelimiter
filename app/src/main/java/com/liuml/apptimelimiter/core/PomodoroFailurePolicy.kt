package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ProtectionMode

/**
 * What both protection modes do when the pomodoro snapshot cannot be used.
 *
 * 此表是两模式共用的唯一口径，任何一侧想特例化都必须回来改这里。
 *
 * The two modes used to disagree in opposite directions: the Hook logged the read failure and
 * continued with the ordinary rules, while the accessibility controller kicked the user to the
 * launcher. Both are wrong as a general rule, because a pomodoro is an overlay on top of the
 * ordinary rules — losing it must never be stricter than those rules and must never be looser.
 */
enum class PomodoroFailure {
    /** The snapshot exists but could not be read at all. */
    SNAPSHOT_UNREADABLE,

    /** The snapshot was read but its lease has run out (older than the confirmation window). */
    SNAPSHOT_EXPIRED,

    /** No pomodoro has been confirmed for this session yet. */
    STATE_UNCONFIRMED,

    /** Wall clock and the snapshot's timestamps disagree beyond the accepted skew. */
    CLOCK_SKEW,
}

enum class PomodoroFallback {
    /** Ignore the pomodoro and evaluate the ordinary rules exactly as without one. */
    CONTINUE_NORMAL_RULES,

    /** Allow the app for now; reserved for a future product decision, never produced today. */
    ALLOW_TEMPORARILY,

    /** Block the app; reserved for a future product decision, never produced today. */
    BLOCK,
}

object PomodoroFailurePolicy {

    /**
     * Both modes always fall back to the ordinary rules. [mode] is part of the signature on
     * purpose: it forces every caller to state which mode it is, so a mode-specific branch cannot
     * be added silently in one of them.
     */
    @Suppress("UNUSED_PARAMETER")
    fun fallbackFor(failure: PomodoroFailure, mode: ProtectionMode): PomodoroFallback =
        PomodoroFallback.CONTINUE_NORMAL_RULES

    /**
     * A clock skew means the snapshot may be stale rather than absent: keep the ordinary rules and
     * ask the caller to refresh the snapshot instead of treating the pomodoro as gone.
     */
    fun requiresSnapshotRefresh(failure: PomodoroFailure): Boolean =
        failure == PomodoroFailure.CLOCK_SKEW

    /**
     * Only a snapshot that was read but could not be understood is worth one toast or diagnostic
     * line. An expired snapshot means we did not refresh it — the user did nothing wrong, and a
     * banner every time the app returns would be noise. A missing or unconfirmed pomodoro is silent.
     */
    fun shouldSurfaceToUser(failure: PomodoroFailure): Boolean =
        failure == PomodoroFailure.SNAPSHOT_UNREADABLE
}
