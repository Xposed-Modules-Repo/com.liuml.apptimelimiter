package com.liuml.apptimelimiter

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import com.liuml.apptimelimiter.core.ControlActionResult
import com.liuml.apptimelimiter.core.PreOpenDecisionGatePolicy
import com.liuml.apptimelimiter.core.PreOpenGateTransactionPolicy
import com.liuml.apptimelimiter.security.ManagerControlDatabase
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.util.UUID

/** Separate from the shared runtime/Pomodoro suite; no installed rules or authority are modified. */
class PreOpenGateDatabaseInstrumentedTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "test_preopen_${UUID.randomUUID()}"
    private val preferenceNames = mutableSetOf<String>()
    private val ctx = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolated = "${prefix}_$name"
            preferenceNames.add(isolated)
            return base.getSharedPreferences(isolated, mode)
        }
    }
    private fun open() = ManagerControlDatabase(ctx, "$prefix.db", authorityReady = { true }, diagnosticsEnabled = { false })
    private var db = open()
    private val day = LocalDate.of(2026, 11, 17)
    private fun ticket(pkg: String = "test.gate", wait: Long = 0L, limit: Int? = null) =
        ManagerControlDatabase.PreOpenGateRecord(UUID.randomUUID().toString(), pkg, UUID.randomUUID().toString(),
            "group-1", 4, 7, 3, wait, true, true, 3_600_000L, limit, 1_000L,
            protocolVersion = 2, targetUid = 12345, bootCount = 9)

    private fun issue(t: ManagerControlDatabase.PreOpenGateRecord): ManagerControlDatabase.PreOpenGateRecord {
        assertTrue(db.issuePreOpenGate(t, day = day))
        return db.claimPreOpenGate(t.token, t.targetUid, false, t.identity, t.identity, 1_000L, 9).record!!
    }

    private fun submit(t: ManagerControlDatabase.PreOpenGateRecord, id: String = "request-001", action: String = "CONFIRM",
        duration: Long = 60_000L, cap: Long? = 3_600_000L, now: Long = 2_000L, date: LocalDate = day) =
        db.submitPreOpenGate(t.token, t.targetUid, false, t.identity, t.identity, t.ownerGeneration,
            id, action, duration, cap, null, now, 9, date)

    private fun query(t: ManagerControlDatabase.PreOpenGateRecord, id: String = "request-001") =
        db.queryPreOpenGateResult(t.token, t.targetUid, false, t.identity, t.identity, id, 3_000L, 9)

    @After fun cleanup() {
        db.beforeCommitForTests = null
        db.beforeStateWriteForTests = null
        db.closeForTests()
        base.deleteDatabase("$prefix.db")
        preferenceNames.forEach { base.deleteSharedPreferences(it) }
    }

    private fun submitExtensionChoice(t: ManagerControlDatabase.PreOpenGateRecord, action: String,
        choice: Boolean?, enabled: Boolean = true, cap: Long? = 60_000L) =
        db.submitPreOpenGate(t.token, t.targetUid, false, t.identity, t.identity, t.ownerGeneration,
            "request-001", action, if (action == "CONFIRM") 60_000L else 0L, cap, null, 2_000L, 9, day,
            extensionChoice = choice, extensionEnabled = enabled)

    @Test fun approvedOptOutSurvivesDatabaseReopenAndFollowsOnlyItsRound() {
        val app = issue(ticket("test.personal").copy(groupId = "", extensionRound = "personal-round"))
        val group = issue(ticket("test.member").copy(extensionRound = "shared-round"))
        assertEquals(ControlActionResult.SUCCESS, submitExtensionChoice(app, "CONFIRM", false).code)
        assertEquals(ControlActionResult.SUCCESS, submitExtensionChoice(group, "SKIP", false).code)
        db.closeForTests()
        db = open()

        assertEquals(false, query(app).record?.extensionChoice)
        assertEquals(false, query(group).record?.extensionChoice)
        assertTrue(db.roundExtensionDenied(app.packageName, "", app.extensionRound, 9, 3))
        assertTrue(db.roundExtensionDenied("test.other.member", group.groupId, group.extensionRound, 9, 3))
        assertFalse(db.roundExtensionDenied(app.packageName, "", "next-round", 9, 3))
        assertFalse(db.roundExtensionDenied(app.packageName, "", app.extensionRound, 10, 3))
        assertFalse(db.roundExtensionDenied(app.packageName, "", app.extensionRound, 9, 4))
        assertFalse(db.roundExtensionDenied("test.other.app", "", app.extensionRound, 9, 3))
        assertEquals(ControlActionResult.SUCCESS, submitExtensionChoice(app, "CONFIRM", false).code)
        assertEquals(ControlActionResult.STATE_CHANGED, submitExtensionChoice(app, "CONFIRM", true).code)
        assertEquals(1L, db.completedPreOpenGateCount(app.packageName, day))
    }

    @Test fun cancelAndMissingChoiceDoNotCreateAnOptOut() {
        val cancelled = issue(ticket("test.cancel").copy(groupId = "", extensionRound = "cancel-round"))
        val oldUi = issue(ticket("test.old").copy(groupId = "", extensionRound = "old-ui-round"))
        val oldTicket = issue(ticket("test.legacy").copy(groupId = ""))
        assertEquals(ControlActionResult.SUCCESS, submitExtensionChoice(cancelled, "CANCEL", false).code)
        assertEquals(ControlActionResult.SUCCESS, submitExtensionChoice(oldUi, "CONFIRM", null).code)
        assertEquals(ControlActionResult.SUCCESS, submitExtensionChoice(oldTicket, "CONFIRM", false).code)
        assertFalse(db.roundExtensionDenied(cancelled.packageName, "", cancelled.extensionRound, 9, 3))
        assertFalse(db.roundExtensionDenied(oldUi.packageName, "", oldUi.extensionRound, 9, 3))
        assertNull(query(cancelled).record?.extensionChoice)
        assertNull(query(oldTicket).record?.extensionChoice)
        assertEquals(0L, db.completedPreOpenGateCount(cancelled.packageName, day))
    }

    @Test fun rejectedOrRolledBackSubmissionDoesNotSaveItsOptOut() {
        val t = issue(ticket("test.rollback.extension", limit = 2).copy(groupId = "", extensionRound = "rollback-round"))
        assertNotEquals(ControlActionResult.SUCCESS, submitExtensionChoice(t, "CONFIRM", false, cap = 30_000L).code)
        assertFalse(db.roundExtensionDenied(t.packageName, "", t.extensionRound, 9, 3))
        val retry = issue(ticket("test.atomic.extension", limit = 2).copy(groupId = "", extensionRound = "atomic-round"))
        db.beforeStateWriteForTests = { if (it == "pre_open_extension_v1") error("injected opt-out write failure") }
        assertTrue(runCatching { submitExtensionChoice(retry, "CONFIRM", false) }.isFailure)
        db.beforeStateWriteForTests = null
        assertFalse(db.roundExtensionDenied(retry.packageName, "", retry.extensionRound, 9, 3))
        assertEquals(0L, db.completedPreOpenGateCount(retry.packageName, day))
        assertEquals(0, db.dailyLaunchCount(retry.packageName, day))
        assertEquals(ControlActionResult.SUCCESS, submitExtensionChoice(retry, "CONFIRM", true, enabled = false).code)
        assertTrue(db.roundExtensionDenied(retry.packageName, "", retry.extensionRound, 9, 3))
    }

    @Test fun pendingGroupPlanCanRetryUsingTheSameRequestAndDoesNotRecordEarlySuccess() {
        val t = issue(ticket("test.group.pending"))
        fun confirm(pending: Boolean) = db.submitPreOpenGate(
            t.token, t.targetUid, false, t.identity, t.identity, t.ownerGeneration,
            "group-plan-request", "CONFIRM", 60_000L, 100_000L, null, 2_000L, 9, day,
            groupUsagePending = pending,
        )
        assertEquals(ControlActionResult.UNAVAILABLE, confirm(true).code)
        assertNull(query(t, "group-plan-request").record?.completedAction)
        assertEquals(0L, db.completedPreOpenGateCount(t.packageName, day))
        assertEquals(ControlActionResult.SUCCESS, confirm(false).code)
        assertEquals(ControlActionResult.SUCCESS, confirm(true).code)
        assertEquals(1L, db.completedPreOpenGateCount(t.packageName, day))
    }

    @Test fun pendingGroupDoesNotBypassWaitOrBlockPermittedSkip() {
        val t = issue(ticket("test.group.skip", wait = 3L))
        fun skip(at: Long, request: String) = db.submitPreOpenGate(
            t.token, t.targetUid, false, t.identity, t.identity, t.ownerGeneration,
            request, "SKIP", 0L, null, null, at, 9, day, groupUsagePending = true,
        )
        assertEquals(ControlActionResult.WAIT_PENDING, skip(2_000L, "group-skip-early").code)
        assertEquals(0L, db.completedPreOpenGateCount(t.packageName, day))
        assertEquals(ControlActionResult.SUCCESS, skip(4_000L, "group-skip-ready").code)
        assertEquals("SKIP", db.preOpenGateRecord(t.token)?.completedAction)
    }

    @Test fun successfulResultSurvivesReopenAndLostResponsesWithoutDoubleCounting() {
        val t = issue(ticket(limit = 2))
        assertEquals(ControlActionResult.SUCCESS, submit(t).code)
        db.closeForTests()
        db = open()
        repeat(3) {
            assertEquals(ControlActionResult.SUCCESS, submit(t).code)
            assertEquals("CONFIRM", query(t).record?.completedAction)
            assertEquals(ControlActionResult.SUCCESS, query(t, "").code)
        }
        assertEquals(1L, db.completedPreOpenGateCount(t.packageName, day))
        assertEquals(1, db.dailyLaunchCount(t.packageName, day))
        assertEquals(ControlActionResult.STATE_CHANGED,
            db.claimPreOpenGate(t.token, t.targetUid, false, t.identity, t.identity, 3_000L, 9).code)
        assertNotNull(db.preOpenGate(t.token, 3_000L, 9))
    }

    @Test fun resumingALegacyFullscreenGateDoesNotSpendASecondLaunch() {
        val t = ticket(limit = 1).copy(protocolVersion = 1)
        assertTrue(db.issuePreOpenGate(t, day = day))
        assertNotNull(db.completePreOpenGate(t.token, "CONFIRM", 60_000L, t.ruleVersion,
            t.groupId, t.groupVersion, t.protectionModeGeneration, 2_000L, currentBoot = 9, day = day))
        assertNotNull(db.consumePreOpenGateResult(t.token, t.packageName, 2_000L, currentBoot = 9))
        assertTrue(db.recordDailyLaunch(t.packageName, day, 2_000L, t.token, 1).accepted)
        assertEquals(1, db.dailyLaunchCount(t.packageName, day))
    }

    @Test fun directLaunchDistinguishesReservationFullDuplicateAndRealExhaustion() {
        val pkg = "test.direct.launch"
        assertTrue(db.reserveDailyLaunch(pkg, day, 1_000L, "reserved-001", 1).accepted)
        val temporary = db.recordDailyLaunch(pkg, day, 2_000L, "opening-0001", 1)
        assertFalse(temporary.accepted)
        assertEquals("daily_launch_reservations_full", temporary.reason)
        assertEquals(0, db.dailyLaunchCount(pkg, day))
        assertTrue(db.releaseDailyLaunch(pkg, day, 2_100L, "reserved-001"))
        assertTrue(db.recordDailyLaunch(pkg, day, 2_200L, "opening-0001", 1).accepted)
        db.closeForTests()
        db = open()
        val replay = db.recordDailyLaunch(pkg, day, 2_300L, "opening-0001", 1)
        assertTrue(replay.accepted)
        assertEquals("duplicate", replay.reason)
        val exhausted = db.recordDailyLaunch(pkg, day, 2_400L, "opening-0002", 1)
        assertFalse(exhausted.accepted)
        assertEquals("daily_launch_limit", exhausted.reason)
        assertEquals(1, db.dailyLaunchCount(pkg, day))
    }

    @Test fun aRequestIdCannotBeReusedWithADifferentActionOrDuration() {
        val t = issue(ticket())
        assertEquals(ControlActionResult.SUCCESS, submit(t).code)
        assertEquals(ControlActionResult.STATE_CHANGED, submit(t, action = "SKIP").code)
        assertEquals(ControlActionResult.STATE_CHANGED, submit(t, duration = 120_000L).code)
        assertEquals(ControlActionResult.STATE_CHANGED, submit(t, id = "request-002").code)
        assertEquals(1L, db.completedPreOpenGateCount(t.packageName, day))
    }

    @Test fun sameSessionCannotCreateAnotherTicketAndCountAgain() {
        val t = issue(ticket())
        assertEquals(ControlActionResult.SUCCESS, submit(t).code)
        assertFalse(db.issuePreOpenGate(t.copy(token = UUID.randomUUID().toString(), completedAction = null), day = day))
        assertEquals(1L, db.completedPreOpenGateCount(t.packageName, day))
    }

    @Test fun waitEscalationUsesPersistentAppCountEvenWithSharedGroup() {
        val t = issue(ticket("test.first"))
        assertEquals(ControlActionResult.SUCCESS, submit(t, action = "SKIP").code)
        val config = PreOpenDecisionGatePolicy.Config(true, true, 10, true, 5, 300)
        val first = ticket("test.first")
        val second = ticket("test.second")
        assertTrue(db.issuePreOpenGate(first, config, day))
        assertTrue(db.issuePreOpenGate(second, config, day))
        assertEquals(15L, db.preOpenGateRecord(first.token)?.waitSeconds)
        assertEquals(10L, db.preOpenGateRecord(second.token)?.waitSeconds)
    }

    @Test fun dayAdvancesResetAndRollbackDoesNotResetTheHighWaterDay() {
        val t = issue(ticket())
        assertEquals(ControlActionResult.SUCCESS, submit(t).code)
        assertEquals(1L, db.completedPreOpenGateCount(t.packageName, day.minusDays(1)))
        assertEquals(0L, db.completedPreOpenGateCount(t.packageName, day.plusDays(1)))
        val next = issue(ticket())
        assertEquals(ControlActionResult.SUCCESS, submit(next, date = day).code)
        assertEquals(1L, db.completedPreOpenGateCount(t.packageName, day.plusDays(1)))
    }

    @Test fun cancelWaitAndQuotaDenialsDoNotCount() {
        val t = issue(ticket(wait = 300, limit = 1))
        assertEquals(ControlActionResult.WAIT_PENDING, submit(t).code)
        assertEquals(ControlActionResult.SUCCESS, submit(t, id = "request-002", action = "CANCEL").code)
        assertEquals(0L, db.completedPreOpenGateCount(t.packageName, day))
        assertEquals(0, db.dailyLaunchCount(t.packageName, day))
        assertTrue(db.reserveDailyLaunch(t.packageName, day, 3_000L, "newlaunch-001", 1).accepted)
    }

    @Test fun abandonedUnclaimedOpeningReleasesTheOnlySlotAndCanReissueInTheSameSession() {
        val today = LocalDate.now()
        val abandoned = ticket("test.windowed.abandoned", limit = 1)
        assertTrue(db.issuePreOpenGate(abandoned, day = today))
        val replacement = abandoned.copy(token = UUID.randomUUID().toString(), createdElapsed = 3_000L)
        assertEquals(ControlActionResult.STATE_CHANGED, db.issuePreOpenGateResult(replacement, day = today).code)

        assertTrue(db.cancelPreOpenGate(abandoned.token, abandoned.packageName, 2_000L, expectedOwnerGeneration = 0L))
        assertEquals("CANCEL", db.preOpenGateRecord(abandoned.token)?.completedAction)
        assertEquals(0, db.dailyLaunchCount(abandoned.packageName, today))
        assertEquals(0L, db.completedPreOpenGateCount(abandoned.packageName, today))
        assertTrue(db.issuePreOpenGate(replacement, day = today))

        val claimed = db.claimPreOpenGate(replacement.token, replacement.targetUid, false,
            replacement.identity, replacement.identity, 3_000L, 9).record!!
        assertFalse(db.cancelPreOpenGate(replacement.token, replacement.packageName, 3_001L, expectedOwnerGeneration = 0L))
        assertEquals(ControlActionResult.SUCCESS, submit(claimed, now = 4_000L, date = today).code)
        assertEquals(1, db.dailyLaunchCount(abandoned.packageName, today))
        val duplicate = replacement.copy(token = UUID.randomUUID().toString(), createdElapsed = 5_000L)
        assertEquals(ControlActionResult.STATE_CHANGED, db.issuePreOpenGateResult(duplicate, day = today).code)
    }

    @Test fun fiveMinuteWaitCanReReserveTheExpiredTwoMinuteSlot() {
        val t = issue(ticket(wait = 300, limit = 1))
        assertEquals(ControlActionResult.SUCCESS, submit(t, now = 301_000L).code)
        assertEquals(1, db.dailyLaunchCount(t.packageName, day))
        assertEquals(1L, db.completedPreOpenGateCount(t.packageName, day))
    }

    @Test fun lostSlotReturnsExplicitQuotaWithoutPartialLaunchOrGateCount() {
        val t = issue(ticket(wait = 300, limit = 1))
        assertTrue(db.recordDailyLaunch(t.packageName, day, 150_000L, "otherlaunch-001", 1).accepted)
        val before = db.preferences("daily_launch_quota_v1").all
        assertEquals(ControlActionResult.QUOTA_EXHAUSTED, submit(t, now = 301_000L).code)
        assertEquals(before, db.preferences("daily_launch_quota_v1").all)
        assertEquals(0L, db.completedPreOpenGateCount(t.packageName, day))
        assertNull(db.preOpenGateRecord(t.token)?.completedAction)
    }

    @Test fun recalculatedSubMinuteQuotaCanBeConfirmedAfterStaleSelectionFails() {
        val t = issue(ticket())
        assertEquals(ControlActionResult.QUOTA_EXHAUSTED, submit(t, cap = 20_000L).code)
        assertEquals(ControlActionResult.SUCCESS, submit(t, id = "request-002", duration = 20_000L, cap = 20_000L).code)
        assertEquals(20_000L, query(t, "request-002").record?.planMillis)
    }

    @Test fun useRemainderCommitsTheFreshDurationAndRetryCannotExtendIt() {
        val t = issue(ticket().copy(maxPlanMillis = 20_000L))
        val result = submit(t, action = "USE_REMAINDER", duration = 20_000L, cap = 17_123L)
        assertEquals(ControlActionResult.SUCCESS, result.code)
        assertEquals("CONFIRM", result.record?.completedAction)
        assertEquals(17_123L, result.record?.planMillis)
        assertEquals(17_123L, submit(t, action = "USE_REMAINDER", duration = 20_000L, cap = 20_000L).record?.planMillis)
        assertEquals(1L, db.completedPreOpenGateCount(t.packageName, day))
    }

    @Test fun commitAndIntermediateWriteFailuresRollbackEveryAuthority() {
        for (namespace in listOf("daily_gate_count_v1", "pre_open_gate_v1", "final")) {
            val t = issue(ticket("test.${namespace.replace('_', 'x')}", limit = 1))
            val beforeLaunch = db.preferences("daily_launch_quota_v1").all
            val beforeGates = db.preferences("pre_open_gate_v1").all
            val beforeCounts = db.preferences("daily_gate_count_v1").all
            if (namespace == "final") db.beforeCommitForTests = { error("injected") }
            else db.beforeStateWriteForTests = { if (it == namespace) error("injected") }
            try { submit(t); fail("Must not publish a result before commit") } catch (_: IllegalStateException) { }
            db.beforeCommitForTests = null
            db.beforeStateWriteForTests = null
            assertEquals(beforeLaunch, db.preferences("daily_launch_quota_v1").all)
            assertEquals(beforeGates, db.preferences("pre_open_gate_v1").all)
            assertEquals(beforeCounts, db.preferences("daily_gate_count_v1").all)
            assertEquals(ControlActionResult.SUCCESS, submit(t).code)
        }
    }

    @Test fun newOwnerFencesStaleContainerAndStaleCancel() {
        val first = issue(ticket())
        val next = db.claimPreOpenGate(first.token, first.targetUid, false, first.identity, first.identity, 2_000L, 9).record!!
        assertEquals(ControlActionResult.STATE_CHANGED, submit(first).code)
        assertFalse(db.cancelPreOpenGate(first.token, first.packageName, 2_000L, first.ownerGeneration))
        assertEquals(ControlActionResult.SUCCESS, submit(next).code)
    }

    @Test fun uidBootIdentityAndDeadlineCannotAuthorizeAStaleTicket() {
        val t = issue(ticket())
        fun claim(uid: Int = t.targetUid, boot: Int = 9, now: Long = 2_000L,
            current: PreOpenGateTransactionPolicy.Identity = t.identity) =
            db.claimPreOpenGate(t.token, uid, false, t.identity, current, now, boot).code
        assertEquals(ControlActionResult.UNAVAILABLE, claim(uid = 98765))
        assertEquals(ControlActionResult.EXPIRED, claim(boot = 10))
        assertEquals(ControlActionResult.EXPIRED, claim(now = t.expiresElapsed))
        assertEquals(ControlActionResult.STATE_CHANGED, claim(current = t.identity.copy(sessionId = "different-session")))
        assertEquals(ControlActionResult.STATE_CHANGED, claim(current = t.identity.copy(ruleVersion = 5)))
        assertEquals(ControlActionResult.STATE_CHANGED, claim(current = t.identity.copy(groupId = "different-group")))
        assertEquals(ControlActionResult.STATE_CHANGED, claim(current = t.identity.copy(modeGeneration = 4)))
        assertEquals(0L, db.completedPreOpenGateCount(t.packageName, day))
    }

    @Test fun receiptsAndTicketsAreBoundedWithoutEvictingReplayProtection() {
        val t = issue(ticket(wait = 300))
        repeat(PreOpenGateTransactionPolicy.MAX_REQUESTS_PER_TICKET) {
            assertEquals(ControlActionResult.WAIT_PENDING, submit(t, id = "request-$it").code)
        }
        assertEquals(ControlActionResult.UNAVAILABLE, submit(t, id = "request-overflow").code)
        assertEquals(PreOpenGateTransactionPolicy.MAX_REQUESTS_PER_TICKET, db.preOpenGateRecord(t.token)?.requests?.size)
        repeat(PreOpenGateTransactionPolicy.MAX_TICKETS_PER_APP - 1) { assertTrue(db.issuePreOpenGate(ticket(), day = day)) }
        assertFalse(db.issuePreOpenGate(ticket(), day = day))
        assertEquals(ControlActionResult.WAIT_PENDING, query(t, "request-0").code)
    }

    @Test fun legacyCompletionAndOneShotConsumptionStillWork() {
        val t = ticket().copy(protocolVersion = 1)
        assertTrue(db.issuePreOpenGate(t, day = day))
        assertNotNull(db.completePreOpenGate(t.token, "SKIP", 0L, t.ruleVersion, t.groupId, t.groupVersion,
            t.protectionModeGeneration, 2_000L, currentBoot = 9, day = day))
        assertNotNull(db.consumePreOpenGateResult(t.token, t.packageName, 3_000L, 9))
        assertNull(db.consumePreOpenGateResult(t.token, t.packageName, 3_000L, 9))
        assertEquals(1L, db.completedPreOpenGateCount(t.packageName, day))
    }

    @Test fun malformedActionNeverPersistsAReceiptOrChangesCounters() {
        val t = issue(ticket(limit = 1))
        val before = db.preferences("pre_open_gate_v1").all
        assertEquals(ControlActionResult.UNAVAILABLE, submit(t, action = "x".repeat(500_000)).code)
        assertEquals(before, db.preferences("pre_open_gate_v1").all)
        assertEquals(0L, db.completedPreOpenGateCount(t.packageName, day))
        assertEquals(0, db.dailyLaunchCount(t.packageName, day))
    }

    @Test fun reservedFinalSlotReportsQuotaExhaustedWithoutIssuingPartialTicket() {
        issue(ticket(limit = 1))
        val next = ticket(limit = 1)
        val before = db.preferences("daily_launch_quota_v1").all
        assertEquals(ControlActionResult.QUOTA_EXHAUSTED, db.issuePreOpenGateResult(next, day = day).code)
        assertNull(db.preOpenGateRecord(next.token))
        assertEquals(before, db.preferences("daily_launch_quota_v1").all)
    }

    @Test fun concurrentRetriesCommitOneLaunchOneCountAndOneReceipt() {
        val t = issue(ticket(limit = 1))
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        val start = java.util.concurrent.CountDownLatch(1)
        try {
            val results = (1..8).map { pool.submit<ControlActionResult> { start.await(); submit(t).code } }
            start.countDown()
            results.forEach { assertEquals(ControlActionResult.SUCCESS, it.get(10, java.util.concurrent.TimeUnit.SECONDS)) }
            assertEquals(1, db.dailyLaunchCount(t.packageName, day))
            assertEquals(1L, db.completedPreOpenGateCount(t.packageName, day))
            assertEquals(1, db.preOpenGateRecord(t.token)?.requests?.size)
        } finally { pool.shutdownNow() }
    }
}
