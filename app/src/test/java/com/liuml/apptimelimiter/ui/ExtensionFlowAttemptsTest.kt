package com.liuml.apptimelimiter.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExtensionFlowAttemptsTest {
    @Test fun hungQueryLeavesTimeForOneRetryWithinThreeSecondsTotal() {
        assertEquals(1_500L, ExtensionFlowAttempts.attemptMillis(20_000L, 23_000L, allowRetry = true))
        assertEquals(1_500L, ExtensionFlowAttempts.attemptMillis(21_500L, 23_000L, allowRetry = false))
        assertEquals(2_800L, ExtensionFlowAttempts.attemptMillis(20_200L, 23_000L, allowRetry = false))
        assertEquals(0L, ExtensionFlowAttempts.attemptMillis(23_100L, 23_000L, allowRetry = false))
    }

    @Test fun lateFirstReplyCannotReplaceTheActiveRetry() {
        val attempts = ExtensionFlowAttempts()
        val first = requireNotNull(attempts.begin(allowRetry = true))
        assertEquals(ExtensionFlowAttempts.Completion.Retry, attempts.complete(first, failed = true))
        val retry = requireNotNull(attempts.begin(allowRetry = false))
        assertEquals(ExtensionFlowAttempts.Completion.Ignore, attempts.complete(first, failed = false))
        assertEquals(ExtensionFlowAttempts.Completion.Apply, attempts.complete(retry, failed = false))
    }

    @Test fun secondTransportFailureCompletesWithoutAnotherRetry() {
        val attempts = ExtensionFlowAttempts()
        val first = requireNotNull(attempts.begin(allowRetry = true))
        assertNull(attempts.begin(allowRetry = true))
        assertEquals(ExtensionFlowAttempts.Completion.Retry, attempts.complete(first, failed = true))
        val retry = requireNotNull(attempts.begin(allowRetry = false))
        assertEquals(ExtensionFlowAttempts.Completion.Apply, attempts.complete(retry, failed = true))
    }

    @Test fun departureInvalidatesThePendingReply() {
        val attempts = ExtensionFlowAttempts()
        val first = requireNotNull(attempts.begin(allowRetry = true))
        attempts.invalidate()
        assertEquals(ExtensionFlowAttempts.Completion.Ignore, attempts.complete(first, failed = false))
    }
}
