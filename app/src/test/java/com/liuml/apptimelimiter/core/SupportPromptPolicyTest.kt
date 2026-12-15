package com.liuml.apptimelimiter.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportPromptPolicyTest {
    private val day = 86_400_000L

    @Test
    fun ordinaryDrawWaitsFourteenDaysAfterTheLastPrompt() {
        assertFalse(SupportPromptPolicy.canDraw(14 * day, day, 0))
        assertTrue(SupportPromptPolicy.canDraw(15 * day, day, 0))
    }

    @Test
    fun drawingAgainRequiresAnotherTwentyFourHours() {
        assertFalse(SupportPromptPolicy.canDraw(16 * day - 1, day, 15 * day))
        assertTrue(SupportPromptPolicy.canDraw(16 * day, day, 15 * day))
    }

    @Test
    fun ordinaryDrawRequiresAnEstablishedBaseline() {
        assertFalse(SupportPromptPolicy.canDraw(30 * day, 0, 0))
    }
}
