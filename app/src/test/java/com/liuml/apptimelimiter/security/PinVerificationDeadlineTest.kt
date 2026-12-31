package com.liuml.apptimelimiter.security

import com.liuml.apptimelimiter.core.PinAttemptClock
import com.liuml.apptimelimiter.core.PinAttemptPolicy
import com.liuml.apptimelimiter.core.PinAttemptState
import org.junit.Assert.assertEquals
import org.junit.Test

class PinVerificationDeadlineTest {
    @Test fun delayedDeliveryDoesNotExtendTheFifthFailureDeadline() {
        val sampled = PinAttemptClock(10_000L, 1_000_000L, 7)
        val attempt = PinAttemptPolicy.evaluate(PinAttemptState(failedAttempts = 4), false, sampled)
        val result = PinVerificationResult.Locked.at(sampled, attempt.remainingMillis)

        // The parent screen used to add this interval to the post-verification IO time;
        // the management dialog used to add it to the later main-thread receipt time.
        val afterVerification = 11_250L
        val afterDispatch = 13_500L
        assertEquals(attempt.state.lockoutUntilElapsedMillis, result.lockoutUntilElapsedMillis)
        assertEquals(28_750L, result.lockoutUntilElapsedMillis - afterVerification)
        assertEquals(26_500L, result.lockoutUntilElapsedMillis - afterDispatch)
        assertEquals(0L, (result.lockoutUntilElapsedMillis - 40_001L).coerceAtLeast(0L))
    }

    @Test fun alreadyLockedResultKeepsTheSameDeadlineAfterASecondSample() {
        val first = PinAttemptClock(10_000L, 1_000_000L, 7)
        val locked = PinAttemptPolicy.evaluate(PinAttemptState(failedAttempts = 4), false, first).state
        val sampled = first.copy(elapsedMillis = 12_000L, wallMillis = 2_000_000L)
        val sampledRemaining = PinAttemptPolicy.remainingMillis(locked, sampled)
        val result = PinVerificationResult.Locked.at(sampled, sampledRemaining)

        assertEquals(28_000L, result.remainingMillis)
        assertEquals(40_000L, result.lockoutUntilElapsedMillis)
        assertEquals(1L, result.lockoutUntilElapsedMillis - 39_999L)
    }
}
