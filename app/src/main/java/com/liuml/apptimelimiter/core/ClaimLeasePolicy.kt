package com.liuml.apptimelimiter.core

/**
 * Ownership lease of the restriction-UI slot, described only by what the decision needs.
 *
 * `savedElapsedMillis` is an elapsed-realtime stamp, so it is comparable only while `bootCount`
 * still matches the current boot; a restart resets the clock origin.
 */
data class ClaimLease(
    val holderPid: Int,
    val savedElapsedMillis: Long,
    val bootCount: Int?,
)

sealed interface ClaimDecision {
    /** The old holder cannot still be showing the page; the newcomer may take the slot. */
    data object TakeOver : ClaimDecision

    /** The old holder is this very process and its lease is still running. */
    data object Suppress : ClaimDecision
}

/**
 * Decides whether a claim may take over an existing restriction-UI lease.
 *
 * Kept pure so the rule can be unit-tested without SQLite, and so the store only reads the record
 * and applies the answer. Every "cannot prove the holder is alive" case resolves to [ClaimDecision.TakeOver]:
 * a stale lease silently closing the target app is worse than a duplicate page.
 */
object ClaimLeasePolicy {
    const val DEFAULT_LEASE_MILLIS = 600_000L

    fun decide(
        lease: ClaimLease?,
        currentPid: Int,
        nowElapsedMillis: Long,
        currentBootCount: Int?,
        leaseMillis: Long = DEFAULT_LEASE_MILLIS,
    ): ClaimDecision {
        if (lease == null) return ClaimDecision.TakeOver
        if (currentBootCount == null || currentBootCount < 0) return ClaimDecision.TakeOver
        if (lease.bootCount != currentBootCount) return ClaimDecision.TakeOver
        if (lease.holderPid != currentPid) return ClaimDecision.TakeOver
        // A saved stamp ahead of "now" means the clock origin moved under us; treat it as stale
        // instead of computing a negative age that would look alive forever.
        if (lease.savedElapsedMillis > nowElapsedMillis) return ClaimDecision.TakeOver
        val age = nowElapsedMillis - lease.savedElapsedMillis
        return if (age < leaseMillis) ClaimDecision.Suppress else ClaimDecision.TakeOver
    }
}
