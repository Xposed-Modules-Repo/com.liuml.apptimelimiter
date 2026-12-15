package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §10.5 四行输出 + 两条边界。
 *
 * 断言口径：**只有"因额度被强制退出、没有窗口、没有可买延时"才认领冷却**；推迟分两个原因，
 * 窗口优先于可买；次数不可读时的推迟上限是 1 次，第二次强制认领并记 `capped=1`。
 */
class ForceExitReasonPolicyTest {

    private val thirtyMinutes = 30 * 60 * 1000L

    private fun decide(
        blockStage: GateStage? = GateStage.HARD_GATE,
        startsCooldown: Boolean = true,
        configured: Long = thirtyMinutes,
        existing: Long = 0L,
        windowActive: Boolean = false,
        purchasable: Boolean = false,
        heldToday: Boolean = false,
    ): ForceExitCooldown = ForceExitReasonPolicy.decide(
        blockStage = blockStage,
        startsCooldown = startsCooldown,
        configuredDurationMillis = configured,
        existingRemainingMillis = existing,
        extensionWindowActive = windowActive,
        extensionPurchasable = purchasable,
        unknownHeldToday = heldToday,
    )

    @Test
    fun aQuotaExitWithoutAnyExtensionOfferClaimsTheCooldown() {
        val outcome = decide()
        assertEquals(ForceExitCooldown.ClaimCooldown(thirtyMinutes), outcome)
        assertTrue(ForceExitReasonPolicy.claimsCooldown(outcome))
        assertEquals(thirtyMinutes, ForceExitReasonPolicy.claimedDurationMillis(outcome))
        assertFalse(ForceExitReasonPolicy.persistsHeldCounter(outcome))
    }

    @Test
    fun anActiveExtensionWindowDefersInsteadOfClaiming() {
        val outcome = decide(windowActive = true)
        assertEquals(
            ForceExitCooldown.DeferCooldown(ForceExitDeferReason.ACTIVE_EXTENSION),
            outcome,
        )
        assertFalse(ForceExitReasonPolicy.claimsCooldown(outcome))
        assertEquals(0L, ForceExitReasonPolicy.claimedDurationMillis(outcome))
        // 窗口推迟不需要计数：窗口本身有绝对截止。
        assertFalse(ForceExitReasonPolicy.persistsHeldCounter(outcome))
    }

    @Test
    fun aPurchasableExtensionHoldsOnceWithoutWritingHandled() {
        val outcome = decide(purchasable = true)
        assertEquals(
            ForceExitCooldown.ClaimByHeld(ForceExitDeferReason.EXTENSION_AVAILABLE, capped = false),
            outcome,
        )
        assertFalse("推迟时绝不写 handled：写了当天就再也起不来", ForceExitReasonPolicy.claimsCooldown(outcome))
        assertTrue(ForceExitReasonPolicy.persistsHeldCounter(outcome))
    }

    @Test
    fun theSecondUnknownCountForcesTheClaimAndRecordsCappedOne() {
        val outcome = decide(purchasable = true, heldToday = true)
        assertEquals(
            ForceExitCooldown.ClaimCooldown(thirtyMinutes, cappedByHeldCounter = true),
            outcome,
        )
        assertTrue(ForceExitReasonPolicy.claimsCooldown(outcome))
    }

    @Test
    fun anExtensionWindowWinsOverAPurchasableExtension() {
        val outcome = decide(windowActive = true, purchasable = true)
        assertEquals(
            ForceExitCooldown.DeferCooldown(ForceExitDeferReason.ACTIVE_EXTENSION),
            outcome,
        )
    }

    @Test
    fun aNonQuotaStageNeverClaims() {
        for (stage in listOf(null, GateStage.DAILY_LAUNCH_PRECHECK, GateStage.SESSION_PLAN, GateStage.LAUNCH_COUNT)) {
            assertSame("stage=$stage", ForceExitCooldown.NoCooldown, decide(blockStage = stage))
        }
        // 即使调用方错误地传了 startsCooldown = true，阶段守卫也拦得住。
        assertSame(
            ForceExitCooldown.NoCooldown,
            decide(blockStage = GateStage.DAILY_LAUNCH_PRECHECK, startsCooldown = true),
        )
    }

    @Test
    fun aStageThatDoesNotAllowACooldownClaimsNothing() {
        assertSame(ForceExitCooldown.NoCooldown, decide(startsCooldown = false))
    }

    @Test
    fun aRunningCooldownIsNotClaimedAgain() {
        assertSame(ForceExitCooldown.NoCooldown, decide(existing = 1L))
    }

    @Test
    fun aDisabledCooldownConfigClaimsNothing() {
        assertSame(ForceExitCooldown.NoCooldown, decide(configured = 0L))
        assertSame(ForceExitCooldown.NoCooldown, decide(configured = -1L))
    }

    @Test
    fun theGateBlockOverloadAgreesWithTheRawArguments() {
        val block = GateDecision.Block(
            stage = GateStage.DAILY_LAUNCH_PRECHECK,
            reason = LimitBlockReason.DAILY_LAUNCH_LIMIT,
            startsCooldown = false,
        )
        assertSame(
            ForceExitCooldown.NoCooldown,
            ForceExitReasonPolicy.decide(
                decision = block,
                configuredDurationMillis = thirtyMinutes,
                existingRemainingMillis = 0L,
                extensionWindowActive = false,
                extensionPurchasable = false,
            ),
        )

        val quota = GateDecision.Block(
            stage = GateStage.HARD_GATE,
            reason = LimitBlockReason.QUOTA,
            startsCooldown = true,
        )
        assertEquals(
            ForceExitCooldown.ClaimCooldown(thirtyMinutes),
            ForceExitReasonPolicy.decide(
                decision = quota,
                configuredDurationMillis = thirtyMinutes,
                existingRemainingMillis = 0L,
                extensionWindowActive = false,
                extensionPurchasable = false,
            ),
        )
    }

    @Test
    fun theDiagnosticReasonValuesAreFrozen() {
        assertEquals("active_extension", ForceExitDeferReason.ACTIVE_EXTENSION.diagnostic)
        assertEquals("extension_available", ForceExitDeferReason.EXTENSION_AVAILABLE.diagnostic)
    }
}
