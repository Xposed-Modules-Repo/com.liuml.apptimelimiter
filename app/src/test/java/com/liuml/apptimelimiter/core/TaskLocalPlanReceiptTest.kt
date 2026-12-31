package com.liuml.apptimelimiter.core

import org.junit.Assert.*
import org.junit.Test

class TaskLocalPlanReceiptTest {
    private val request = "original-select-01"
    private val started = 100L

    // This regression suite also compiles against the archived pre-fix SessionPolicy.
    private fun LocalPlanSessionPolicy.delivered(owner: Long, id: String, action: String): String? =
        javaClass.methods.firstOrNull { it.name.substringBefore('$') == "deliveredAction" }
            ?.invoke(this, owner, id, action) as String?

    private fun LocalPlanSessionPolicy.acknowledgeDelivery() {
        javaClass.methods.firstOrNull { it.name.substringBefore('$') == "deliverySucceeded" }?.invoke(this)
    }

    @Test fun acceptedExitSurvivesRecreationAtTheExactDeadlineWithoutNewDelivery() {
        val session = LocalPlanSessionPolicy(started, null, true)
        val owner = session.claim(started, true).owner
        val justBeforeExpiry = session.expiresElapsed - 1
        assertTrue(session.submit(owner, request, "EXIT", 0, justBeforeExpiry, true).deliver)
        assertNull("Storing the decision is not yet delivery", session.delivered(owner, request, "EXIT"))
        session.acknowledgeDelivery()

        // The old Activity loses the reply. The new Activity restores its original selection.
        val unusable = session.read(session.expiresElapsed, true)
        assertFalse(unusable.ok)
        assertEquals("expired", unusable.reason)
        assertEquals("EXIT", unusable.completedAction)
        assertEquals("An expired READ still needs the exact receipt",
            "EXIT", session.delivered(owner, request, "EXIT"))
        assertFalse(session.submit(owner, request, "EXIT", 0, session.expiresElapsed, true).deliver)
    }

    @Test fun acceptedConfirmAndSkipRemainRecoverableWithoutChangingExtensionChoice() {
        for ((action, millis) in listOf("CONFIRM" to 60_000L, "SKIP" to 0L)) {
            val session = LocalPlanSessionPolicy(started, null, true, extensionEnabled = true)
            val owner = session.claim(started, true).owner
            val result = session.submit(owner, request, action, millis, started, true, extensionChoice = false)
            assertTrue(result.deliver)
            assertEquals(false, result.extensionChoice)
            session.acknowledgeDelivery()
            session.invalidate()
            assertEquals(action, session.delivered(owner, request, action))
            assertEquals(false, session.read(session.expiresElapsed, false).extensionChoice)
        }
    }

    @Test fun expiredUnsubmittedAndFailedDeliveryDoNotGenerateReceipts() {
        val idle = LocalPlanSessionPolicy(started, null, true)
        val idleOwner = idle.claim(started, true).owner
        assertFalse(idle.read(idle.expiresElapsed, true).ok)
        assertNull(idle.delivered(idleOwner, request, "EXIT"))

        val failed = LocalPlanSessionPolicy(started, null, true)
        val failedOwner = failed.claim(started, true).owner
        assertTrue(failed.submit(failedOwner, request, "EXIT", 0, started, true).deliver)
        failed.deliveryFailed()
        failed.invalidate() // The visible reason changes, but the failed callback never becomes an acknowledgment.
        assertEquals("EXIT", failed.read(failed.expiresElapsed, false).completedAction)
        assertNull(failed.delivered(failedOwner, request, "EXIT"))
    }

    @Test fun receiptRequiresTheExactOwnerRequestAndActionAndDoesNotAdvanceOwner() {
        val session = LocalPlanSessionPolicy(started, null, true)
        val owner = session.claim(started, true).owner
        assertNull(session.delivered(owner, request, "EXIT"))
        assertTrue(session.submit(owner, request, "EXIT", 0, started, true).deliver)
        session.acknowledgeDelivery()
        assertNull(session.delivered(owner + 1L, request, "EXIT"))
        assertNull(session.delivered(owner, "new-manager-02", "EXIT"))
        assertNull(session.delivered(owner, request, "SKIP"))
        assertEquals("EXIT", session.delivered(owner, request, "EXIT"))
        assertEquals(owner, session.claim(started, true).owner)
        assertFalse(session.submit(owner, request, "EXIT", 0, started, true).deliver)
    }
}
