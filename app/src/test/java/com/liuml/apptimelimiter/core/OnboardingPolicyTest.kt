package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ProtectionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingPolicyTest {
    @Test
    fun freshAndLegacyInstallEnterWizardWithoutCompletingIt() {
        assertTrue(OnboardingPolicy.shouldShow(OnboardingGateInput(null, false)))
        assertTrue(OnboardingPolicy.shouldShow(OnboardingGateInput(null, true)))
        assertTrue(OnboardingPolicy.shouldShow(OnboardingGateInput(OnboardingStatus.IN_PROGRESS, true)))
        assertFalse(OnboardingPolicy.shouldShow(OnboardingGateInput(OnboardingStatus.COMPLETED, true)))
        assertTrue(OnboardingPolicy.initialCompatibilityBranch(true))
        assertFalse(OnboardingPolicy.initialCompatibilityBranch(false))
    }

    @Test
    fun migrationFailureAndEveryMissingRequirementFailClosed() {
        val ready = OnboardingReadiness(
            migrationReady = true,
            ruleSaved = true,
            providerAccess = true,
            ruleMirror = true,
            protectionMode = ProtectionMode.ACCESSIBILITY,
            accessibilityConnected = true,
            usageAccess = true,
        )
        assertTrue(OnboardingPolicy.canComplete(ready))
        assertFalse(OnboardingPolicy.canComplete(ready.copy(migrationReady = false)))
        assertFalse(OnboardingPolicy.canComplete(ready.copy(ruleSaved = false)))
        assertTrue(OnboardingPolicy.canComplete(ready.copy(providerAccess = false)))
        assertFalse(OnboardingPolicy.canComplete(ready.copy(ruleMirror = false)))
        assertFalse(OnboardingPolicy.canComplete(ready.copy(accessibilityConnected = false)))
        assertFalse(OnboardingPolicy.canComplete(ready.copy(usageAccess = false)))
    }

    @Test
    fun xposedNeedsReadableApiAndTargetScope() {
        val ready = OnboardingReadiness(
            migrationReady = true,
            ruleSaved = true,
            providerAccess = true,
            ruleMirror = true,
            protectionMode = ProtectionMode.XPOSED,
            xposedApiAvailable = true,
            targetInScope = true,
        )
        assertTrue(OnboardingPolicy.canComplete(ready))
        assertFalse(OnboardingPolicy.canComplete(ready.copy(xposedApiAvailable = false)))
        assertFalse(OnboardingPolicy.canComplete(ready.copy(targetInScope = false)))
        assertFalse(OnboardingPolicy.canComplete(ready.copy(protectionMode = null)))
    }

    @Test
    fun stepNavigationIsExplicitAndCannotSkipVerification() {
        assertEquals(OnboardingStep.MODE, OnboardingPolicy.next(OnboardingStep.WELCOME))
        assertEquals(OnboardingStep.PERMISSION, OnboardingPolicy.next(OnboardingStep.MODE))
        assertEquals(OnboardingStep.TARGET, OnboardingPolicy.next(OnboardingStep.PERMISSION))
        assertEquals(OnboardingStep.FEATURES, OnboardingPolicy.next(OnboardingStep.TARGET))
        assertEquals(OnboardingStep.REVIEW, OnboardingPolicy.next(OnboardingStep.FEATURES))
        assertEquals(OnboardingStep.VERIFY, OnboardingPolicy.next(OnboardingStep.REVIEW))
        assertEquals(OnboardingStep.REVIEW, OnboardingPolicy.previous(OnboardingStep.VERIFY))
        assertEquals(null, OnboardingPolicy.previous(OnboardingStep.WELCOME))
    }

    @Test
    fun completedPhasesReflectOnlyObservedPrerequisites() {
        val partial = OnboardingReadiness(
            migrationReady = true,
            ruleSaved = true,
            providerAccess = true,
            ruleMirror = false,
            protectionMode = ProtectionMode.XPOSED,
            xposedApiAvailable = false,
            targetInScope = false,
        )
        assertEquals(
            setOf(
                OnboardingPhase.MODE_SELECTED,
                OnboardingPhase.RULE_SAVED,
                OnboardingPhase.PROVIDER_ACCESS_GRANTED,
            ),
            OnboardingPolicy.completedPhases(partial),
        )
    }
}
