package com.liuml.apptimelimiter.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestrictionPagePresentationPolicyTest {
    @Test
    fun `active cooldown is visible even when another restriction remains`() {
        val copy = RestrictionPagePresentationPolicy.copy(
            RuleDecisionSnapshot(cooldownRemainingMillis = 298_250L, appDailyRemainingMillis = 0L),
            null, "暂停", "", false,
        )
        assertTrue(copy.details.orEmpty().contains("04:59"))
        assertTrue(copy.cooldown == null)
        assertFalse(copy.message.contains("04:59"))
        assertFalse(copy.message.contains("后可用"))
        assertFalse(copy.details.orEmpty().contains(copy.title))
    }

    @Test
    fun `primary cooldown uses a single countdown even with a forecast`() {
        val copy = RestrictionPagePresentationPolicy.copy(
            RuleDecisionSnapshot(cooldownRemainingMillis = 4_400L),
            AvailabilityForecast(java.time.ZonedDateTime.parse("2026-01-01T00:00:05Z"), AvailabilityReason.COOLDOWN),
            "Paused", "", true,
        )
        assertTrue(copy.cooldown.orEmpty().contains("00:05"))
        assertFalse(copy.message.contains("00:00:05"))
        assertFalse(copy.message.contains("usable after"))
        assertTrue(copy.details == null)
    }

    @Test
    fun `temporary access is hidden when neither PIN nor extension is available`() {
        assertFalse(RestrictionPagePresentationPolicy.showTemporaryAccess(false, false))
        assertTrue(RestrictionPagePresentationPolicy.showTemporaryAccess(true, false))
        assertTrue(RestrictionPagePresentationPolicy.showTemporaryAccess(false, true))
    }

    @Test
    fun `same incident reuses the page while a different active incident is rejected`() {
        assertTrue(RestrictionPagePresentationPolicy.mayClaimPage("incident-a", 2_000L, "incident-a", 1_000L))
        assertFalse(RestrictionPagePresentationPolicy.mayClaimPage("incident-a", 2_000L, "incident-b", 1_000L))
        assertTrue(RestrictionPagePresentationPolicy.mayClaimPage("incident-a", 1_000L, "incident-b", 1_000L))
    }
}
