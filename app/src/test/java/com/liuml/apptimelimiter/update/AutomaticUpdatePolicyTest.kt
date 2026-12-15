package com.liuml.apptimelimiter.update

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class AutomaticUpdatePolicyTest {
    @Test fun successfulCheckThrottlesForOneDay() {
        val last = 1_000_000L
        val hour = 60L * 60L * 1000L
        assertFalse(AutomaticUpdatePolicy.shouldCheck(true, last + hour, last))
        assertFalse(
            AutomaticUpdatePolicy.shouldCheck(true, last + AutomaticUpdatePolicy.CHECK_INTERVAL_MILLIS - 1L, last),
        )
        assertTrue(
            AutomaticUpdatePolicy.shouldCheck(true, last + AutomaticUpdatePolicy.CHECK_INTERVAL_MILLIS, last),
        )
        assertTrue("从未检查过应立即检查", AutomaticUpdatePolicy.shouldCheck(true, 1000, 0))
        assertFalse("关闭自动检查后不再请求", AutomaticUpdatePolicy.shouldCheck(false, last + hour, last))
        assertFalse("时间不可用时保守跳过", AutomaticUpdatePolicy.shouldCheck(true, 0, 0))
    }

    @Test fun clockRollbackDoesNotBlockChecksForever() {
        val now = 1_000_000L
        assertTrue(
            "上次尝试时间落在未来（回拨/迁移）时不能永久停止检查",
            AutomaticUpdatePolicy.shouldCheck(true, now, now + 5L * 60L * 1000L),
        )
    }

    @Test fun failuresBackOffThenSettleAtOneDay() {
        val last = 1_000_000L
        val minute = 60L * 1000L
        assertEquals(15L * minute, AutomaticUpdatePolicy.intervalMillis(1))
        assertEquals(60L * minute, AutomaticUpdatePolicy.intervalMillis(2))
        assertEquals(6L * 60L * minute, AutomaticUpdatePolicy.intervalMillis(3))
        assertEquals(AutomaticUpdatePolicy.CHECK_INTERVAL_MILLIS, AutomaticUpdatePolicy.intervalMillis(4))
        assertEquals(AutomaticUpdatePolicy.CHECK_INTERVAL_MILLIS, AutomaticUpdatePolicy.intervalMillis(0))
        assertFalse(AutomaticUpdatePolicy.shouldCheck(true, last + 10L * minute, last, consecutiveFailures = 1))
        assertTrue(AutomaticUpdatePolicy.shouldCheck(true, last + 15L * minute, last, consecutiveFailures = 1))
        assertFalse(AutomaticUpdatePolicy.shouldCheck(true, last + 30L * minute, last, consecutiveFailures = 3))
        assertTrue(AutomaticUpdatePolicy.shouldCheck(true, last + 6L * 60L * minute, last, consecutiveFailures = 3))
    }
    @Test fun sameReleasePromptsOncePerLocalDayIncludingClockRollback() {
        val midnight = LocalDate.of(2026, 10, 9).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertFalse(AutomaticUpdatePolicy.shouldPrompt("v2", midnight + 3600000, "v2", midnight + 1000))
        assertTrue(AutomaticUpdatePolicy.shouldPrompt("v2", midnight + 1000, "v2", midnight - 1000))
        assertFalse(AutomaticUpdatePolicy.shouldPrompt("v2", midnight - 1000, "v2", midnight + 1000))
        assertTrue(AutomaticUpdatePolicy.shouldPrompt("v3", midnight, "v2", midnight))
        assertTrue(AutomaticUpdatePolicy.shouldPrompt("v2", midnight, null, 0))
    }
    @Test fun rotationCannotReclaimAnEntryButNextOpeningCan() {
        val id = MainEntryUpdatePolicy.nextEntry()
        assertTrue(MainEntryUpdatePolicy.isKnown(id))
        assertTrue(MainEntryUpdatePolicy.claim(id))
        assertFalse(MainEntryUpdatePolicy.claim(id))
        assertTrue(MainEntryUpdatePolicy.claim(MainEntryUpdatePolicy.nextEntry()))
        assertFalse(MainEntryUpdatePolicy.claim(id))
        assertFalse(MainEntryUpdatePolicy.isKnown(Long.MAX_VALUE))
    }
}
