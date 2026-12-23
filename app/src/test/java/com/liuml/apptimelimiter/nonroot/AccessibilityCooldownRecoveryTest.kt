package com.liuml.apptimelimiter.nonroot

import com.liuml.apptimelimiter.core.SharedCooldownPolicy
import com.liuml.apptimelimiter.core.SharedCooldownRecord
import org.junit.Assert.*
import org.junit.Test

class AccessibilityCooldownRecoveryTest {
    private val target = "dev.timestop.scheduleqa"
    private val firstWindow = AccessibilityStartupWindowBuffer.Window(
        target, 32, ForegroundSignalSource.ACCESSIBILITY_WINDOW_STATE,
    )
    private val oldCooldown = SharedCooldownRecord(
        startedAtMillis = 1_000L, endsAtMillis = 181_000L, incidentId = "old", sourcePackage = target,
        startedAtElapsedMillis = 40_000L, endsAtElapsedMillis = 220_000L, bootCount = 132,
    )

    @Test fun pendingBindingKeepsOneFreshWindowAndRequiresMatchingCurrentForeground() {
        val startup = AccessibilityStartupWindowBuffer()
        startup.start(100L)
        startup.offer(firstWindow, 150L, 200L, interactive = true)
        val captured = requireNotNull(startup.take(220L, interactive = true))
        assertTrue(captured.matchesCurrentForeground(target, 250L, interactive = true))
        assertFalse(captured.matchesCurrentForeground("other", 250L, interactive = true))
        assertFalse(captured.matchesCurrentForeground(target, 250L, interactive = false))
        assertFalse(captured.matchesCurrentForeground(target, 901L, interactive = true))
        assertNull(startup.take(250L, interactive = true))
    }

    @Test fun newestWindowReplacesPreviousTargetAndOutOfOrderEventsCannotRestoreIt() {
        val startup = AccessibilityStartupWindowBuffer()
        startup.start(100L)
        startup.offer(firstWindow, 150L, 200L, interactive = true)
        startup.offer(firstWindow.copy(packageName = "other"), 220L, 230L, interactive = true)
        startup.offer(firstWindow, 195L, 240L, interactive = true)
        val captured = requireNotNull(startup.take(250L, interactive = true))
        assertFalse(captured.matchesCurrentForeground(target, 260L, interactive = true))
        assertTrue(captured.matchesCurrentForeground("other", 260L, interactive = true))
    }

    @Test fun unknownFocusAndInterruptedBindingDiscardOldEvidence() {
        val startup = AccessibilityStartupWindowBuffer()
        startup.start(100L)
        startup.offer(firstWindow, 150L, 200L, interactive = true)
        startup.offer(null, 250L, 250L, interactive = true)
        assertNull(startup.take(300L, interactive = true))
        startup.start(400L)
        startup.offer(firstWindow, 450L, 500L, interactive = true)
        startup.invalidate(501L)
        startup.offer(firstWindow, 499L, 510L, interactive = true)
        assertNull(startup.take(520L, interactive = true))
        startup.start(600L)
        startup.offer(firstWindow, 650L, 700L, interactive = true)
        startup.stop()
        startup.start(701L)
        startup.offer(firstWindow, 650L, 710L, interactive = true)
        assertNull(startup.take(720L, interactive = true))
    }

    @Test fun expiredLockedAndWeakStartupEvidenceCannotExecute() {
        for ((window, drainAge, interactive) in listOf(
            Triple(firstWindow, 751L, true),
            Triple(firstWindow, 10L, false),
            Triple(firstWindow.copy(source = ForegroundSignalSource.USAGE_STATS_RECOVERY), 10L, true),
            Triple(firstWindow.copy(source = ForegroundSignalSource.ACCESSIBILITY_CONTENT_COMPAT), 10L, true),
        )) {
            val startup = AccessibilityStartupWindowBuffer()
            startup.start(100L)
            startup.offer(window, 150L, 150L, interactive = true)
            assertNull(startup.take(150L + drainAge, interactive))
        }
    }

    @Test fun samePackageLiveConfirmationRechecksRemainingCooldownWithoutMovingItsDeadline() {
        val rebased = SharedCooldownPolicy.rebase(oldCooldown, 80_000L, 300L, 133)
        val recovered = ForegroundExecutionSnapshot(target, ForegroundPackageKind.TARGET_APP,
            ForegroundSignalSource.USAGE_STATS_RECOVERY, 1L, 80_000L, false)
        val first = evaluate(SharedCooldownPolicy.remainingMillisDual(rebased, 80_000L, 300L, 133))
        assertEquals(NonRootBlockReason.COOLDOWN, first.blockingReason)
        assertFalse(NonRootActionGuard.mayExecuteDisruptiveAction(target, recovered))
        assertFalse(NonRootActionGuard.shouldRestoreSamePackageSnapshot(
            target, target, ForegroundPackageKind.TARGET_APP, false, recovered))
        assertTrue(NonRootActionGuard.shouldRestoreSamePackageSnapshot(
            target, target, ForegroundPackageKind.TARGET_APP, true, recovered))
        val confirmed = recovered.copy(source = firstWindow.source, confirmedByAccessibility = true, generation = 2L)
        assertTrue(NonRootActionGuard.mayExecuteDisruptiveAction(target, confirmed, 2L))
        assertFalse(NonRootActionGuard.mayExecuteDisruptiveAction(target, confirmed, 1L))
        val switched = confirmed.copy(packageName = "other", generation = 3L)
        assertFalse(NonRootActionGuard.mayExecuteDisruptiveAction(target, switched, 2L))

        val unchanged = SharedCooldownPolicy.rebase(rebased, 81_000L, 1_300L, 133)
        val rechecked = evaluate(SharedCooldownPolicy.remainingMillisDual(unchanged, 81_000L, 1_300L, 133))
        assertEquals(NonRootBlockReason.COOLDOWN, rechecked.blockingReason)
        assertEquals(180_000L - 80_000L, rechecked.restrictionSnapshot.cooldownRemainingMillis)
        assertEquals(oldCooldown.endsAtMillis, unchanged.endsAtMillis)
        assertEquals(rebased.endsAtElapsedMillis, unchanged.endsAtElapsedMillis)
        assertNull(evaluate(SharedCooldownPolicy.remainingMillisDual(
            unchanged, oldCooldown.endsAtMillis, unchanged.endsAtElapsedMillis, 133,
        )).blockingReason)
    }

    private fun evaluate(remaining: Long) = NonRootRuleEvaluator.evaluate(NonRootRuleSnapshot(
        scheduleBlocked = false, cooldownRemainingMillis = remaining,
        appDailyEnabled = false, appDailyUsedMillis = 0L, appDailyLimitMillis = 0L,
        appPerSessionEnabled = true, appPerSessionLimitMillis = 12_000L,
        groupDailyEnabled = false, groupDailyUsedMillis = 0L, groupDailyLimitMillis = 0L,
        groupPerSessionEnabled = false, groupPerSessionLimitMillis = 0L, sessionUsedMillis = 0L,
        planActive = false, planRemainingMillis = 0L,
    ))
}
