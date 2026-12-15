package com.liuml.apptimelimiter.core

import org.junit.Assert.*
import org.junit.Test

class UsageReminderTextPolicyTest {
    @Test fun actualUsageAndIndividualBalancesAreFormattedAsTime() {
        val text = UsageReminderTextPolicy.message(UsageReminderDisplay("抖音", 3720000,
            RuleDecisionSnapshot(appDailyRemainingMillis = 3600000, appPerLaunchRemainingMillis = 480000)), false)
        assertEquals("抖音 · 今日累计使用 1 小时 2 分钟\n本轮可用时间：还剩 8 分钟\n今日可用额度：还剩 1 小时", text)
    }
    @Test fun groupedSnapshotIgnoresPausedIndividualRules() {
        val text = UsageReminderTextPolicy.message(UsageReminderDisplay("App", 1800000,
            RuleDecisionSnapshot(grouped = true, appDailyRemainingMillis = 0,
                groupDailyRemainingMillis = 600000, groupPerLaunchRemainingMillis = 300000)), true)
        assertTrue(text.contains("Shared group session allowance: 5 min left"))
        assertTrue(text.contains("Shared group daily allowance: 10 min left"))
        assertFalse(text.contains("exhausted"))
    }
    @Test fun mixedRulesUseTighterBalanceAndKeepItsSource() {
        val text = UsageReminderTextPolicy.message(UsageReminderDisplay("App", null,
            RuleDecisionSnapshot(appDailyRemainingMillis = 900000, groupDailyRemainingMillis = 600000,
                appPerLaunchRemainingMillis = 120000, groupPerLaunchRemainingMillis = 300000)), true)
        assertEquals("Session allowance: 2 min left\nShared group daily allowance: 10 min left", text)
    }
    @Test fun missingInvalidAndExhaustedBalancesNeverBecomeNegativeTimes() {
        val text = UsageReminderTextPolicy.message(UsageReminderDisplay("App", -1,
            RuleDecisionSnapshot(appDailyRemainingMillis = 0, appPerLaunchRemainingMillis = -1,
                planRemainingMillis = Long.MAX_VALUE)), false)
        assertEquals("今日可用额度：已用完", text)
    }
    @Test fun pinShowsFixedAllowanceInsteadOfOrdinaryBalances() {
        val text = UsageReminderTextPolicy.message(UsageReminderDisplay("App", 1800000,
            RuleDecisionSnapshot(appDailyRemainingMillis = 0), pinRemainingMillis = 2520000), false)
        assertTrue(text.contains("临时放行有效时间：还剩 42 分钟"))
        assertFalse(text.contains("已用完"))
    }

    // --- BUG-2: the "no ceiling" sentinel must never be rendered as a day-long allowance ---

    @Test fun aGraceWindowBalanceIsOmittedInsteadOfShowingTwentyFourHours() {
        val text = UsageReminderTextPolicy.message(UsageReminderDisplay("抖音", 1_800_000,
            RuleDecisionSnapshot(
                appDailyRemainingMillis = ExtensionQuotaScopePolicy.UNLIMITED - 1_000L,
                appPerLaunchRemainingMillis = ExtensionQuotaScopePolicy.UNLIMITED - 120_000L,
            )), false)
        // Only the real "used today" figure survives; no 小时/天 and no "24" anywhere.
        assertEquals("抖音 · 今日累计使用 30 分钟", text)
        assertFalse(text.contains("小时"))
        assertFalse(text.contains("天"))
        assertFalse(text.contains("不限"))
        assertFalse(text.contains("24"))
    }

    @Test fun aRealThirtyMinuteBalanceStaysThirtyMinutes() {
        val text = UsageReminderTextPolicy.message(UsageReminderDisplay("App", null,
            RuleDecisionSnapshot(appPerLaunchRemainingMillis = 1_800_000)), false)
        assertEquals("本轮可用时间：还剩 30 分钟", text)
        val english = UsageReminderTextPolicy.message(UsageReminderDisplay("App", null,
            RuleDecisionSnapshot(appPerLaunchRemainingMillis = 1_800_000)), true)
        assertEquals("Session allowance: 30 min left", english)
    }

    @Test fun theRawUnlimitedSentinelProducesNoLineAtAll() {
        val text = UsageReminderTextPolicy.message(UsageReminderDisplay("App", null,
            RuleDecisionSnapshot(
                appPerLaunchRemainingMillis = ExtensionQuotaScopePolicy.UNLIMITED,
                appDailyRemainingMillis = ExtensionQuotaScopePolicy.UNLIMITED,
                planRemainingMillis = Long.MAX_VALUE,
            )), false)
        assertEquals("", text)
    }

    @Test fun durationBoundariesNeverCollapseIntoTwentyFourHours() {
        fun balance(millis: Long): String = UsageReminderTextPolicy.message(
            UsageReminderDisplay("App", null, RuleDecisionSnapshot(appDailyRemainingMillis = millis)), false,
        )
        assertEquals("今日可用额度：还剩 23 小时 59 分钟", balance(23L * 60L * 60_000L + 59L * 60_000L))
        assertEquals("今日可用额度：还剩 1 天", balance(24L * 60L * 60_000L))
        assertEquals("今日可用额度：还剩 2 天", balance(49L * 60L * 60_000L))
        // Longer real values are capped at one week instead of printing a boundles number of days.
        assertEquals("今日可用额度：还剩 7 天", balance(30L * 24L * 60L * 60_000L))
    }
}
