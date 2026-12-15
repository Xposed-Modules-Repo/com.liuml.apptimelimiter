package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Test

class RestrictionEvidenceResetPolicyTest {
    @Test
    fun `continuous use evidence is dropped when the per-launch cycle restarts`() {
        val evidence = RestrictionEvidenceResetPolicy.Evidence(
            reachedKinds = setOf(QuotaKind.APP_PER_LAUNCH, QuotaKind.APP_DAILY),
            cooldownEndsAtMillis = 9_000L,
        )

        val result = RestrictionEvidenceResetPolicy.afterRuntimeChange(
            evidence = evidence,
            resetRuntime = true,
            perLaunchConfigured = true,
        )

        assertEquals(setOf(QuotaKind.APP_DAILY), result.reachedKinds)
        assertEquals(0L, result.cooldownEndsAtMillis)
    }

    @Test
    fun `a daily quota cooldown survives because its evidence was not reset`() {
        val evidence = RestrictionEvidenceResetPolicy.Evidence(
            reachedKinds = setOf(QuotaKind.APP_DAILY),
            cooldownEndsAtMillis = 9_000L,
        )

        val result = RestrictionEvidenceResetPolicy.afterRuntimeChange(
            evidence = evidence,
            resetRuntime = true,
            perLaunchConfigured = true,
        )

        assertEquals(setOf(QuotaKind.APP_DAILY), result.reachedKinds)
        assertEquals(9_000L, result.cooldownEndsAtMillis)
    }

    @Test
    fun `a rule change that does not reset the runtime keeps every fact`() {
        val evidence = RestrictionEvidenceResetPolicy.Evidence(
            reachedKinds = setOf(QuotaKind.APP_PER_LAUNCH),
            cooldownEndsAtMillis = 9_000L,
        )

        val result = RestrictionEvidenceResetPolicy.afterRuntimeChange(
            evidence = evidence,
            resetRuntime = false,
            perLaunchConfigured = true,
        )

        assertEquals(evidence, result)
    }

    @Test
    fun `dropping the per-launch quota keeps the cooldown it already started`() {
        val evidence = RestrictionEvidenceResetPolicy.Evidence(
            reachedKinds = setOf(QuotaKind.GROUP_PER_LAUNCH),
            cooldownEndsAtMillis = 9_000L,
        )

        val result = RestrictionEvidenceResetPolicy.afterRuntimeChange(
            evidence = evidence,
            resetRuntime = true,
            perLaunchConfigured = false,
        )

        assertEquals(evidence, result)
    }
}
