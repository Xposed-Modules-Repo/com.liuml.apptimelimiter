package com.liuml.apptimelimiter.core

enum class ChildLockTrigger {
    APP_DAILY,
    GROUP_DAILY,
    APP_PER_LAUNCH,
    GROUP_PER_LAUNCH,
    SCHEDULE,
    COOLDOWN,
    SESSION_PLAN,
}

object ChildLockTriggerPolicy {
    fun supportsTemporaryOverride(trigger: ChildLockTrigger): Boolean = when (trigger) {
        ChildLockTrigger.APP_DAILY,
        ChildLockTrigger.GROUP_DAILY,
        ChildLockTrigger.APP_PER_LAUNCH,
        ChildLockTrigger.GROUP_PER_LAUNCH,
        ChildLockTrigger.SCHEDULE,
        ChildLockTrigger.COOLDOWN,
        ChildLockTrigger.SESSION_PLAN,
        -> true
    }
}

data class PinAttemptState(
    val failedAttempts: Int = 0,
    /** Legacy wall deadline remains readable by existing manager code and migrations. */
    val lockoutUntilMillis: Long = 0L,
    val lockoutStartedWallMillis: Long = 0L,
    val lockoutStartedElapsedMillis: Long = -1L,
    val lockoutUntilElapsedMillis: Long = -1L,
    val lockoutBootCount: Int = -1,
)

data class PinAttemptClock(val elapsedMillis: Long, val wallMillis: Long, val bootCount: Int)

data class PinAttemptDecision(
    val state: PinAttemptState,
    val accepted: Boolean,
    val locked: Boolean,
    val remainingMillis: Long,
)

object PinAttemptPolicy {
    fun evaluate(
        state: PinAttemptState,
        pinMatches: Boolean,
        nowMillis: Long,
    ): PinAttemptDecision = evaluate(state, pinMatches, PinAttemptClock(-1L, nowMillis, -1))

    fun evaluate(
        state: PinAttemptState,
        pinMatches: Boolean,
        clock: PinAttemptClock,
    ): PinAttemptDecision {
        val normalizedState = normalize(state, clock)
        val remaining = wallRemaining(normalizedState.lockoutUntilMillis, clock.wallMillis)
        if (remaining > 0L) {
            return PinAttemptDecision(
                normalizedState,
                accepted = false,
                locked = true,
                remaining,
            )
        }
        if (pinMatches) {
            return PinAttemptDecision(PinAttemptState(), accepted = true, locked = false, 0L)
        }
        val failures = (normalizedState.failedAttempts + 1).coerceAtMost(MAX_FAILURES)
        val delay = lockoutMillis(failures)
        val updated = PinAttemptState(
            failedAttempts = failures,
            lockoutUntilMillis = if (delay > 0L) safeAdd(clock.wallMillis.coerceAtLeast(0L), delay) else 0L,
            lockoutStartedWallMillis = if (delay > 0L) clock.wallMillis.coerceAtLeast(0L) else 0L,
            lockoutStartedElapsedMillis = if (delay > 0L && clock.hasBootIdentity()) clock.elapsedMillis else -1L,
            lockoutUntilElapsedMillis = if (delay > 0L && clock.hasBootIdentity()) safeAdd(clock.elapsedMillis, delay) else -1L,
            lockoutBootCount = if (delay > 0L && clock.hasBootIdentity()) clock.bootCount else -1,
        )
        return PinAttemptDecision(
            state = updated,
            accepted = false,
            locked = delay > 0L,
            remainingMillis = delay,
        )
    }

    fun normalize(state: PinAttemptState, nowMillis: Long): PinAttemptState =
        normalize(state, PinAttemptClock(-1L, nowMillis, -1))

    /** The caller persists a restored anchor before accepting any further PIN attempt. */
    fun normalize(state: PinAttemptState, clock: PinAttemptClock): PinAttemptState {
        val failures = state.failedAttempts.coerceIn(0, MAX_FAILURES)
        val duration = lockoutMillis(failures)
        if (state.lockoutUntilMillis <= 0L || duration == 0L) return PinAttemptState(failures)
        val wall = clock.wallMillis.coerceAtLeast(0L)
        val sameBoot = clock.hasBootIdentity() && state.lockoutBootCount == clock.bootCount &&
            state.lockoutStartedElapsedMillis >= 0L && clock.elapsedMillis >= state.lockoutStartedElapsedMillis &&
            state.lockoutUntilElapsedMillis >= state.lockoutStartedElapsedMillis &&
            state.lockoutUntilElapsedMillis - state.lockoutStartedElapsedMillis <= duration
        if (sameBoot) {
            val remaining = (state.lockoutUntilElapsedMillis - clock.elapsedMillis).coerceAtLeast(0L)
            if (remaining == 0L) return PinAttemptState(failures)
            return state.copy(
                failedAttempts = failures,
                lockoutUntilMillis = safeAdd(wall, remaining),
                lockoutStartedWallMillis = (wall - (clock.elapsedMillis - state.lockoutStartedElapsedMillis)).coerceAtLeast(0L),
            )
        }
        // Legacy data and a different/unknown boot cannot establish elapsed continuity.
        // Restore no more than the original penalty; a known rollback gets that bounded
        // penalty once. Persisting the new anchor makes subsequent reads monotonic.
        val remaining = if (wall < state.lockoutStartedWallMillis) duration else
            wallRemaining(state.lockoutUntilMillis, wall).coerceAtMost(duration)
        if (remaining == 0L) return PinAttemptState(failures)
        return state.copy(
            failedAttempts = failures,
            lockoutUntilMillis = safeAdd(wall, remaining),
            lockoutStartedWallMillis = if (clock.hasBootIdentity()) wall else state.lockoutStartedWallMillis,
            lockoutStartedElapsedMillis = if (clock.hasBootIdentity()) clock.elapsedMillis else -1L,
            lockoutUntilElapsedMillis = if (clock.hasBootIdentity()) safeAdd(clock.elapsedMillis, remaining) else -1L,
            lockoutBootCount = if (clock.hasBootIdentity()) clock.bootCount else -1,
        )
    }

