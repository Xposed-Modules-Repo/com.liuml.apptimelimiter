package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** One minute in millis, kept at file scope so every case below reads as "N minutes". */
private const val MINUTE = 60_000L

class UsageDisplayPolicyTest {

    private fun display(
        systemMillis: Long?,
        moduleMillis: Long?,
        limitMillis: Long? = null,
        extensionSpentMillis: Long = 0L,
    ): UsageDisplay = UsageDisplayPolicy.of(
        systemMillis = systemMillis,
        moduleMillis = moduleMillis,
        limitMillis = limitMillis,
        extensionSpentMillis = extensionSpentMillis,
        dayToken = "2026323",
    )

    @Test
    fun `both sources agreeing produce one number and one remaining`() {
        val result = display(10 * MINUTE, 10 * MINUTE, limitMillis = 30 * MINUTE)

        assertEquals(10 * MINUTE, result.usedMillis)
        assertEquals(20 * MINUTE, result.remainingMillis)
        assertEquals(UsageSource.BOTH, result.source)
        assertEquals("2026323", result.dayToken)
    }

    @Test
    fun `the system total wins when it is larger`() {
        // The screenshot case: system says 1h30, the module ledger only saw 46m13.
        val result = display(90 * MINUTE, 46 * MINUTE + 13_000L, limitMillis = 120 * MINUTE)

        assertEquals(90 * MINUTE, result.usedMillis)
        assertEquals(30 * MINUTE, result.remainingMillis)
        assertEquals(UsageSource.SYSTEM, result.source)
    }

    @Test
    fun `the module ledger wins when it is larger`() {
        val result = display(46 * MINUTE, 90 * MINUTE)

        assertEquals(90 * MINUTE, result.usedMillis)
        assertEquals(UsageSource.MODULE, result.source)
        // No limit configured: "no ceiling", not "nothing left".
        assertNull(result.remainingMillis)
    }

    @Test
    fun `a single readable source is enough even when the other is negative`() {
        val onlyModule = display(null, 5 * MINUTE, limitMillis = 10 * MINUTE)
        assertEquals(5 * MINUTE, onlyModule.usedMillis)
        assertEquals(UsageSource.MODULE, onlyModule.source)

        val onlySystem = display(5 * MINUTE, -1L, limitMillis = 10 * MINUTE)
        assertEquals(5 * MINUTE, onlySystem.usedMillis)
        assertEquals(UsageSource.SYSTEM, onlySystem.source)
    }

    @Test
    fun `no readable source stays unknown and never becomes zero`() {
        val result = display(null, -1L, limitMillis = 30 * MINUTE)

        assertNull(result.usedMillis)
        assertNull(result.remainingMillis)
        assertEquals(UsageSource.UNKNOWN, result.source)
        // The value stays absent; a caller that prints it as 0 would claim "nothing used today".
        assertNull(result.usedMillis)
    }

    @Test
    fun `a passed cap clamps the remaining to zero but keeps the source`() {
        val result = display(120 * MINUTE, 60 * MINUTE, limitMillis = 90 * MINUTE)

        assertEquals(120 * MINUTE, result.usedMillis)
        assertEquals(0L, result.remainingMillis)
        assertEquals(UsageSource.SYSTEM, result.source)
    }

    @Test
    fun `totals above a day do not overflow`() {
        val longDay = 48L * 60L * 60L * 1000L
        val both = display(longDay, longDay, limitMillis = 24L * 60L * 60L * 1000L)
        assertEquals(longDay, both.usedMillis)
        assertEquals(0L, both.remainingMillis)

        val extreme = display(Long.MAX_VALUE, Long.MAX_VALUE, limitMillis = Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE, extreme.usedMillis)
        assertEquals(0L, extreme.remainingMillis)
        assertEquals(UsageSource.BOTH, extreme.source)
    }

    @Test
    fun `the same input always produces the same answer`() {
        val first = display(7 * MINUTE, 9 * MINUTE, limitMillis = 30 * MINUTE, extensionSpentMillis = 5 * MINUTE)
        val second = display(7 * MINUTE, 9 * MINUTE, limitMillis = 30 * MINUTE, extensionSpentMillis = 5 * MINUTE)

        assertEquals(first, second)
        assertEquals(9 * MINUTE, second.usedMillis)
        assertEquals(21 * MINUTE, second.remainingMillis)
    }

    @Test
    fun `extension time is reported but never counted as usage`() {
        // The documented choice: a grant says "you may keep playing", so `used` stays put and the
        // remaining only grows because the caller widened the limit. The page therefore shows a
        // larger countdown that shrinks in real time while an extension runs.
        val result = display(10 * MINUTE, 10 * MINUTE, limitMillis = 20 * MINUTE + 15 * MINUTE, extensionSpentMillis = 15 * MINUTE)

        assertEquals(10 * MINUTE, result.usedMillis)
        assertEquals(25 * MINUTE, result.remainingMillis)
        assertEquals(15 * MINUTE, result.extensionSpentMillis)
        assertEquals(25 * MINUTE, result.usedPlusExtensionMillis)
        assertEquals(UsageSource.BOTH, result.source)
    }
}
