package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract of [InMemorySurfaceRegistry] (A2 R1): the registry is the single place that knows what is
 * mounted, preemption always leaves the victim pending until its owner confirms the teardown, and a
 * retired instance can never come back.
 */
class SurfaceRegistryTest {

    private val gate = ControlSurfaceKind.DECISION_GATE
    private val restriction = ControlSurfaceKind.RESTRICTION_PAGE
    private val banner = ControlSurfaceKind.TOP_BANNER
    private val notice = ControlSurfaceKind.FULLSCREEN_NOTICE

    private fun claim(kind: ControlSurfaceKind, owner: String = "controlHost", instance: String = "i-$kind") =
        SurfaceClaim(kind = kind, ownerId = owner, instanceId = instance)

    @Test
    fun theFirstMountIsRegistered() {
        val registry = InMemorySurfaceRegistry()
        val outcome = registry.request(claim(gate, instance = "g-1"))
        assertTrue(outcome is ArbiterOutcome.Admitted)
        assertEquals(listOf(claim(gate, instance = "g-1")), registry.mounted())
        assertTrue(registry.holds("g-1"))
        assertTrue(registry.pendingTeardown().isEmpty())
    }

    @Test
    fun requestingTheSameInstanceTwiceKeepsOneEntry() {
        val registry = InMemorySurfaceRegistry()
        registry.request(claim(gate, instance = "g-1"))
        val again = registry.request(claim(gate, instance = "g-1"))
        assertTrue((again as ArbiterOutcome.Admitted).alreadyMounted)
        assertEquals(1, registry.mounted().size)
    }

    @Test
    fun aPreemptingMountReplacesTheVictim() {
        val registry = InMemorySurfaceRegistry()
        registry.request(claim(gate, instance = "g-1"))

        val outcome = registry.request(claim(restriction, instance = "r-1"))
        assertEquals(ArbiterPreemptCause.HOSTILE_PAIR, (outcome as ArbiterOutcome.Preempted).cause)
        assertEquals(listOf(claim(restriction, instance = "r-1")), registry.mounted())
        // The victim is gone from the mounted set but still on screen until its owner confirms.
        assertEquals(listOf(claim(gate, instance = "g-1")), registry.pendingTeardown())
        assertTrue(registry.holds("g-1"))
    }

    @Test
    fun twoHostsNeverEndUpWithTwoFullScreenSurfaces() {
        // The A2 R1 bug: each host had its own set, so both mounted a full-screen panel.
        val registry = InMemorySurfaceRegistry()
        registry.request(claim(gate, owner = "controlHost", instance = "g-1"))
        registry.request(claim(restriction, owner = "targetPreOpen", instance = "r-1"))

        val fullScreenOwners = registry.mounted().filter { SurfacePriority.occupiesScreen(it.kind) }
        assertEquals(1, fullScreenOwners.size)
        assertEquals(restriction, fullScreenOwners.single().kind)
    }

    @Test
    fun noMountIsAllowedWhileATeardownIsPending() {
        val registry = InMemorySurfaceRegistry()
        registry.request(claim(gate, instance = "g-1"))
        registry.request(claim(restriction, instance = "r-1"))

        val blocked = registry.request(claim(notice, instance = "n-1"))
        assertEquals(ArbiterRefusalReason.TEARDOWN_PENDING, (blocked as ArbiterOutcome.Refused).reason)
        assertEquals(listOf(restriction), registry.mounted().map { it.kind })

        assertTrue(registry.retire("g-1"))
        // Once the victim confirmed its teardown the block lifts; the gate then preempts the
        // restriction page (hostile pair) instead of being refused as `teardown_pending`.
        val afterTeardown = registry.request(claim(gate, instance = "g-2"))
        assertFalse(afterTeardown is ArbiterOutcome.Refused)
        assertEquals(ArbiterPreemptCause.HOSTILE_PAIR, (afterTeardown as ArbiterOutcome.Preempted).cause)
    }

    @Test
    fun retireClearsPendingAndReturnsTrueOnce() {
        val registry = InMemorySurfaceRegistry()
        registry.request(claim(gate, instance = "g-1"))
        registry.request(claim(restriction, instance = "r-1"))

        assertTrue(registry.retire("g-1"))
        assertTrue(registry.pendingTeardown().isEmpty())
        assertFalse(registry.holds("g-1"))
        assertFalse(registry.retire("g-1"))
    }

    @Test
    fun retireOnAnUnknownIdIsFalse() {
        assertFalse(InMemorySurfaceRegistry().retire("never-mounted"))
    }

    @Test
    fun aRetiredInstanceCannotComeBack() {
        val registry = InMemorySurfaceRegistry()
        registry.request(claim(gate, instance = "g-1"))
        registry.request(claim(restriction, instance = "r-1"))
        assertTrue(registry.retire("g-1"))

        // A late callback from the preempted gate must not resurrect it.
        val outcome = registry.request(claim(gate, instance = "g-1"))
        assertEquals(ArbiterOutcome.Refused(ArbiterRefusalReason.STALE_INSTANCE), outcome)
        assertEquals(listOf(restriction), registry.mounted().map { it.kind })
    }

    @Test
    fun theBannerIsNotBlockedByAPendingTeardown() {
        val registry = InMemorySurfaceRegistry()
        registry.request(claim(gate, instance = "g-1"))
        registry.request(claim(restriction, instance = "r-1"))

        val outcome = registry.request(claim(banner, instance = "b-1"))
        assertTrue(outcome is ArbiterOutcome.Admitted)
        assertEquals(2, registry.mounted().size)
    }

    @Test
    fun aDegradedBannerNeverOccupiesTheScreen() {
        val registry = InMemorySurfaceRegistry()
        registry.request(claim(notice, instance = "n-1"))
        val degraded = registry.request(
            SurfaceClaim(kind = banner, ownerId = "controlHost", instanceId = "b-1", request = SurfaceRequest(banner, fullScreen = true)),
        )
        val admitted = degraded as ArbiterOutcome.Admitted
        assertTrue(admitted.degradedFromFullScreen)
        assertFalse(admitted.fullScreen)

        // Because the banner only occupies the decoration band, another surface may still take the
        // screen without preempting it.
        val next = registry.request(claim(restriction, instance = "r-1"))
        val preempted = next as ArbiterOutcome.Preempted
        assertEquals(listOf("n-1"), preempted.victims.map { it.instanceId })
    }

    @Test
    fun mountedIsAnImmutableSnapshot() {
        val registry = InMemorySurfaceRegistry()
        registry.request(claim(gate, instance = "g-1"))
        val snapshot = registry.mounted()
        assertThrows(UnsupportedOperationException::class.java) {
            (snapshot as MutableList<SurfaceClaim>).clear()
        }
        assertEquals(1, registry.mounted().size)
    }

    @Test
    fun theRegistryNeverRetiresAPendingVictimByItself() {
        val registry = InMemorySurfaceRegistry()
        registry.request(claim(gate, instance = "g-1"))
        registry.request(claim(restriction, instance = "r-1"))
        // Only the owner's confirmation removes it; otherwise the panel could disappear from the
        // books while still being on screen.
        assertEquals(listOf(claim(gate, instance = "g-1")), registry.pendingTeardown())
        assertTrue(registry.pendingTeardown().isNotEmpty())
    }
}
