package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MINUTE = 60_000L

/**
 * 「还能不能延时、能延多久」的单一真源（方案 §10.5.1 边界 1/2）。
 *
 * 断言口径：**可用 = `Available`；次数不可读只能是 `remainingCount == null`，绝不能被当成 0 或
 * 无限**；而冷却延迟用的 `purchasable(...)` 在次数不可读时可以为真（未知视为"还能买"），两件事
 * 由两个名字分别表达。
 */
class ExtensionOfferPolicyTest {

    /** 一份输入，用来同时喂 [ExtensionOfferPolicy.offer] 与 [ExtensionOfferPolicy.purchasable]。 */
    private data class Case(
        val configured: Boolean = true,
        val millis: Long = 15 * MINUTE,
        val usedToday: Long = 0L,
        val maxDaily: Long = 60 * MINUTE,
        val count: Int? = 2,
        val cooldown: Long = 0L,
        val scheduleAllowed: Boolean = true,
        val planActive: Boolean = false,
        val requiresCooldown: Boolean = false,
    ) {
        fun offer(): ExtensionOffer = ExtensionOfferPolicy.offer(
            extensionConfigured = configured,
            extensionMillis = millis,
            usedTodayMillis = usedToday,
            maxDailyExtensionMillis = maxDaily,
            remainingCount = count,
            cooldownRemainingMillis = cooldown,
            scheduleAllowed = scheduleAllowed,
            planActive = planActive,
            extensionRequiresCooldown = requiresCooldown,
        )

        fun purchasable(): Boolean = ExtensionOfferPolicy.purchasable(
            extensionConfigured = configured,
            extensionMillis = millis,
            usedTodayMillis = usedToday,
            maxDailyExtensionMillis = maxDaily,
            remainingCount = count,
            cooldownRemainingMillis = cooldown,
            scheduleAllowed = scheduleAllowed,
            planActive = planActive,
            extensionRequiresCooldown = requiresCooldown,
        )
    }

    private fun available(offer: ExtensionOffer): ExtensionOffer.Available {
        assertTrue("expected an Available offer, got $offer", offer is ExtensionOffer.Available)
        return offer as ExtensionOffer.Available
    }

    private fun blockedBy(offer: ExtensionOffer): ExtensionOfferBlockReason {
        assertTrue("expected an Unavailable offer, got $offer", offer is ExtensionOffer.Unavailable)
        return (offer as ExtensionOffer.Unavailable).reason
    }

    @Test
    fun aConfiguredExtensionWithBudgetIsOffered() {
        val offer = available(Case().offer())
        assertEquals(15 * MINUTE, offer.remainingMillis)
        assertEquals(2, offer.remainingCount)
    }

    @Test
    fun theOfferNeverExceedsTheRemainingDayBudget() {
        val offer = available(Case(usedToday = 50 * MINUTE, count = 5).offer())
        assertEquals(10 * MINUTE, offer.remainingMillis)
        assertEquals(5, offer.remainingCount)
    }

    @Test
    fun anUnconfiguredExtensionIsNeverOffered() {
        assertEquals(ExtensionOfferBlockReason.NOT_CONFIGURED, blockedBy(Case(configured = false).offer()))
        assertEquals(ExtensionOfferBlockReason.NOT_CONFIGURED, blockedBy(Case(millis = 0L).offer()))
    }

    @Test
    fun aClosedScheduleHidesTheOfferRegardlessOfBudget() {
        assertEquals(ExtensionOfferBlockReason.SCHEDULE_BLOCKED, blockedBy(Case(scheduleAllowed = false).offer()))
    }

    @Test
    fun aRunningPlanHidesTheOffer() {
        assertEquals(ExtensionOfferBlockReason.PLAN_ACTIVE, blockedBy(Case(planActive = true).offer()))
    }

    @Test
    fun aCooldownOnlyHidesTheOfferForRulesThatTieExtensionsToIt() {
        assertEquals(
            ExtensionOfferBlockReason.COOLDOWN_ACTIVE,
            blockedBy(Case(cooldown = 10 * MINUTE, requiresCooldown = true).offer()),
        )
        val untied = available(Case(cooldown = 10 * MINUTE, requiresCooldown = false).offer())
        assertEquals(15 * MINUTE, untied.remainingMillis)
    }

    @Test
    fun anExhaustedCountIsNotOfferable() {
        assertEquals(ExtensionOfferBlockReason.COUNT_EXHAUSTED, blockedBy(Case(count = 0).offer()))
    }

    /** 未知次数不承诺具体次数（`null`），但今天额度还在，因此冷却延迟口径必须说"还能买"。 */
    @Test
    fun anUnknownCountIsNotPromisedYetStillCountsAsPurchasable() {
        val case = Case(count = null)
        val offer = available(case.offer())
        assertEquals(15 * MINUTE, offer.remainingMillis)
        assertNull(offer.remainingCount)
        assertTrue(case.purchasable())
    }

