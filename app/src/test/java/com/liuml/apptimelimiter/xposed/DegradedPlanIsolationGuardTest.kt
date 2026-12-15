package com.liuml.apptimelimiter.xposed

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The degraded pre-open prompt runs when every manager-side capability is unavailable.
 * Touching any of these APIs in that file reintroduces the `dialog_returned_null` fail-open.
 */
class DegradedPlanIsolationGuardTest {

    private val forbidden = listOf(
        "getApplicationInfo",
        "createPackageContext",
        "bindService",
        "contentResolver",
        "R.string.",
        "LocalPlanBridge",
        "getString(R.string",
    )

    @Test
    fun theDegradedDialogNeverTouchesCrossProcessApis() {
        val source = repoFile("app/src/main/java/com/liuml/apptimelimiter/xposed/DegradedSessionPlanDialog.kt").readText()
        forbidden.forEach { token ->
            assertFalse("degraded dialog must not use $token", source.contains(token))
        }
    }

    @Test
    fun theDegradedBranchOfTheHookUsesTheBridgeFreeDialog() {
        val source = repoFile("app/src/main/java/com/liuml/apptimelimiter/xposed/AppTimeLimitHook.kt").readText()
        val start = source.indexOf("private fun showDegradedPlanDialog(")
        assertTrue("showDegradedPlanDialog missing", start > 0)
        val end = source.indexOf("private fun showLocalSessionPlanDialog(", start)
        val body = source.substring(start, end)
        assertTrue(body.contains("DegradedSessionPlanDialog.show("))
        assertFalse(body.contains("LocalPlanBridge"))
        assertFalse(body.contains("getApplicationInfo"))
    }

    @Test
    fun aFailedDegradedPromptStillRunsTheNormalEnforcement() {
        val source = repoFile("app/src/main/java/com/liuml/apptimelimiter/xposed/AppTimeLimitHook.kt").readText()
        val at = source.indexOf("reason=degrade_failed;presentation=none;")
        assertTrue("degrade-failed diagnostic missing", at > 0)
        val window = source.substring((at - 1_200).coerceAtLeast(0), at)
        assertTrue(
            "a failed degraded prompt must fall back to enforceBlockingConditions",
            window.contains("enforceBlockingConditions(activity, latest"),
        )
        assertTrue("the diagnostic must state whether enforcement continued", window.contains("enforcement="))
    }

    private fun repoFile(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        error("cannot locate $relative from ${System.getProperty("user.dir")}")
    }
}
