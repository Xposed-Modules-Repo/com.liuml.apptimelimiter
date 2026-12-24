package com.liuml.apptimelimiter.xposed

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DegradedPlanIsolationGuardTest {
    private val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
        .map { File(it, "app/src/main/java/com/liuml/apptimelimiter") }
        .first { it.isDirectory }

    @Test fun localPageStillRequiresTrustworthyRuleAndUsageEvidence() {
        val hook = File(root, "xposed/AppTimeLimitHook.kt").readText()
        val opening = hook.substringAfter("private fun showSessionPlanPrompt(")
            .substringBefore("private fun requiresPreOpenAuthority(")
        val authorityCheck = opening.indexOf("if (!requiresPreOpenAuthority(activity, rule")
        val localPage = opening.indexOf("showLocalSessionPlanDialog", authorityCheck)
        val provider = opening.indexOf("TargetPreOpenController(", localPage)
        assertTrue(authorityCheck >= 0 && localPage > authorityCheck && provider > localPage)
        val local = opening.substring(authorityCheck, provider)
        assertTrue("failClosedSessionPlanPrompt(activity, rule)" in local)
        assertFalse("DegradedSessionPlanDialog" in hook)
    }

    @Test fun localInitialChoiceOnlyLaunchesInsideTheTargetTask() {
        val source = File(root, "xposed/SessionPlanDialog.kt").readText()
        val initial = source.substringAfter("fun resume(current: Activity)")
            .substringBefore("if (external)")
        assertTrue("launchTaskPage(current)" in initial)
        assertTrue("if (!hostPaused) return true" in initial)
        val launch = source.substringAfter("private fun launchTaskPage(")
            .substringBefore("private fun launchExternal(")
        assertTrue("TaskControlLaunch.start(current, intent, TaskLocalPlanActivity::class.java)" in launch)
        assertFalse("current.startActivity(" in launch)
    }
}
