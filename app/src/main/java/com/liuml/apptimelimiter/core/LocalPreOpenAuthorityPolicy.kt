package com.liuml.apptimelimiter.core

/** Local admission requires current rule evidence and only locally decidable limits. */
internal object LocalPreOpenAuthorityPolicy {
    fun requiresAuthority(
        currentRuleEvidence: Boolean,
        dailyLaunchLimit: Boolean,
        grouped: Boolean,
        dynamicWait: Boolean,
        dailyQuota: Boolean,
        freshDailyUsage: Boolean,
    ): Boolean = !currentRuleEvidence || dailyLaunchLimit || grouped || dynamicWait ||
        (dailyQuota && !freshDailyUsage)
}
