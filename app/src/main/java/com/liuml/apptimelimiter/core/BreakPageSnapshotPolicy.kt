package com.liuml.apptimelimiter.core

/**
 * Combines the break page's launch-time facts with the provider snapshot.
 *
 * The page is launched by the target process and later re-reads the authority on a timer. Two
 * rules keep it from ending a restriction that still applies:
 * - a cooldown is an absolute deadline, so the latest known deadline wins regardless of edits;
 * - a reached quota stays reached after an edit, because the provider persisted the incident that
 *   started it while the page's own counters only cover the current process.
 */
object BreakPageSnapshotPolicy {
    fun effectiveCooldownEndMillis(
        configuredCooldown: Boolean,
        incomingEndMillis: Long,
        sharedEndMillis: Long,
        snapshotEndMillis: Long,
    ): Long {
        if (!configuredCooldown) return maxOf(sharedEndMillis.coerceAtLeast(0L), snapshotEndMillis.coerceAtLeast(0L))
        return maxOf(
            incomingEndMillis.coerceAtLeast(0L),
            sharedEndMillis.coerceAtLeast(0L),
            snapshotEndMillis.coerceAtLeast(0L),
        )
    }

    fun mergeReachedKinds(
        incoming: Set<QuotaKind>,
        snapshot: Set<QuotaKind>,
    ): Set<QuotaKind> = if (snapshot.isEmpty()) incoming else incoming + snapshot

    /**
     * Control-semantic revision, falling back to the edit counter for bundles written by older
     * builds (and for the target process before it received the new field).
     *
     * Two different "missing" values exist and must not be confused:
     * - `0L` at an ingress boundary (an extra, a bundle default, a preference that an older build
     *   never wrote) means "the sender did not carry a fingerprint". Callers translate that to
     *   [RuntimeChangePolicy.UNKNOWN_REVISION] or to the edit counter before comparing.
     * - [RuntimeChangePolicy.UNKNOWN_REVISION] means "nothing is known about this revision", and it
     *   is stable across reads; it is only produced when even the edit counter is unavailable.
     *
     * A real `0L` fingerprint therefore stays a valid revision here, and `UNKNOWN_REVISION` must
     * never be compared as if it were a real value.
     */
    fun runtimeRevisionOrVersion(runtimeRevision: Long, version: Long): Long =
        runtimeRevision.takeIf { it != RuntimeChangePolicy.UNKNOWN_REVISION } ?: version
}
