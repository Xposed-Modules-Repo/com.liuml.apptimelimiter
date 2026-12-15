package com.liuml.apptimelimiter.core

/** Presentation ownership is separate from rule/quota ownership. */
enum class ControlPresentation { EMBEDDED_FIRST, EXTERNAL_COMPAT }
enum class ControlActionResult { SUCCESS, STATE_CHANGED, WAIT_PENDING, QUOTA_EXHAUSTED, EXPIRED, UNAVAILABLE }

data class ControlPresentationState(
    val sessionId: String,
    val external: Boolean = false,
    val reattachCount: Int = 0,
) {
    fun fallback() = copy(external = true)
    fun reattach(): ControlPresentationState = if (reattachCount == 0 && !external) copy(reattachCount = 1) else fallback()
}

/** A view owner is disposable; deadlines and quota ownership belong to this identity. */
data class ControlSessionIdentity(
    val packageName: String,
    val sessionId: String,
    val ruleVersion: Long,
    val groupId: String,
    val groupVersion: Long,
    val modeGeneration: Long,
)

enum class ControlPhase { WAITING, PLANNING, QUOTA, COOLDOWN, SCHEDULE, FOCUS, UNAVAILABLE }

object ControlVisibilityPolicy {
    const val CONFIRM_MILLIS = 2_000L
    enum class Decision { SUSPEND, WAIT, VISIBLE, REATTACH, FALLBACK }
    fun decide(foreground: Boolean, verificationHandoff: Boolean, attached: Boolean,
        visible: Boolean, wasAttached: Boolean, reattachCount: Int, waitedMillis: Long): Decision = when {
        !foreground || verificationHandoff -> Decision.SUSPEND
        !attached && wasAttached -> if (reattachCount == 0) Decision.REATTACH else Decision.FALLBACK
        visible -> Decision.VISIBLE
        waitedMillis >= CONFIRM_MILLIS -> Decision.FALLBACK
        else -> Decision.WAIT
    }
}

object PomodoroSnapshotLeasePolicy {
    const val MAX_OFFLINE_MILLIS = 120_000L
    fun deadline(confirmedAt: Long, phaseEnd: Long): Long =
        minOf(phaseEnd, if (confirmedAt > Long.MAX_VALUE - MAX_OFFLINE_MILLIS) Long.MAX_VALUE else confirmedAt + MAX_OFFLINE_MILLIS)
    fun valid(now: Long, confirmedAt: Long, confirmedBoot: Int, currentBoot: Int, phaseEnd: Long): Boolean =
        confirmedAt >= 0L && confirmedBoot >= 0 && confirmedBoot == currentBoot &&
            now >= confirmedAt && now < deadline(confirmedAt, phaseEnd)
}

object DailyGateCountPolicy {
    data class State(val day: String, val count: Long)
    fun current(old: State?, today: String): State = when {
        old == null || java.time.LocalDate.parse(today).isAfter(java.time.LocalDate.parse(old.day)) -> State(today, 0L)
        else -> old.copy(count = old.count.coerceIn(0L, Int.MAX_VALUE.toLong()))
    }
    fun completed(old: State?, today: String): State = current(old, today).let {
        it.copy(count = (it.count + 1L).coerceAtMost(Int.MAX_VALUE.toLong()))
    }
}
