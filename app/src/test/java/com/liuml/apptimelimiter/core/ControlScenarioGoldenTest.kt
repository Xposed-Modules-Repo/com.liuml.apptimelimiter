package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The real-device checklist (§12.3 R1–R9) expressed as pure policy combinations.
 *
 * Each case names the device scenario it replaces and asserts concrete numbers, so a reviewer
 * without a phone can still prove that a refactor did not change the control semantics. These are
 * **not** a substitute for the device run: they cover the arithmetic and ordering, not the Android
 * lifecycle, the provider transport or the LSPosed hook wiring.
 */
class ControlScenarioGoldenTest {
    private companion object {
        const val MINUTE = 60_000L
        const val DAY = 2026323        // 2026-11-19
        const val PREV_DAY = 2026322   // 2026-11-18
        const val NEXT_DAY = 2026324   // 2026-11-20
        const val BOOT = 7
        const val GROUP_MEMBERS_REVISION = 55L
        const val RESET_GAP = 30 * MINUTE
    }

    /** Sends one group-session frame and returns the update. */
    private fun groupUpdate(
        existing: SharedGroupSessionRecord,
        action: SharedGroupSessionAction,
        ownerId: String,
        groupVersion: Long,
        expectedSessionId: String,
        generatedSessionId: String,
        segmentId: String = "",
        segmentMillis: Long = 0L,
        nowElapsedMillis: Long,
        bootCount: Int = BOOT,
        memberSetRevision: Long = GROUP_MEMBERS_REVISION,
    ) = SharedGroupSessionPolicy.update(
        existing = existing,
        action = action,
        groupVersion = groupVersion,
        bootCount = bootCount,
        ownerId = ownerId,
        expectedSessionId = expectedSessionId,
        generatedSessionId = generatedSessionId,
        segmentId = segmentId,
        segmentMillis = segmentMillis,
        nowElapsedMillis = nowElapsedMillis,
        resetGapMillis = RESET_GAP,
        memberSetRevision = memberSetRevision,
    )

    /**
     * §12.3 **R1** — 用满单次额度触发冷却 → 管理端保存该应用规则 → 重开：仍提示剩余冷却，起点未刷新。
     * The incident identity deliberately ignores the rule version, so the save cannot arm a second
     * cooldown, and the break page keeps the absolute deadline even when the edit disables it.
     */
    @Test fun `R1 saving a rule never refreshes the running cooldown`() {
        val dayToken = "2026-11-19"
        val reached = setOf(QuotaKind.APP_DAILY)
        val incidentBefore = QuotaIncidentPolicy.incidentId("com.a", "g1", dayToken, "proc-1", reached)
        assertEquals("app-daily|com.a|2026-11-19", incidentBefore)

        val first = SharedCooldownPolicy.claim(
            existingRecord = SharedCooldownRecord(),
            handledIncidentIds = emptyList(),
            incidentId = incidentBefore!!,
            sourcePackage = "com.a",
            occurredAtMillis = 1_000_000L,
            durationMillis = 5 * MINUTE,
            nowMillis = 1_000_000L,
            nowElapsedMillis = 5_000L,
            nowBootCount = BOOT,
        )
        assertEquals(SharedCooldownClaimStatus.STARTED, first.status)
        assertEquals(1_300_000L, first.record.endsAtMillis)

        // Saving the rule (a new runtime revision) does not change the incident id.
        val incidentAfter = QuotaIncidentPolicy.incidentId("com.a", "g1", dayToken, "proc-1", reached)
        assertEquals(incidentBefore, incidentAfter)

        val second = SharedCooldownPolicy.claim(
            existingRecord = first.record,
            handledIncidentIds = first.handledIncidentIds,
            incidentId = incidentAfter!!,
            sourcePackage = "com.a",
            occurredAtMillis = 1_200_000L,
            durationMillis = 5 * MINUTE,
            nowMillis = 1_200_000L,
            nowElapsedMillis = 6_000L,
            nowBootCount = BOOT,
        )
        assertEquals(SharedCooldownClaimStatus.ALREADY_HANDLED, second.status)
        assertEquals(1_300_000L, second.record.endsAtMillis)
        assertEquals(100_000L, SharedCooldownPolicy.remainingMillis(second.record, 1_200_000L))

        // The break page still shows the old deadline even though the edit turned cooldown off.
        assertEquals(
            1_300_000L,
            BreakPageSnapshotPolicy.effectiveCooldownEndMillis(
                configuredCooldown = false,
                incomingEndMillis = 0L,
                sharedEndMillis = second.record.endsAtMillis,
                snapshotEndMillis = 0L,
            ),
        )
    }

