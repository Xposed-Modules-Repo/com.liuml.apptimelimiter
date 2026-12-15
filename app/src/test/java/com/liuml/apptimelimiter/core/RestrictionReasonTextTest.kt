package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RestrictionReasonTextTest {
    /** Cooldown comes first in evaluation order, the exhausted allowance must still be the story. */
    private val cooldownAndDaily = RuleDecisionSnapshot(
        cooldownRemainingMillis = 5_000L,
        appDailyRemainingMillis = 0L,
    )

    @Test fun detailsUsesDisplayReason() {
        assertEquals(RestrictionReason.COOLDOWN, cooldownAndDaily.firstReason)
        assertEquals(RestrictionReason.APP_DAILY, cooldownAndDaily.displayReason)

        val chinese = RestrictionReasonText.details(cooldownAndDaily, false).lines()
        assertEquals("主要原因：个人每日额度已耗尽", chinese.first())
        assertTrue(chinese.contains("同时生效：冷却尚未结束"))
        assertFalse(chinese.any { it.startsWith("主要原因：冷却") })

        val english = RestrictionReasonText.details(cooldownAndDaily, true).lines()
        assertEquals("Main reason: App daily allowance exhausted", english.first())
        assertTrue(english.contains("Also active: Cooldown is active"))
    }

    @Test fun mainLineAlwaysMatchesDisplayReason() {
        val cases = listOf(
            RuleDecisionSnapshot(),
            RuleDecisionSnapshot(cooldownRemainingMillis = 1L),
            RuleDecisionSnapshot(appDailyRemainingMillis = 0L),
            RuleDecisionSnapshot(groupDailyRemainingMillis = 0L, grouped = true),
            RuleDecisionSnapshot(scheduleBlocked = true, cooldownRemainingMillis = 1L, appDailyRemainingMillis = 0L),
            RuleDecisionSnapshot(planRemainingMillis = 0L),
            RuleDecisionSnapshot(dailyLaunchLimitReached = true, dailyLaunchUsed = 5, dailyLaunchLimit = 5),
            RuleDecisionSnapshot(appDailyRemainingMillis = 0L, appPerLaunchRemainingMillis = 0L,
                groupDailyRemainingMillis = 0L, grouped = true, planRemainingMillis = 0L),
        )
        cases.forEach { snapshot ->
            val display = snapshot.displayReason
            assertEquals(display, snapshot.limitReason?.primary)
            val mainLine = RestrictionReasonText.details(snapshot, false).lines()
                .firstOrNull { it.startsWith("主要原因：") }
            if (display == null) {
                assertNull(mainLine)
            } else {
                assertEquals("主要原因：" + RestrictionReasonText.label(display, false), mainLine)
            }
        }
    }

    @Test fun everyBlockingReasonIsListedExactlyOnce() {
        val snapshot = RuleDecisionSnapshot(
            scheduleBlocked = true, cooldownRemainingMillis = 1L,
            appDailyRemainingMillis = 0L, appPerLaunchRemainingMillis = 0L,
            planRemainingMillis = 0L,
        )
        val reasonLines = RestrictionReasonText.details(snapshot, false).lines()
            .filter { it.startsWith("主要原因：") || it.startsWith("同时生效：") }
        assertEquals(snapshot.reasons.size, reasonLines.size)
        assertEquals(reasonLines.size, reasonLines.distinct().size)
        assertTrue(reasonLines.first().startsWith("主要原因："))
        assertTrue(reasonLines.drop(1).all { it.startsWith("同时生效：") })
    }
}
