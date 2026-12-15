package com.liuml.apptimelimiter.core

/** One diagnostic line kept for replay while the management provider is unreachable. */
data class HookDiagnostic(
    val event: String,
    val level: String,
    val message: String,
    val scope: String,
) {
    /** Same event for the same target is one line, not a stream. */
    val key: String get() = "$event|$scope"
}

data class HookDiagnosticOffer(
    val buffer: HookDiagnosticsBuffer,
    val added: Boolean,
    val dropped: Int,
    val announcePending: Boolean,
) {
    val pending: Int get() = buffer.entries.size
}

/**
 * Bounded buffer for Hook diagnostics that could not be delivered to the management provider.
 *
 * The Provider call is the only sink the Hook has; when it fails the line used to be dropped
 * (`runCatching {}`), so a device could show `PROVIDER_UNAVAILABLE` with no trace of what the
 * target process actually did. This buffer keeps the newest lines, deduplicates per
 * event+scope, and is drained only after a delivery succeeds.
 */
class HookDiagnosticsBuffer(
    val entries: List<HookDiagnostic> = emptyList(),
    val lastAnnouncedPending: Int = 0,
    private val capacity: Int = CAPACITY,
) {
    fun offer(entry: HookDiagnostic): HookDiagnosticOffer {
        if (entries.any { it.key == entry.key }) {
            return HookDiagnosticOffer(this, added = false, dropped = 0, announcePending = false)
        }
        val combined = entries + entry
        val overflow = (combined.size - capacity).coerceAtLeast(0)
        val kept = if (overflow == 0) combined else combined.drop(overflow)
        val pending = kept.size
        // Announce on the first held line and then once per full step, never per event.
        val announce = (lastAnnouncedPending == 0 && pending > 0) ||
            pending / ANNOUNCE_STEP > lastAnnouncedPending / ANNOUNCE_STEP
        val buffer = HookDiagnosticsBuffer(
            entries = kept,
            lastAnnouncedPending = if (announce) pending else lastAnnouncedPending,
            capacity = capacity,
        )
        return HookDiagnosticOffer(buffer, added = true, dropped = overflow, announcePending = announce)
    }

    /** Delivery succeeded: everything queued is now on the manager side. */
    fun drained(): HookDiagnosticsBuffer = HookDiagnosticsBuffer(
        entries = emptyList(),
        lastAnnouncedPending = 0,
        capacity = capacity,
    )

    /** Delivery failed part-way: keep exactly the lines that were not delivered yet. */
    fun restored(undelivered: List<HookDiagnostic>): HookDiagnosticsBuffer = HookDiagnosticsBuffer(
        entries = undelivered.takeLast(capacity),
        lastAnnouncedPending = 0,
        capacity = capacity,
    )

    companion object {
        const val CAPACITY = 64
        const val ANNOUNCE_STEP = 16
    }
}
