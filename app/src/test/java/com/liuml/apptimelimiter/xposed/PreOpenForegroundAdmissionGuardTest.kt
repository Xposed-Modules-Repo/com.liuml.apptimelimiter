package com.liuml.apptimelimiter.xposed

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreOpenForegroundAdmissionGuardTest {
    private val source = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
        .map { File(it, "app/src/main/java/com/liuml/apptimelimiter/xposed/AppTimeLimitHook.kt") }
        .first { it.isFile }.readText()

    @Test
    fun newForegroundClearsBothAdmissionAndPreviousPromptState() {
        val newEntry = source.substringAfter("if (!processWasForeground && !resumedDuringHandoff && sessionPlanDialog == null) {")
            .substringBefore('}')
        assertTrue("A new entry clears the previous admission", "foregroundAdmitted = false" in newEntry)
        assertTrue("A skip from the old entry cannot suppress the new gate", "sessionPlanPromptHandled = false" in newEntry)
    }

    @Test
    fun restoringExtensionReceiptDoesNotSilenceAnUnadmittedGate() {
        val restore = source.substringAfter("private fun restoreRoundExtension(")
            .substringBefore("private fun extensionRequestId(")
        assertFalse("Receipt recovery must leave admission to the caller", "sessionPlanPromptHandled =" in restore)
    }

    @Test
    fun expiredPersonalRoundSettlesBeforeAnyAdmissionCanBeReused() {
        val resume = source.substringAfter("private fun processResumedActivity(")
            .substringBefore("fun onActivityPaused(")
        val settle = resume.indexOf("completeRestCycleIfNeeded(activity, rule")
        val gateReturn = resume.indexOf("completePreOpenGateOnResume(activity, rule")
        val restore = resume.indexOf("restoreOpeningAdmission(activity, rule")
        val limits = resume.indexOf("enforceBlockingConditions(", restore.coerceAtLeast(0))
        val timing = resume.indexOf("scheduleDeadline(activity, rule)", limits.coerceAtLeast(0))
        assertTrue("Settlement precedes either route for reusing the old opening", settle >= 0 && gateReturn > settle && restore > gateReturn)
        assertTrue("A valid same-round receipt restores admission before limit evaluation and the timer",
            restore >= 0 && limits > restore && timing > limits)
    }

    @Test
    fun skipInEveryInitialContainerArmsQuotaAndResumesAnyExistingPlan() {
        val skip = source.substringAfter("private fun resumeAfterInitialGateSkip(")
            .substringBefore("private fun beginAdmittedForeground(")
        assertTrue("The unified, local, degraded and standalone paths share the skip transition",
            Regex("resumeAfterInitialGateSkip\\((?:current|host|activity),").findAll(source).count() == 4)
        val admission = skip.indexOf("beginAdmittedForeground")
        val deadline = skip.indexOf("resumePermanentQuotaEnforcement")
        val plan = skip.indexOf("resumeSessionPlan")
        assertTrue("Arm the deadline after admission and resume the previous plan after hard enforcement",
            admission >= 0 && deadline > admission && plan > deadline)
    }
}
