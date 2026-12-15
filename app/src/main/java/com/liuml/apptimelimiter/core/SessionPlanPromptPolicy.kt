package com.liuml.apptimelimiter.core

/** An opening decision belongs to one foreground entry. Plans and grants keep their own lifetimes. */
object SessionPlanPromptPolicy {
    fun shouldShowInitialPrompt(promptHandled: Boolean, foregroundTimingStarted: Boolean = false): Boolean =
        !promptHandled && !foregroundTimingStarted

    /** An existing decision can resume timing if this entry has no new wait or launch quota to satisfy. */
    fun canResumeExistingDecision(
        hasEstablishedPlan: Boolean,
        hasActiveExtension: Boolean,
        requiresOpeningWait: Boolean,
        requiresLaunchQuota: Boolean,
    ): Boolean = (hasEstablishedPlan || hasActiveExtension) && !requiresOpeningWait && !requiresLaunchQuota
}
