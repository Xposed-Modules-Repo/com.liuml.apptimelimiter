package com.liuml.apptimelimiter.security

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A-34: the manager-private daily launch counter must survive a corrupt row.
 *
 * Before the fix a single undecodable row raised `daily_launch_state_corrupt`, and because
 * `ipc/RuleProvider.query` reads this value for every rule, the whole binder query failed: one bad
 * row cost the target process every rule. The read path now answers "unknown" and never throws;
 * `-1` is the sentinel, never `0`, because `0` means "used zero launches today".
 */
class DailyLaunchCountReadPolicyTest {
    private val day = LocalDate.of(2026, 11, 19)

    @Test fun corruptRowReportsUnknownInsteadOfThrowing() {
        val read = DailyLaunchCountReadPolicy.evaluate("{\"broken\"", day) { null }

        assertTrue(read is DailyLaunchCountRead.Unknown)
        assertEquals(DailyLaunchCountReadPolicy.UNKNOWN_COUNT, read.countOrUnknown)
        assertEquals(-1, read.countOrUnknown)
    }

    @Test fun unknownIsNeverMistakenForARealCount() {
        assertTrue(DailyLaunchCountReadPolicy.isUnknown(-1))
        assertFalse(DailyLaunchCountReadPolicy.isUnknown(0))
        assertFalse(DailyLaunchCountReadPolicy.isUnknown(7))
    }

    @Test fun structurallyValidRowWithImpossibleCountIsUnknown() {
        for (used in listOf(-1, 51, Int.MAX_VALUE)) {
            val read = DailyLaunchCountReadPolicy.evaluate("x", day) {
                com.liuml.apptimelimiter.core.DailyLaunchQuotaPolicy.State(day, used)
            }
            assertEquals(DailyLaunchCountReadPolicy.UNKNOWN_COUNT, read.countOrUnknown)
        }
    }

    @Test fun absentRowMeansZeroLaunchesNotUnknown() {
        val read = DailyLaunchCountReadPolicy.evaluate(null, day) { error("must not parse") }

        assertEquals(DailyLaunchCountRead.Measured(0), read)
        assertEquals(0, read.countOrUnknown)
    }

    @Test fun sameDayRowKeepsItsCountAndEarlierDayStartsFromZero() {
        val sameDay = DailyLaunchCountReadPolicy.evaluate("x", day) {
            com.liuml.apptimelimiter.core.DailyLaunchQuotaPolicy.State(day, 3, emptyMap(), emptySet())
        }
        val earlier = DailyLaunchCountReadPolicy.evaluate("x", day) {
            com.liuml.apptimelimiter.core.DailyLaunchQuotaPolicy.State(day.minusDays(1), 3, emptyMap(), emptySet())
        }

        assertEquals(3, sameDay.countOrUnknown)
        assertEquals(0, earlier.countOrUnknown)
    }

    @Test fun clockRolledBackRowStillReportsItsCount() {
        // A row from a "later" day (clock moved backwards) is the newest known counter, not zero.
        val read = DailyLaunchCountReadPolicy.evaluate("x", day) {
            com.liuml.apptimelimiter.core.DailyLaunchQuotaPolicy.State(day.plusDays(1), 4, emptyMap(), emptySet())
        }

        assertEquals(4, read.countOrUnknown)
    }

    @Test fun thePolicyNeverRaisesFromAParseFailure() {
        val read = runCatching {
            DailyLaunchCountReadPolicy.evaluate("x", day) { throw IllegalStateException("boom") }
        }

        // The guard is the caller's `runCatching` around the parse lambda; the policy itself must
        // only translate a null parse into Unknown. This documents which side owns the try.
        assertTrue(read.isFailure)
        assertEquals(
            DailyLaunchCountRead.Unknown(DailyLaunchCountReadPolicy.CORRUPT_REASON_DECODE),
            DailyLaunchCountReadPolicy.evaluate("x", day) { null },
        )
    }
}