    /**
     * §12.3 **R2** — 组单次用掉 60% → 保存分组名 → 重开 A/B：剩余 40%，不回满。
     * Renaming bumps the group version; the member set is unchanged, so the session survives.
     */
    @Test fun `R2 renaming a group keeps the shared 60 percent already spent`() {
        val budget = 1_000_000L
        val entered = groupUpdate(
            existing = SharedGroupSessionRecord(),
            action = SharedGroupSessionAction.ENTER,
            ownerId = "pkg.a",
            groupVersion = 10L,
            expectedSessionId = "",
            generatedSessionId = "sess-1",
            nowElapsedMillis = 1_000L,
        )
        assertEquals("sess-1", entered.record.sessionId)

        val spent = groupUpdate(
            existing = entered.record,
            action = SharedGroupSessionAction.COMMIT,
            ownerId = "pkg.a",
            groupVersion = 10L,
            expectedSessionId = "sess-1",
            generatedSessionId = "unused",
            segmentId = "seg-1",
            segmentMillis = 600_000L,
            nowElapsedMillis = 40_000L,
        )
        assertEquals(600_000L, spent.record.usedMillis)
        assertFalse(spent.restarted)

        // Rename: version 10 -> 11, same member set, member B enters.
        val renamed = groupUpdate(
            existing = spent.record,
            action = SharedGroupSessionAction.ENTER,
            ownerId = "pkg.b",
            groupVersion = 11L,
            expectedSessionId = "",
            generatedSessionId = "sess-2",
            nowElapsedMillis = 60_000L,
        )
        assertFalse(renamed.restarted)
        assertEquals("sess-1", renamed.record.sessionId)
        assertEquals(600_000L, renamed.record.usedMillis)
        assertEquals(budget - 600_000L, budget - renamed.record.usedMillis)
    }

    /**
     * §12.3 **R7** — 单次额度用到 90% → 保存一次 → 返回应用：剩余仍是 10%，当日统计无缺口。
     * The commit must run before the runtime reset, otherwise the in-flight segment is dropped.
     */
    @Test fun `R7 saving a rule commits the running segment before it resets`() {
        val limit = 1_000_000L
        val steps = RuntimeChangeOrderingPolicy.steps(RuntimeEvent.RULE_SAVED)
        assertEquals(
            listOf(RuntimeStep.CommitSegment, RuntimeStep.ApplyRuntimeReset),
            steps,
        )

        val executed = RuntimeChangeOrderingPolicy.RuntimeStepRecorder(RuntimeEvent.RULE_SAVED)
        var committed = 900_000L   // 90% already charged
        steps.forEach { step ->
            when (step) {
                RuntimeStep.CommitSegment -> {
                    committed += 60_000L
                    executed.record(step)
                }
                // The reset clears the per-launch cycle; it must not zero the charged usage.
                RuntimeStep.ApplyRuntimeReset -> {
                    assertEquals(960_000L, committed)
                    executed.record(step)
                }
                else -> throw AssertionError("unexpected step $step")
            }
        }

        // Committing is what writes the usage down; there is no separate persist step to lose it in.
        assertEquals(960_000L, committed)
        assertEquals(40_000L, limit - committed)
        assertTrue(executed.violations().isEmpty())

        // The rejected order proves why the table exists.
        val resetFirst = RuntimeChangeOrderingPolicy.violations(
            RuntimeEvent.RULE_SAVED,
            listOf(RuntimeStep.ApplyRuntimeReset, RuntimeStep.CommitSegment),
        )
        assertTrue(resetFirst.contains("COMMIT_AFTER_RESET"))
    }

    /**
     * §12.3 **R4** — 额度用尽 → 关闭"自动确定时间" → 日期改回昨天 → 重开目标应用：仍拦截。
     * A backwards token is a rollback, never a new day, so the exhausted bucket stays exhausted.
     */
    @Test fun `R4 rolling the date back keeps the exhausted bucket closed`() {
        assertEquals(
            DailyUsageStatePolicy.DayChange.Rollback,
            DailyUsageStatePolicy.dayChange(DAY, PREV_DAY),
        )
        assertFalse(DailyUsageStatePolicy.shouldReset(DAY, PREV_DAY))
        assertEquals(DAY, DailyUsageStatePolicy.savedDayTokenAfter(DAY, PREV_DAY))

        val snapshot = RuleDecisionSnapshot(appDailyRemainingMillis = 0L)
        assertEquals(setOf(QuotaKind.APP_DAILY), snapshot.reachedKinds)
        assertEquals(RestrictionReason.APP_DAILY, snapshot.displayReason)
        assertEquals(LimitBlockReason.QUOTA, snapshot.gate.blockingReason)
        assertEquals(0L, snapshot.quotaRemainingMillis)
        // The gate tolerance keeps a 0.25 s remainder from promising a free minute.
        assertEquals(0L, QuotaBoundaryPolicy.normalizeRemainingMillis(250L))
        assertEquals(1_000L, QuotaBoundaryPolicy.normalizeRemainingMillis(1_000L))
    }

