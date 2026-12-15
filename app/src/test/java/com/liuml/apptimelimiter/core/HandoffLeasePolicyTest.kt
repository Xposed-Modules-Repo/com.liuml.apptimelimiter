package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract of [HandoffLeasePolicy] (A2 R2): a hand-off explains a pause only inside its TTL, expiry
 * always settles as a real departure, and a consumed token settles nothing.
 */
class HandoffLeasePolicyTest {

    private val start = 1_000_000L
    private val target = "com.example.target"

    private fun lease(waitSeconds: Long = 60L) =
        HandoffLeasePolicy.lease(token = "gate-token", startedAtElapsedMillis = start, waitSeconds = waitSeconds)

    @Test
    fun aFreshLeaseKeepsThePauseExplained() {
        val decision = HandoffLeasePolicy.decide(lease(60L), start + 2_000L, target, target)
        // wait 60 s -> ttl 75 s; two seconds in, 73 s remain.
        assertEquals(HandoffDecision.Hold(73_000L), decision)
    }

    @Test
    fun theTtlIsTheWaitPlusDecisionTimeWithAFloor() {
        assertEquals(60_000L, HandoffLeasePolicy.ttlMillis(0L))
        assertEquals(60_000L, HandoffLeasePolicy.ttlMillis(10L)) // 25 s of formula, floored to 60 s
        assertEquals(75_000L, HandoffLeasePolicy.ttlMillis(60L))
        assertEquals(135_000L, HandoffLeasePolicy.ttlMillis(120L))
        assertEquals(315_000L, HandoffLeasePolicy.ttlMillis(300L))
    }

    @Test
    fun theTtlIsCappedForAbsurdWaits() {
        assertEquals(360_000L, HandoffLeasePolicy.ttlMillis(400L))
        assertEquals(360_000L, HandoffLeasePolicy.ttlMillis(Long.MAX_VALUE))
        assertEquals(60_000L, HandoffLeasePolicy.ttlMillis(-5L))
    }

    @Test
    fun aLeaseHoldsOneMillisecondBeforeItsTtl() {
        val decision = HandoffLeasePolicy.decide(lease(60L), start + 75_000L - 1L, target, target)
        assertEquals(HandoffDecision.Hold(1L), decision)
    }

    @Test
    fun aLeaseExpiresExactlyAtItsTtl() {
        val decision = HandoffLeasePolicy.decide(lease(60L), start + 75_000L, target, target)
        assertEquals(HandoffDecision.Release(HandoffReleaseReason.TTL_EXPIRED), decision)
        assertTrue((decision as HandoffDecision.Release).settlesLeave)
    }

    @Test
    fun aForegroundChangeReleasesImmediately() {
        // The user really left while the page was up: waiting for the TTL would hand out free time.
        val decision = HandoffLeasePolicy.decide(lease(60L), start + 1L, target, "com.example.other")
        assertEquals(HandoffDecision.Release(HandoffReleaseReason.FOREGROUND_CHANGED), decision)
        assertTrue((decision as HandoffDecision.Release).settlesLeave)
    }

    @Test
    fun aClockRollbackDoesNotExpireTheLease() {
        val decision = HandoffLeasePolicy.decide(lease(60L), start - 5_000L, target, target)
        assertEquals(HandoffDecision.Hold(75_000L), decision)
    }

    @Test
    fun noLeaseIsNotAnExpiry() {
        val decision = HandoffLeasePolicy.decide(null, start, target, target)
        assertEquals(HandoffDecision.Release(HandoffReleaseReason.ABSENT), decision)
        assertFalse((decision as HandoffDecision.Release).settlesLeave)
    }

    @Test
    fun consumingTheTokenSettlesNothing() {
        val decision = HandoffLeasePolicy.consumed()
        assertEquals(HandoffDecision.Release(HandoffReleaseReason.TOKEN_CONSUMED), decision)
        assertFalse((decision as HandoffDecision.Release).settlesLeave)
    }

    @Test
    fun theLeaseNeverOutlivesTheCapEvenForAbsurdWaits() {
        val capped = HandoffLeasePolicy.lease("t", start, waitSeconds = 10_000L)
        assertEquals(360_000L, capped.ttlMillis)
        assertEquals(HandoffDecision.Hold(1L), HandoffLeasePolicy.decide(capped, start + 359_999L, target, target))
        assertEquals(
            HandoffDecision.Release(HandoffReleaseReason.TTL_EXPIRED),
            HandoffLeasePolicy.decide(capped, start + 360_000L, target, target),
        )
    }

    @Test
    fun theLeaseRecordsTheClampedWaitForDiagnostics() {
        assertEquals(300L, HandoffLeasePolicy.lease("t", start, waitSeconds = 10_000L).waitSeconds)
        assertEquals(0L, HandoffLeasePolicy.lease("t", start, waitSeconds = -1L).waitSeconds)
        assertFalse(HandoffLeasePolicy.lease("t", start, 5L).visibleConfirmed)
    }

    @Test
    fun theDiagnosticNamesAreFrozen() {
        assertEquals("absent", HandoffReleaseReason.ABSENT.diagnostic)
        assertEquals("token_consumed", HandoffReleaseReason.TOKEN_CONSUMED.diagnostic)
        assertEquals("ttl_expired", HandoffReleaseReason.TTL_EXPIRED.diagnostic)
        assertEquals("foreground_changed", HandoffReleaseReason.FOREGROUND_CHANGED.diagnostic)
    }
}
