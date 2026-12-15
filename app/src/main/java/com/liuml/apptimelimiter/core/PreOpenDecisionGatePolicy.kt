package com.liuml.apptimelimiter.core

/** Pure policy for the decision shown before a fresh usage round starts. */
object PreOpenDecisionGatePolicy {
    const val MIN_WAIT_SECONDS = 0L
    const val MAX_WAIT_SECONDS = 300L
    const val DEFAULT_WAIT_SECONDS = 10L
    const val DEFAULT_STEP_SECONDS = 5L
    const val DEFAULT_MAX_SECONDS = 60L

    data class Config(
        val sessionPlanningEnabled: Boolean,
        val preOpenWaitEnabled: Boolean,
        val preOpenWaitSeconds: Long,
        val escalationEnabled: Boolean,
        val stepSeconds: Long,
        val maxWaitSeconds: Long,
        val allowSkip: Boolean = true,
    ) {
        val enabled: Boolean get() = sessionPlanningEnabled || preOpenWaitEnabled
    }

    data class GateState(
        val sessionId: String,
        val shown: Boolean = false,
        val confirmed: Boolean = false,
        val cancelled: Boolean = false,
    )

    fun waitSeconds(config: Config, priorOpenCount: Long): Long {
        if (!config.preOpenWaitEnabled) return 0L
        val base = config.preOpenWaitSeconds.coerceIn(MIN_WAIT_SECONDS, MAX_WAIT_SECONDS)
        if (!config.escalationEnabled) return base
        val step = config.stepSeconds.coerceAtLeast(0L)
        val max = config.maxWaitSeconds.coerceIn(base, MAX_WAIT_SECONDS)
        val additions = step.coerceAtMost(MAX_WAIT_SECONDS).let { value ->
            runCatching { Math.multiplyExact(value, priorOpenCount.coerceAtLeast(0L)) }
                .getOrDefault(MAX_WAIT_SECONDS)
        }
        return (base + additions).coerceAtMost(max).coerceAtMost(MAX_WAIT_SECONDS)
    }

    fun canShow(
        config: Config,
        isNewRound: Boolean,
        blocked: Boolean,
        providerValid: Boolean,
        state: GateState?,
    ): Boolean = config.enabled && isNewRound && !blocked && providerValid &&
        state?.let { !it.shown && !it.confirmed && !it.cancelled } != false

    fun canConfirm(
        config: Config,
        blocked: Boolean,
        providerValid: Boolean,
        waitCompleted: Boolean,
        state: GateState,
    ): Boolean = config.enabled && !blocked && providerValid && waitCompleted &&
        state.shown && !state.confirmed && !state.cancelled

    fun confirm(state: GateState): GateState = state.copy(confirmed = true)
    fun cancel(state: GateState): GateState = state.copy(cancelled = true)
}

object PreOpenWaitPolicy {
    fun deadlineElapsedMillis(startElapsedMillis: Long, waitSeconds: Long): Long =
        startElapsedMillis + waitSeconds.coerceIn(0L, PreOpenDecisionGatePolicy.MAX_WAIT_SECONDS) * 1000L

    fun isComplete(deadlineElapsedMillis: Long, nowElapsedMillis: Long): Boolean =
        nowElapsedMillis >= deadlineElapsedMillis

    fun remainingSeconds(createdElapsedMillis: Long, waitSeconds: Long, nowElapsedMillis: Long): Long {
        if (createdElapsedMillis < 0L || nowElapsedMillis < createdElapsedMillis) return waitSeconds
            .coerceIn(0L, PreOpenDecisionGatePolicy.MAX_WAIT_SECONDS)
        val duration = waitSeconds.coerceIn(0L, PreOpenDecisionGatePolicy.MAX_WAIT_SECONDS) * 1000L
        val elapsed = nowElapsedMillis - createdElapsedMillis
        val remaining = (duration - elapsed).coerceAtLeast(0L)
        return remaining / 1000L + if (remaining % 1000L > 0L) 1L else 0L
    }
}

object PreOpenGateSessionPolicy {
    fun newSessionId(packageName: String, processId: Int, generation: Long): String =
        "$packageName:$processId:$generation"

    fun shouldStartNewRound(
        hasActiveRound: Boolean,
        processRestarted: Boolean,
        restCompleted: Boolean,
    ): Boolean = !hasActiveRound || processRestarted || restCompleted
}
