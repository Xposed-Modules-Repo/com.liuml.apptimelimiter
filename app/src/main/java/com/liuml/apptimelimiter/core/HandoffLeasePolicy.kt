package com.liuml.apptimelimiter.core

/**
 * A hand-off lease: "the target was paused because 时停 put a decision page on top, not because the
 * user left".
 *
 * Why a lease and not the boolean the hook has today (A2 R2): `preOpenGateHandoffActive` is only
 * ever written — true at launch, false when the page returns — and never read by the leave path. A
 * boolean also has no way out: if the page process dies, the user force-stops 时停, or the return
 * path takes a different branch, `true` stays forever and the target stops being counted as left,
 * i.e. the daily allowance is spent for free. The lease fixes both: it is read by the leave path,
 * and it expires on its own.
 *
 * `startedAtElapsedMillis` is elapsed realtime, not wall clock: the user changing the system clock
 * must not change this judgement (A2 §2.1).
 */
data class HandoffLease(
    /** The pre-open gate token; a page opened for ticket A cannot extend ticket B's lease. */
    val token: String,
    /** Elapsed-realtime stamp of the moment the page was started. */
    val startedAtElapsedMillis: Long,
    /** Frozen when the lease is created; a mid-flight rule refresh may not widen it. */
    val ttlMillis: Long,
    /** Diagnostic only: the gate wait that produced this lease, 0..300. */
    val waitSeconds: Long = 0L,
    /** Set once the page reports its visibility receipt; diagnostic for the grey rollout. */
    val visibleConfirmed: Boolean = false,
)

/**
 * Why a lease stopped holding. [settlesLeave] is the load-bearing part: only a real departure may
 * commit the foreground segment, and a consumed token is a normal return, not a departure.
 */
enum class HandoffReleaseReason(val diagnostic: String, val settlesLeave: Boolean) {
    /** No lease exists. Not an expiry: the caller must fall through to the normal resume path. */
    ABSENT("absent", false),

    /** The page returned and its token was consumed: the target never left. */
    TOKEN_CONSUMED("token_consumed", false),

    /** The page never came back within the lease; settle as a real departure (fail-closed). */
    TTL_EXPIRED("ttl_expired", true),

    /** Another package is on top while the lease is still running: the user really left. */
    FOREGROUND_CHANGED("foreground_changed", true),
}

sealed interface HandoffDecision {
    /** Keep exempting the pause; [remainingMillis] is what the diagnostic line should print. */
    data class Hold(val remainingMillis: Long) : HandoffDecision

    /** Stop exempting. [HandoffReleaseReason.settlesLeave] says whether to commit the segment. */
    data class Release(val reason: HandoffReleaseReason) : HandoffDecision {
        val settlesLeave: Boolean get() = reason.settlesLeave
    }
}

/**
 * Decides whether a hand-off lease still explains why the target is paused.
 *
 * TTL rule (A2 §2.1): `clamp(waitSeconds * 1000 + 15_000, 60_000, 360_000)`. The 15 s is the user's
 * decision time; the 60 s floor covers the shortest wait; the 360 s cap means a broken configuration
 * cannot create an unbounded exemption.
 *
 * Expiry direction is deliberate and must not be "optimised" away: **an expired lease settles as a
 * real departure**. Missing a departure lets the user spend allowance for free, which is the
 * expensive mistake; counting one extra departure costs a few minutes of allowance. Same direction as
 * the fail-closed exit path (A2 D-1).
 *
 * Not modelled here: how the receipt is delivered, and how the lease is stored. This object only
 * answers "does this pause still count as ours".
 */
object HandoffLeasePolicy {
    /** Floor of the lease: shorter than this and a slow page start would settle a false departure. */
    const val MIN_TTL_MILLIS: Long = 60_000L

    /** Ceiling: 300 s wait + 60 s decision; a misconfigured wait cannot buy a longer exemption. */
    const val CAP_TTL_MILLIS: Long = 360_000L

    /** Extra time granted on top of the configured wait for the user to decide. */
    const val DECISION_GRACE_MILLIS: Long = 15_000L

    /** The gate wait is configured in 0..300 s; anything else is clamped, not trusted. */
    const val MAX_WAIT_SECONDS: Long = 300L

    /** `clamp(wait * 1000 + 15_000, 60_000, 360_000)`; negative waits are a configuration bug. */
    fun ttlMillis(waitSeconds: Long): Long {
        // Clamping the wait before the multiplication keeps the arithmetic overflow-free; clamping
        // the result afterwards is what makes [CAP_TTL_MILLIS] a real ceiling rather than a comment.
        val wait = waitSeconds.coerceIn(0L, CAP_TTL_MILLIS)
        return (wait * 1_000L + DECISION_GRACE_MILLIS).coerceIn(MIN_TTL_MILLIS, CAP_TTL_MILLIS)
    }

    /** Builds a lease with the TTL frozen at creation time. */
    fun lease(
        token: String,
        startedAtElapsedMillis: Long,
        waitSeconds: Long,
        visibleConfirmed: Boolean = false,
    ): HandoffLease = HandoffLease(
        token = token,
        startedAtElapsedMillis = startedAtElapsedMillis,
        ttlMillis = ttlMillis(waitSeconds),
        waitSeconds = waitSeconds.coerceIn(0L, MAX_WAIT_SECONDS),
        visibleConfirmed = visibleConfirmed,
    )

    /**
     * @param lease the live lease, or `null` when the hook has none.
     * @param nowElapsedMillis `SystemClock.elapsedRealtime()` from the caller.
     * @param currentPackage the package the lease was created for (the target being gated).
     * @param foregroundPackage the package the caller believes is on top *inside the target*: when
     *   the decision page is known to be above the target, pass `currentPackage`.
     */
    fun decide(
        lease: HandoffLease?,
        nowElapsedMillis: Long,
        currentPackage: String,
        foregroundPackage: String,
    ): HandoffDecision {
        if (lease == null) return HandoffDecision.Release(HandoffReleaseReason.ABSENT)

        // Expiry is checked before anything else: an expired lease must not be revived by a
        // foreground coincidence, and it never becomes "still holding" again.
        val age = nowElapsedMillis - lease.startedAtElapsedMillis
        if (age >= lease.ttlMillis) return HandoffDecision.Release(HandoffReleaseReason.TTL_EXPIRED)

        // elapsedRealtime must not go backwards; if it does, err on the side of keeping the pause
        // explained (the alternative is a false departure on a device that just rebooted the clock).
        if (age < 0L) return HandoffDecision.Hold(lease.ttlMillis)

        if (!foregroundPackage.equals(currentPackage, ignoreCase = false)) {
            return HandoffDecision.Release(HandoffReleaseReason.FOREGROUND_CHANGED)
        }

        return HandoffDecision.Hold(lease.ttlMillis - age)
    }

    /** The page returned and its token was consumed: hold nothing, settle nothing. */
    fun consumed(): HandoffDecision = HandoffDecision.Release(HandoffReleaseReason.TOKEN_CONSUMED)
}
