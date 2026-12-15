package com.liuml.apptimelimiter.diagnostics

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises pure bounds only; never opens a diagnostic file, outbox or database. */
class DiagnosticServiceBoundaryTest {
    @Test
    fun concurrentIdenticalEventsHaveOneWinnerWithinTheWindow() {
        val limiter = DiagnosticEventLimiter()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val jobs = (0 until 40).map {
                pool.submit<Boolean> {
                    check(start.await(5, TimeUnit.SECONDS))
                    limiter.shouldAccept("example.app|SCOPE|pending", 10_000L, 5_000L)
                }
            }
            start.countDown()
            assertEquals(1, jobs.count { it.get(5, TimeUnit.SECONDS) })
        } finally {
            start.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun wallClockRollbackStartsANewWindowWithoutPermanentSuppression() {
        val limiter = DiagnosticEventLimiter()
        assertTrue(limiter.shouldAccept("state", 100_000L, 5_000L))
        assertTrue(limiter.shouldAccept("state", 1_000L, 5_000L))
        assertFalse(limiter.shouldAccept("state", 5_999L, 5_000L))
        assertTrue(limiter.shouldAccept("state", 6_000L, 5_000L))
    }

    @Test
    fun boundedCacheRetainsRecentlyObservedStateAndReacceptsEvictedState() {
        val limiter = DiagnosticEventLimiter(maxEntries = 2)
        assertTrue(limiter.shouldAccept("old", 1_000L, 5_000L))
        assertTrue(limiter.shouldAccept("active", 1_000L, 5_000L))
        assertFalse(limiter.shouldAccept("active", 1_001L, 5_000L))
        assertTrue(limiter.shouldAccept("new", 1_001L, 5_000L))
        assertFalse(limiter.shouldAccept("active", 1_002L, 5_000L))
        assertTrue(limiter.shouldAccept("old", 1_002L, 5_000L))
    }

    @Test
    fun zeroOrNegativeWindowDoesNotSilentlySuppressEvents() {
        val limiter = DiagnosticEventLimiter()
        repeat(3) {
            assertTrue(limiter.shouldAccept("zero", 1_000L, 0L))
            assertTrue(limiter.shouldAccept("negative", 1_000L, -1L))
        }
    }

    @Test
    fun correlationAndCodeLengthLimitsIncludeTheirExactBoundary() {
        val packageAtLimit = "a." + "b".repeat(254)
        assertTrue(DiagnosticTimelinePolicy.validPackage(packageAtLimit))
        assertFalse(DiagnosticTimelinePolicy.validPackage(packageAtLimit + "b"))
        val key = DiagnosticTimelinePolicy.incidentKey(packageAtLimit, "i".repeat(240))
        assertTrue(key != null && Regex("[a-f0-9]{64}").matches(key))
        assertNull(DiagnosticTimelinePolicy.incidentKey(packageAtLimit, "i".repeat(241)))
        assertEquals("R".repeat(96), DiagnosticTimelinePolicy.code("R".repeat(96)))
        assertEquals("UNKNOWN", DiagnosticTimelinePolicy.code("R".repeat(97)))
    }
}
