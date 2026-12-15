package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the single-口径 contract for extension arithmetic (BUG-7 / A-06).
 *
 * Every case states what the legacy host formula would have produced, so a later review can see the
 * difference without re-deriving the old code:
 *
 * - Legacy Xposed: `limit = base + grantedExtensionMs`, `remaining = limit - used`, with
 *   `grantedExtensionMs` living in process memory (no day token, no deadline).
 * - Legacy non-root: `used = used - grantedExtensionMillis(package, session)`, i.e. the grant was
 *   folded into the *used* side and therefore also widened the group bucket.
 */
class ExtensionSemanticsContractTest {

    private fun minutes(value: Long): Long = value * MINUTE

    private fun budget(
        baseMinutes: Long,
        grantedMinutes: Long = 0L,
        usedMinutes: Long = 0L,
        windowEndsAtMillis: Long? = null,
        dayToken: Int = DAY,
    ): ExtensionBudget = ExtensionBudget(
        baseMillis = minutes(baseMinutes),
        grantedMillis = minutes(grantedMinutes),
        usedMillis = minutes(usedMinutes),
        activeWindowEndsAtMillis = windowEndsAtMillis,
        dayToken = dayToken,
    )

    @Test
    fun `the contract holds for a grant that is still running`() {
        val running = budget(baseMinutes = 60, grantedMinutes = 15, usedMinutes = 20, windowEndsAtMillis = NOW + minutes(30))

        assertEquals(minutes(75), ExtensionSemanticsPolicy.effectiveLimitMillis(running, NOW))
        assertEquals(minutes(55), ExtensionSemanticsPolicy.effectiveRemainingMillis(running, NOW))
        assertTrue(ExtensionSemanticsPolicy.grantIsSpendable(running, NOW))
        // Invariant (a) and (b) from the KDoc, checked against the budget the host persisted.
        assertTrue(
            ExtensionSemanticsPolicy.effectiveLimitMillis(running, NOW) >= running.baseMillis,
        )
        assertTrue(
            ExtensionSemanticsPolicy.effectiveRemainingMillis(running, NOW) <=
                ExtensionSemanticsPolicy.effectiveLimitMillis(running, NOW) - running.usedMillis,
        )
        assertEquals(emptyList<String>(), ExtensionSemanticsPolicy.violations(running, NOW))
    }

    @Test
    fun `a grant without a deadline is not spendable even though the old hook spent it`() {
        // The Hook kept `grantedExtensionMs` in memory, so `base + granted - used` answered 55 min.
        val lostDeadline = budget(baseMinutes = 60, grantedMinutes = 15, usedMinutes = 20, windowEndsAtMillis = null)

        assertEquals(minutes(60), ExtensionSemanticsPolicy.effectiveLimitMillis(lostDeadline, NOW))
        assertEquals(minutes(40), ExtensionSemanticsPolicy.effectiveRemainingMillis(lostDeadline, NOW))
        assertFalse(ExtensionSemanticsPolicy.grantIsSpendable(lostDeadline, NOW))

        // Handing the legacy numbers to the checker is exactly how a review proves a host is stale.
        val breaches = ExtensionSemanticsPolicy.violations(
            budget = lostDeadline,
            nowMillis = NOW,
            limitMillis = minutes(75),
            remainingMillis = minutes(55),
        )
        assertTrue(breaches.any { it.startsWith("LIMIT_NOT_FROM_CONTRACT") })
        assertTrue(breaches.any { it.startsWith("REMAINING_NOT_FROM_CONTRACT") })
        assertTrue(breaches.contains("LIMIT_NOT_FROM_CONTRACT expected=3600000 actual=4500000"))
    }

    @Test
    fun `a later day voids the grant before any arithmetic runs`() {
        val running = budget(60, 15, 20, NOW + minutes(30), dayToken = DAY)
        val tomorrow = ExtensionSemanticsPolicy.rollToDay(running, NEXT_DAY)

        assertEquals(0L, tomorrow.grantedMillis)
        assertNull(tomorrow.activeWindowEndsAtMillis)
        // Old Hook carried the in-memory grant across midnight and still answered 75 / 55 minutes.
        assertEquals(minutes(60), ExtensionSemanticsPolicy.effectiveLimitMillis(tomorrow, NOW))
        assertEquals(minutes(40), ExtensionSemanticsPolicy.effectiveRemainingMillis(tomorrow, NOW))
    }

    @Test
    fun `a rolled back day also voids the grant instead of reopening it`() {
        val running = budget(60, 15, 20, NOW + minutes(30), dayToken = DAY)
        val yesterday = ExtensionSemanticsPolicy.rollToDay(running, PREVIOUS_DAY)

        assertEquals(PREVIOUS_DAY, yesterday.dayToken)
        assertEquals(0L, yesterday.grantedMillis)
        assertEquals(minutes(60), ExtensionSemanticsPolicy.effectiveLimitMillis(yesterday, NOW))
    }

    @Test
    fun `grace keeps the hook ceiling and does not expire mid session`() {
        val running = budget(60, 15, 20, NOW + minutes(30))

        // The legacy Hook returned Long.MAX_VALUE / 2 during grace; that is the same number, so this
        // case documents agreement rather than a fix.
        assertEquals(ExtensionSemanticsPolicy.MAX_LIMIT_MILLIS, ExtensionSemanticsPolicy.effectiveLimitMillis(running, NOW, graceActive = true))
        assertEquals(Long.MAX_VALUE / 2L, ExtensionSemanticsPolicy.effectiveLimitMillis(running, NOW, graceActive = true))
        // Remaining never pretends to be unlimited: the ledger still reports what the budget holds.
        assertEquals(minutes(55), ExtensionSemanticsPolicy.effectiveRemainingMillis(running, NOW))
    }

