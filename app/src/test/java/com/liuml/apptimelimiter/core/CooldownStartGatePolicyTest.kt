package com.liuml.apptimelimiter.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CooldownStartGatePolicyTest {
    @Test
    fun anActiveExtensionWindowDefersTheCooldown() {
        assertFalse(
            "a granted extension must not be followed by an immediate cooldown",
            CooldownStartGatePolicy.shouldStartCooldown(true, true, 900_000, 0),
        )
    }

    @Test
    fun remainingSlotsHoldTheCooldown() {
        assertFalse(CooldownStartGatePolicy.shouldStartCooldown(false, true, 900_000, 3))
    }

    @Test
    fun anUnknownCountHoldsOncePerDayBeforeCooldown() {
        assertFalse(
            "unknown (-1) holds the first time so a usable entry is not locked out",
            CooldownStartGatePolicy.shouldStartCooldown(false, true, 900_000, -1),
        )
        assertTrue(
            "a second exhausted attempt the same day must start the cooldown",
            CooldownStartGatePolicy.shouldStartCooldown(
                false, true, 900_000, -1, unknownHeldToday = true,
            ),
        )
    }

    @Test
    fun exhaustedSlotsOrADisabledEntryStartTheCooldown() {
        assertTrue(CooldownStartGatePolicy.shouldStartCooldown(false, true, 900_000, 0))
        assertTrue("entry switched off", CooldownStartGatePolicy.shouldStartCooldown(false, false, 900_000, 5))
        assertTrue("zero extension length", CooldownStartGatePolicy.shouldStartCooldown(false, true, 0L, 5))
    }

    // ---------------- 新口径：判据来自 ExtensionOfferPolicy.offer ----------------

    private fun offerOf(
        extensionConfigured: Boolean = true,
        remainingCount: Int? = 3,
        usedTodayMillis: Long = 0L,
    ): ExtensionOffer = ExtensionOfferPolicy.offer(
        extensionConfigured = extensionConfigured,
        extensionMillis = 900_000L,
        usedTodayMillis = usedTodayMillis,
        maxDailyExtensionMillis = 3_600_000L,
        remainingCount = remainingCount,
        cooldownRemainingMillis = 0L,
        scheduleAllowed = true,
        planActive = false,
    )

    @Test
    fun anOfferedExtensionHoldsTheCooldownExactlyLikeTheOldPredicate() {
        assertFalse(
            "还有次数可买时不得认领冷却",
            CooldownStartGatePolicy.shouldStartCooldown(false, offerOf()),
        )
        assertFalse(
            "次数不可读时先宽限一次",
            CooldownStartGatePolicy.shouldStartCooldown(false, offerOf(remainingCount = null)),
        )
        assertTrue(
            "次数不可读且当天已宽限过，必须认领",
            CooldownStartGatePolicy.shouldStartCooldown(
                false, offerOf(remainingCount = null), unknownHeldToday = true,
            ),
        )
    }

    @Test
    fun noOfferAtAllStartsTheCooldown() {
        assertTrue(CooldownStartGatePolicy.shouldStartCooldown(false, offerOf(remainingCount = 0)))
        assertTrue(
            "未配置延时",
            CooldownStartGatePolicy.shouldStartCooldown(false, offerOf(extensionConfigured = false)),
        )
        assertTrue(
            "今日额度已用尽",
            CooldownStartGatePolicy.shouldStartCooldown(false, offerOf(usedTodayMillis = 3_600_000L)),
        )
    }

    @Test
    fun anActiveExtensionWindowStillWinsOverTheOffer() {
        assertFalse(
            "延时时窗进行中一律不认领，与 offer 无关",
            CooldownStartGatePolicy.shouldStartCooldown(true, offerOf(remainingCount = 0)),
        )
    }
}
