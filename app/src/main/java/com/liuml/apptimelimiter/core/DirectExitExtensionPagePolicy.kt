package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.LimitEnforcementMode

/** Restriction page routing only, after caller and runtime claim checks. Grants stay with the Provider. */
internal object DirectExitExtensionPagePolicy {
    enum class PageDecision { KEEP, WAIT, END }

    fun matchesEnforcement(mode: String?, directExtensionLaunch: Boolean): Boolean =
        mode == if (directExtensionLaunch) LimitEnforcementMode.FORCE_EXIT.name
        else LimitEnforcementMode.EXTERNAL_BREAK_PAGE.name

    fun mayReadReturningReceipt(
        mode: LimitEnforcementMode,
        directExtension: Boolean,
        managerLaunchScope: RestrictionVisibilityDeadline.Scope?,
        returningScope: RestrictionVisibilityDeadline.Scope,
    ): Boolean = matchesEnforcement(mode.name, directExtension) &&
        (!directExtension || (returningScope.taskId >= 0 && managerLaunchScope == returningScope))

    fun decide(
        ownsRestriction: Boolean,
        hookModeActive: Boolean,
        hasBoundExit: Boolean,
        quotaIncident: Boolean,
        activeRound: Boolean,
        reachedKinds: Set<QuotaKind>,
        blockedByScheduleOrCooldown: Boolean,
        extensionAllowed: Boolean,
        quotaAvailable: Boolean?,
        submissionInFlight: Boolean,
    ): PageDecision = when {
        !ownsRestriction || !hookModeActive || !hasBoundExit || !quotaIncident || !activeRound ||
            reachedKinds.isEmpty() ||
            reachedKinds.any { it != QuotaKind.APP_PER_LAUNCH && it != QuotaKind.GROUP_PER_LAUNCH } ||
            blockedByScheduleOrCooldown || !extensionAllowed -> PageDecision.END
        // A slot can be consumed before its receipt returns. Only the existing submission
        // transaction may resolve it, and a failed preview alone cannot end either window.
        submissionInFlight || quotaAvailable == null -> PageDecision.WAIT
        quotaAvailable -> PageDecision.KEEP
        else -> PageDecision.END
    }
}
