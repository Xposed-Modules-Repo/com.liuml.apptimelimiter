package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ProtectionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Exhaustive readiness combinations; no wizard preferences or real protection settings. */
class OnboardingServiceBoundaryTest {
    @Test
    fun xposedRequiresItsFiveGatesRegardlessOfProviderOrAccessibilityFacts() {
        for (mask in 0 until 256) {
            val input = readiness(mask, ProtectionMode.XPOSED)
            val expected = input.authorityReady && input.ruleSaved && input.ruleMirror &&
                input.xposedApiAvailable && input.targetInScope
            assertEquals("mask=$mask", expected, OnboardingPolicy.canComplete(input))
        }
    }

    @Test
    fun accessibilityRequiresItsFiveGatesRegardlessOfProviderOrXposedFacts() {
        for (mask in 0 until 256) {
            val input = readiness(mask, ProtectionMode.ACCESSIBILITY)
            val expected = input.authorityReady && input.ruleSaved && input.ruleMirror &&
                input.accessibilityConnected && input.usageAccess
            assertEquals("mask=$mask", expected, OnboardingPolicy.canComplete(input))
        }
    }

    @Test
    fun phaseEvidenceDoesNotClaimAnUnverifiedProviderOrBorrowOtherModeReadiness() {
        val xposed = readiness(255, ProtectionMode.XPOSED).copy(providerAccess = false)
        assertTrue(OnboardingPolicy.canComplete(xposed))
        assertFalse(OnboardingPhase.PROVIDER_ACCESS_GRANTED in OnboardingPolicy.completedPhases(xposed))
        assertTrue(OnboardingPhase.TARGET_SCOPE_READY in OnboardingPolicy.completedPhases(xposed))

        val ordinary = xposed.copy(protectionMode = ProtectionMode.ACCESSIBILITY, usageAccess = false)
        val phases = OnboardingPolicy.completedPhases(ordinary)
        assertFalse(OnboardingPolicy.canComplete(ordinary))
        assertFalse(OnboardingPhase.PROTECTION_READY in phases)
        assertFalse(OnboardingPhase.TARGET_SCOPE_READY in phases)
        assertFalse(OnboardingPhase.PROVIDER_ACCESS_GRANTED in phases)
        assertTrue(OnboardingPhase.RULE_SAVED in phases)
        assertTrue(OnboardingPhase.RULE_MIRROR_SYNCED in phases)
        assertFalse(OnboardingPolicy.canComplete(xposed.copy(protectionMode = null)))
    }

    @Test
    fun ordinaryReturnPublishesTheSampleBeforeNavigatingHome() {
        val onboarding = source("OnboardingScreen.kt")
        val verify = onboarding.substringAfter("suspend fun verifyProtection(")
            .substringBefore("suspend fun saveConfiguration(")
        assertTrue("Ordinary verification must publish the runtime evidence used by Home",
            verify.contains("nonRootStatusRepository.sampleAndPublishAccessibility()"))
        val exit = onboarding.substringAfter("fun exitSetup(").substringBefore("fun deferSetup(")
        val sample = exit.indexOf("verifyProtection()")
        val complete = exit.indexOf("OnboardingPolicy::canComplete")
        val home = exit.indexOf("onCompleted(")
        assertTrue("Refresh evidence before marking complete and leaving this Activity's wizard",
            sample >= 0 && sample < complete && complete < home)
        val repository = source("nonroot/NonRootProtectionStatusRepository.kt")
        val publish = repository.substringAfter("internal fun sampleAndPublishAccessibility(")
            .substringBefore("fun recordAccessibilitySignal(")
        val flow = publish.indexOf("_snapshot.value =")
        assertTrue("One read must populate the shared flow before returning the sample",
            Regex("readAccessibilityRuntimeSnapshot").findAll(publish).count() == 1 &&
                flow >= 0 && flow < publish.indexOf("return accessibility"))
        assertFalse("An immediate status check must not reconfigure protection services",
            publish.contains("refreshConfiguration()") || publish.contains("shizuku.refresh()"))
    }

    private fun source(path: String): String =
        listOf("src/main/java", "app/src/main/java")
            .map { File(it, "com/liuml/apptimelimiter/$path") }
            .first { it.isFile }.readText()

    private fun readiness(mask: Int, mode: ProtectionMode) = OnboardingReadiness(
        authorityReady = mask and 1 != 0,
        ruleSaved = mask and 2 != 0,
        ruleMirror = mask and 4 != 0,
        providerAccess = mask and 8 != 0,
        accessibilityConnected = mask and 16 != 0,
        usageAccess = mask and 32 != 0,
        xposedApiAvailable = mask and 64 != 0,
        targetInScope = mask and 128 != 0,
        protectionMode = mode,
    )
}
