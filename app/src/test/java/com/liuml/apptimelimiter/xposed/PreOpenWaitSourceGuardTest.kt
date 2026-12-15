package com.liuml.apptimelimiter.xposed

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wait before the pre-open prompt is provider-owned. A local escalation would grow the wait
 * every time the user reopens the app even when the provider says otherwise, so the hook must not
 * feed its own counter into the policy.
 */
class PreOpenWaitSourceGuardTest {

    @Test
    fun theHookNeverEscalatesTheWaitLocally() {
        val source = repoFile("app/src/main/java/com/liuml/apptimelimiter/xposed/AppTimeLimitHook.kt").readText()
        assertTrue(
            "the local gate policy must be called without a local prior-open count",
            source.contains("priorOpenCount = 0L"),
        )
        assertTrue(
            "the hook must keep reporting where the wait came from",
            source.contains("PRE_OPEN_WAIT_SOURCE"),
        )
        assertTrue(
            "a local prior-open counter must not feed the wait policy again",
            !source.contains("priorOpenCount = completedPreOpenDecisionCount"),
        )
    }

    @Test
    fun theProviderPathLogsItsAuthoritativeWait() {
        val source = repoFile("app/src/main/java/com/liuml/apptimelimiter/xposed/TargetPreOpenController.kt").readText()
        assertTrue(source.contains("PRE_OPEN_WAIT_SOURCE source=provider"))
    }

    private fun repoFile(relative: String): File {
        val direct = File(relative)
        if (direct.exists()) return direct
        return File("..", relative)
    }
}