    @Test
    fun anUnknownCountWithNoDayBudgetNamesTheUnknownInsteadOfTheCap() {
        val case = Case(count = null, usedToday = 60 * MINUTE)
        assertEquals(ExtensionOfferBlockReason.COUNT_UNKNOWN_WITHOUT_DAY_REMAINING, blockedBy(case.offer()))
        assertFalse(case.purchasable())
    }

    @Test
    fun aSpentDayCapBlocksEvenWithSlotsLeft() {
        assertEquals(
            ExtensionOfferBlockReason.DAILY_CAP_REACHED,
            blockedBy(Case(usedToday = 60 * MINUTE, count = 4).offer()),
        )
    }

    @Test
    fun purchasableAgreesWithTheOfferForEveryInput() {
        val cases = listOf(
            Case(),
            Case(count = null),
            Case(count = 0),
            Case(count = null, usedToday = 60 * MINUTE),
            Case(usedToday = 60 * MINUTE),
            Case(configured = false),
            Case(scheduleAllowed = false),
            Case(planActive = true),
            Case(cooldown = MINUTE, requiresCooldown = true),
            Case(cooldown = MINUTE, requiresCooldown = false),
        )
        cases.forEach { case ->
            val offer = case.offer()
            assertEquals(
                "purchasable must mirror the offer for $case",
                offer is ExtensionOffer.Available,
                case.purchasable(),
            )
        }
    }

    /**
     * 交叉一致性：这里说"还能买"，[ExtensionClaimPolicy] 就不得以"没配额/没配置"拒绝。
     *
     * 反向只查一种：未配置时两边都必须说不行（否则按钮亮着却点不动）。
     */
    @Test
    fun stillAvailableThenClaimNeverDisagrees() {
        val cases = listOf(
            Case(),
            Case(count = null),
            Case(usedToday = 50 * MINUTE, count = 3),
            Case(count = 1),
            Case(usedToday = 60 * MINUTE, count = 2),
            Case(count = 0),
        )
        cases.forEach { case ->
            val offer = case.offer()
            if (offer is ExtensionOffer.Available) {
                val claim = ExtensionClaimPolicy.claim(
                    ExtensionClaimInput(
                        extensionConfigured = true,
                        dayToken = 2026323,
                        scheduleAllowed = true,
                        cooldownRemainingMillis = 0L,
                        extensionRequiresCooldown = false,
                        dailyRemainingMillis = offer.remainingMillis,
                        requestedMillis = offer.remainingMillis,
                        grantedTodayMillis = case.usedToday,
                        maxDailyExtensionMillis = case.maxDaily,
                    ),
                )
                assertTrue(
                    "an offered extension must not be refused for configuration or quota: $case -> $claim",
                    claim !is ExtensionClaimResult.Denied ||
                        (claim.reason != ExtensionDenialReason.NOT_CONFIGURED &&
                            claim.reason != ExtensionDenialReason.QUOTA_EXHAUSTED),
                )
            }
        }

        val notConfigured = ExtensionClaimPolicy.claim(
            ExtensionClaimInput(
                extensionConfigured = false,
                dayToken = 2026323,
                requestedMillis = 15 * MINUTE,
            ),
        )
        assertEquals(
            ExtensionDenialReason.NOT_CONFIGURED,
            (notConfigured as ExtensionClaimResult.Denied).reason,
        )
    }

    /** 诊断值冻结：日志与看板脚本按这些字符串取数，改一个就是一次静默断链。 */
    @Test
    fun theDiagnosticsAreStable() {
        assertEquals("not_configured", ExtensionOfferBlockReason.NOT_CONFIGURED.diagnostic)
        assertEquals("schedule_blocked", ExtensionOfferBlockReason.SCHEDULE_BLOCKED.diagnostic)
        assertEquals("plan_active", ExtensionOfferBlockReason.PLAN_ACTIVE.diagnostic)
        assertEquals("cooldown_active", ExtensionOfferBlockReason.COOLDOWN_ACTIVE.diagnostic)
        assertEquals("daily_cap_reached", ExtensionOfferBlockReason.DAILY_CAP_REACHED.diagnostic)
        assertEquals("count_exhausted", ExtensionOfferBlockReason.COUNT_EXHAUSTED.diagnostic)
        assertEquals(
            "count_unknown_without_day_remaining",
            ExtensionOfferBlockReason.COUNT_UNKNOWN_WITHOUT_DAY_REMAINING.diagnostic,
        )
        assertEquals(7, ExtensionOfferBlockReason.entries.size)
    }
}
