package com.liuml.apptimelimiter.core

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lifecycle and Binder still need a real window; this guard verifies the production wiring. */
class SharedExtensionLeaveWiringTest {
    private fun source(relative: String): String =
        generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .map { File(it, "app/src/main/java/com/liuml/apptimelimiter/$relative") }
            .first { it.isFile }.readText()

    @Test fun targetLeaveCarriesDispatchFromRealBackgroundWithoutReadingTheVisibilityReceiver() {
        val hook = source("xposed/AppTimeLimitHook.kt")
        val departure = hook.substringAfter("private fun finalizeProcessBackground(").substringBefore("private fun currentResumedActivity")
        val sync = hook.substringAfter("private fun syncGroupPerLaunchSession(").substringBefore("val result = runCatching")
        assertTrue("Only the final background path supplies departure identity",
            "if (!resumedActivities.isEmpty) return" in departure && "lastForegroundPauseElapsedMillis" in departure &&
                "sharedDeparture = sharedDeparture" in departure)
        assertTrue("LEAVE serializes the same candidate even after a transport receiver was retired",
            "sharedDeparture.originalTaskId" in sync && "sharedDeparture.handoffId" in sync)
        assertFalse("Page callback delivery does not decide if a real LEAVE happened", "externalBreakPageVisibilityReceiver" in sync)
    }

    @Test fun ordinaryLeaveDoesNotAuthorizeAnInvisibleManagerPage() {
        val provider = source("ipc/RuleProvider.kt")
        val repository = source("data/RuleRepository.kt")
        assertTrue("Provider still checks Android's UID package attribution and transport sender PID",
            "if (!isCallerAllowed(packageName)) return denied(\"caller_mismatch\")" in provider &&
                "matchesTargetCaller(Binder.getCallingPid(), task)" in provider)
        assertTrue("Checking manager visibility requires live presentation and current authority",
            "LimitBlockActivity.verifiedSharedPage(pkg)" in provider &&
                "ControlRuntimeState.RESTRICTION_VISIBLE && it.incident == incident" in provider)
        assertTrue("The private group repository still checks authority and settled original round",
            "it.authorityIdentity == extensionAuthorityIdentity(it.packageName)" in repository &&
                "authority, visiblePage, settledExtensionPages[group.id]" in repository)
    }
}