    /**
     * §12.3 **R5** — 强停管理器使 Provider 不可达 → 打开组内应用（缓存来自入组前）：
     * 不出现"今日启动次数已达上限"。A group member runs only its group rule.
     */
    @Test fun `R5 a degraded provider never revives the personal launch cap for a group member`() {
        val member = RuleDecisionSnapshot(
            grouped = true,
            availabilityKnown = false,
            dailyLaunchLimitReached = true,
            dailyLaunchUsed = 5,
            dailyLaunchLimit = 5,
        )
        assertTrue(member.reasons.isEmpty())
        assertNull(member.displayReason)
        assertNull(member.gate.blockingReason)
        assertTrue(member.reachedKinds.isEmpty())

        // The same degraded snapshot still blocks on the group allowance it actually has evidence for.
        val blocked = RuleDecisionSnapshot(
            grouped = true,
            availabilityKnown = false,
            groupDailyRemainingMillis = 0L,
            dailyLaunchLimitReached = true,
            dailyLaunchUsed = 5,
            dailyLaunchLimit = 5,
        )
        assertEquals(setOf(QuotaKind.GROUP_DAILY), blocked.reachedKinds)
        assertEquals(RestrictionReason.GROUP_DAILY, blocked.displayReason)
        assertEquals(LimitBlockReason.QUOTA, blocked.gate.blockingReason)
    }

    /**
     * §12.3 **R3** — 时段 60 秒后开始 → 点顶部横幅"延时"：不扣次数，给出可读原因。
     * The repeated tap must be absorbed by the running window instead of spending a second slot.
     */
    @Test fun `R3 a repeated delay tap is granted once and then refused as already granted`() {
        val claim = ExtensionClaimInput(
            extensionConfigured = true,
            dayToken = DAY,
            claimedDayToken = DAY,
            scheduleAllowed = true,
            cooldownRemainingMillis = 0L,
            extensionRequiresCooldown = true,
            dailyRemainingMillis = 600_000L,
            requestedMillis = 600_000L,
        )

        assertEquals(ExtensionClaimResult.Allowed(600_000L), ExtensionClaimPolicy.claim(claim))
        assertEquals(
            ExtensionClaimResult.Denied(ExtensionDenialReason.ALREADY_GRANTED),
            ExtensionClaimPolicy.claim(claim.copy(activeGrantMillis = 600_000L)),
        )

        // A claim that arrives after midnight and after the schedule closed names the first cause.
        assertEquals(
            ExtensionClaimResult.Denied(ExtensionDenialReason.DAY_CHANGED),
            ExtensionClaimPolicy.claim(
                claim.copy(dayToken = NEXT_DAY, claimedDayToken = DAY, scheduleAllowed = false),
            ),
        )
        assertEquals(
            ExtensionClaimResult.Denied(ExtensionDenialReason.SCHEDULE_BLOCKED),
            ExtensionClaimPolicy.claim(claim.copy(scheduleAllowed = false)),
        )
    }

