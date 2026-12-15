package com.liuml.apptimelimiter.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionPlanPromptPolicyTest {
    @Test
    fun `initial prompt is not shown again within the same entry`() {
        assertTrue(SessionPlanPromptPolicy.shouldShowInitialPrompt(promptHandled = false))
        assertFalse(SessionPlanPromptPolicy.shouldShowInitialPrompt(promptHandled = true))
    }

    @Test
    fun `a skipped decision does not carry to a new entry`() {
        assertFalse(SessionPlanPromptPolicy.canResumeExistingDecision(false, false, false, false))
    }

    @Test
    fun `a paused plan and a live extension each resume without another plan prompt`() {
        assertTrue(SessionPlanPromptPolicy.canResumeExistingDecision(true, false, false, false))
        assertTrue(SessionPlanPromptPolicy.canResumeExistingDecision(false, true, false, false))
    }

    @Test
    fun `prior decisions do not satisfy a new wait or launch quota`() {
        assertFalse(SessionPlanPromptPolicy.canResumeExistingDecision(true, false, true, false))
        assertFalse(SessionPlanPromptPolicy.canResumeExistingDecision(false, true, false, true))
    }
}
