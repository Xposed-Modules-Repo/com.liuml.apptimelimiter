package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalPlanSessionPolicyTest {
    private fun policy() = LocalPlanSessionPolicy(
        createdElapsed = 1_000L,
        maxPlanMillis = 60_000L,
        allowSkip = true,
    )

    @Test fun presentationCloseInvalidatesOnlyAnUnfinishedSelection() {
        val policy = policy()
        assertEquals(1L, policy.claim(1_000L, true).owner)
        assertTrue(policy.dismissPresentation())

        val closed = policy.read(1_001L, true)
        assertFalse(closed.ok)
        assertEquals("presentation_closed", closed.reason)
        assertNull(closed.completedAction)
        assertFalse(policy.claim(1_002L, true).ok)
        assertFalse(policy.submit(1L, "request-close", "EXIT", 0L, 1_002L, true).ok)
    }

    @Test fun repeatedPresentationCloseIsIdempotent() {
        val policy = policy()
        assertTrue(policy.dismissPresentation())
        assertFalse(policy.dismissPresentation())
        assertEquals("presentation_closed", policy.read(1_001L, true).reason)
    }

    @Test fun submittedReceiptCannotBeRewrittenByClose() {
        val policy = policy()
        assertEquals(1L, policy.claim(1_000L, true).owner)
        assertTrue(policy.submit(1L, "request-confirm", "CONFIRM", 30_000L, 1_001L, true).deliver)
        assertFalse(policy.dismissPresentation())

        val submitted = policy.read(1_002L, true)
        assertTrue(submitted.ok)
        assertEquals("submitted", submitted.reason)
        assertEquals("CONFIRM", submitted.completedAction)
        assertEquals(30_000L, submitted.planMillis)
    }

    @Test fun deliveryFailureKeepsReceiptTerminalAndUndeliverable() {
        val policy = policy()
        assertEquals(1L, policy.claim(1_000L, true).owner)
        assertTrue(policy.submit(1L, "request-exit", "EXIT", 0L, 1_001L, true).deliver)
        policy.deliveryFailed()

        val failed = policy.read(1_002L, true)
        assertFalse(failed.ok)
        assertEquals("delivery_failed", failed.reason)
        assertEquals("EXIT", failed.completedAction)
        assertFalse(failed.deliver)
        assertFalse(policy.dismissPresentation())
        assertFalse(policy.submit(1L, "request-exit", "EXIT", 0L, 1_003L, true).deliver)
    }

    @Test fun confirmSkipAndExitRemainDistinctFromPresentationClose() {
        fun completed(action: String, millis: Long): LocalPlanSessionPolicy.Result {
            val policy = policy()
            assertEquals(1L, policy.claim(1_000L, true).owner)
            assertTrue(policy.submit(1L, "request-$action", action, millis, 1_001L, true).deliver)
            return policy.read(1_002L, true)
        }

        assertEquals("CONFIRM", completed("CONFIRM", 30_000L).completedAction)
        assertEquals("SKIP", completed("SKIP", 0L).completedAction)
        assertEquals("EXIT", completed("EXIT", 0L).completedAction)

        val dismissed = policy()
        assertTrue(dismissed.dismissPresentation())
        assertNull(dismissed.read(1_001L, true).completedAction)
    }

    @Test fun backgroundAndRotationChecksDoNotCreateACompletedAction() {
        val policy = policy()
        assertEquals(1L, policy.claim(1_000L, true).owner)
        val changed = policy.read(1_001L, false)
        assertFalse(changed.ok)
        assertEquals("state_changed", changed.reason)
        assertNull(changed.completedAction)
        assertFalse(policy.dismissPresentation())
    }

    @Test fun replacementHostRejectsLateSelectionAndDeliversCurrentSelectionOnce() {
        val policy = policy()
        val oldOwner = policy.claim(1_000L, true).owner
        val newOwner = policy.claim(1_001L, true).owner
        val stale = policy.submit(oldOwner, "old-selection", "CONFIRM", 30_000L, 1_002L, true)
        assertEquals("owner_changed", stale.reason)
        assertFalse(stale.deliver)
        val current = policy.submit(newOwner, "new-selection", "CONFIRM", 20_000L, 1_003L, true)
        assertTrue(current.deliver)
        val replay = policy.submit(newOwner, "new-selection", "CONFIRM", 20_000L, 1_004L, true)
        assertTrue(replay.ok)
        assertFalse(replay.deliver)
        assertEquals(20_000L, replay.planMillis)
    }

    @Test fun openingWaitSurvivesOwnerReplacementAndStillAllowsImmediateExit() {
        val waiting = LocalPlanSessionPolicy(1_000L, 60_000L, allowSkip = false, waitMillis = 5_000L)
        val initial = waiting.claim(1_000L, true).owner
        val rotated = waiting.claim(5_800L, true).owner
        assertEquals("owner_changed", waiting.submit(initial, "request-rotate", "CONFIRM", 60_000L, 6_000L, true).reason)
        assertEquals("wait_pending", waiting.submit(rotated, "request-confirm", "CONFIRM", 60_000L, 5_999L, true).reason)
        assertEquals("invalid_selection", waiting.submit(rotated, "request-skip", "SKIP", 0L, 6_000L, true).reason)
        assertTrue(waiting.submit(rotated, "request-confirm", "CONFIRM", 60_000L, 6_000L, true).deliver)
        assertFalse(waiting.submit(rotated, "request-confirm", "CONFIRM", 60_000L, 6_100L, true).deliver)

        val exit = LocalPlanSessionPolicy(1_000L, null, allowSkip = true, waitMillis = 5_000L)
        val owner = exit.claim(1_000L, true).owner
        assertTrue(exit.submit(owner, "request-exit", "EXIT", 0L, 1_001L, true).deliver)
    }

    @Test fun initialExtensionChoiceIsPartOfTheIdempotentDecision() {
        val policy = LocalPlanSessionPolicy(1_000L, 60_000L, allowSkip = true, extensionEnabled = true)
        val owner = policy.claim(1_000L, true).owner
        val confirmed = policy.submit(owner, "request-opt-out", "CONFIRM", 60_000L, 2_000L, true, false)
        assertTrue(confirmed.deliver)
        assertEquals(false, confirmed.extensionChoice)
        val replay = policy.submit(owner, "request-opt-out", "CONFIRM", 60_000L, 2_100L, true, false)
        assertTrue(replay.ok)
        assertFalse(replay.deliver)
        assertEquals(false, replay.extensionChoice)
        assertFalse(policy.submit(owner, "request-opt-out", "CONFIRM", 60_000L, 2_200L, true, true).ok)
    }

    @Test fun skipCarriesChoiceExitIgnoresItAndMissingChoiceKeepsOldBehavior() {
        fun choose(action: String, supported: Boolean?, choice: Boolean?): Boolean? {
            val policy = LocalPlanSessionPolicy(1_000L, null, allowSkip = true, extensionEnabled = supported)
            val owner = policy.claim(1_000L, true).owner
            return policy.submit(owner, "request-choice", action, 0L, 2_000L, true, choice).also {
                assertTrue(it.deliver)
            }.extensionChoice
        }
        assertEquals(false, choose("SKIP", true, false))
        assertEquals(true, choose("SKIP", true, true))
        assertEquals(false, choose("SKIP", false, true))
        assertNull(choose("SKIP", true, null))
        assertNull(choose("SKIP", null, false))
        assertNull(choose("EXIT", true, false))
    }

    @Test fun waitOnlyOpeningNeverAcceptsAPlan() {
        val waitOnly = LocalPlanSessionPolicy(1_000L, null, allowSkip = true, waitMillis = 3_000L,
            planningEnabled = false)
        val owner = waitOnly.claim(1_000L, true).owner
        assertEquals("invalid_selection", waitOnly.submit(owner, "request-plan", "CONFIRM", 60_000L, 4_000L, true).reason)
        assertTrue(waitOnly.submit(owner, "request-skip", "SKIP", 0L, 4_000L, true).deliver)
    }
}
