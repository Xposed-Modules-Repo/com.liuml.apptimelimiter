package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionClaimPolicyTest {
    private fun input(
        extensionConfigured: Boolean = true,
        dayToken: Int = 2026323,
        claimedDayToken: Int? = 2026323,
        scheduleAllowed: Boolean = true,
        cooldownRemainingMillis: Long = 0L,
        extensionRequiresCooldown: Boolean = false,
        dailyRemainingMillis: Long? = 600_000L,
        requestedMillis: Long = 300_000L,
        activeGrantMillis: Long = 0L,
        grantedTodayMillis: Long = 0L,
        maxDailyExtensionMillis: Long = 0L,
    ) = ExtensionClaimInput(
        extensionConfigured = extensionConfigured,
        dayToken = dayToken,
        claimedDayToken = claimedDayToken,
        scheduleAllowed = scheduleAllowed,
        cooldownRemainingMillis = cooldownRemainingMillis,
        extensionRequiresCooldown = extensionRequiresCooldown,
        dailyRemainingMillis = dailyRemainingMillis,
        requestedMillis = requestedMillis,
        activeGrantMillis = activeGrantMillis,
        grantedTodayMillis = grantedTodayMillis,
        maxDailyExtensionMillis = maxDailyExtensionMillis,
    )

    private fun denial(input: ExtensionClaimInput): ExtensionDenialReason =
        (ExtensionClaimPolicy.claim(input) as ExtensionClaimResult.Denied).reason

    @Test fun `a clear claim is granted`() {
        val result = ExtensionClaimPolicy.claim(input())

        assertEquals(ExtensionClaimResult.Allowed(300_000L), result)
    }

    @Test fun `the grant never exceeds the remaining allowance`() {
        val result = ExtensionClaimPolicy.claim(input(dailyRemainingMillis = 120_000L))

        assertEquals(ExtensionClaimResult.Allowed(120_000L), result)
    }

    @Test fun `an exhausted open limit rejects a time extension even with an earlier grant`() {
        assertEquals(
            ExtensionDenialReason.DAILY_LAUNCH_LIMIT_REACHED,
            denial(input(activeGrantMillis = 120_000L).copy(dailyLaunchBlocked = true)),
        )
    }

    @Test fun `the grant never exceeds the daily extension cap`() {
        val result = ExtensionClaimPolicy.claim(
            input(grantedTodayMillis = 500_000L, maxDailyExtensionMillis = 600_000L),
        )

        assertEquals(ExtensionClaimResult.Allowed(100_000L), result)
    }

    @Test fun `an unconfigured extension is refused before anything else`() {
        assertEquals(
            ExtensionDenialReason.NOT_CONFIGURED,
            denial(input(extensionConfigured = false, scheduleAllowed = false, dailyRemainingMillis = 0L)),
        )
        assertEquals(ExtensionDenialReason.NOT_CONFIGURED, denial(input(requestedMillis = 0L)))
    }

    @Test fun `a claim that crosses midnight is refused instead of spending the new day`() {
        assertEquals(
            ExtensionDenialReason.DAY_CHANGED,
            denial(input(dayToken = 2026324, claimedDayToken = 2026323)),
        )
        // The day check outranks every other refusal so the log names the real cause.
        assertEquals(
            ExtensionDenialReason.DAY_CHANGED,
            denial(input(dayToken = 2026324, claimedDayToken = 2026323, scheduleAllowed = false)),
        )
    }

    @Test fun `a running window absorbs the repeated tap`() {
        assertEquals(
            ExtensionDenialReason.ALREADY_GRANTED,
            denial(input(activeGrantMillis = 120_000L)),
        )
        // ... even when quota or schedule changed in between.
        assertEquals(
            ExtensionDenialReason.ALREADY_GRANTED,
            denial(input(activeGrantMillis = 120_000L, dailyRemainingMillis = 0L, scheduleAllowed = false)),
        )
    }

    @Test fun `a closed schedule refuses the claim`() {
        assertEquals(
            ExtensionDenialReason.SCHEDULE_BLOCKED,
            denial(input(scheduleAllowed = false)),
        )
        assertEquals(
            ExtensionDenialReason.SCHEDULE_BLOCKED,
            denial(input(scheduleAllowed = false, cooldownRemainingMillis = 60_000L, extensionRequiresCooldown = true)),
        )
    }

    @Test fun `an active cooldown only blocks rules that tie extensions to it`() {
        assertEquals(
            ExtensionDenialReason.COOLDOWN_ACTIVE,
            denial(input(cooldownRemainingMillis = 60_000L, extensionRequiresCooldown = true)),
        )
        assertEquals(
            ExtensionClaimResult.Allowed(300_000L),
            ExtensionClaimPolicy.claim(
                input(cooldownRemainingMillis = 60_000L, extensionRequiresCooldown = false),
            ),
        )
    }

    @Test fun `an exhausted allowance or a spent daily cap refuses the claim`() {
        assertEquals(
            ExtensionDenialReason.QUOTA_EXHAUSTED,
            denial(input(dailyRemainingMillis = 0L)),
        )
        assertEquals(
            ExtensionDenialReason.QUOTA_EXHAUSTED,
            denial(input(grantedTodayMillis = 600_000L, maxDailyExtensionMillis = 600_000L)),
        )
        assertEquals(
            ExtensionDenialReason.QUOTA_EXHAUSTED,
            denial(input(grantedTodayMillis = 900_000L, maxDailyExtensionMillis = 600_000L)),
        )
    }

    @Test fun `a rule without quota or cap is limited only by the request`() {
        val result = ExtensionClaimPolicy.claim(
            input(dailyRemainingMillis = null, requestedMillis = 240_000L, maxDailyExtensionMillis = 0L),
        )

        assertEquals(ExtensionClaimResult.Allowed(240_000L), result)
    }

    @Test fun `a claim without a captured day token is judged only by today`() {
        val result = ExtensionClaimPolicy.claim(input(claimedDayToken = null))

        assertTrue(result is ExtensionClaimResult.Allowed)
    }
}
