package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RestrictionUsageDisplayTest {
    private val scope = RestrictionUsageDisplay.Scope("2026-12-04", "app.target", "", 1L, 0L, listOf("round-a"))

    @Test fun alternatingUnavailableSamplesKeepVerifiedValueAndZero() {
        val display = RestrictionUsageDisplay<Long>()
        assertNull(display.resolve(scope, 0, null))
        assertEquals(30L, display.resolve(scope, 1_000, 30L))
        assertEquals(30L, display.resolve(scope, 2_000, null))
        assertEquals(0L, display.resolve(scope, 3_000, 0L))
        assertEquals(0L, display.resolve(scope, 4_000, null))
    }

    @Test fun sustainedGapHidesMetricForTheRestOfThePage() {
        val display = RestrictionUsageDisplay<Long>()
        display.resolve(scope, 0, 30)
        assertEquals(30L, display.resolve(scope, 1_000, null))
        assertNull(display.resolve(scope, 5_000, null))
        assertNull(display.resolve(scope, 6_000, 33))
        assertEquals(33L, display.resolve(scope.copy(allowanceIdentity = listOf("round-b")), 7_000, 33))
    }

    @Test fun dayRulePackageGroupOrRoundChangeClearsPreviousMeasurement() {
        val boundaries = listOf(
            scope.copy(day = "2026-12-05"), scope.copy(ruleVersion = 2),
            scope.copy(packageName = "app.other"), scope.copy(groupId = "g"),
            scope.copy(groupVersion = 1), scope.copy(allowanceIdentity = listOf("round-b")),
        )
        boundaries.forEach { boundary ->
            val display = RestrictionUsageDisplay<Long>()
            display.resolve(scope, 100, 30)
            assertNull(display.resolve(boundary, 200, null))
        }
    }
}
