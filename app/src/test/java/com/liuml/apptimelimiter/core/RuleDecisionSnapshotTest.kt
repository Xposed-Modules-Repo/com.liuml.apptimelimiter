package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ScheduleMode
import com.liuml.apptimelimiter.data.ScheduleWindow
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class RuleDecisionSnapshotTest {
    @Test
    fun `daily exhaustion remains visible while cooldown also blocks`() {
        val app = RuleDecisionSnapshot(cooldownRemainingMillis = 300_000L, appDailyRemainingMillis = 0L)
        assertEquals(RestrictionReason.APP_DAILY, app.displayReason)
        assertEquals(LimitBlockReason.COOLDOWN, app.gate.blockingReason)
        val group = app.copy(grouped = true, groupDailyRemainingMillis = 0L)
        assertEquals(RestrictionReason.GROUP_DAILY, group.displayReason)
        assertEquals(RestrictionReason.SCHEDULE, group.copy(scheduleBlocked = true).displayReason)
        assertEquals(RestrictionReason.COOLDOWN, app.copy(appDailyRemainingMillis = 1L).displayReason)
    }

    private val now = ZonedDateTime.parse("2026-09-17T10:00:00+08:00[Asia/Shanghai]")
    private fun dailyWindow(start: Int, end: Int) = listOf(
        ScheduleConstraint(ScheduleMode.ALLOW_ONLY, listOf(ScheduleWindow((1..7).toSet(), start, end))),
    )

    @Test fun allReasonsSurvivePrioritySelection() {
        val snapshot = RuleDecisionSnapshot(true, 5_000, 0, 0, planRemainingMillis = 0)
        assertEquals(listOf(RestrictionReason.SCHEDULE, RestrictionReason.COOLDOWN,
            RestrictionReason.APP_DAILY, RestrictionReason.APP_PER_LAUNCH, RestrictionReason.SESSION_PLAN), snapshot.reasons)
        assertEquals(LimitBlockReason.SCHEDULE, snapshot.gate.blockingReason)
        assertFalse(snapshot.gate.startsCooldownWhenNewlyBlocked)
        assertNull(snapshot.nextThresholdMillis)
    }

    @Test fun groupMembershipSuspendsPersonalQuotas() {
        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 0, appPerLaunchRemainingMillis = 0,
            groupDailyRemainingMillis = 20_000, groupPerLaunchRemainingMillis = 30_000, grouped = true)
        assertNull(snapshot.firstReason)
        assertEquals(20_000L, snapshot.nextThresholdMillis)
        assertTrue(snapshot.reachedKinds.isEmpty())
    }

    @Test fun groupedSuppressesDailyLaunchReason() {
        val personal = RuleDecisionSnapshot(dailyLaunchLimitReached = true, dailyLaunchUsed = 5, dailyLaunchLimit = 5)
        assertEquals(listOf(RestrictionReason.APP_DAILY_LAUNCH_LIMIT), personal.reasons)
        assertEquals(setOf(QuotaKind.APP_DAILY_LAUNCH), personal.reachedKinds)
        assertEquals(LimitBlockReason.DAILY_LAUNCH_LIMIT, personal.gate.blockingReason)

        // A group member runs only the group rule, so the paused personal counter cannot block,
        // be attributed, or be shown as evidence.
        val member = personal.copy(grouped = true)
        assertTrue(member.reasons.isEmpty())
        assertNull(member.displayReason)
        assertTrue(member.reachedKinds.isEmpty())
        assertNull(member.gate.blockingReason)
        assertTrue(member.gate.sessionPlanAllowed)
        assertFalse(RestrictionReasonText.details(member, true).contains("Daily open limit reached"))
        assertFalse(RestrictionReasonText.details(member, false).contains("今日启动次数已达到上限"))
        assertFalse(RestrictionReasonText.details(member, false).contains("今日启动次数："))

        val groupBlocked = member.copy(groupDailyRemainingMillis = 0)
        assertEquals(listOf(RestrictionReason.GROUP_DAILY), groupBlocked.reasons)
        assertEquals(RestrictionReason.GROUP_DAILY, groupBlocked.displayReason)
        assertEquals(LimitBlockReason.QUOTA, groupBlocked.gate.blockingReason)
    }

    @Test fun groupDailyAndSessionRemainDistinct() {
        val snapshot = RuleDecisionSnapshot(groupDailyRemainingMillis = 0, groupPerLaunchRemainingMillis = 0, grouped = true)
        assertEquals(RestrictionReason.GROUP_DAILY, snapshot.firstReason)
        assertEquals(RestrictionReason.GROUP_DAILY, snapshot.displayReason)
        assertEquals(setOf(QuotaKind.GROUP_DAILY, QuotaKind.GROUP_PER_LAUNCH), snapshot.reachedKinds)
        assertTrue(snapshot.gate.startsCooldownWhenNewlyBlocked)
    }

    @Test fun planNeverStartsCooldown() {
        val snapshot = RuleDecisionSnapshot(planRemainingMillis = 0)
        assertEquals(RestrictionReason.SESSION_PLAN, snapshot.firstReason)
        assertFalse(snapshot.gate.startsCooldownWhenNewlyBlocked)
        assertNull(RuleAvailabilityPolicy.nextAvailable(snapshot, now, emptyList()))
    }

    @Test fun quotaWinsPlanTie() {
        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 5_000, planRemainingMillis = 5_000)
        assertFalse(snapshot.planIsNextThreshold)
        assertTrue(snapshot.copy(planRemainingMillis = 4_000).planIsNextThreshold)
        assertEquals(RestrictionReason.APP_DAILY, snapshot.copy(appDailyRemainingMillis = 0, planRemainingMillis = 0).firstReason)
    }

    @Test fun cooldownEndingOutsideWindowWaitsForNextOpening() {
        val snapshot = RuleDecisionSnapshot(cooldownRemainingMillis = 3 * 60 * 60 * 1000L)
        assertEquals(now.plusDays(1).withHour(9), RuleAvailabilityPolicy.nextAvailable(snapshot, now, dailyWindow(9 * 60, 12 * 60)))
    }

    @Test fun availabilitySkipsOpeningBlockedByAnotherSchedule() {
        val schedules = dailyWindow(11 * 60, 18 * 60) + dailyWindow(14 * 60, 19 * 60)
        val available = RuleAvailabilityPolicy.nextAvailable(RuleDecisionSnapshot(scheduleBlocked = true), now, schedules)
        assertEquals(now.withHour(14), available)
        assertTrue(ScheduleEvaluator.evaluateAll(schedules, checkNotNull(available)).allowed)
    }

    @Test fun disjointSchedulesNeverPromiseAvailability() {
        val schedules = dailyWindow(11 * 60, 12 * 60) + dailyWindow(14 * 60, 18 * 60)
        assertNull(RuleAvailabilityPolicy.nextAvailable(RuleDecisionSnapshot(scheduleBlocked = true), now, schedules))
    }

    @Test fun planOnlyDoesNotRecordQuotaHit() {
        assertNull(com.liuml.apptimelimiter.nonroot.NonRootLimitHitPolicy.incidentToRecord(
            com.liuml.apptimelimiter.nonroot.NonRootBlockReason.SESSION_PLAN,
            quotaIncidentId = "app-launch|target|round",
            newScheduleIncidentToken = "schedule:target:test",
        ))
    }

    @Test fun dailyAndScheduleMustBothClear() {
        val snapshot = RuleDecisionSnapshot(scheduleBlocked = true, appDailyRemainingMillis = 0)
        assertEquals(now.plusDays(1).withHour(14), RuleAvailabilityPolicy.nextAvailable(snapshot, now, dailyWindow(14 * 60, 18 * 60)))
    }

    @Test fun unknownSessionResetCannotPromiseCooldownEnd() {
        val snapshot = RuleDecisionSnapshot(cooldownRemainingMillis = 60_000, appPerLaunchRemainingMillis = 0)
        assertNull(RuleAvailabilityPolicy.nextAvailable(snapshot, now, emptyList()))
        assertEquals(now.plusMinutes(2), RuleAvailabilityPolicy.nextAvailable(snapshot, now, emptyList(), now.plusMinutes(2)))
    }

    @Test fun dailyResetUsesLocalMidnightAcrossDst() {
        val dst = ZonedDateTime.parse("2026-03-08T00:30:00-05:00[America/New_York]")
        val expected = ZonedDateTime.parse("2026-03-09T00:00:00-04:00[America/New_York]")
        assertEquals(expected, RuleAvailabilityPolicy.nextAvailable(RuleDecisionSnapshot(appDailyRemainingMillis = 0), dst, emptyList()))
    }

    @Test fun unknownScheduleAndOverflowDoNotInventTime() {
        assertNull(RuleAvailabilityPolicy.nextAvailable(RuleDecisionSnapshot(availabilityKnown = false), now, emptyList()))
        assertNull(RuleAvailabilityPolicy.nextAvailable(RuleDecisionSnapshot(scheduleBlocked = true), now, emptyList()))
        assertNull(RuleAvailabilityPolicy.nextAvailable(RuleDecisionSnapshot(cooldownRemainingMillis = Long.MAX_VALUE), now, emptyList()))
    }

    @Test fun bilingualDetailsContainPrimaryAndOtherRestrictions() {
        val snapshot = RuleDecisionSnapshot(cooldownRemainingMillis = 1, groupDailyRemainingMillis = 0, grouped = true)
        // T08: the detail headline follows displayReason (daily allowance first), and every other
        // blocking reason is appended as "also active" instead of the old "other restrictions".
        assertTrue(RestrictionReasonText.details(snapshot, false).contains("主要原因：分组每日共享额度已耗尽"))
        assertTrue(RestrictionReasonText.details(snapshot, false).contains("同时生效：冷却尚未结束"))
        assertTrue(RestrictionReasonText.details(snapshot, true).contains("Main reason: Group daily allowance exhausted"))
        assertTrue(RestrictionReasonText.details(snapshot, true).contains("Also active: Cooldown is active"))
        RestrictionReason.values().forEach {
            assertTrue(RestrictionReasonText.label(it, true).isNotBlank())
            assertTrue(RestrictionReasonText.label(it, false).isNotBlank())
        }
    }

    @Test(expected = UnsupportedOperationException::class)
    fun resultsCannotBeMutatedByConsumers() {
        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 0)
        (snapshot.reasons as MutableList).clear()
    }

    @Test fun detailsShowKnownMeasurementsAndCooldownInBothLanguages() {
        val snapshot = RuleDecisionSnapshot(cooldownRemainingMillis = 61_001L,
            appDailyMeasurement = RuleUsageMeasurement.fromProvider(120_000L, 600L, 1L, 3600L))
        val chinese = RestrictionReasonText.details(snapshot, false)
        val english = RestrictionReasonText.details(snapshot, true)
        assertTrue(chinese.contains("已用 2分0秒 / 额度 10分0秒"))
        assertTrue(chinese.contains("剩余冷却：1分2秒"))
        assertTrue(english.contains("used 2m 0s / allowance 10m 0s"))
        assertTrue(english.contains("Cooldown remaining: 1m 2s"))
        assertEquals(LimitBlockReason.COOLDOWN, snapshot.gate.blockingReason)
    }

    @Test fun unknownUsageIsNotRenderedAsZeroAndInvalidLimitIsOmitted() {
        val knownLimit = RuleUsageMeasurement.fromProvider(-1L, 600L, 1L, 3600L)
        val text = RestrictionReasonText.details(RuleDecisionSnapshot(appDailyMeasurement = knownLimit), true)
        assertFalse(text.contains("used "))
        assertTrue(text.contains("allowance 10m 0s"))
        assertNull(RuleUsageMeasurement.fromProvider(-1L, Long.MAX_VALUE, 1L, 3600L))
        assertNull(RuleUsageMeasurement.fromProvider(120_000L, 0L, 1L, 3600L)?.limitMillis)
    }

    @Test fun groupDetailsNeverDisplayPausedPersonalMeasurements() {
        val snapshot = RuleDecisionSnapshot(grouped = true,
            appDailyMeasurement = RuleUsageMeasurement(600_000L, 600_000L),
            groupDailyMeasurement = RuleUsageMeasurement(120_000L, 900_000L))
        val text = RestrictionReasonText.details(snapshot, true)
        assertFalse(text.contains("App daily"))
        assertTrue(text.contains("Group daily"))
        assertTrue(text.contains("used 2m 0s / allowance 15m 0s"))
        assertNull(snapshot.firstReason)
    }

    @Test fun unknownDailyOpenCountDropsTheLineInsteadOfSayingUnavailable() {
        val snapshot = RuleDecisionSnapshot(dailyLaunchLimit = 5, dailyLaunchUsed = null)
        val chinese = RestrictionReasonText.details(snapshot, false)
        val english = RestrictionReasonText.details(snapshot, true)
        assertFalse(chinese.contains("今日启动次数"))
        assertFalse(chinese.contains("暂不可用"))
        assertFalse(english.contains("Daily opens"))
        assertFalse(english.contains("Unavailable"))
        // The cap alone must never be presented as a half-known fraction.
        assertFalse(chinese.contains("/5"))
    }

    @Test fun zeroDailyOpensIsStillEvidenceAndKeepsItsZero() {
        val snapshot = RuleDecisionSnapshot(dailyLaunchLimit = 5, dailyLaunchUsed = 0)
        assertTrue(RestrictionReasonText.details(snapshot, false).contains("今日启动次数：0/5 次"))
        assertTrue(RestrictionReasonText.details(snapshot, true).contains("Daily opens: 0/5"))
        val disabled = snapshot.copy(dailyLaunchLimit = null)
        assertFalse(RestrictionReasonText.details(disabled, true).contains("Daily opens"))
    }
}
