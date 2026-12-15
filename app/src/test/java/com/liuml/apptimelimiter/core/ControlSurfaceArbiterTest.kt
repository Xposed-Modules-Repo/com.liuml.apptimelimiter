package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract of [ControlSurfaceArbiter] (A2 R1): one process mounts at most one full-screen surface,
 * victims are named by identity, and nothing is destroyed by the arbiter itself.
 */
class ControlSurfaceArbiterTest {

    private val gate = ControlSurfaceKind.DECISION_GATE
    private val restriction = ControlSurfaceKind.RESTRICTION_PAGE
    private val banner = ControlSurfaceKind.TOP_BANNER
    private val notice = ControlSurfaceKind.FULLSCREEN_NOTICE
    private val embedded = ControlSurfaceKind.EMBEDDED_PANEL
    private val breakPage = ControlSurfaceKind.EXTERNAL_BREAK_PAGE

    private fun claim(kind: ControlSurfaceKind, owner: String = "controlHost", instance: String = "i-$kind") =
        SurfaceClaim(kind = kind, ownerId = owner, instanceId = instance)

    private fun decide(
        mounted: List<SurfaceClaim> = emptyList(),
        pending: List<SurfaceClaim> = emptyList(),
        retired: Set<String> = emptySet(),
        incoming: SurfaceClaim,
    ) = ControlSurfaceArbiter.decide(mounted, pending, retired, incoming)

    @Test
    fun theFirstSurfaceIsAdmitted() {
        val outcome = decide(incoming = claim(gate))
        assertEquals(ArbiterOutcome.Admitted(claim(gate)), outcome)
    }

    @Test
    fun aRepeatedInstanceIsAdmittedAsAlreadyMounted() {
        val mounted = listOf(claim(gate, instance = "gate-1"))
        val outcome = decide(mounted = mounted, incoming = claim(gate, instance = "gate-1"))
        val admitted = outcome as ArbiterOutcome.Admitted
        assertTrue(admitted.alreadyMounted)
        assertEquals(claim(gate, instance = "gate-1"), admitted.claim)
    }

    @Test
    fun aRetiredInstanceCanNeverMountAgain() {
        val outcome = decide(retired = setOf("gate-1"), incoming = claim(gate, instance = "gate-1"))
        assertEquals(ArbiterOutcome.Refused(ArbiterRefusalReason.STALE_INSTANCE), outcome)
    }

