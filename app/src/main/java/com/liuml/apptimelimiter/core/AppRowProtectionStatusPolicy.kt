package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ProtectionMode

internal enum class AppRowProtectionBadge {
    SCOPE_MISSING,
    SCOPE_UNKNOWN,
    IN_SCOPE_IDLE,
    CURRENT_VERIFIED,
    RESTART_NEEDED,
    HOOK_FAILED,
    HISTORICAL_ONLY,
    PENDING,
}

/** The rule switch shows configuration. The badge projects the same per-target evidence as Home. */
internal object AppRowProtectionStatusPolicy {
    fun badge(
        hasEnabledRule: Boolean,
        mode: ProtectionMode,
        target: TargetProtectionStatus?,
    ): AppRowProtectionBadge? {
        if (!hasEnabledRule || mode != ProtectionMode.XPOSED) return null
        if (target == null) return AppRowProtectionBadge.PENDING
        return when {
            target.scopeState == ScopeState.NOT_IN_SCOPE -> AppRowProtectionBadge.SCOPE_MISSING
            target.verification == TargetProtectionVerification.HISTORICAL_ONLY ->
                AppRowProtectionBadge.HISTORICAL_ONLY
            target.scopeState == ScopeState.UNKNOWN -> AppRowProtectionBadge.SCOPE_UNKNOWN
            target.hookState == HookVerificationState.OUTDATED -> AppRowProtectionBadge.RESTART_NEEDED
            target.hookState == HookVerificationState.FAILED -> AppRowProtectionBadge.HOOK_FAILED
            target.scopeState == ScopeState.IN_SCOPE &&
                target.verification == TargetProtectionVerification.CURRENT_VERIFIED -> AppRowProtectionBadge.CURRENT_VERIFIED
            target.scopeState == ScopeState.IN_SCOPE &&
                target.hookState == HookVerificationState.IN_SCOPE_IDLE -> AppRowProtectionBadge.IN_SCOPE_IDLE
            else -> AppRowProtectionBadge.PENDING
        }
    }
}
