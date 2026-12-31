package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.data.ForceStopEnhancement
import com.liuml.apptimelimiter.nonroot.AccessibilityRuntimeState
import com.liuml.apptimelimiter.nonroot.ShizukuExecutionState

enum class ProtectionPresentationState {
    NO_TARGETS,
    XPOSED_SCOPE_READY,
    XPOSED_HOOK_VERIFIED,
    XPOSED_WAITING_VERIFICATION,
    XPOSED_REPAIR_REQUIRED,
    ACCESSIBILITY_RUNNING,
    ACCESSIBILITY_SHIZUKU_RUNNING,
    ACCESSIBILITY_SHIZUKU_FALLBACK,
    ACCESSIBILITY_NOT_READY,
}

enum class ProtectionPresentationSeverity {
    HEALTHY,
    INFORMATION,
    WARNING,
    REPAIR_REQUIRED,
}

data class ProtectionPresentationSnapshot(
    val selectedMode: ProtectionMode,
    val state: ProtectionPresentationState,
    val severity: ProtectionPresentationSeverity,
    val targetCount: Int,
    val explicitIssuePackages: Set<String> = emptySet(),
    val verifiedCount: Int = 0,
    val historicalCount: Int = 0,
    val pendingCount: Int = 0,
    val unprotectedCount: Int = 0,
)

object ProtectionPresentationPolicy {
    fun resolve(
        selectedMode: ProtectionMode,
        targets: Collection<TargetProtectionStatus>,
        accessibilityState: AccessibilityRuntimeState,
        usageAccessGranted: Boolean,
        shizukuState: ShizukuExecutionState,
        accessibilityEnhancement: ForceStopEnhancement = ForceStopEnhancement.NONE,
    ): ProtectionPresentationSnapshot {
        if (targets.isEmpty()) {
            return ProtectionPresentationSnapshot(
                selectedMode = selectedMode,
                state = ProtectionPresentationState.NO_TARGETS,
                severity = ProtectionPresentationSeverity.INFORMATION,
                targetCount = 0,
            )
        }
        return if (selectedMode == ProtectionMode.XPOSED) {
            resolveXposed(selectedMode, targets)
        } else {
            resolveNonRoot(
                selectedMode = selectedMode,
                targetCount = targets.size,
                accessibilityState = accessibilityState,
                usageAccessGranted = usageAccessGranted,
                shizukuState = shizukuState,
                accessibilityEnhancement = accessibilityEnhancement,
            )
        }
    }

    private fun resolveXposed(
        selectedMode: ProtectionMode,
        targets: Collection<TargetProtectionStatus>,
    ): ProtectionPresentationSnapshot {
        val explicitIssues = targets.filter {
            it.verification == TargetProtectionVerification.NOT_PROTECTED
        }.mapTo(linkedSetOf(), TargetProtectionStatus::packageName)
        val verified = targets.count { it.verification == TargetProtectionVerification.CURRENT_VERIFIED }
        val historical = targets.count { it.verification == TargetProtectionVerification.HISTORICAL_ONLY }
        val unprotected = targets.count { it.verification == TargetProtectionVerification.NOT_PROTECTED }
        val allVerified = verified == targets.size
        val allScopesReady = targets.all { it.scopeState == ScopeState.IN_SCOPE }
        return ProtectionPresentationSnapshot(
            selectedMode = selectedMode,
            state = when {
                explicitIssues.isNotEmpty() -> ProtectionPresentationState.XPOSED_REPAIR_REQUIRED
                allVerified -> ProtectionPresentationState.XPOSED_HOOK_VERIFIED
                allScopesReady -> ProtectionPresentationState.XPOSED_SCOPE_READY
                else -> ProtectionPresentationState.XPOSED_WAITING_VERIFICATION
            },
            severity = when {
                explicitIssues.isNotEmpty() -> ProtectionPresentationSeverity.REPAIR_REQUIRED
                allVerified -> ProtectionPresentationSeverity.HEALTHY
                else -> ProtectionPresentationSeverity.INFORMATION
            },
            targetCount = targets.size,
            explicitIssuePackages = explicitIssues,
            verifiedCount = verified,
            historicalCount = historical,
            pendingCount = targets.size - verified - historical - unprotected,
            unprotectedCount = unprotected,
        )
    }

    private fun resolveNonRoot(
        selectedMode: ProtectionMode,
        targetCount: Int,
        accessibilityState: AccessibilityRuntimeState,
        usageAccessGranted: Boolean,
        shizukuState: ShizukuExecutionState,
        accessibilityEnhancement: ForceStopEnhancement,
    ): ProtectionPresentationSnapshot {
        if (accessibilityState != AccessibilityRuntimeState.CONNECTED || !usageAccessGranted) {
            return ProtectionPresentationSnapshot(
                selectedMode = selectedMode,
                state = ProtectionPresentationState.ACCESSIBILITY_NOT_READY,
                severity = ProtectionPresentationSeverity.REPAIR_REQUIRED,
                targetCount = targetCount,
            )
        }
        if (accessibilityEnhancement == ForceStopEnhancement.SHIZUKU) {
            return ProtectionPresentationSnapshot(
                selectedMode = selectedMode,
                state = if (shizukuState == ShizukuExecutionState.READY) {
                    ProtectionPresentationState.ACCESSIBILITY_SHIZUKU_RUNNING
                } else {
                    ProtectionPresentationState.ACCESSIBILITY_SHIZUKU_FALLBACK
                },
                severity = if (shizukuState == ShizukuExecutionState.READY) {
                    ProtectionPresentationSeverity.HEALTHY
                } else {
                    ProtectionPresentationSeverity.WARNING
                },
                targetCount = targetCount,
            )
        }
        return ProtectionPresentationSnapshot(
            selectedMode = selectedMode,
            state = ProtectionPresentationState.ACCESSIBILITY_RUNNING,
            severity = ProtectionPresentationSeverity.HEALTHY,
            targetCount = targetCount,
        )
    }
}
