package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The day token is `year * 1000 + dayOfYear`, so these constants are real calendar days:
 * 2026323 = 2026-11-19, 2026322 = 2026-11-18, 2026324 = 2026-11-20.
 */
class DailyUsageStatePolicyTest {
    private fun tokenAt(zone: String, instant: String): Int {
        val date = ZonedDateTime.parse(instant).withZoneSameInstant(ZoneId.of(zone)).toLocalDate()
        return date.year * 1000 + date.dayOfYear
    }

    @Test fun forwardAdvanceResets() {
        assertEquals(
            DailyUsageStatePolicy.DayChange.Reset,
            DailyUsageStatePolicy.dayChange(2026323, 2026324),
        )
        assertTrue(DailyUsageStatePolicy.shouldReset(2026323, 2026324))
    }

    @Test fun rollbackDoesNotReset() {
        assertEquals(
            DailyUsageStatePolicy.DayChange.Rollback,
            DailyUsageStatePolicy.dayChange(2026323, 2026322),
        )
        assertFalse(DailyUsageStatePolicy.shouldReset(2026323, 2026322))
        // A manual clock change days back is still a rollback, not a new day.
        assertFalse(DailyUsageStatePolicy.shouldReset(2026323, 2026310))
        // Year rollover keeps monotonicity in both directions.
        assertTrue(DailyUsageStatePolicy.shouldReset(2026365, 2027001))
        assertFalse(DailyUsageStatePolicy.shouldReset(2027001, 2026365))
    }

    @Test fun sameDayKeeps() {
        assertEquals(
            DailyUsageStatePolicy.DayChange.Keep,
            DailyUsageStatePolicy.dayChange(2026323, 2026323),
        )
        assertFalse(DailyUsageStatePolicy.shouldReset(2026323, 2026323))
    }

    @Test fun timezoneChangeKeepsBucket() {
        val instant = "2026-11-19T10:00:00Z"
        // The same moment is already 2026-11-20 in Kiritimati (+14) but still 2026-11-18 in
        // Pago Pago (-11): moving west must not hand out a second allowance for the same day.
        val eastward = tokenAt("Pacific/Kiritimati", instant)
        val westward = tokenAt("Pacific/Pago_Pago", instant)
        assertEquals(2026324, eastward)
        assertEquals(2026322, westward)
        assertEquals(
            DailyUsageStatePolicy.DayChange.Rollback,
            DailyUsageStatePolicy.dayChange(eastward, westward),
        )
        assertFalse(DailyUsageStatePolicy.shouldReset(eastward, westward))
        // A time zone change inside one local day is a no-op.
        assertFalse(DailyUsageStatePolicy.shouldReset(2026323, tokenAt("Asia/Shanghai", instant)))
    }

    @Test fun midnightCrossingResets() {
        assertTrue(DailyUsageStatePolicy.shouldReset(2026323, 2026324))
        assertEquals(
            DailyUsageStatePolicy.DayChange.Reset,
            DailyUsageStatePolicy.dayChange(2026323, 2026324),
        )
        // Crossing midnight locally is a strict forward move, exactly like a new day.
        val before = tokenAt("Asia/Shanghai", "2026-11-19T15:59:00Z")
        val after = tokenAt("Asia/Shanghai", "2026-11-19T16:01:00Z")
        assertEquals(2026323, before)
        assertEquals(2026324, after)
        assertTrue(DailyUsageStatePolicy.shouldReset(before, after))
    }

    @Test fun uninitialisedBucketStartsToday() {
        assertTrue(DailyUsageStatePolicy.shouldReset(-1, 2026323))
        assertEquals(2026323, DailyUsageStatePolicy.savedDayTokenAfter(-1, 2026323))
    }