    fun remainingMillis(state: PinAttemptState, nowMillis: Long): Long =
        remainingMillis(state, PinAttemptClock(-1L, nowMillis, -1))

    fun remainingMillis(state: PinAttemptState, clock: PinAttemptClock): Long =
        wallRemaining(normalize(state, clock).lockoutUntilMillis, clock.wallMillis)

    private fun wallRemaining(until: Long, now: Long): Long = (until - now.coerceAtLeast(0L)).coerceAtLeast(0L)

    private fun PinAttemptClock.hasBootIdentity(): Boolean = elapsedMillis >= 0L && bootCount >= 0

    private fun lockoutMillis(failures: Int): Long = when (failures) {
        in 0..4 -> 0L
        5 -> 30_000L
        6 -> 60_000L
        7 -> 5 * 60_000L
        else -> MAX_LOCKOUT_MILLIS
    }

    private fun safeAdd(left: Long, right: Long): Long =
        if (Long.MAX_VALUE - left < right) Long.MAX_VALUE else left + right

    private const val MAX_FAILURES = 1_000_000
    private const val MAX_LOCKOUT_MILLIS = 15 * 60_000L
}

data class TemporaryOverrideIdentity(
    val packageName: String,
    val processSessionId: String,
    val ruleVersion: Long,
    val groupVersion: Long,
    val protectionModeGeneration: Long,
)

data class TemporaryParentOverride(
    val identity: TemporaryOverrideIdentity,
    val grantedAtElapsedMillis: Long,
    val expiresAtElapsedMillis: Long,
    val pendingDurationMillis: Long = 0L,
    val pendingQuotaDay: String = "",
    // Identifies this in-memory reservation across READ and ACTIVATE. It is not an authorization.
    internal val activationBinding: String = "",
)

object ParentOverrideDurationPolicy {
    const val MIN_MINUTES = 1
    const val MAX_MINUTES = 60
    const val DEFAULT_MINUTES = 5

    fun normalizeMinutes(minutes: Int): Int = minutes.coerceIn(MIN_MINUTES, MAX_MINUTES)

    fun durationMillis(minutes: Int): Long = normalizeMinutes(minutes) * 60_000L
}

object TemporaryParentOverridePolicy {
    fun isValid(
        granted: TemporaryParentOverride,
        current: TemporaryOverrideIdentity,
        screenInteractive: Boolean,
        nowElapsedMillis: Long,
    ): Boolean =
        nowElapsedMillis >= granted.grantedAtElapsedMillis &&
        nowElapsedMillis < granted.expiresAtElapsedMillis &&
        granted.identity.packageName.isNotBlank() &&
        granted.identity.packageName == current.packageName &&
        granted.identity.ruleVersion == current.ruleVersion &&
        granted.identity.groupVersion == current.groupVersion &&
        granted.identity.protectionModeGeneration == current.protectionModeGeneration

    fun remainingMillis(
        granted: TemporaryParentOverride,
        current: TemporaryOverrideIdentity,
        screenInteractive: Boolean,
        nowElapsedMillis: Long,
    ): Long = if (isValid(granted, current, screenInteractive, nowElapsedMillis)) {
        (granted.expiresAtElapsedMillis - nowElapsedMillis).coerceAtLeast(0L)
    } else {
        0L
    }
}

object ManagerUnlockSessionPolicy {
    const val BACKGROUND_GRACE_MILLIS = 30_000L

    fun remainsUnlocked(
        unlocked: Boolean,
        backgroundStartedAtElapsedMillis: Long?,
        nowElapsedMillis: Long,
    ): Boolean {
        if (!unlocked) return false
        val started = backgroundStartedAtElapsedMillis ?: return true
        return nowElapsedMillis - started <= BACKGROUND_GRACE_MILLIS
    }
}

object ParentControlSessionPolicy {
    /** A verified grant may be read after the original target already resumed. */
    fun isMatchingGrantedReturn(originTask: Int, resumedTask: Int, resumedAndAlive: Boolean): Boolean =
        originTask >= 0 && originTask == resumedTask && resumedAndAlive

    /** Allows a read-only Provider probe when resuming the task covered by the confirmed page. */
    fun isTaskRestrictionReturn(
        resumedTask: Int,
        coveredTask: Int,
        pageVisible: Boolean,
        pageKey: String?,
        restriction: String?,
        visibleRestriction: String,
    ): Boolean = resumedTask >= 0 && resumedTask == coveredTask && pageVisible &&
        !restriction.isNullOrBlank() && pageKey == "restriction:$restriction" &&
        visibleRestriction == restriction

    fun ownsSessionUi(
        authenticationPending: Boolean,
        overrideAwaitingResume: Boolean,
        overrideActive: Boolean,
    ): Boolean = authenticationPending || overrideAwaitingResume || overrideActive
}

/** Validates the system-supplied caller before a foreground bootstrap restores provider access. */
object ParentAuthBootstrapPolicy {
    fun isAllowed(
        callingPackage: String?,
        requestedPackage: String?,
        ownPackage: String,
        configuredPackages: Set<String>,
    ): Boolean {
        val caller = callingPackage.orEmpty()
        val requested = requestedPackage.orEmpty()
        return PackageNamePolicy.isValid(caller) &&
            caller == requested &&
            caller != ownPackage &&
            caller in configuredPackages
    }
}