    /**
     * §12.3 **R2 延伸**（既有回归「分组成员切换与共享额度」）—
     * 组员交接不重复计片段：A 已提交的片段被 B 交接后再提交一次，不能二次累计。
     */
    @Test fun `group handover never counts the same segment twice`() {
        val enteredA = groupUpdate(
            existing = SharedGroupSessionRecord(),
            action = SharedGroupSessionAction.ENTER,
            ownerId = "pkg.a",
            groupVersion = 10L,
            expectedSessionId = "",
            generatedSessionId = "sess-1",
            nowElapsedMillis = 1_000L,
        )
        val firstCommit = groupUpdate(
            existing = enteredA.record,
            action = SharedGroupSessionAction.COMMIT,
            ownerId = "pkg.a",
            groupVersion = 10L,
            expectedSessionId = "sess-1",
            generatedSessionId = "unused",
            segmentId = "seg-1",
            segmentMillis = MINUTE,
            nowElapsedMillis = 20_000L,
        )
        assertEquals(MINUTE, firstCommit.record.usedMillis)

        val enteredB = groupUpdate(
            existing = firstCommit.record,
            action = SharedGroupSessionAction.ENTER,
            ownerId = "pkg.b",
            groupVersion = 10L,
            expectedSessionId = "",
            generatedSessionId = "unused",
            nowElapsedMillis = 30_000L,
        )
        assertTrue(enteredB.ownerTransferred)

        // The frozen old owner flushes its segment after the handover: accepted as stale-safe, but
        // the already recorded segment id must not be charged again.
        val replay = groupUpdate(
            existing = enteredB.record,
            action = SharedGroupSessionAction.COMMIT,
            ownerId = "pkg.a",
            groupVersion = 10L,
            expectedSessionId = "sess-1",
            generatedSessionId = "unused",
            segmentId = "seg-1",
            segmentMillis = MINUTE,
            nowElapsedMillis = 40_000L,
        )
        assertFalse(replay.segmentAccepted)
        assertEquals(MINUTE, replay.record.usedMillis)
        assertEquals("pkg.b", replay.record.activeOwnerId)

        var record = replay.record
        repeat(70) { index ->
            record = groupUpdate(
                existing = record,
                action = SharedGroupSessionAction.COMMIT,
                ownerId = "pkg.b",
                groupVersion = 10L,
                expectedSessionId = record.sessionId,
                generatedSessionId = "unused",
                segmentId = "seg-b-$index",
                segmentMillis = 1_000L,
                nowElapsedMillis = 41_000L + index * 1_000L,
            ).record
        }
        assertEquals(MINUTE + 70_000L, record.usedMillis)
        assertEquals(SharedGroupSessionPolicy.MAX_HANDLED_SEGMENTS, record.handledSegmentIds.size)
    }

    /**
     * §12.3 **R9 变体 / 既有回归「跨零点分日」** — 跨零点不串日：
     * the adopted bucket day only moves forward, so a rollback after midnight cannot reopen it.
     */
    @Test fun `crossing midnight starts a new bucket and a rollback cannot reopen it`() {
        assertEquals(
            DailyUsageStatePolicy.DayChange.Reset,
            DailyUsageStatePolicy.dayChange(DAY, NEXT_DAY),
        )
        assertEquals(NEXT_DAY, DailyUsageStatePolicy.savedDayTokenAfter(DAY, NEXT_DAY))

        val adopted = DailyUsageStatePolicy.savedDayTokenAfter(NEXT_DAY, PREV_DAY)
        assertEquals(NEXT_DAY, adopted)
        assertEquals(
            DailyUsageStatePolicy.DayChange.Rollback,
            DailyUsageStatePolicy.dayChange(adopted, PREV_DAY),
        )
        assertFalse(DailyUsageStatePolicy.shouldReset(adopted, DAY))

        // A same-instant timezone move west is a rollback too, so the 23:30 bucket is not reset.
        assertEquals(
            DailyUsageStatePolicy.DayChange.Keep,
            DailyUsageStatePolicy.dayChange(DAY, DAY),
        )
    }

    /**
     * 既有回归「改作用域后重开生效」+ §7 T14 — 模式代换后旧会话作废：
     * the switch commits first, then resets, and a frame from the previous boot/session is refused.
     */
    @Test fun `mode switch retires the old session before the new one starts`() {
        assertEquals(
            listOf(RuntimeStep.CommitSegment, RuntimeStep.ApplyRuntimeReset),
            RuntimeChangeOrderingPolicy.steps(RuntimeEvent.MODE_SWITCH),
        )

        val oldSession = SharedGroupSessionRecord(
            groupVersion = 10L,
            bootCount = BOOT,
            sessionId = "sess-old",
            usedMillis = 5 * MINUTE,
            memberSetRevision = GROUP_MEMBERS_REVISION,
        )

        // New boot identity after the switch: the frame from the old session must be dropped.
        val stale = groupUpdate(
            existing = oldSession,
            action = SharedGroupSessionAction.COMMIT,
            ownerId = "pkg.a",
            groupVersion = 12L,
            expectedSessionId = "sess-old",
            generatedSessionId = "sess-new",
            segmentId = "seg-old",
            segmentMillis = MINUTE,
            nowElapsedMillis = 200_000L,
            bootCount = BOOT + 1,
        )
        assertTrue(stale.restarted)
        assertTrue(stale.staleRequest)
        assertFalse(stale.segmentAccepted)
        assertEquals("sess-new", stale.record.sessionId)
        assertEquals(0L, stale.record.usedMillis)

        // The new session starts from zero and charges its own segment once.
        val fresh = groupUpdate(
            existing = stale.record,
            action = SharedGroupSessionAction.ENTER,
            ownerId = "pkg.a",
            groupVersion = 12L,
            expectedSessionId = "",
            generatedSessionId = "unused",
            nowElapsedMillis = 210_000L,
            bootCount = BOOT + 1,
        )
        val charged = groupUpdate(
            existing = fresh.record,
            action = SharedGroupSessionAction.COMMIT,
            ownerId = "pkg.a",
            groupVersion = 12L,
            expectedSessionId = "sess-new",
            generatedSessionId = "unused",
            segmentId = "seg-new",
            segmentMillis = 2 * MINUTE,
            nowElapsedMillis = 240_000L,
            bootCount = BOOT + 1,
        )
        assertEquals("sess-new", charged.record.sessionId)
        assertEquals(2 * MINUTE, charged.record.usedMillis)
    }