    @Test
    fun `the contract flags a host that still adds base and granted after the window ended`() {
        val expired = budget(60, 15, 20, NOW - 1L)
        val contractLimit = ExtensionSemanticsPolicy.effectiveLimitMillis(expired, NOW)

        assertEquals(minutes(60), contractLimit)
        val breaches = ExtensionSemanticsPolicy.violations(
            budget = expired,
            nowMillis = NOW,
            limitMillis = expired.baseMillis + expired.grantedMillis,
            remainingMillis = expired.baseMillis + expired.grantedMillis - expired.usedMillis,
        )
        assertTrue(breaches.contains("LIMIT_NOT_FROM_CONTRACT expected=3600000 actual=4500000"))
        assertTrue(breaches.contains("REMAINING_NOT_FROM_CONTRACT expected=2400000 actual=3300000"))
    }

    @Test
    fun `the contract flags a sentinel that leaked into arithmetic`() {
        val running = budget(60, 15, 20, NOW + minutes(30))

        val breaches = ExtensionSemanticsPolicy.violations(
            budget = running,
            nowMillis = NOW,
            limitMillis = ExtensionSemanticsPolicy.PERMANENT_WINDOW_MILLIS,
        )
        assertTrue(breaches.any { it.startsWith("SENTINEL_IN_ARITHMETIC") })
        // The sentinel is also not the contract limit, so the mismatch is reported as well.
        assertTrue(breaches.any { it.startsWith("LIMIT_NOT_FROM_CONTRACT") })
    }

    @Test
    fun `a remaining bigger than the allowance left is flagged`() {
        val running = budget(60, 15, 20, NOW + minutes(30))
        val contractLimit = ExtensionSemanticsPolicy.effectiveLimitMillis(running, NOW)

        val breaches = ExtensionSemanticsPolicy.violations(
            budget = running,
            nowMillis = NOW,
            limitMillis = contractLimit,
            remainingMillis = contractLimit,
        )
        // In the normal range the allowance and the ceiling are the same number: 75 - 20 = 55 min.
        assertEquals(minutes(55), ExtensionSemanticsPolicy.effectiveRemainingMillis(running, NOW))
        assertTrue(breaches.contains("REMAINING_ABOVE_ALLOWANCE_MINUS_USED remaining=4500000 allowance=4500000 used=1200000"))
    }

    @Test
    fun `a negative remaining is flagged instead of clamped silently`() {
        val running = budget(60, 15, 20, NOW + minutes(30))

        val breaches = ExtensionSemanticsPolicy.violations(
            budget = running,
            nowMillis = NOW,
            limitMillis = ExtensionSemanticsPolicy.effectiveLimitMillis(running, NOW),
            remainingMillis = -1L,
        )
        assertTrue(breaches.any { it.startsWith("NEGATIVE_REMAINING") })
        assertTrue(breaches.any { it.startsWith("REMAINING_NOT_FROM_CONTRACT") })
    }

    @Test
    fun `an overflowing sum saturates at the hook ceiling instead of wrapping negative`() {
        val almostFull = ExtensionBudget(
            baseMillis = ExtensionSemanticsPolicy.MAX_LIMIT_MILLIS - 1L,
            grantedMillis = minutes(1),
            usedMillis = 0L,
            activeWindowEndsAtMillis = NOW + minutes(30),
            dayToken = DAY,
        )

        assertEquals(ExtensionSemanticsPolicy.MAX_LIMIT_MILLIS, ExtensionSemanticsPolicy.effectiveLimitMillis(almostFull, NOW))
        assertTrue(ExtensionSemanticsPolicy.effectiveRemainingMillis(almostFull, NOW) > 0L)
        assertEquals(emptyList<String>(), ExtensionSemanticsPolicy.violations(almostFull, NOW))
    }

    @Test
    fun `a stored budget keeps the grant alive as the hook always did`() {
        val stored = ExtensionSemanticsPolicy.budgetFromStored(
            baseMillis = minutes(60),
            grantedMillis = minutes(15),
            usedMillis = minutes(20),
            storedWindowEndsAtMillis = null,
            dayToken = DAY,
        )

        assertEquals(ExtensionSemanticsPolicy.PERMANENT_WINDOW_MILLIS, stored.activeWindowEndsAtMillis)
        assertTrue(ExtensionSemanticsPolicy.grantIsSpendable(stored, NOW))
        assertEquals(minutes(75), ExtensionSemanticsPolicy.effectiveLimitMillis(stored, NOW))
        // Only the hand-built "we lost the deadline" budget makes a grant unspendable.
        assertEquals(
            ExtensionSemanticsPolicy.PERMANENT_WINDOW_MILLIS,
            ExtensionSemanticsPolicy.budgetFromStored(60, 0, 0, null, DAY).activeWindowEndsAtMillis,
        )
    }

    @Test
    fun `breach reports cannot be edited by the host that received them`() {
        val running = budget(60, 15, 20, NOW + minutes(30))
        val breaches = ExtensionSemanticsPolicy.violations(
            budget = running,
            nowMillis = NOW,
            limitMillis = ExtensionSemanticsPolicy.PERMANENT_WINDOW_MILLIS,
        )

        @Suppress("UNCHECKED_CAST")
        val mutable = breaches as MutableList<String>
        var threw = false
        try {
            mutable.add("silenced")
        } catch (expected: UnsupportedOperationException) {
            threw = true
        }
        assertTrue(threw)
    }

    private companion object {
        const val MINUTE = 60_000L
        const val NOW = 1_800_000_000_000L
        const val DAY = 2026323
        const val NEXT_DAY = 2026324
        const val PREVIOUS_DAY = 2026322
    }
}
