package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `-1` means "the provider could not measure this", and it must never be read as zero. Clamping it
 * used to turn the launch gate from failed-closed into open — the regression that let a broken count
 * look like an untouched allowance.
 */
class DailyLaunchCountPolicyTest {
    @Test
    fun unknownIsNeverMeasured() {
        assertTrue(DailyLaunchCountPolicy.isUnknown(-1))
        assertNull(DailyLaunchCountPolicy.measured(-1, 5))
        assertFalse("unknown can never make the gate fire", DailyLaunchCountPolicy.reached(true, -1, 5))
    }

    @Test
    fun aMeasuredCountClampsIntoTheLimit() {
        assertEquals(3, DailyLaunchCountPolicy.measured(3, 5))
        assertEquals(5, DailyLaunchCountPolicy.measured(9, 5))
        assertEquals(0, DailyLaunchCountPolicy.measured(0, 5))
    }

    @Test
    fun theGateFiresOnlyWhenItIsBothEnabledAndFull() {
        assertTrue(DailyLaunchCountPolicy.reached(true, 5, 5))
        assertFalse("a disabled limit never blocks", DailyLaunchCountPolicy.reached(false, 5, 5))
        assertFalse("one slot left is not a block", DailyLaunchCountPolicy.reached(true, 4, 5))
    }

    @Test
    fun displayFallsBackToTheLastTrustedCountInsteadOfZero() {
        assertEquals("unknown keeps the previous number", 4, DailyLaunchCountPolicy.displayUsed(-1, 4))
        assertEquals(2, DailyLaunchCountPolicy.displayUsed(2, 4))
    }

    @Test
    fun aZeroLimitIsTreatedAsOneAndCannotCrash() {
        assertEquals(0, DailyLaunchCountPolicy.measured(0, 0))
        assertTrue(DailyLaunchCountPolicy.reached(true, 1, 0))
    }

    @Test
    fun aGarbageLimitIsClampedBeforeComparison() {
        assertTrue("a 0 limit still compares against 1", DailyLaunchCountPolicy.reached(true, 1, 0))
        assertFalse("a huge limit cannot wrap around", DailyLaunchCountPolicy.reached(true, 50, 500))
    }
}
