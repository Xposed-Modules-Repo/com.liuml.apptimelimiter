package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S01–S17 逐阶段 + B01–B14 逐绕过点。
 *
 * 断言口径：**先决阶段给 `AllowWithNotice`，只有 S13/S14 能产出 `Block`，且只有 QUOTA 那一行
 * `startsCooldown = true`**。B 表每条的"目标态"就是这里的一条断言——它证明"策略层拦得住"，
 * 不证明生产已经这么调（接线在 B1 之后）。
 */
class GateOutcomePolicyTest {

    private fun blockOf(decision: GateDecision): GateDecision.Block {
        assertTrue("expected a Block, got $decision", decision is GateDecision.Block)
        return decision as GateDecision.Block
    }

    private fun noticeOf(decision: GateDecision): GateNotice {
        assertTrue("expected an AllowWithNotice, got $decision", decision is GateDecision.AllowWithNotice)
        return (decision as GateDecision.AllowWithNotice).reason
    }

    // ---------------- S01–S12：先决阶段 ----------------

    @Test
    fun s01DuplicateResumeIsExplainedInsteadOfJudged() {
        val decision = GateOutcomePolicy.decide(
            GateRequest(
                duplicateResume = true,
                scheduleBlocked = true,
                cooldownRemainingMillis = 60_000L,
                reachedKinds = setOf(QuotaKind.APP_DAILY),
            ),
        )
        assertEquals(GateNotice.DUPLICATE_RESUME, noticeOf(decision))
    }

    @Test
    fun s02AFreshlyReloadedRuleIsNotJudgedOnTheSamePass() {
        val decision = GateOutcomePolicy.decide(
            GateRequest(ruleLoaded = false, scheduleBlocked = true),
        )
        assertEquals(GateNotice.RULE_RELOADED, noticeOf(decision))
    }

    @Test
    fun s03RefreshingTheParentOverrideSkipsTheGateOnce() {
        val decision = GateOutcomePolicy.decide(
            GateRequest(parentOverrideRefreshed = true, reachedKinds = setOf(QuotaKind.APP_DAILY)),
        )
        assertEquals(GateNotice.PARENT_OVERRIDE_REFRESHED, noticeOf(decision))
    }

    @Test
    fun s04YieldingToAnotherProtectionModeIsANoticeNotABlock() {
        val decision = GateOutcomePolicy.decide(
            GateRequest(modeYielded = true, reachedKinds = setOf(QuotaKind.APP_DAILY)),
        )
        assertEquals(GateNotice.MODE_YIELDED, noticeOf(decision))
    }

    @Test
    fun s05FocusBlockingComesBeforeEveryAllowance() {
        val decision = GateOutcomePolicy.decide(
            GateRequest(
                pomodoroFocusBlocked = true,
                reachedKinds = setOf(QuotaKind.APP_DAILY, QuotaKind.APP_PER_LAUNCH),
                dailyLaunchLimitReached = true,
            ),
        )
        assertEquals(GateNotice.POMODORO_FOCUS, noticeOf(decision))
    }

    @Test
    fun s06TheUnifiedGateDefersTheJudgementAndSaysSo() {
        val decision = GateOutcomePolicy.decide(
            GateRequest(unifiedGateActive = true, reachedKinds = setOf(QuotaKind.GROUP_DAILY)),
        )
        assertEquals(GateNotice.UNIFIED_GATE_DEFERRED, noticeOf(decision))
    }

    @Test
    fun s07ADisabledRuleNeverBlocks() {
        val decision = GateOutcomePolicy.decide(
            GateRequest(masterEnabled = false, scheduleBlocked = true, dailyLaunchLimitReached = true),
        )
        assertEquals(GateNotice.MASTER_DISABLED, noticeOf(decision))
    }

    @Test
    fun s08ARuntimeResetIsNotARestriction() {
        val decision = GateOutcomePolicy.decide(
            GateRequest(runtimeReset = true, reachedKinds = setOf(QuotaKind.APP_DAILY)),
        )
        assertEquals(GateNotice.RUNTIME_RESET, noticeOf(decision))
    }