    @Test fun timezoneMoveFromShanghaiToBerlinKeepsTheBucket() {
        // 17:00Z is already 2026-11-20 01:00 in Shanghai (+08) but still 2026-11-19 18:00 in
        // Berlin (+01). Changing the device zone westward must not hand out a second allowance.
        val instant = "2026-11-19T17:00:00Z"
        val shanghai = tokenAt("Asia/Shanghai", instant)
        val berlin = tokenAt("Europe/Berlin", instant)
        assertEquals(2026324, shanghai)
        assertEquals(2026323, berlin)
        assertEquals(
            DailyUsageStatePolicy.DayChange.Rollback,
            DailyUsageStatePolicy.dayChange(shanghai, berlin),
        )
        assertFalse(DailyUsageStatePolicy.shouldReset(shanghai, berlin))
        assertEquals(shanghai, DailyUsageStatePolicy.savedDayTokenAfter(shanghai, berlin))

        // Within Berlin, crossing local midnight is a strict forward move and still resets.
        val beforeMidnight = tokenAt("Europe/Berlin", "2026-11-19T22:30:00Z")
        val afterMidnight = tokenAt("Europe/Berlin", "2026-11-19T23:30:00Z")
        assertEquals(2026323, beforeMidnight)
        assertEquals(2026324, afterMidnight)
        assertEquals(
            DailyUsageStatePolicy.DayChange.Reset,
            DailyUsageStatePolicy.dayChange(beforeMidnight, afterMidnight),
        )
    }

    @Test fun savedDayNeverMovesBackwards() {
        assertEquals(2026324, DailyUsageStatePolicy.savedDayTokenAfter(2026323, 2026324))
        assertEquals(2026323, DailyUsageStatePolicy.savedDayTokenAfter(2026323, 2026322))
        assertEquals(2026323, DailyUsageStatePolicy.savedDayTokenAfter(2026323, 2026323))
        // After a rollback the stored day stays put, so returning to the day the user already
        // spent must not look like a fresh reset.
        val stored = DailyUsageStatePolicy.savedDayTokenAfter(2026323, 2026322)
        assertFalse(DailyUsageStatePolicy.shouldReset(stored, 2026323))
        // ... while the next real day still resets normally.
        assertTrue(DailyUsageStatePolicy.shouldReset(stored, 2026324))
    }

    /**
     * The clock can jitter back and forth (manual time, timezone edit, a sync that bounces the year
     * token). Each bounce must be idempotent: the persisted bucket day only moves forward, so a day
     * whose allowance is spent can never be reopened by walking the clock back and forth around it.
     */
    @Test fun repeatedJitterNeverReopensASpentDay() {
        var stored = 2026322
        var totalResets = 0
        val resetDays = mutableSetOf<Int>()
        val jitter = listOf(
            2026322, 2026323, 2026322, 2026321, 2026323, 2026324, 2026323, 2026324, 2026315, 2026324,
        )

        jitter.forEach { current ->
            val before = stored
            val change = DailyUsageStatePolicy.dayChange(before, current)

            if (change == DailyUsageStatePolicy.DayChange.Reset) {
                totalResets++
                // A day that already reset once must never be adopted a second time.
                assertTrue("day $current reset twice", resetDays.add(current))
            }
            assertEquals("only a strict forward move resets", current > before, change == DailyUsageStatePolicy.DayChange.Reset)

            stored = if (change == DailyUsageStatePolicy.DayChange.Reset) {
                current
            } else {
                DailyUsageStatePolicy.savedDayTokenAfter(before, current)
            }
            // The bucket day is monotonic under every jitter, so usage already counted today is
            // never thrown away by walking the clock backwards.
            assertTrue("bucket day went backwards: $before -> $stored", stored >= before)
            assertFalse("keep/rollback must not reset", DailyUsageStatePolicy.shouldReset(stored, stored))
        }

        // Exactly two real day changes happened; the bounce back to 2026323 was absorbed.
        assertEquals(2, totalResets)
        assertEquals(2026324, stored)
        assertTrue(DailyUsageStatePolicy.shouldReset(stored, 2026325))
    }
}
