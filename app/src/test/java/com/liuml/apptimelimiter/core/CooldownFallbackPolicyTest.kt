package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Test

class CooldownFallbackPolicyTest {
    @Test
    fun `anchor is created once from the first observation and then decays`() {
        val now = 1_700_000_000_000L
        val anchor = CooldownFallbackPolicy.anchorEndMillis(now, 300_000L)

        assertEquals(now + 300_000L, anchor)
        assertEquals(300_000L, CooldownFallbackPolicy.remainingMillis(0L, anchor, now))
        assertEquals(200_000L, CooldownFallbackPolicy.remainingMillis(0L, anchor, now + 100_000L))
        assertEquals(0L, CooldownFallbackPolicy.remainingMillis(0L, anchor, now + 300_000L))
    }

    @Test
    fun `an absolute deadline handed over by the rule wins`() {
        val now = 1_700_000_000_000L
        val anchor = CooldownFallbackPolicy.anchorEndMillis(now, 300_000L)

        assertEquals(60_000L, CooldownFallbackPolicy.remainingMillis(now + 60_000L, anchor, now))
        assertEquals(0L, CooldownFallbackPolicy.remainingMillis(now - 1L, anchor, now + 300_000L))
    }

    @Test
    fun `no configured cooldown yields no fallback gate`() {
        val now = 1_700_000_000_000L
        val anchor = CooldownFallbackPolicy.anchorEndMillis(now, 0L)

        assertEquals(0L, anchor)
        assertEquals(0L, CooldownFallbackPolicy.remainingMillis(0L, anchor, now))
    }

    @Test
    fun `negative observations and overflow stay bounded`() {
        assertEquals(0L, CooldownFallbackPolicy.anchorEndMillis(-5L, 300_000L) - 300_000L)
        assertEquals(Long.MAX_VALUE, CooldownFallbackPolicy.anchorEndMillis(Long.MAX_VALUE - 10L, 60_000L))
        assertEquals(0L, CooldownFallbackPolicy.remainingMillis(-1L, -2L, 0L))
    }
}