    @Test
    fun s09CompletingThePreOpenGatePassesOnce() {
        val decision = GateOutcomePolicy.decide(
            GateRequest(preOpenCompleted = true, cooldownRemainingMillis = 1L),
        )
        assertEquals(GateNotice.PRE_OPEN_COMPLETED, noticeOf(decision))
    }

    @Test
    fun s10StartingANewPerLaunchCyclePasses() {
        val decision = GateOutcomePolicy.decide(
            GateRequest(perLaunchCycleRestarted = true, reachedKinds = setOf(QuotaKind.APP_PER_LAUNCH)),
        )
        assertEquals(GateNotice.PER_LAUNCH_CYCLE_RESTARTED, noticeOf(decision))
    }

    @Test
    fun s11CountingALaunchDoesNotBlockTheSamePass() {
        val decision = GateOutcomePolicy.decide(
            GateRequest(launchCounted = true, dailyLaunchUsed = 5, dailyLaunchLimit = 5),
        )
        assertEquals(GateNotice.LAUNCH_COUNT_RECORDED, noticeOf(decision))
    }

    @Test
    fun s12AParentSessionSuspendsTheGateExplicitly() {
        val decision = GateOutcomePolicy.decide(
            GateRequest(parentSessionActive = true, reachedKinds = setOf(QuotaKind.APP_DAILY)),
        )
        assertEquals(GateNotice.PARENT_SESSION_SUSPENDED, noticeOf(decision))
    }

    // ---------------- S13：硬门禁 ----------------

    @Test
    fun s13TheScheduleBlocksFirstAndNeverStartsACooldown() {
        val block = blockOf(
            GateOutcomePolicy.decide(
                GateRequest(
                    scheduleBlocked = true,
                    cooldownRemainingMillis = 60_000L,
                    reachedKinds = setOf(QuotaKind.APP_DAILY),
                ),
            ),
        )
        assertEquals(GateStage.HARD_GATE, block.stage)
        assertEquals(LimitBlockReason.SCHEDULE, block.reason)
        assertFalse(block.startsCooldown)
        assertTrue(block.limitHitEligible)
    }

    @Test
    fun s13AnExistingCooldownBlocksButIsNotClaimedAgain() {
        val block = blockOf(
            GateOutcomePolicy.decide(
                GateRequest(cooldownRemainingMillis = 90_000L, reachedKinds = setOf(QuotaKind.APP_DAILY)),
            ),
        )
        assertEquals(LimitBlockReason.COOLDOWN, block.reason)
        assertFalse(block.startsCooldown)
    }

    @Test
    fun s13OnlyTheQuotaExitMayStartACooldown() {
        val quota = blockOf(GateOutcomePolicy.decide(GateRequest(reachedKinds = setOf(QuotaKind.GROUP_DAILY))))
        assertEquals(LimitBlockReason.QUOTA, quota.reason)
        assertTrue(quota.startsCooldown)
        assertFalse(quota.sessionPlanAllowed)

        val open = blockOf(GateOutcomePolicy.decide(GateRequest(dailyLaunchLimitReached = true)))
        assertEquals(LimitBlockReason.DAILY_LAUNCH_LIMIT, open.reason)
        assertFalse(open.startsCooldown)

        val schedule = blockOf(GateOutcomePolicy.decide(GateRequest(scheduleBlocked = true)))
        assertFalse(schedule.startsCooldown)
    }

    // ---------------- S14：启动次数 ----------------

    @Test
    fun s14TheOpenLimitBlocksAtItsOwnStage() {
        val block = blockOf(
            GateOutcomePolicy.decide(GateRequest(dailyLaunchUsed = 5, dailyLaunchLimit = 5)),
        )
        assertEquals(GateStage.DAILY_LAUNCH_PRECHECK, block.stage)
        assertEquals(LimitBlockReason.DAILY_LAUNCH_LIMIT, block.reason)
        assertFalse(block.startsCooldown)
    }

