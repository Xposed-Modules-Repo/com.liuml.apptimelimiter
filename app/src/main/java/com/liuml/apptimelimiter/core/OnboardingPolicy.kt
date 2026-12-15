package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ProtectionMode

enum class OnboardingStatus { NOT_STARTED, IN_PROGRESS, COMPLETED, NEEDS_REPAIR }

enum class OnboardingStep { WELCOME, MODE, PERMISSION, TARGET, FEATURES, REVIEW, VERIFY }

/** The entry path is user intent, not a rule or permission state. */
enum class OnboardingEntryMode { EXISTING_CONFIGURATION, NEW_APPLICATION }

enum class OnboardingCapabilityStatus {
    CONFIRMED,
    BASIC_CONTROL_AVAILABLE,
    NOT_CONFIRMED,
    BLOCKED_BY_SYSTEM,
}

enum class OnboardingRootStatus {
    NOT_CHECKED,
    AVAILABLE,
    DENIED,
    UNAVAILABLE,
}

enum class OnboardingPhase {
    MODE_SELECTED,
    RULE_SAVED,
    PROVIDER_ACCESS_GRANTED,
    RULE_MIRROR_SYNCED,
    PROTECTION_READY,
    TARGET_SCOPE_READY,
}

data class OnboardingGateInput(
    val status: OnboardingStatus?,
    val hadPriorRuleStorage: Boolean,
)

data class OnboardingReadiness(
    val migrationReady: Boolean,
    val ruleSaved: Boolean,
    val providerAccess: Boolean,
    val ruleMirror: Boolean,
    val protectionMode: ProtectionMode?,
    val accessibilityConnected: Boolean = false,
    val usageAccess: Boolean = false,
    val xposedApiAvailable: Boolean = false,
    val targetInScope: Boolean = false,
)

data class OnboardingExistingRuleSummary(
    val packageName: String,
    val label: String,
    val ruleSummary: String,
    val groupName: String? = null,
    val providerStatus: OnboardingCapabilityStatus = OnboardingCapabilityStatus.NOT_CONFIRMED,
    val rootStatus: OnboardingRootStatus = OnboardingRootStatus.NOT_CHECKED,
    val hasRepair: Boolean = false,
)

object OnboardingPolicy {
    fun shouldShow(input: OnboardingGateInput): Boolean = when (input.status) {
        OnboardingStatus.COMPLETED -> false
        OnboardingStatus.NOT_STARTED,
        OnboardingStatus.IN_PROGRESS,
        OnboardingStatus.NEEDS_REPAIR,
        null -> true
    }

    fun initialCompatibilityBranch(hadPriorRuleStorage: Boolean): Boolean =
        hadPriorRuleStorage

    fun canComplete(readiness: OnboardingReadiness): Boolean {
        if (!readiness.migrationReady || !readiness.ruleSaved ||
            !readiness.ruleMirror
        ) return false
        return when (readiness.protectionMode) {
            ProtectionMode.ACCESSIBILITY ->
                readiness.accessibilityConnected && readiness.usageAccess
            ProtectionMode.XPOSED -> readiness.xposedApiAvailable && readiness.targetInScope
            null -> false
        }
    }

    fun completedPhases(readiness: OnboardingReadiness): Set<OnboardingPhase> = buildSet {
        if (readiness.protectionMode != null) add(OnboardingPhase.MODE_SELECTED)
        if (readiness.ruleSaved) add(OnboardingPhase.RULE_SAVED)
        if (readiness.providerAccess) add(OnboardingPhase.PROVIDER_ACCESS_GRANTED)
        if (readiness.ruleMirror) add(OnboardingPhase.RULE_MIRROR_SYNCED)
        if (readiness.protectionMode != null && when (readiness.protectionMode) {
                ProtectionMode.ACCESSIBILITY -> readiness.accessibilityConnected && readiness.usageAccess
                ProtectionMode.XPOSED -> readiness.xposedApiAvailable
            }
        ) add(OnboardingPhase.PROTECTION_READY)
        if (readiness.protectionMode == ProtectionMode.XPOSED && readiness.targetInScope) {
            add(OnboardingPhase.TARGET_SCOPE_READY)
        }
    }

    fun next(step: OnboardingStep): OnboardingStep = when (step) {
        OnboardingStep.WELCOME -> OnboardingStep.MODE
        OnboardingStep.MODE -> OnboardingStep.PERMISSION
        OnboardingStep.PERMISSION -> OnboardingStep.TARGET
        OnboardingStep.TARGET -> OnboardingStep.FEATURES
        OnboardingStep.FEATURES -> OnboardingStep.REVIEW
        OnboardingStep.REVIEW, OnboardingStep.VERIFY -> OnboardingStep.VERIFY
    }

    fun previous(step: OnboardingStep): OnboardingStep? = when (step) {
        OnboardingStep.WELCOME -> null
        OnboardingStep.MODE -> OnboardingStep.WELCOME
        OnboardingStep.PERMISSION -> OnboardingStep.MODE
        OnboardingStep.TARGET -> OnboardingStep.PERMISSION
        OnboardingStep.FEATURES -> OnboardingStep.TARGET
        OnboardingStep.REVIEW -> OnboardingStep.FEATURES
        OnboardingStep.VERIFY -> OnboardingStep.REVIEW
    }
}
