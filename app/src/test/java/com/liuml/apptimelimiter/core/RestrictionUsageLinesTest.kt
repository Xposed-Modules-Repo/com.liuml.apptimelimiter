package com.liuml.apptimelimiter.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestrictionUsageLinesTest {
    @Test fun coldUsageDoesNotHideAnIndependentLaunchCount() {
        val lines = ControlUsageSnapshot(launchUsed = 7, launchLimit = 20).lines(false)
        assertFalse(lines.any { "今日已用" in it || "额度剩余" in it || "有效剩余" in it })
        assertTrue(lines.any { "7 / 20" in it })
    }

    @Test fun measuredZeroAndKnownAllowanceAreDisplayed() {
        val lines = ControlUsageSnapshot(usedMillis = 0L, remainingMillis = 754_000L).lines(false)
        assertTrue(lines.any { "今日已用" in it && "0分0秒" in it })
        assertTrue(lines.any { "额度剩余" in it && "12分34秒" in it })
        assertFalse(lines.any { "今日启动" in it })
    }
}
