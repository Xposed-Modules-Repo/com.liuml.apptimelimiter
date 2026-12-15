package com.liuml.apptimelimiter.core

enum class PomodoroPhase { FOCUS, SHORT_BREAK, LONG_BREAK }

data class PomodoroConfig(
    val focusMinutes: Int = 25,
    val shortBreakMinutes: Int = 5,
    val longBreakMinutes: Int = 15,
    val longBreakInterval: Int = 4,
    val excludedPackages: Set<String> = emptySet(),
) {
    fun isValid(): Boolean = focusMinutes in 1..180 && shortBreakMinutes in 1..60 &&
        longBreakMinutes in 1..120 && longBreakInterval in 2..12 &&
        excludedPackages.size <= MAX_EXCLUSIONS && excludedPackages.all(PackageNamePolicy::isValid)

    fun normalized(): PomodoroConfig = copy(
        focusMinutes = focusMinutes.coerceIn(1, 180),
        shortBreakMinutes = shortBreakMinutes.coerceIn(1, 60),
        longBreakMinutes = longBreakMinutes.coerceIn(1, 120),
        longBreakInterval = longBreakInterval.coerceIn(2, 12),
        excludedPackages = excludedPackages.filter(PackageNamePolicy::isValid).take(MAX_EXCLUSIONS).toSet(),
    )

    companion object { const val MAX_EXCLUSIONS = 2_000 }
}

data class PomodoroState(
    val active: Boolean = false,
    val phase: PomodoroPhase = PomodoroPhase.FOCUS,
    val completedFocusRounds: Int = 0,
    val generation: Long = 0,
    val runId: String = "",
    val config: PomodoroConfig = PomodoroConfig(),
    val phaseStartElapsed: Long = 0,
    val phaseEndElapsed: Long = 0,
    val phaseStartWall: Long = 0,
    val phaseEndWall: Long = 0,
    val bootCount: Int = -1,
    val lastObservedWall: Long = 0,
    /** Target-cache lease only. The manager's runtime serializer intentionally omits it. */
    val snapshotConfirmedElapsed: Long = -1,
    val snapshotConfirmedBoot: Int = -1,
)

data class PomodoroClock(val elapsedMillis: Long, val wallMillis: Long, val bootCount: Int)

data class PomodoroTransition(val state: PomodoroState, val changedStages: Int, val clockRollback: Boolean = false)

/** A delivered alarm may act only on the active run and elapsed deadline it was scheduled for. */
internal data class PomodoroAlarmKey(val runId: String, val generation: Long, val phaseEndElapsed: Long) {
    fun matches(state: PomodoroState): Boolean = state.active && runId.isNotEmpty() &&
        runId == state.runId && generation == state.generation && phaseEndElapsed == state.phaseEndElapsed

    companion object {
        fun from(state: PomodoroState) = PomodoroAlarmKey(state.runId, state.generation, state.phaseEndElapsed)
    }
}

object PomodoroPolicy {
    fun start(config: PomodoroConfig, clock: PomodoroClock, previousGeneration: Long): PomodoroState {
        require(config.isValid())
        val duration = config.focusMinutes * MILLIS_PER_MINUTE
        return PomodoroState(
            active = true, phase = PomodoroPhase.FOCUS, completedFocusRounds = 0,
            generation = previousGeneration + 1, runId = java.util.UUID.randomUUID().toString(),
            config = config, phaseStartElapsed = clock.elapsedMillis,
            phaseEndElapsed = clock.elapsedMillis + duration,
            phaseStartWall = clock.wallMillis, phaseEndWall = clock.wallMillis + duration,
            bootCount = clock.bootCount, lastObservedWall = clock.wallMillis,
        )
    }

    fun stop(state: PomodoroState): PomodoroState = state.copy(
        active = false, generation = state.generation + 1, runId = "",
    )