    // --- 第 25 批：三条用户可见缺陷的纯策略回归 ---

    /**
     * 同轮最多一次授权，延时只增加单次可用时长。
     */
    @Test fun `one fifteen minute grant grows only the launch allowance`() {
        val grantMillis = 15 * MINUTE
        var state = ExtensionQuotaState(dayToken = "2026-11-19", sessionId = "sess-1")
        repeat(3) { index ->
            val claim = ExtensionQuotaPolicy.claimFree(
                state = state,
                dayToken = "2026-11-19",
                sessionId = "sess-1",
                dailyLimit = 10,
                sessionLimit = 10,
                freeDailyLimit = 10,
            )
            assertEquals(index == 0, claim.allowed)
            state = claim.nextState
        }
        assertEquals(1, state.dailyUsedCount)
        assertEquals(1, state.sessionUsedCount)

        // The day bucket only sees its own base and usage.
        val daily = ExtensionSemanticsPolicy.budgetFromStored(
            baseMillis = 60 * MINUTE,
            grantedMillis = 0L,
            usedMillis = 15 * MINUTE,
            storedWindowEndsAtMillis = null,
            dayToken = DAY,
        )
        assertEquals(45 * MINUTE, ExtensionSemanticsPolicy.remainingMillis(daily, 1_000L))
        assertEquals(45 * MINUTE, ExtensionQuotaScopePolicy.perLaunchLimitMillis(30 * MINUTE, grantMillis, false))
        assertEquals(60 * MINUTE, ExtensionQuotaScopePolicy.dailyLimitMillis(60 * MINUTE))
    }

    /**
     * 对应 BUG-2：两个用量来源都读不到时是"未知"，不是"今天用了 0 分钟"。
     *
     * 46 分钟与 85 分钟同时可读时取较大（更保守），单边 -1 让位给另一边，双 -1 才是 null。
     */
    @Test fun `BUG-2 unknown usage sources never become zero minutes`() {
        assertEquals(85 * MINUTE, AppUsagePolicy.authoritativeTotal(46 * MINUTE, 85 * MINUTE))
        assertEquals(85 * MINUTE, AppUsagePolicy.authoritativeTotal(85 * MINUTE, 46 * MINUTE))
        assertEquals(46 * MINUTE, AppUsagePolicy.authoritativeTotal(46 * MINUTE, -1L))
        assertEquals(85 * MINUTE, AppUsagePolicy.authoritativeTotal(-1L, 85 * MINUTE))
        assertNull(AppUsagePolicy.authoritativeTotal(-1L, -1L))
        // The zero-returning overload stays for old call sites only; nobody may read its 0 as evidence.
        assertEquals(0L, AppUsagePolicy.authoritativeTotalMillis(-1L, -1L))
    }

    /**
     * 对应 BUG-2a：`UNLIMITED − 1 秒` 是"没有上限"的表示，不能渲染成"还剩 24 小时"。
     *
     * 哨兵余额整句不出；正常额度（这里是 `UNLIMITED / 3`，约 7 天封顶）仍要出句。
     */
    @Test fun `BUG-2a the unlimited sentinel is never printed as a day long balance`() {
        val sentinelBalance = ExtensionQuotaScopePolicy.UNLIMITED - 1_000L
        assertTrue(QuotaDisplayPolicy.isUnlimited(sentinelBalance))
        assertEquals("", UsageReminderTextPolicy.message(
            UsageReminderDisplay("抖音", null, RuleDecisionSnapshot(appPerLaunchRemainingMillis = sentinelBalance)),
            false,
        ))

        val realBalance = ExtensionQuotaScopePolicy.UNLIMITED / 3L
        assertFalse(QuotaDisplayPolicy.isUnlimited(realBalance))
        assertEquals("本轮可用时间：还剩 7 天", UsageReminderTextPolicy.message(
            UsageReminderDisplay("App", null, RuleDecisionSnapshot(appPerLaunchRemainingMillis = realBalance)),
            false,
        ))
    }
}
