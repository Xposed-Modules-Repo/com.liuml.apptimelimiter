package com.liuml.apptimelimiter.onboarding

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class OnboardingHomeReadinessTest {
    @Test
    fun onlyAnAffirmativeProtectionCheckCompletesSetup() = runBlocking {
        assertEquals(OnboardingHomeReadiness.READY, checkOnboardingHomeReadiness { true })
        assertEquals(OnboardingHomeReadiness.NOT_READY, checkOnboardingHomeReadiness { false })
    }

    @Test
    fun failedProtectionRefreshRemainsUnverifiedForHomeNavigation() = runBlocking {
        assertEquals(OnboardingHomeReadiness.CHECK_UNAVAILABLE, checkOnboardingHomeReadiness {
            error("protection_read_unavailable")
        })
    }

    @Test
    fun cancelledProtectionRefreshDoesNotBecomeAnExitResult() = runBlocking {
        val cancelled = CancellationException("scope leaving")
        val failure = runCatching { checkOnboardingHomeReadiness { throw cancelled } }.exceptionOrNull()
        assertSame(cancelled, failure)
    }
}
