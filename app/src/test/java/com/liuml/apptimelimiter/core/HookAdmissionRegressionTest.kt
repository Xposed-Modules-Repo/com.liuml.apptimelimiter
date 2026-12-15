package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HookAdmissionRegressionTest {
    @Test
    fun admittedTargetDoesNotShowAnInitialPrompt() {
        assertTrue(SessionPlanPromptPolicy.shouldShowInitialPrompt(false, foregroundTimingStarted = false))
        assertFalse(SessionPlanPromptPolicy.shouldShowInitialPrompt(false, foregroundTimingStarted = true))
    }

    @Test
    fun coldRecoveryUsesLastActivityWhenNoBackgroundCallbackWasSaved() {
        assertEquals(40_000L, PerLaunchRestPolicy.persistedGapMillis(7, 7, -1L, 20_000L, 60_000L, 1L, 2L))
    }

    @Test
    fun elapsedClockWinsDuringSameBootButCrossBootUsesWallClock() {
        assertEquals(4_000L, PerLaunchRestPolicy.persistedGapMillis(7, 7, 16_000L, 12_000L, 20_000L, 1L, 90_001L))
        assertEquals(90_000L, PerLaunchRestPolicy.persistedGapMillis(7, 8, 16_000L, 12_000L, 20_000L, 1L, 90_001L))
        assertEquals(0L, PerLaunchRestPolicy.persistedGapMillis(7, 8, 16_000L, 12_000L, 20_000L, 90_001L, 1L))
    }
}