    fun reconcile(state: PomodoroState, clock: PomodoroClock): PomodoroTransition {
        if (!state.active) return PomodoroTransition(state, 0)
        var current = state
        var stages = 0
        val rebooted = !sameBoot(state, clock)
        if (rebooted) {
            if (clock.wallMillis < state.lastObservedWall) {
                val fresh = withFreshStage(current.copy(generation = current.generation + 1), clock, current.phase)
                return PomodoroTransition(fresh, 0, clockRollback = true)
            }
            // Preserve overdue boundaries: clamping to zero would restart catch-up at boot
            // and silently discard all stages elapsed while the device was powered off.
            val remaining = state.phaseEndWall - clock.wallMillis
            current = state.copy(
                phaseStartElapsed = clock.elapsedMillis + (state.phaseStartWall - clock.wallMillis),
                phaseEndElapsed = clock.elapsedMillis + remaining,
                bootCount = clock.bootCount,
                lastObservedWall = clock.wallMillis,
            )
        }
        while (current.phase != PomodoroPhase.FOCUS && clock.elapsedMillis >= current.phaseEndElapsed && stages < 4) {
            current = nextStage(current, clockAtStageEnd(current))
            stages++
        }
        if (current.phase == PomodoroPhase.FOCUS && clock.elapsedMillis >= current.phaseEndElapsed) {
            val cycleDuration = fullCycleDuration(current.config)
            val cycles = ((clock.elapsedMillis - current.phaseStartElapsed) / cycleDuration).coerceAtLeast(0L)
            if (cycles > 0L) {
                val elapsedShift = cycles * cycleDuration
                val stageShift = cycles * current.config.longBreakInterval * 2L
                current = current.copy(
                    completedFocusRounds = (current.completedFocusRounds.toLong() + cycles * current.config.longBreakInterval)
                        .coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    generation = if (Long.MAX_VALUE - current.generation < stageShift) Long.MAX_VALUE
                        else current.generation + stageShift,
                    phaseStartElapsed = current.phaseStartElapsed + elapsedShift,
                    phaseEndElapsed = current.phaseStartElapsed + elapsedShift + current.config.focusMinutes * MILLIS_PER_MINUTE,
                    phaseStartWall = current.phaseStartWall + elapsedShift,
                    phaseEndWall = current.phaseStartWall + elapsedShift + current.config.focusMinutes * MILLIS_PER_MINUTE,
                )
                stages = (stages.toLong() + stageShift).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            }
        }
        var residualStages = 0
        while (current.active && clock.elapsedMillis >= current.phaseEndElapsed && residualStages < MAX_CATCH_UP_STAGES) {
            current = nextStage(current, clockAtStageEnd(current))
            residualStages++
            stages = (stages.toLong() + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        if (current.active && clock.elapsedMillis >= current.phaseEndElapsed) {
            current = withFreshStage(current, clock, current.phase)
        }
        // Elapsed time alone advances stages. Checkpoint an observed wall-clock adjustment
        // against that same progress so a later reboot cannot count the adjustment again.
        // Ignore sub-second sampling jitter to avoid a database write on every read.
        val alignedStartWall = clock.wallMillis - (clock.elapsedMillis - current.phaseStartElapsed)
        val wallShift = alignedStartWall - current.phaseStartWall
        if (stages > 0 || rebooted || wallShift > WALL_CLOCK_JITTER_MILLIS || wallShift < -WALL_CLOCK_JITTER_MILLIS) {
            current = current.copy(
                phaseStartWall = alignedStartWall,
                phaseEndWall = clock.wallMillis + (current.phaseEndElapsed - clock.elapsedMillis),
                lastObservedWall = clock.wallMillis,
            )
        }
        return PomodoroTransition(current, stages)
    }

    fun remainingMillis(state: PomodoroState, clock: PomodoroClock): Long = if (!state.active) 0L else
        if (sameBoot(state, clock)) (state.phaseEndElapsed - clock.elapsedMillis).coerceAtLeast(0L)
        else (state.phaseEndWall - clock.wallMillis).coerceAtLeast(0L)

    fun blocksApps(state: PomodoroState, packageName: String, controlled: Boolean): Boolean =
        state.active && state.phase == PomodoroPhase.FOCUS && controlled &&
            packageName !in state.config.excludedPackages

    private fun nextStage(state: PomodoroState, boundary: PomodoroClock): PomodoroState {
        val phase: PomodoroPhase
        val rounds: Int
        when (state.phase) {
            PomodoroPhase.FOCUS -> {
                rounds = (state.completedFocusRounds.toLong() + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                phase = if (rounds % state.config.longBreakInterval == 0) PomodoroPhase.LONG_BREAK else PomodoroPhase.SHORT_BREAK
            }
            PomodoroPhase.SHORT_BREAK, PomodoroPhase.LONG_BREAK -> {
                rounds = state.completedFocusRounds
                phase = PomodoroPhase.FOCUS
            }
        }
        val next = state.copy(phase = phase, completedFocusRounds = rounds, generation = state.generation + 1)
        return withFreshStage(next, boundary, phase)
    }

    private fun withFreshStage(state: PomodoroState, clock: PomodoroClock, phase: PomodoroPhase): PomodoroState {
        val duration = duration(state, phase)
        return state.copy(
            phase = phase, phaseStartElapsed = clock.elapsedMillis, phaseEndElapsed = clock.elapsedMillis + duration,
            phaseStartWall = clock.wallMillis, phaseEndWall = clock.wallMillis + duration,
            bootCount = clock.bootCount, lastObservedWall = clock.wallMillis,
        )
    }

    private fun clockAtStageEnd(state: PomodoroState) = PomodoroClock(
        state.phaseEndElapsed, state.phaseEndWall, state.bootCount,
    )

    private fun duration(state: PomodoroState, phase: PomodoroPhase = state.phase): Long = when (phase) {
        PomodoroPhase.FOCUS -> state.config.focusMinutes
        PomodoroPhase.SHORT_BREAK -> state.config.shortBreakMinutes
        PomodoroPhase.LONG_BREAK -> state.config.longBreakMinutes
    } * MILLIS_PER_MINUTE

    private fun sameBoot(state: PomodoroState, clock: PomodoroClock): Boolean =
        state.bootCount == clock.bootCount && clock.elapsedMillis >= state.phaseStartElapsed

    private fun fullCycleDuration(config: PomodoroConfig): Long =
        config.longBreakInterval.toLong() * config.focusMinutes * MILLIS_PER_MINUTE +
            (config.longBreakInterval - 1L) * config.shortBreakMinutes * MILLIS_PER_MINUTE +
            config.longBreakMinutes * MILLIS_PER_MINUTE

    private const val MILLIS_PER_MINUTE = 60_000L
    private const val WALL_CLOCK_JITTER_MILLIS = 1_000L
    private const val MAX_CATCH_UP_STAGES = 20_000
}
