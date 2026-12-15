package com.liuml.apptimelimiter.core

/**
 * Decides which restriction evidence survives a control-semantic rule change.
 *
 * Saving a rule resets the per-launch cycle, so a continuous-use block that was reached under the
 * old rule must not keep blocking the app afterwards. Daily and schedule evidence, on the other
 * hand, are properties of the day: raising the quota does not undo the minutes already spent, and a
 * cooldown that the user has not served yet is still owed unless it existed only because of the
 * per-launch quota that was just reset.
 */
object RestrictionEvidenceResetPolicy {
    data class Evidence(
        val reachedKinds: Set<QuotaKind> = emptySet(),
        val cooldownEndsAtMillis: Long = 0L,
    )

    /**
     * @param evidence what the current in-process blocking state still claims
     * @param resetRuntime whether the rule change reset the per-launch cycle
     * @param perLaunchConfigured whether the app (or its group) still has a per-launch quota, i.e.
     *   whether the removed evidence belongs to a cycle that has to start over
     */
    fun afterRuntimeChange(
        evidence: Evidence,
        resetRuntime: Boolean,
        perLaunchConfigured: Boolean,
    ): Evidence {
        if (!resetRuntime || !perLaunchConfigured) return evidence
        val trimmed = evidence.reachedKinds.filterNotTo(linkedSetOf()) {
            it == QuotaKind.APP_PER_LAUNCH || it == QuotaKind.GROUP_PER_LAUNCH
        }
        // Only a cooldown whose evidence was just dropped may be cleared; a daily quota cooldown
        // that is still running has to keep its deadline.
        val droppedContinuousUse = evidence.reachedKinds.any {
            it == QuotaKind.APP_PER_LAUNCH || it == QuotaKind.GROUP_PER_LAUNCH
        }
        return Evidence(
            reachedKinds = trimmed,
            cooldownEndsAtMillis = if (droppedContinuousUse) 0L else evidence.cooldownEndsAtMillis,
        )
    }
}
