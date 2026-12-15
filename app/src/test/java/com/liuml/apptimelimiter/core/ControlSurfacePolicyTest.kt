package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract of [ControlSurfacePolicy]: one owner per screen, the hostile pair never coexists, the
 * banner only degrades, and repeating a request never stacks a second surface.
 */
class ControlSurfacePolicyTest {

    private val gate = ControlSurfaceKind.DECISION_GATE
    private val restriction = ControlSurfaceKind.RESTRICTION_PAGE
    private val banner = ControlSurfaceKind.TOP_BANNER
    private val notice = ControlSurfaceKind.FULLSCREEN_NOTICE

    private fun request(kind: ControlSurfaceKind, preempts: Boolean = true) =
        SurfaceRequest(kind = kind, preempts = preempts)

    /** A banner that would like to be full-screen (it swallows touches when it is, A2 R3). */
    private fun fullScreenBanner() = SurfaceRequest(kind = banner, fullScreen = true)

    @Test
    fun anEmptyScreenAdmitsTheFirstSurface() {
        val decision = ControlSurfacePolicy.decide(emptySet(), request(restriction))
        assertEquals(SurfaceDecision.Admit(fullScreen = true), decision)
    }

    @Test
    fun theGateAndTheRestrictionPageNeverCoexist() {
        val decision = ControlSurfacePolicy.decide(setOf(gate), request(restriction))
        assertEquals(
            SurfaceDecision.Preempt(setOf(gate), SurfacePreemptCause.HOSTILE_PAIR),
            decision,
        )
        assertEquals(
            setOf(restriction),
            ControlSurfacePolicy.applyAfterDecision(setOf(gate), request(restriction), decision),
        )
    }

    @Test
    fun theGateAlsoTakesOverFromTheRestrictionPage() {
        // A2 R1 / INV-1: the rule is symmetric — whichever of the pair arrives later takes the
        // screen, because its blocking evidence is newer than the page it replaces.
        val decision = ControlSurfacePolicy.decide(setOf(restriction), request(gate))
        assertEquals(
            SurfaceDecision.Preempt(setOf(restriction), SurfacePreemptCause.HOSTILE_PAIR),
            decision,
        )
    }

    @Test
    fun theResultingSetNeverHoldsBothOfTheHostilePair() {
        for (mounted in ControlSurfaceKind.entries) {
            for (incoming in ControlSurfaceKind.entries) {
                val req = request(incoming)
                val decision = ControlSurfacePolicy.decide(setOf(mounted), req)
                val after = ControlSurfacePolicy.applyAfterDecision(setOf(mounted), req, decision)
                assertFalse(
                    "gate and restriction page coexisted after $mounted + $incoming",
                    gate in after && restriction in after,
                )
            }
        }
    }

    @Test
    fun aRepeatedRequestIsIdempotent() {
        val current = setOf(restriction, notice)
        val decision = ControlSurfacePolicy.decide(current, request(restriction))
        assertTrue(decision is SurfaceDecision.Admit)
        assertTrue((decision as SurfaceDecision.Admit).alreadyMounted)
        assertEquals(current, ControlSurfacePolicy.applyAfterDecision(current, request(restriction), decision))
    }

    @Test
    fun aHigherPrioritySurfaceEvictsEveryLowerScreenOwner() {
        val current = setOf(notice, ControlSurfaceKind.SESSION_PLAN_DIALOG)
        val decision = ControlSurfacePolicy.decide(current, request(restriction))
        assertEquals(
            SurfaceDecision.Preempt(
                setOf(notice, ControlSurfaceKind.SESSION_PLAN_DIALOG),
                SurfacePreemptCause.HIGHER_PRIORITY,
            ),
            decision,
        )
        assertEquals(
            setOf(restriction),
            ControlSurfacePolicy.applyAfterDecision(current, request(restriction), decision),
        )
    }

    @Test
    fun aLowerPrioritySurfaceIsRejectedInsteadOfFighting() {
        val decision = ControlSurfacePolicy.decide(setOf(restriction), request(notice))
        assertEquals(
            SurfaceDecision.Reject(SurfaceRejectReason.SAME_OR_LOWER_PRIORITY, setOf(restriction)),
            decision,
        )
    }

    @Test
    fun aRejectedRequestLeavesTheOwnerSetUnchanged() {
        val current = setOf(restriction)
        val decision = ControlSurfacePolicy.decide(current, request(notice))
        assertEquals(current, ControlSurfacePolicy.applyAfterDecision(current, request(notice), decision))
    }

