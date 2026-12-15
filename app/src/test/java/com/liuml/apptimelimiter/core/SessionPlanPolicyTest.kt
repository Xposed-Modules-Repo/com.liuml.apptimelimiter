package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionPlanPolicyTest {
    @Test
    fun `replan uses first quota or prohibition and requotes when available choices shrink`() {
        val shown = SessionPlanPolicy.ReplanCap(420_000L, 320_000L)
        assertEquals(320_000L, shown.millis)
        assertFalse(SessionPlanPolicy.ReplanCap(420_000L, 305_000L).needsConfirmationAgain(shown))
        assertTrue(SessionPlanPolicy.ReplanCap(179_000L, 305_000L).needsConfirmationAgain(shown))
        assertTrue(SessionPlanPolicy.ReplanCap(420_000L, 59_000L).needsConfirmationAgain(shown))
    }

    @Test
    fun `use remainder accepts the running schedule clock but requotes newly reduced quota`() {
        val shown = SessionPlanPolicy.ReplanCap(null, 45_000L)
        assertFalse(SessionPlanPolicy.ReplanCap(null, 41_000L).needsConfirmationAgain(shown))
        assertTrue(SessionPlanPolicy.ReplanCap(35_000L, 41_000L).needsConfirmationAgain(shown))
    }
    @Test
    fun `foreground segment reduces remaining time`() {
        assertEquals(
            45_000L,
            SessionPlanPolicy.remainingMillis(60_000L, 10_000L, 25_000L),
        )
    }

    @Test
    fun `background time does not reduce committed remaining time`() {
        assertEquals(
            45_000L,
            SessionPlanPolicy.remainingMillis(45_000L, null, 5_000_000L),
        )
    }

    @Test
    fun `replanning uses the newly selected duration`() {
        assertEquals(
            10L * 60_000L,
            SessionPlanPolicy.remainingMillis(10L * 60_000L, 20_000L, 20_000L),
        )
    }

    @Test
    fun `skipping produces no active duration`() {
        assertEquals(null, SessionPlanPolicy.selectedDurationMillis(null))
    }

    @Test
    fun `release choices are bounded while debug choice may use ten seconds`() {
        assertEquals(
            SessionPlanPolicy.MIN_DURATION_MILLIS,
            SessionPlanPolicy.selectedDurationMillis(10_000L),
        )
        assertEquals(10_000L, SessionPlanPolicy.selectedDurationMillis(10_000L, true))
        assertEquals(
            SessionPlanPolicy.MAX_DURATION_MILLIS,
            SessionPlanPolicy.selectedDurationMillis(Long.MAX_VALUE),
        )
        assertEquals(60L * 60_000L, SessionPlanPolicy.MAX_DURATION_MILLIS)
    }

    @Test
    fun `earliest timed condition owns warning`() {
        assertTrue(SessionPlanPolicy.isEarliest(5_000L, 8_000L))
        assertFalse(SessionPlanPolicy.isEarliest(8_000L, 5_000L))
        assertFalse(SessionPlanPolicy.isEarliest(5_000L, 5_000L))
        assertTrue(SessionPlanPolicy.isEarliest(5_000L, null))
    }

    @Test
    fun `plan within remaining quota is allowed`() {
        assertTrue(
            SessionPlanPolicy.fitsWithinQuota(
                requestedDurationMillis = 10L * 60_000L,
                earliestQuotaRemainingMillis = 10L * 60_000L,
            ),
        )
    }

    @Test
    fun `plan beyond remaining quota is rejected`() {
        assertFalse(
            SessionPlanPolicy.fitsWithinQuota(
                requestedDurationMillis = 15L * 60_000L,
                earliestQuotaRemainingMillis = 8L * 60_000L,
            ),
        )
    }

    @Test
    fun `six minute choice is rejected even when only nine milliseconds over the cap`() {
        assertFalse(SessionPlanPolicy.fitsWithinQuota(360_000L, 359_991L))
        assertTrue(SessionPlanPolicy.fitsWithinQuota(300_000L, 359_991L))
    }

    @Test
    fun `plan without timed quota is allowed`() {
        assertTrue(
            SessionPlanPolicy.fitsWithinQuota(
                requestedDurationMillis = 30L * 60_000L,
                earliestQuotaRemainingMillis = null,
            ),
        )
    }

    @Test
    fun `exhausted quota cannot offer a plan`() {
        assertFalse(SessionPlanPolicy.canOfferPlan(0L))
        assertFalse(SessionPlanPolicy.canOfferPlan(-1L))
        assertTrue(SessionPlanPolicy.canOfferPlan(1L))
        assertTrue(SessionPlanPolicy.canOfferPlan(null))
    }

    @Test
    fun `plan expiry has no cooldown or limit hit side effects`() {
        assertFalse(SessionPlanPolicy.EXPIRY_EFFECTS.startsCooldown)
        assertEquals(0, SessionPlanPolicy.EXPIRY_EFFECTS.limitHitIncrement)
    }

    @Test
    fun `prompt failure retries twice then fails closed`() {
        assertTrue(SessionPlanPolicy.shouldRetryPrompt(1))
        assertTrue(SessionPlanPolicy.shouldRetryPrompt(2))
        assertFalse(SessionPlanPolicy.shouldRetryPrompt(3))
        assertFalse(SessionPlanPolicy.shouldRetryPrompt(0))
    }
}