    @Test
    fun s14AnUnreadableOpenCountIsNeverTreatedAsReached() {
        val decision = GateOutcomePolicy.decide(
            GateRequest(dailyLaunchUsed = null, dailyLaunchLimit = 5),
        )
        assertEquals(GateNotice.NO_BLOCKING_EVIDENCE, noticeOf(decision))
        assertFalse(GateOutcomePolicy.openLimitReached(GateRequest(dailyLaunchUsed = null, dailyLaunchLimit = 5)))
    }

    @Test
    fun s14AGroupMemberIgnoresThePausedPersonalOpenLimit() {
        val request = GateRequest(
            grouped = true,
            dailyLaunchLimitReached = true,
            dailyLaunchUsed = 5,
            dailyLaunchLimit = 5,
        )
        assertEquals(GateNotice.NO_BLOCKING_EVIDENCE, noticeOf(GateOutcomePolicy.decide(request)))
        assertFalse(GateOutcomePolicy.openLimitReached(request))
    }

    @Test
    fun s14AnUnsetOpenLimitIsNotAnExhaustedOne() {
        // 上限 <= 0 是"没配置"，不是"已经用完"：否则 0/0 会把所有人拦在门外。
        assertFalse(GateOutcomePolicy.openLimitReached(GateRequest(dailyLaunchUsed = 0, dailyLaunchLimit = 0)))
        assertFalse(GateOutcomePolicy.openLimitReached(GateRequest(dailyLaunchUsed = 0, dailyLaunchLimit = -1)))
        assertTrue(GateOutcomePolicy.openLimitReached(GateRequest(dailyLaunchUsed = 1, dailyLaunchLimit = 1)))
    }

    // ---------------- S15–S17 ----------------

    @Test
    fun s15AndS16PassWhenThereIsNoEvidence() {
        assertEquals(
            GateNotice.NO_BLOCKING_EVIDENCE,
            noticeOf(GateOutcomePolicy.decide(GateRequest())),
        )
    }

    @Test
    fun sessionPlanExpiryNeverStartsCooldown() {
        val request = GateRequest(planActive = true, planRemainingMillis = 0L)
        val decision = GateOutcomePolicy.decide(request)
        assertEquals(GateNotice.SESSION_PLAN_EXPIRED, noticeOf(decision))
        assertTrue(GateOutcomePolicy.planExpired(request))

        // 计划到期不是额度退出：认领函数必须直接给出"不起冷却"。
        assertSame(
            CooldownClaim.None,
            GateOutcomePolicy.cooldownClaim(
                reason = null,
                newlyBlocked = true,
                configuredDurationMillis = 30 * 60 * 1000L,
                existingRemainingMillis = 0L,
                extensionWindowActive = false,
                extensionPurchasable = false,
            ),
        )
    }

    @Test
    fun aRunningPlanIsNotMistakenForAnExpiredOne() {
        assertFalse(GateOutcomePolicy.planExpired(GateRequest(planActive = true, planRemainingMillis = 1L)))
        assertFalse(GateOutcomePolicy.planExpired(GateRequest(planActive = false, planRemainingMillis = 0L)))
    }

    // ---------------- B01–B14：绕过点 ----------------

    @Test
    fun b01TheUnifiedGateKeepsItsOwnNoticeInsteadOfAFakeReason() {
        assertEquals(
            GateNotice.UNIFIED_GATE_DEFERRED,
            noticeOf(GateOutcomePolicy.decide(GateRequest(unifiedGateActive = true, scheduleBlocked = true))),
        )
    }

    @Test
    fun b02AParentSessionSuspendsInsteadOfSkippingTheTable() {
        val decision = GateOutcomePolicy.decide(
            GateRequest(parentSessionActive = true, scheduleBlocked = true, dailyLaunchLimitReached = true),
        )
        assertEquals(GateNotice.PARENT_SESSION_SUSPENDED, noticeOf(decision))
    }

