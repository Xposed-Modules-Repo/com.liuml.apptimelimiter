package com.liuml.apptimelimiter.core

import org.junit.Assert.*
import org.junit.Test

class ControlGateResultPolicyTest {
    private val current = ControlSessionIdentity("com.example.app", "session", 7L, "group", 8L, 9L)
    @Test fun changedIdentityCannotApplyCompletedAdmission() {
        listOf(current.copy(packageName = "com.example.other"), current.copy(sessionId = "old"),
            current.copy(ruleVersion = 6L), current.copy(groupId = "old"),
            current.copy(groupVersion = 7L), current.copy(modeGeneration = 8L)).forEach {
            assertFalse(ControlGateResultPolicy.accepts(current, it, "SKIP", 0L))
            assertFalse(ControlGateResultPolicy.accepts(current, it, "CANCEL", 0L))
        }
    }
    @Test fun preciseRemainderSurvivesWithoutMinuteRounding() {
        listOf(1L, 1_000L, 59_000L, 60_000L).forEach {
            assertTrue(ControlGateResultPolicy.accepts(current, current, "CONFIRM", it))
        }
    }
    @Test fun invalidCompletedPayloadCannotMarkPromptHandled() {
        assertFalse(ControlGateResultPolicy.accepts(current, current, "CONFIRM", 0L))
        assertFalse(ControlGateResultPolicy.accepts(current, current, "CONFIRM", Long.MAX_VALUE))
        assertFalse(ControlGateResultPolicy.accepts(current, current, "UNKNOWN", 0L))
        assertFalse(ControlGateResultPolicy.accepts(current, current, null, 0L))
        assertFalse(ControlGateResultPolicy.accepts(current, current, "SKIP", 1L))
        assertTrue(ControlGateResultPolicy.accepts(current, current, "CANCEL", 0L))
    }
}
