package com.liuml.apptimelimiter.nonroot

import com.liuml.apptimelimiter.core.QuotaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NonRootRuleEvaluatorTest {
    private fun snapshot() = NonRootRuleSnapshot(
        scheduleBlocked = false,
        cooldownRemainingMillis = 0L,
        appDailyEnabled = true,
        appDailyUsedMillis = 2_000L,
        appDailyLimitMillis = 10_000L,
        appPerSessionEnabled = true,
        appPerSessionLimitMillis = 6_000L,
        groupDailyEnabled = false,
        groupDailyUsedMillis = 0L,
        groupDailyLimitMillis = 0L,
        groupPerSessionEnabled = false,
        groupPerSessionLimitMillis = 0L,
        sessionUsedMillis = 1_000L,
        planActive = false,
        planRemainingMillis = 0L,
    )

    @Test fun partialGroupDoesNotPublishAFalseRemainderAndKeepsCurrentPlan() {
        val usage = com.liuml.apptimelimiter.core.GroupUsagePolicy.coverage(
            setOf("A", "B", "C"), mapOf("A" to 20_000L, "C" to 0L), mapOf("B" to 0L))
        val live = snapshot().copy(grouped = true, appDailyEnabled = false, appPerSessionEnabled = false,
            groupDailyEnabled = true, groupDailyLimitMillis = 120_000L,
            groupDailyUsageComplete = usage.complete, groupDailyUsedMillis = usage.lowerBoundMillis,
            planActive = true, planRemainingMillis = 30_000L)
        val result = NonRootRuleEvaluator.evaluate(live)
        assertNull(result.restrictionSnapshot.groupDailyRemainingMillis)
        assertTrue(result.restrictionSnapshot.groupDailyUsagePending)
        assertFalse(result.restrictionSnapshot.availabilityKnown)
        assertNull(result.blockingReason)
        assertEquals(30_000L, result.nextThresholdMillis)
        val groupRow = com.liuml.apptimelimiter.core.SessionPlanUsagePolicy.restrictionLines(
            result.restrictionSnapshot, null,
        ).single { it.labelKey == com.liuml.apptimelimiter.core.SessionPlanUsagePolicy.KEY_GROUP_DAILY }
        assertTrue(groupRow.isMissing)

        val complete = NonRootRuleEvaluator.evaluate(live.copy(groupDailyUsageComplete = true))
        assertEquals(100_000L, complete.restrictionSnapshot.groupDailyRemainingMillis)
        assertFalse(complete.restrictionSnapshot.groupDailyUsagePending)
    }

    @Test fun incompleteGroupStillBlocksWhenTheLowerBoundReachesItsLimit() {
        val result = NonRootRuleEvaluator.evaluate(snapshot().copy(grouped = true,
            appDailyEnabled = false, appPerSessionEnabled = false, groupDailyEnabled = true,
            groupDailyLimitMillis = 120_000L, groupDailyUsedMillis = 120_000L, groupDailyUsageComplete = false))
        assertEquals(0L, result.restrictionSnapshot.groupDailyRemainingMillis)
        assertEquals(setOf(QuotaKind.GROUP_DAILY), result.reachedKinds)
        assertFalse(result.restrictionSnapshot.groupDailyUsagePending)
    }

    @Test fun directAdmissionCanRecoverAReceiptWhenTheReadSnapshotIsFull() {
        val full = snapshot().copy(dailyLaunchLimitReached = true, dailyLaunchUsed = 1, dailyLaunchLimit = 1)
        assertEquals(NonRootBlockReason.DAILY_LAUNCH_LIMIT, NonRootRuleEvaluator.evaluate(full).blockingReason)
        val waitingForReceipt = NonRootRuleEvaluator.evaluate(full, checkDailyLaunch = false)
        assertNull(waitingForReceipt.blockingReason)
        assertFalse(waitingForReceipt.restrictionSnapshot.dailyLaunchLimitReached)
    }

    @Test fun lastAdmittedOpenCanDisplayAFullCounterWithoutBlockingAgain() {
        val admitted = snapshot().copy(dailyLaunchLimitReached = false, dailyLaunchUsed = 1, dailyLaunchLimit = 1)
        val decision = NonRootRuleEvaluator.evaluate(admitted, checkDailyLaunch = false)
        assertNull(decision.blockingReason)
        assertEquals(1, decision.restrictionSnapshot.dailyLaunchUsed)
        assertEquals(5_000L, decision.nextThresholdMillis)
    }

    @Test fun independentHardBlockKeepsFullLaunchEvidenceForExtensionEligibility() {
        val hardBlock = snapshot().copy(sessionUsedMillis = 6_000L,
            dailyLaunchLimitReached = true, dailyLaunchUsed = 1, dailyLaunchLimit = 1)
        val decision = NonRootRuleEvaluator.evaluate(hardBlock, checkDailyLaunch = false)
        assertEquals(NonRootBlockReason.QUOTA, decision.blockingReason)
        assertTrue(decision.restrictionSnapshot.dailyLaunchLimitReached)
        assertTrue(QuotaKind.APP_DAILY_LAUNCH in decision.reachedKinds)
    }

    @Test
    fun earliestThresholdWins() {
        val decision = NonRootRuleEvaluator.evaluate(snapshot())
        assertNull(decision.blockingReason)
        assertEquals(5_000L, decision.nextThresholdMillis)
        assertFalse(decision.sessionPlanIsNextThreshold)
    }

    @Test
    fun `session plan is marked when it expires before permanent limits`() {
        val decision = NonRootRuleEvaluator.evaluate(
            snapshot().copy(
                planActive = true,
                planRemainingMillis = 4_000L,
            ),
        )

        assertEquals(4_000L, decision.nextThresholdMillis)
        assertTrue(decision.sessionPlanIsNextThreshold)
    }

    @Test
    fun `permanent limit suppresses plan warning when it expires first`() {
        val decision = NonRootRuleEvaluator.evaluate(
            snapshot().copy(
                planActive = true,
                planRemainingMillis = 7_000L,
            ),
        )

        assertEquals(5_000L, decision.nextThresholdMillis)
        assertFalse(decision.sessionPlanIsNextThreshold)
    }

    @Test
    fun `permanent limit wins when plan and quota expire together`() {
        val decision = NonRootRuleEvaluator.evaluate(
            snapshot().copy(
                planActive = true,
                planRemainingMillis = 5_000L,
            ),
        )

        assertEquals(5_000L, decision.nextThresholdMillis)
        assertFalse(decision.sessionPlanIsNextThreshold)
    }

    @Test
    fun schedulePrecedesCooldownAndQuota() {
        val decision = NonRootRuleEvaluator.evaluate(
            snapshot().copy(
                scheduleBlocked = true,
                cooldownRemainingMillis = 10_000L,
                sessionUsedMillis = 6_000L,
            ),
        )
        assertEquals(NonRootBlockReason.SCHEDULE, decision.blockingReason)
        assertFalse(decision.sessionPlanAllowed)
    }

    @Test
    fun quotaReportsStableKinds() {
        val decision = NonRootRuleEvaluator.evaluate(
            snapshot().copy(sessionUsedMillis = 6_000L),
        )
        assertEquals(NonRootBlockReason.QUOTA, decision.blockingReason)
        assertEquals(setOf(QuotaKind.APP_PER_LAUNCH), decision.reachedKinds)
    }

    @Test
    fun `group per session uses the shared group balance`() {
        val decision = NonRootRuleEvaluator.evaluate(
            snapshot().copy(
                appDailyEnabled = false,
                appPerSessionEnabled = false,
                groupPerSessionEnabled = true,
                groupPerSessionLimitMillis = 6_000L,
                sessionUsedMillis = 1_000L,
                groupSessionUsedMillis = 6_000L,
            ),
        )

        assertEquals(NonRootBlockReason.QUOTA, decision.blockingReason)
        assertEquals(setOf(QuotaKind.GROUP_PER_LAUNCH), decision.reachedKinds)
    }

    @Test
    fun `sub second quota remainder is treated as reached`() {
        val decision = NonRootRuleEvaluator.evaluate(
            snapshot().copy(
                appDailyEnabled = false,
                appPerSessionEnabled = true,
                appPerSessionLimitMillis = 6_000L,
                sessionUsedMillis = 5_984L,
            ),
        )

        assertEquals(NonRootBlockReason.QUOTA, decision.blockingReason)
    }

    @Test
    fun `returning during grace keeps per session restriction active`() {
        val started = NonRootSessionPolicy.foreground(null, "pkg", 1_000L)
        val paused = NonRootSessionPolicy.background(started, 7_000L)
        val resumed = NonRootSessionPolicy.foreground(paused, "pkg", 20_000L)

        val decision = NonRootRuleEvaluator.evaluate(
            snapshot().copy(
                sessionUsedMillis = NonRootSessionPolicy.foregroundUsedMillis(resumed, 20_000L),
            ),
        )

        assertEquals(started.sessionId, resumed.sessionId)
        assertEquals(NonRootBlockReason.QUOTA, decision.blockingReason)
    }

    @Test
    fun `returning after grace starts an unrestricted per session cycle`() {
        val started = NonRootSessionPolicy.foreground(null, "pkg", 1_000L)
        val paused = NonRootSessionPolicy.background(started, 7_000L)
        val resumed = NonRootSessionPolicy.foreground(paused, "pkg", 37_001L)

        val decision = NonRootRuleEvaluator.evaluate(
            snapshot().copy(
                sessionUsedMillis = NonRootSessionPolicy.foregroundUsedMillis(resumed, 37_001L),
            ),
        )

        assertFalse(started.sessionId == resumed.sessionId)
        assertNull(decision.blockingReason)
    }

    @Test
    fun activePlanExpiresWithoutQuotaIncident() {
        val decision = NonRootRuleEvaluator.evaluate(
            snapshot().copy(
                appDailyEnabled = false,
                appPerSessionEnabled = false,
                planActive = true,
                planRemainingMillis = 0L,
            ),
        )
        assertEquals(NonRootBlockReason.SESSION_PLAN, decision.blockingReason)
        assertEquals(emptySet<QuotaKind>(), decision.reachedKinds)
    }

    @Test
    fun `only actual quota and new schedule incidents are eligible for limit hits`() {
        val quota = "app-launch|target|round"
        val schedule = "schedule:target:test"
        for (reason in listOf(
            NonRootBlockReason.COOLDOWN, NonRootBlockReason.SESSION_PLAN,
            NonRootBlockReason.DAILY_LAUNCH_LIMIT,
        )) {
            assertEquals(null, NonRootLimitHitPolicy.incidentToRecord(reason, quota, schedule))
        }
        assertEquals(quota, NonRootLimitHitPolicy.incidentToRecord(NonRootBlockReason.QUOTA, quota, null))
        assertEquals(null, NonRootLimitHitPolicy.incidentToRecord(NonRootBlockReason.QUOTA, "", schedule))
        assertEquals(schedule, NonRootLimitHitPolicy.incidentToRecord(NonRootBlockReason.SCHEDULE, quota, schedule))
        assertEquals(null, NonRootLimitHitPolicy.incidentToRecord(NonRootBlockReason.SCHEDULE, quota, null))
    }
}