    @Test
    fun aBlankIdentityIsAProgrammerError() {
        assertThrows(IllegalArgumentException::class.java) {
            SurfaceClaim(kind = gate, ownerId = " ", instanceId = "gate-1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SurfaceClaim(kind = gate, ownerId = "controlHost", instanceId = "")
        }
    }

    @Test
    fun aSecondHostCannotMountTheSameKind() {
        val incumbent = claim(gate, owner = "controlHost", instance = "gate-1")
        val outcome = decide(
            mounted = listOf(incumbent),
            incoming = claim(gate, owner = "targetPreOpen", instance = "gate-2"),
        )
        assertEquals(
            ArbiterOutcome.Preempted(claim(gate, "targetPreOpen", "gate-2"), listOf(incumbent), ArbiterPreemptCause.DUPLICATE_KIND),
            outcome,
        )
    }

    @Test
    fun theHostilePairAlwaysTakesOver() {
        val first = decide(mounted = listOf(claim(gate, instance = "g")), incoming = claim(restriction, instance = "r"))
        val firstPreempted = first as ArbiterOutcome.Preempted
        assertEquals(ArbiterPreemptCause.HOSTILE_PAIR, firstPreempted.cause)
        assertEquals(listOf(claim(gate, instance = "g")), firstPreempted.victims)

        val second = decide(mounted = listOf(claim(restriction, instance = "r")), incoming = claim(gate, instance = "g"))
        val secondPreempted = second as ArbiterOutcome.Preempted
        assertEquals(ArbiterPreemptCause.HOSTILE_PAIR, secondPreempted.cause)
        assertEquals(listOf(claim(restriction, instance = "r")), secondPreempted.victims)
    }

    @Test
    fun aHigherPrioritySurfacePreemptsEveryOwner() {
        val mounted = listOf(
            claim(notice, instance = "n"),
            claim(embedded, instance = "e"),
            claim(breakPage, instance = "b"),
        )
        val outcome = decide(mounted = mounted, incoming = claim(restriction, instance = "r"))
        assertEquals(ArbiterPreemptCause.HIGHER_PRIORITY, (outcome as ArbiterOutcome.Preempted).cause)
        assertEquals(listOf("n", "e", "b"), outcome.victims.map { it.instanceId })
    }

    @Test
    fun aLowerPrioritySurfaceIsRefusedWithHolders() {
        val holder = claim(embedded, owner = "controlHost", instance = "e")
        val outcome = decide(mounted = listOf(holder), incoming = claim(notice, instance = "n"))
        assertEquals(
            ArbiterOutcome.Refused(ArbiterRefusalReason.SAME_OR_LOWER_PRIORITY, listOf(holder)),
            outcome,
        )
    }

    @Test
    fun aBannerIsAdmittedWhileAnotherSurfaceIsUp() {
        val outcome = decide(mounted = listOf(claim(restriction, instance = "r")), incoming = claim(banner, instance = "b"))
        assertTrue(outcome is ArbiterOutcome.Admitted)
        assertTrue((outcome as ArbiterOutcome.Admitted).fullScreen.not())
    }

    @Test
    fun aFullScreenMountIsRefusedWhileATeardownIsPending() {
        val dying = claim(gate, instance = "g")
        val outcome = decide(pending = listOf(dying), incoming = claim(restriction, instance = "r"))
        assertEquals(ArbiterOutcome.Refused(ArbiterRefusalReason.TEARDOWN_PENDING, listOf(dying)), outcome)
    }

    @Test
    fun aBannerIsStillAdmittedWhileATeardownIsPending() {
        val outcome = decide(pending = listOf(claim(gate, instance = "g")), incoming = claim(banner, instance = "b"))
        assertTrue(outcome is ArbiterOutcome.Admitted)
    }

    @Test
    fun theVictimsAreNamedByHostAndInstance() {
        val incumbent = claim(gate, owner = "targetPreOpen", instance = "gate-42")
        val outcome = decide(mounted = listOf(incumbent), incoming = claim(restriction, instance = "r"))
        val victim = (outcome as ArbiterOutcome.Preempted).victims.single()
        assertEquals("targetPreOpen", victim.ownerId)
        assertEquals("gate-42", victim.instanceId)
    }

    @Test
    fun anOutcomeNeverCarriesTheIncomingClaimAsItsOwnVictim() {
        val ids = ControlSurfaceKind.values().map { it.name }
        for (kind in ControlSurfaceKind.values()) {
            val mounted = listOf(claim(kind, instance = "existing"))
            val outcome = decide(mounted = mounted, incoming = claim(kind, instance = "incoming"))
            if (outcome is ArbiterOutcome.Preempted) {
                assertFalse(outcome.victims.any { it.instanceId == "incoming" })
            }
        }
        assertEquals(7, ids.size)
    }

    @Test
    fun refusalsExplainWhoIsInTheWay() {
        val holder = claim(embedded, owner = "controlHost", instance = "e")
        val outcome = decide(mounted = listOf(holder), incoming = claim(notice, instance = "n")) as ArbiterOutcome.Refused
        assertEquals("same_or_lower_priority;holders=controlHost:EMBEDDED_PANEL", outcome.diagnostic)
    }

    @Test
    fun theOrderingTableIsNotReimplementedHere() {
        // The cross-process break page outranks the embedded panel (A2 §1.3) even though both are
        // "full screen": the arbiter must delegate that judgement, not invent its own.
        val outcome = decide(mounted = listOf(claim(embedded, instance = "e")), incoming = claim(breakPage, instance = "b"))
        assertEquals(ArbiterPreemptCause.HIGHER_PRIORITY, (outcome as ArbiterOutcome.Preempted).cause)
    }
}
