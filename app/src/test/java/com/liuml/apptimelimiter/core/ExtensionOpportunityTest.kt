package com.liuml.apptimelimiter.core

import org.junit.Assert.*
import org.junit.Test

class ExtensionOpportunityTest {
    @Test fun untimedChoiceHasNoDeadlineButEntryAndSubmissionKeepTheirBoundaries() {
        val entry = ExtensionOpportunity(untimedChoice = true).advance("visible", 100, 6)
        assertEquals(5100L, entry.deadline)
        assertEquals(ExtensionOpportunity.Phase.CLOSED, entry.advance("open", 5100, 6).phase)
        val choice = entry.advance("open", 5099, 6).advance("select", 900_000, 6, 4)
        assertEquals(ExtensionOpportunity.Phase.CHOOSING, choice.phase)
        assertEquals(0L, choice.deadline)
        assertEquals(choice, choice.advance("read", 1_000_000, 6))
        assertTrue(choice.accepts(1_000_000, 1_010_000, 4, 6))
        assertFalse(choice.accepts(1_000_000, 1_015_001, 4, 6))
        assertFalse(choice.accepts(5098, 5099, 4, 6))
    }

    @Test fun untimedChoiceRemainsOpenAfterARejectedOverMaximumSelection() {
        val choice = ExtensionOpportunity(untimedChoice = true).advance("visible", 100, 6)
            .advance("open", 200, 6).advance("select", 500, 6, 5)
        assertFalse(choice.accepts(900_000, 900_000, 5, 3))
        val revised = choice.advance("select", 900_000, 3, 3)
        assertTrue(revised.accepts(900_000, 900_000, 3, 3))
        assertFalse(revised.advance("close", 900_001, 3).accepts(900_000, 900_002, 3, 3))
    }
    @Test fun remountDoesNotRestartEntryAndLastMillisecondCanOpen() {
        val entry = ExtensionOpportunity().advance("visible", 100, 6)
        assertEquals(5100L, entry.deadline)
        assertEquals(entry, entry.advance("visible", 2000, 6))
        assertEquals(ExtensionOpportunity.Phase.CHOOSING_HIDDEN, entry.advance("open", 5099, 6).phase)
        assertEquals(ExtensionOpportunity.Phase.CLOSED, entry.advance("open", 5100, 6).phase)
    }

    @Test fun selectionHasASeparateDeadlineAndLateReplyHonorsTimelyConfirmation() {
        val choice = ExtensionOpportunity().advance("visible", 100, 6)
            .advance("open", 5099, 6).advance("opened_visible", 5200, 6)
            .advance("select", 6000, 6, 4)
        assertEquals(15200L, choice.deadline)
        assertEquals(choice, choice.advance("opened_visible", 8000, 6))
        assertTrue(choice.accepts(15199, 16200, 4, 6))
        assertFalse(choice.accepts(15200, 16200, 4, 6))
        assertFalse(choice.accepts(15199, 16200, 4, 3))
        assertFalse(choice.accepts(15199, 16200, 3, 6))
        assertFalse(choice.accepts(5199, 16200, 4, 6))
        assertFalse(choice.accepts(15199, 30200, 4, 6))
    }

    @Test fun cancellationDoesNotOpenAgainInSameRound() {
        val terminal = ExtensionOpportunity().advance("visible", 100, 6)
            .advance("open", 200, 6).advance("opened_visible", 300, 6)
            .advance("close", 400, 6)
        assertEquals(ExtensionOpportunity.Phase.CLOSED, terminal.phase)
        assertEquals(terminal, terminal.advance("visible", 500, 6))
        assertFalse(terminal.accepts(399, 500, 1, 6))
    }
}