    @Test
    fun b03FocusBlockingIsAVisibleStateNotASilentReturn() {
        val decision = GateOutcomePolicy.decide(GateRequest(pomodoroFocusBlocked = true))
        assertEquals(GateNotice.POMODORO_FOCUS, noticeOf(decision))
    }

    @Test
    fun b04ModeYieldIsAVisibleStateNotASilentReturn() {
        val decision = GateOutcomePolicy.decide(GateRequest(modeYielded = true))
        assertEquals(GateNotice.MODE_YIELDED, noticeOf(decision))
    }

    @Test
    fun b05ADisabledRuleStopsTheTableEarly() {
        assertEquals(
            GateNotice.MASTER_DISABLED,
            noticeOf(GateOutcomePolicy.decide(GateRequest(masterEnabled = false, launchCounted = true))),
        )
    }

    @Test
    fun b06TheOpenLimitIsDecidedByTheSameTableEvenWhenTheGateIsClear() {
        // 历史上 gate 说 null、前置闸说满，两个结论打架；现在只有一张表、一个结论。
        val request = GateRequest(dailyLaunchLimitReached = true)
        assertEquals(GateDecision.AllowWithNotice(GateNotice.NO_BLOCKING_EVIDENCE), GateOutcomePolicy.decide(
            request.copy(dailyLaunchLimitReached = false, dailyLaunchUsed = 4, dailyLaunchLimit = 5),
        ))
        assertEquals(
            GateStage.DAILY_LAUNCH_PRECHECK,
            blockOf(GateOutcomePolicy.decide(request)).stage,
        )
    }

    @Test
    fun b07ATemporaryAllowanceIsNotAGateInput() {
        // 临时授权发生在 exit 骨架里（T2），策略层看不见它；看不见就不许凭空造原因。
        assertEquals(
            GateNotice.NO_BLOCKING_EVIDENCE,
            noticeOf(GateOutcomePolicy.decide(GateRequest(dailyLaunchLimitReached = false))),
        )
    }

    @Test
    fun b08TheOpenLimitBlockLeavesRoomForThePinGate() {
        val block = blockOf(GateOutcomePolicy.decide(GateRequest(dailyLaunchLimitReached = true)))
        assertFalse("PIN 倒计时仍然要能出现，所以这次不许起冷却", block.startsCooldown)
    }

    @Test
    fun b09TheSameRequestProducesTheSamePageIdentity() {
        val request = GateRequest(reachedKinds = setOf(QuotaKind.APP_DAILY))
        assertEquals(GateOutcomePolicy.decide(request), GateOutcomePolicy.decide(request))
    }

    @Test
    fun b10ADisplayReasonIsNeverAnInput() {
        // 页面原因可以被 RestPagePolicy 改写成 COOLDOWN（展示需要），但那不是判定输入：
        // 没有剩余冷却、也没有 reachedKinds 时，结论必须是"没东西拦"。
        assertEquals(
            GateNotice.NO_BLOCKING_EVIDENCE,
            noticeOf(GateOutcomePolicy.decide(GateRequest(cooldownRemainingMillis = 0L))),
        )
    }

    @Test
    fun b11WithdrawingAFinishedTargetIsNotAGateInput() {
        assertEquals(
            GateNotice.NO_BLOCKING_EVIDENCE,
            noticeOf(GateOutcomePolicy.decide(GateRequest())),
        )
    }

    @Test
    fun b12TheBlockCarriesStageAndReasonSoThePageNeedNotRecompute() {
        val block = blockOf(GateOutcomePolicy.decide(GateRequest(reachedKinds = setOf(QuotaKind.APP_DAILY))))
        assertEquals("S13", block.stage.code)
        assertEquals(LimitBlockReason.QUOTA, block.reason)
    }

