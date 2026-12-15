package com.liuml.apptimelimiter.xposedstatus

import org.junit.Assert.assertEquals
import org.junit.Test

/** State presentation only; does not claim to exercise Binder death or coordinator completion. */
class XposedServiceBoundaryTest {
    @Test
    fun disconnectedOrStaleScopeCannotLookSyncedEvenWithCachedApproval() {
        val cached = ScopeSyncSnapshot(
            connected = true,
            actualPackages = setOf(PACKAGE),
            failedPackages = setOf(PACKAGE),
        )
        listOf(
            cached.copy(connected = false),
            cached.copy(stale = true),
            cached.copy(connected = false, stale = true),
        ).forEach {
            assertEquals(ScopeSyncPackageState.FRAMEWORK_UNREADABLE, it.stateFor(PACKAGE))
        }
    }

    @Test
    fun freshApprovalSupersedesPriorFailureWithoutApprovingAnotherPackage() {
        val snapshot = ScopeSyncSnapshot(
            connected = true,
            actualPackages = setOf(PACKAGE),
            failedPackages = setOf(PACKAGE, "example.denied"),
        )
        assertEquals(ScopeSyncPackageState.SYNCED, snapshot.stateFor(PACKAGE))
        assertEquals(ScopeSyncPackageState.FAILED, snapshot.stateFor("example.denied"))
        assertEquals(ScopeSyncPackageState.WAITING_CONFIRMATION, snapshot.stateFor("example.pending"))
    }

    @Test
    fun failedSubprocessWinsOverCurrentAndStaleProcessesInEitherOrder() {
        val targets = listOf(
            XposedRunningTarget(PACKAGE, 64L, HookTargetState.UP_TO_DATE),
            XposedRunningTarget("$PACKAGE:worker", 63L, HookTargetState.STALE),
            XposedRunningTarget("$PACKAGE:push", 64L, HookTargetState.FAILED),
        )
        listOf(targets, targets.reversed()).forEach {
            assertEquals(ManagedAppHookState.RUNNING_FAILED, resolve(it))
        }
    }

    @Test
    fun similarPackageDoesNotContaminateOrHideAnOldTargetProcess() {
        val current = XposedRunningTarget(PACKAGE, 64L, HookTargetState.UP_TO_DATE)
        val unrelated = XposedRunningTarget("${PACKAGE}2:push", 1L, HookTargetState.FAILED)
        assertEquals(ManagedAppHookState.RUNNING_CURRENT, resolve(listOf(current, unrelated)))
        assertEquals(
            ManagedAppHookState.RUNNING_STALE,
            resolve(listOf(current, unrelated, XposedRunningTarget("$PACKAGE:worker", 63L, HookTargetState.UP_TO_DATE))),
        )
    }

    private fun resolve(targets: List<XposedRunningTarget>) = XposedStatusPolicy.resolve(
        PACKAGE,
        XposedFrameworkSnapshot(connected = true, apiVersion = 102, scopePackages = setOf(PACKAGE), runningTargets = targets),
        legacyHookVersionCode = 64,
        currentVersionCode = 64,
    )

    private companion object {
        const val PACKAGE = "example.target"
    }
}
