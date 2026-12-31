package com.liuml.apptimelimiter.core

/** One originally dispatched restriction, one actual presentation, and its original task. */
internal data class IndependentExtensionBinding(
    val attempt: String, val presentation: String, val pageTask: Int, val originalTask: Int,
) {
    fun matchesOpening(expectedAttempt: String, expectedTask: Int): Boolean =
        attempt == expectedAttempt && attempt.isNotBlank() && presentation.isNotBlank() &&
            presentation.length <= 64 && pageTask >= 0 && originalTask >= 0 &&
            originalTask == expectedTask && pageTask != originalTask
}

/** Called on the target main queue, after the existing attempt and restriction checks. */
internal fun acceptIndependentExtensionVisibility(
    binding: IndependentExtensionBinding?, expectedAttempt: String, expectedTask: Int,
    observed: Long, deadline: Long, received: Long, attemptOpen: Boolean,
): Boolean = attemptOpen && binding?.matchesOpening(expectedAttempt, expectedTask) == true &&
    observed in 1L..received && observed < deadline

/** Manager-local evidence. A receipt proves arbitration, while a probe only proves recent task presence. */
internal class IndependentExtensionPresentation(val binding: IndependentExtensionBinding) {
    @Volatile private var acknowledged = false
    @Volatile private var entryObserved = 0L
    @Volatile private var claim: Pair<String, Long>? = null

    fun acknowledge(evidence: IndependentExtensionBinding): Boolean {
        if (evidence != binding) return false
        acknowledged = true
        return true
    }

    fun isAcknowledged(): Boolean = acknowledged
    fun updateEntry(observed: Long) { entryObserved = observed }
    fun entryIsCurrent(now: Long): Boolean = acknowledged && fresh(entryObserved, now)
    fun updateClaim(request: String, observed: Long) { claim = request to observed }
    fun claimIsCurrent(request: String, now: Long): Boolean =
        acknowledged && claim?.let { it.first == request && fresh(it.second, now) } == true

    fun invalidateProbes() {
        entryObserved = 0L
        claim = null
    }

    private fun fresh(observed: Long, now: Long): Boolean =
        observed > 0L && (now - observed) in 0L until PROOF_MILLIS

    companion object {
        const val PROOF_MILLIS = 1_500L
    }
}
