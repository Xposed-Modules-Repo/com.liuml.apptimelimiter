package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.nonroot.ShizukuExecutionState
import com.liuml.apptimelimiter.xposedstatus.HookTargetState
import com.liuml.apptimelimiter.xposedstatus.XposedFrameworkSnapshot
import com.liuml.apptimelimiter.xposedstatus.XposedRunningTarget
import com.liuml.apptimelimiter.xposedstatus.XposedStatusPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppRowProtectionStatusPolicyTest {
    private val a = "fixture.a"
    private val b = "fixture.b"
    private val current = 70

    @Test fun missingScopeWinsOverTheOldProcessAndAnotherAppsCurrentHook() {
        val snapshot = XposedFrameworkSnapshot(
            connected = true,
            scopePackages = setOf(a),
            runningTargets = listOf(running(a), running(b)),
        )
        assertEquals(AppRowProtectionBadge.CURRENT_VERIFIED, badge(a, snapshot))
        assertEquals(AppRowProtectionBadge.SCOPE_MISSING, badge(b, snapshot, history = current))
    }

    @Test fun staleOrDisconnectedScopeNeverConfirmsAnOmissionOrCurrentProtection() {
        val stale = XposedFrameworkSnapshot(
            connected = true, stale = true, scopePackages = setOf(a), runningTargets = listOf(running(a)),
        )
        assertEquals(AppRowProtectionBadge.HISTORICAL_ONLY, badge(a, stale))
        assertEquals(AppRowProtectionBadge.SCOPE_UNKNOWN, badge(b, stale))
        assertEquals(AppRowProtectionBadge.SCOPE_UNKNOWN, badge(b, XposedFrameworkSnapshot()))
    }

    @Test fun restoredScopeWithoutANewHookStillRequiresVerification() {
        val restored = XposedFrameworkSnapshot(connected = true, scopePackages = setOf(b))
        assertEquals(AppRowProtectionBadge.IN_SCOPE_IDLE, badge(b, restored))
        assertEquals(AppRowProtectionBadge.HISTORICAL_ONLY, badge(b, restored, history = current))
        assertEquals(AppRowProtectionBadge.CURRENT_VERIFIED, badge(b, restored.copy(runningTargets = listOf(running(b)))))
    }

    @Test fun specificHookProblemsRemainVisibleForAnInScopeApp() {
        val snapshot = XposedFrameworkSnapshot(connected = true, scopePackages = setOf(b))
        assertEquals(AppRowProtectionBadge.RESTART_NEEDED,
            badge(b, snapshot.copy(runningTargets = listOf(running(b).copy(state = HookTargetState.STALE)))))
        assertEquals(AppRowProtectionBadge.HOOK_FAILED,
            badge(b, snapshot.copy(runningTargets = listOf(running(b).copy(state = HookTargetState.FAILED)))))
    }

    @Test fun ordinaryProtectionAndDisabledRulesNeverUseTheLsposedBadge() {
        assertNull(badge(b, XposedFrameworkSnapshot(connected = true), mode = ProtectionMode.ACCESSIBILITY))
        assertNull(badge(b, XposedFrameworkSnapshot(connected = true), enabled = false))
        assertEquals(AppRowProtectionBadge.PENDING,
            AppRowProtectionStatusPolicy.badge(true, ProtectionMode.XPOSED, null))
    }

    private fun badge(
        packageName: String,
        snapshot: XposedFrameworkSnapshot,
        history: Int = 0,
        mode: ProtectionMode = ProtectionMode.XPOSED,
        enabled: Boolean = true,
    ): AppRowProtectionBadge? {
        val target = ProtectionStatusPolicy.resolveTarget(
            TargetProtectionInput(
                packageName = packageName,
                hasSavedRule = enabled,
                frameworkConnected = snapshot.connected && !snapshot.stale,
                managedHookState = XposedStatusPolicy.resolve(packageName, snapshot, history, current),
                hookVersionCode = history,
                hookModeGeneration = 7,
                currentVersionCode = current,
                selectedMode = mode,
                selectedModeGeneration = 7,
                accessibilityEnabled = false,
                usageAccessGranted = false,
                shizukuState = ShizukuExecutionState.DISABLED,
            ),
        )
        return AppRowProtectionStatusPolicy.badge(enabled, mode, target)
    }

    private fun running(packageName: String) = XposedRunningTarget(packageName, current.toLong(), HookTargetState.UP_TO_DATE)
}
