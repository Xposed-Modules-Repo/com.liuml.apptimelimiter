package com.liuml.apptimelimiter.core

import org.junit.Assert.*
import org.junit.Test

class OpenUsageTipPolicyTest {
    @Test fun `entry dedup rejects rapid reentry and clock rollback`() {
        assertTrue(OpenUsageTipPolicy.mayShow(100, null))
        assertFalse(OpenUsageTipPolicy.mayShow(200, 100))
        assertFalse(OpenUsageTipPolicy.mayShow(50, 100))
        assertTrue(OpenUsageTipPolicy.mayShow(30_100, 100))
    }
    @Test fun `unknown usage is omitted and PIN duration is human readable`() {
        assertEquals("临时放行剩余 1 小时", OpenUsageTipPolicy.message("抖音", null, 3_600_000, true, false))
        assertEquals("今天已使用 抖音 35 分钟 · 可用时间剩余 8 分钟",
            OpenUsageTipPolicy.message("抖音", 2_100_000, 480_000, false, false))
        assertFalse(OpenUsageTipPolicy.message("App", null, null, false, true).contains("0"))
    }

    // --- BUG-2: a sentinel ceiling never becomes "24 hours left" on the open tip either ---

    @Test fun `sentinel remaining time is dropped and today's usage stays`() {
        assertEquals(
            "今天已使用 抖音 35 分钟",
            OpenUsageTipPolicy.message("抖音", 2_100_000, ExtensionQuotaScopePolicy.UNLIMITED - 1_000L, false, false),
        )
        assertEquals(
            "抖音: 35 min used today",
            OpenUsageTipPolicy.message("抖音", 2_100_000, ExtensionQuotaScopePolicy.UNLIMITED, false, true),
        )
        assertFalse(
            OpenUsageTipPolicy.message("抖音", null, ExtensionQuotaScopePolicy.UNLIMITED - 5_000L, false, false)
                .contains("小时"),
        )
    }

    @Test fun `a real balance keeps minutes and long ones become days`() {
        assertEquals("可用时间剩余 30 分钟", OpenUsageTipPolicy.message("App", null, 1_800_000, false, false))
        assertEquals("Available time: 30 min left", OpenUsageTipPolicy.message("App", null, 1_800_000, false, true))
        assertEquals(
            "可用时间剩余 23 小时 59 分钟",
            OpenUsageTipPolicy.message("App", null, 23L * 60L * 60_000L + 59L * 60_000L, false, false),
        )
        assertEquals("可用时间剩余 1 天", OpenUsageTipPolicy.message("App", null, 24L * 60L * 60_000L, false, false))
        assertEquals("可用时间剩余 2 天", OpenUsageTipPolicy.message("App", null, 49L * 60L * 60_000L, false, false))
    }
}