    @Test
    fun b13ReEvaluatingTheSameRuleTwiceYieldsTheSameDecision() {
        val request = GateRequest(reachedKinds = setOf(QuotaKind.APP_DAILY, QuotaKind.GROUP_DAILY))
        assertEquals(GateOutcomePolicy.decide(request), GateOutcomePolicy.decide(request))
    }

    @Test
    fun b14SuppressingATransientSurfaceDoesNotChangeTheDecision() {
        val request = GateRequest(scheduleBlocked = true)
        assertEquals(GateOutcomePolicy.decide(request), GateOutcomePolicy.decide(request.copy()))
    }

    // ---------------- 冷却认领（C1a / C1b / C1c 的谓词部分） ----------------

    @Test
    fun c1aTheFirstQuotaExitHoldsTheCooldownWhileAnExtensionIsPurchasable() {
        val claim = GateOutcomePolicy.cooldownClaim(
            reason = LimitBlockReason.QUOTA,
            newlyBlocked = true,
            configuredDurationMillis = 30 * 60 * 1000L,
            existingRemainingMillis = 0L,
            extensionWindowActive = false,
            extensionPurchasable = true,
        )
        assertEquals(
            CooldownClaim.Hold(ForceExitDeferReason.EXTENSION_AVAILABLE, capped = false),
            claim,
        )
    }

    @Test
    fun c1bTheExitThatSpentTheLastExtensionStartsTheCooldown() {
        val claim = GateOutcomePolicy.cooldownClaim(
            reason = LimitBlockReason.QUOTA,
            newlyBlocked = true,
            configuredDurationMillis = 30 * 60 * 1000L,
            existingRemainingMillis = 0L,
            extensionWindowActive = false,
            extensionPurchasable = false,
        )
        assertEquals(CooldownClaim.Claim(30 * 60 * 1000L), claim)
    }

    @Test
    fun c1cAnActiveExtensionWindowDefersTheCooldownAndWinsOverPurchasable() {
        val claim = GateOutcomePolicy.cooldownClaim(
            reason = LimitBlockReason.QUOTA,
            newlyBlocked = true,
            configuredDurationMillis = 30 * 60 * 1000L,
            existingRemainingMillis = 0L,
            extensionWindowActive = true,
            extensionPurchasable = true,
        )
        assertEquals(CooldownClaim.Hold(ForceExitDeferReason.ACTIVE_EXTENSION, capped = false), claim)
    }

    @Test
    fun aHeldCounterTurnsTheSecondUnknownExitIntoARealClaim() {
        val outcome = ForceExitReasonPolicy.decide(
            blockStage = GateStage.HARD_GATE,
            startsCooldown = true,
            configuredDurationMillis = 30 * 60 * 1000L,
            existingRemainingMillis = 0L,
            extensionWindowActive = false,
            extensionPurchasable = true,
            unknownHeldToday = true,
        )
        assertEquals(
            ForceExitCooldown.ClaimCooldown(30 * 60 * 1000L, cappedByHeldCounter = true),
            outcome,
        )
        assertTrue(ForceExitReasonPolicy.claimsCooldown(outcome))
    }

    @Test
    fun aRunningCooldownIsNotClaimedTwice() {
        assertSame(
            CooldownClaim.None,
            GateOutcomePolicy.cooldownClaim(
                reason = LimitBlockReason.QUOTA,
                newlyBlocked = true,
                configuredDurationMillis = 30 * 60 * 1000L,
                existingRemainingMillis = 1L,
                extensionWindowActive = false,
                extensionPurchasable = false,
            ),
        )
    }

    @Test
    fun aDisabledCooldownConfigNeverClaims() {
        assertSame(
            CooldownClaim.None,
            GateOutcomePolicy.cooldownClaim(
                reason = LimitBlockReason.QUOTA,
                newlyBlocked = true,
                configuredDurationMillis = 0L,
                existingRemainingMillis = 0L,
                extensionWindowActive = false,
                extensionPurchasable = false,
            ),
        )
    }

