package com.liuml.apptimelimiter.core

import org.junit.Assert.*
import org.junit.Test

class ExtensionOpportunityTest {
    @Test fun reservedEntryDoesNotAgeBeforeTheButtonIsActionable() {
        val reserved = ExtensionOpportunity(untimedChoice = true).advance("reserve", 100, 5)
        assertEquals(ExtensionOpportunity.Phase.RESERVED, reserved.phase)
        assertEquals(0L, reserved.deadline)
        assertEquals(reserved, reserved.advance("read", 20_000, 5))
        assertEquals(reserved, reserved.advance("start_entry", 20_000, 5, presentedAt = 20_001))
        val entry = reserved.advance("start_entry", 21_000, 5, presentedAt = 20_000)
        assertEquals(25_000L, entry.deadline)
        assertEquals(entry, entry.advance("start_entry", 23_000, 5, presentedAt = 23_000))
        assertEquals(ExtensionOpportunity.Phase.CLOSED, entry.advance("open", 25_000, 5).phase)
    }

    @Test fun anActionableTapIsKeptWhenActivationReplyArrivesAfterDeadline() {
        val entry = ExtensionOpportunity(untimedChoice = true).advance("reserve", 100, 5)
            .advance("start_entry", 200, 5, presentedAt = 100)
        val choice = entry.advance("open", 5_500, 5, presentedAt = 5_099)
        assertEquals(ExtensionOpportunity.Phase.CHOOSING, choice.phase)
        assertTrue(choice.accepts(60_000, 60_100, 1, 5))
        assertEquals(ExtensionOpportunity.Phase.CLOSED,
            entry.advance("open", 5_500, 5, presentedAt = 5_100).phase)
    }

    @Test fun departureAndAuthorityDenialCloseAReservationWithoutStartingIt() {
        val reserved = ExtensionOpportunity().advance("prepare_local", 100, 5)
        for (closed in listOf(
            reserved.advance("forfeit", 20_000, 5),
            reserved.advance("start_local", 20_000, 0, presentedAt = 19_000),
        )) {
            assertEquals(ExtensionOpportunity.Phase.CLOSED, closed.phase)
            assertEquals(closed, closed.advance("prepare_local", 25_000, 5))
            assertEquals(closed, closed.advance("start_local", 25_000, 5, presentedAt = 25_000))
        }
    }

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
