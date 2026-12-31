package com.liuml.apptimelimiter.core

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source guard. Cross-process death and real Android task history are tested on the QA bench. */
class TaskLocalPlanLifetimeWiringTest {
    private val activity = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
        .map { File(it, "app/src/main/java/com/liuml/apptimelimiter/LocalPlanActivity.kt") }
        .first { it.isFile }.readText()

    @Test fun resumesAndObservesTheOriginalBinderEvenAfterAFailedRead() {
        val onResume = activity.substringAfter("override fun onResume()").substringBefore("private fun loadSession()")
        assertTrue("Resume must check whether the original page still has a live session",
            "retireStaleTaskPage()" in onResume)
        assertTrue("A temporary failure can resume through the same request",
            "sameTask && retryableFailure" in onResume)
        assertTrue("A background orphan must receive the bound Binder death",
            "originalBridge.linkToDeath" in activity && "bridge?.unlinkToDeath" in activity)
    }

    @Test fun retirementOnlyFinishesTheStalePageAndPreservesNormalTargetExit() {
        assertTrue("The Activity needs its own stale-page retirement", "private fun finishStaleTaskPage(" in activity)
        val retirement = activity.substringAfter("private fun finishStaleTaskPage(")
            .substringBefore("private fun scheduleTaskPageExpiry()")
        assertTrue("Retirement must finish its own presentation", Regex("\\n\\s*finish\\(\\)").containsMatchIn(retirement))
        for (foreignAction in listOf("exitTask(", "finishAndRemoveTask(", "finishAffinity(", "sendPending(", "LocalPlanBridge.request(")) {
            assertFalse("Stale retirement must not control a current target: $foreignAction", foreignAction in retirement)
        }
        val activeExit = activity.substringAfter("private fun exitTask()").substringBefore("private fun showPanel(")
        assertTrue("A still-valid context uses its original task-exit capability",
            "if (retireStaleTaskPage()) return" in activeExit && "TargetTaskExitBridge.request" in activeExit)
        val saveDraft = activity.substringAfter("private fun saveDraftToSession()").substringBefore("override fun onPause()")
        assertTrue("Closing a stale page must not dispatch a draft from onPause", "if (completed) return" in saveDraft)
    }

    @Test fun expiryUsesOnlyABoundedReadAndLeavesTheOriginalActionGuarded() {
        val receipt = activity.substringAfter("private fun reconcilePendingReceipt()")
            .substringBefore("private fun finishStaleTaskPage(")
        assertTrue("Original replies must be ignored during recovery",
            "generation++" in receipt && "request(LocalPlanBridge.RECEIPT" in receipt)
        assertTrue("A matched receipt must be used before completion",
            "matched && ok && reason == LocalPlanBridge.RECEIPT_FOUND" in receipt)
        assertFalse("Recovery must not submit, claim or directly close a task",
            listOf("LocalPlanBridge.SUBMIT", "LocalPlanBridge.CLAIM", "exitTask(").any { it in receipt })
        val pending = activity.substringAfter("private fun sendPending()").substringBefore("private fun request(")
        assertTrue("Pending actions must recheck the deadline before submission",
            "retireStaleTaskPage()" in pending)
    }
}