    @Test
    fun theOpenLimitAndTheScheduleNeverAskForACooldown() {
        for (reason in listOf(LimitBlockReason.DAILY_LAUNCH_LIMIT, LimitBlockReason.SCHEDULE)) {
            assertSame(
                "reason=$reason",
                CooldownClaim.None,
                GateOutcomePolicy.cooldownClaim(
                    reason = reason,
                    newlyBlocked = true,
                    configuredDurationMillis = 30 * 60 * 1000L,
                    existingRemainingMillis = 0L,
                    extensionWindowActive = false,
                    extensionPurchasable = false,
                ),
            )
        }
    }

    @Test
    fun aQuotaReachedLedgerNeverCountsTheOpenLimitAsAllowance() {
        assertFalse(GateOutcomePolicy.quotaReached(GateRequest(reachedKinds = setOf(QuotaKind.APP_DAILY_LAUNCH))))
        assertTrue(GateOutcomePolicy.quotaReached(GateRequest(reachedKinds = setOf(QuotaKind.APP_DAILY))))
    }

    /**
     * `GateDecision.Allow` 目前没有产出者：先决阶段必须说清"为什么没判"（notice），判定过的必须
     * 说清"拦在哪一阶段"（Block）。这条把该事实钉住——将来谁想 return Allow 放行，先得删掉这条测试。
     */
    @Test
    fun decideNeverNeedsTheBareAllowBranch() {
        val precedence = listOf(
            "duplicateResume" to GateRequest(duplicateResume = true),
            "ruleReloaded" to GateRequest(ruleLoaded = false),
            "parentOverrideRefreshed" to GateRequest(parentOverrideRefreshed = true),
            "modeYielded" to GateRequest(modeYielded = true),
            "pomodoroFocusBlocked" to GateRequest(pomodoroFocusBlocked = true),
            "unifiedGateActive" to GateRequest(unifiedGateActive = true),
            "masterDisabled" to GateRequest(masterEnabled = false),
            "runtimeReset" to GateRequest(runtimeReset = true),
            "preOpenCompleted" to GateRequest(preOpenCompleted = true),
            "perLaunchCycleRestarted" to GateRequest(perLaunchCycleRestarted = true),
            "launchCounted" to GateRequest(launchCounted = true),
            "parentSessionActive" to GateRequest(parentSessionActive = true),
        )
        precedence.forEach { (name, request) ->
            val decision = GateOutcomePolicy.decide(request)
            assertNotSame("$name must never use the bare Allow branch", GateDecision.Allow, decision)
            assertTrue("$name should be explained as a notice, got $decision", decision is GateDecision.AllowWithNotice)
        }

        val enforcement = listOf(
            "schedule" to GateRequest(scheduleBlocked = true),
            "cooldown" to GateRequest(cooldownRemainingMillis = 60_000L),
            "quota" to GateRequest(reachedKinds = setOf(QuotaKind.APP_DAILY)),
            "openLimit" to GateRequest(dailyLaunchLimitReached = true),
        )
        enforcement.forEach { (name, request) ->
            val decision = GateOutcomePolicy.decide(request)
            assertNotSame("$name must never use the bare Allow branch", GateDecision.Allow, decision)
            assertTrue("$name should be a Block, got $decision", decision is GateDecision.Block)
        }

        val planExpiry = GateOutcomePolicy.decide(GateRequest(planActive = true, planRemainingMillis = 0L))
        assertNotSame("plan expiry must never use the bare Allow branch", GateDecision.Allow, planExpiry)
        assertEquals(GateNotice.SESSION_PLAN_EXPIRED, noticeOf(planExpiry))

        val clear = GateOutcomePolicy.decide(GateRequest())
        assertNotSame("the clear path must say so, not fall through", GateDecision.Allow, clear)
        assertEquals(GateNotice.NO_BLOCKING_EVIDENCE, noticeOf(clear))
    }
}