    @Test
    fun theBannerIsAdmittedDegradedWhileAnExclusiveSurfaceIsUp() {
        val decision = ControlSurfacePolicy.decide(setOf(restriction), fullScreenBanner())
        assertEquals(
            SurfaceDecision.Admit(fullScreen = false, degradedFromFullScreen = true),
            decision,
        )
        assertEquals(
            setOf(restriction, banner),
            ControlSurfacePolicy.applyAfterDecision(setOf(restriction), fullScreenBanner(), decision),
        )
    }

    @Test
    fun theBannerStaysFullScreenWhenNothingOccupiesTheScreen() {
        val decision = ControlSurfacePolicy.decide(emptySet(), fullScreenBanner())
        assertEquals(SurfaceDecision.Admit(fullScreen = true), decision)
    }

    @Test
    fun theBannerIsNeverRejectedByAFullScreenSurface() {
        val current = setOf(restriction, ControlSurfaceKind.SESSION_PLAN_DIALOG)
        val decision = ControlSurfacePolicy.decide(current, fullScreenBanner())
        assertTrue(decision is SurfaceDecision.Admit)
        assertFalse((decision as SurfaceDecision.Admit).alreadyMounted)
    }

    @Test
    fun theBannerNeverEvictsAnything() {
        val current = setOf(gate)
        val decision = ControlSurfacePolicy.decide(current, fullScreenBanner())
        assertTrue(decision is SurfaceDecision.Admit)
        // The banner joins the set; nothing leaves it.
        assertEquals(
            setOf(gate, banner),
            ControlSurfacePolicy.applyAfterDecision(current, fullScreenBanner(), decision),
        )
    }

    @Test
    fun aBannerAsksForAStripByDefault() {
        // The default must not be "full screen": that is the mode that eats touches while hidden.
        assertFalse(SurfaceRequest(kind = banner).fullScreen)
        assertFalse(SurfaceRequest(kind = banner).consumesTouch)
    }

    @Test
    fun preemptionIsRefusedWhenTheRequestIsNotAllowedToEvict() {
        val decision = ControlSurfacePolicy.decide(setOf(restriction), request(gate, preempts = false))
        assertEquals(
            SurfaceDecision.Reject(SurfaceRejectReason.PREEMPT_NOT_ALLOWED, setOf(restriction)),
            decision,
        )
    }

    @Test
    fun theCrossProcessBreakPageOutranksTheEmbeddedPanel() {
        val current = setOf(ControlSurfaceKind.EMBEDDED_PANEL)
        val incoming = ControlSurfaceKind.EXTERNAL_BREAK_PAGE
        assertEquals(
            SurfaceDecision.Preempt(setOf(ControlSurfaceKind.EMBEDDED_PANEL), SurfacePreemptCause.HIGHER_PRIORITY),
            ControlSurfacePolicy.decide(current, request(incoming)),
        )
    }

    @Test
    fun everyPreemptNamesItsVictimsOnceAndNeverItself() {
        for (mounted in ControlSurfaceKind.entries) {
            for (incoming in ControlSurfaceKind.entries) {
                val req = request(incoming)
                val decision = ControlSurfacePolicy.decide(setOf(mounted), req)
                if (decision is SurfaceDecision.Preempt) {
                    assertTrue("empty victims for $mounted + $incoming", decision.victims.isNotEmpty())
                    assertFalse("self victim for $incoming", incoming in decision.victims)
                    assertEquals(decision.victims.size, decision.victims.toSet().size)
                }
            }
        }
    }

    @Test
    fun aRejectionCarriesWhoIsInTheWayForTheDiagnostic() {
        val decision = ControlSurfacePolicy.decide(setOf(restriction), request(notice))
        assertTrue(decision is SurfaceDecision.Reject)
        assertEquals(
            "same_or_lower_priority;holders=RESTRICTION_PAGE",
            (decision as SurfaceDecision.Reject).diagnostic,
        )
    }

    @Test
    fun thePriorityTableCoversEveryKindExactlyOnce() {
        assertEquals(ControlSurfaceKind.entries.size, SurfacePriority.ordered.size)
        assertEquals(ControlSurfaceKind.entries.toSet(), SurfacePriority.ordered.toSet())
        SurfacePriority.ordered.forEachIndexed { index, kind ->
            assertEquals(index, SurfacePriority.rank(kind))
        }
    }

    @Test
    fun theBannerIsTheOnlyDecorationBand() {
        val decorations = ControlSurfaceKind.entries.filter {
            SurfacePriority.band(it) == SurfaceBand.DECORATION
        }
        assertEquals(listOf(banner), decorations)
        assertFalse(SurfacePriority.occupiesScreen(banner))
    }
}
