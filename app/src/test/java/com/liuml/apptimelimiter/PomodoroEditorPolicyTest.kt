package com.liuml.apptimelimiter

import com.liuml.apptimelimiter.core.PomodoroConfig
import org.junit.Assert.*
import org.junit.Test

class PomodoroEditorPolicyTest {
    @Test fun reminderSettingsNeverOfferStartEvenAfterTheRunStops() {
        assertFalse(PomodoroReminderPrompt.SETTINGS.offersStart(active = true))
        assertFalse(PomodoroReminderPrompt.SETTINGS.offersStart(active = false))
        assertFalse(PomodoroReminderPrompt.BEFORE_START.offersStart(active = true))
        assertTrue(PomodoroReminderPrompt.BEFORE_START.offersStart(active = false))
    }

    @Test fun presetsChangeOnlyFocusAndShortBreakIncludingAnInvalidDraft() {
        val original = PomodoroDraft(
            focus = "", shortBreak = "999", longBreak = "37", interval = "7",
            excludedPackages = setOf("test.excluded"),
        )
        for ((focus, rest) in listOf(25 to 5, 50 to 10)) {
            val preset = original.withPreset(focus, rest)
            assertEquals(focus, preset.toConfigOrNull()!!.focusMinutes)
            assertEquals(rest, preset.toConfigOrNull()!!.shortBreakMinutes)
            assertEquals(original.longBreak, preset.longBreak)
            assertEquals(original.interval, preset.interval)
            assertEquals(original.excludedPackages, preset.excludedPackages)
        }
        assertEquals("", original.focus)
        assertEquals("999", original.shortBreak)
    }

    @Test fun presetsDoNotSilentlyRepairAnInvalidLongBreak() {
        val invalid = PomodoroDraft(longBreak = "121")
        assertEquals("121", invalid.withPreset(25, 5).longBreak)
        assertNull(invalid.withPreset(50, 10).toConfigOrNull())
    }

    @Test fun everyNumericRangeAcceptsItsBoundariesAndRejectsAdjacentValues() {
        for (value in listOf("1", "180")) assertNotNull(PomodoroDraft(focus = value).toConfigOrNull())
        for (value in listOf("0", "181")) assertNull(PomodoroDraft(focus = value).toConfigOrNull())
        for (value in listOf("1", "60")) assertNotNull(PomodoroDraft(shortBreak = value).toConfigOrNull())
        for (value in listOf("0", "61")) assertNull(PomodoroDraft(shortBreak = value).toConfigOrNull())
        for (value in listOf("1", "120")) assertNotNull(PomodoroDraft(longBreak = value).toConfigOrNull())
        for (value in listOf("0", "121")) assertNull(PomodoroDraft(longBreak = value).toConfigOrNull())
        for (value in listOf("2", "12")) assertNotNull(PomodoroDraft(interval = value).toConfigOrNull())
        for (value in listOf("1", "13")) assertNull(PomodoroDraft(interval = value).toConfigOrNull())
    }

    @Test fun invalidPastesCannotBeFilteredOrTruncatedIntoValidDurations() {
        for (raw in listOf("", "-5", "+5", "1.5", "5x", " 5", "5 ", "1800", "99999999999999999999", "２５")) {
            assertNull(raw, pomodoroNumber(raw, 1..180))
            val draft = PomodoroDraft(focus = raw)
            assertNull(raw, draft.toConfigOrNull())
            assertEquals(raw, draft.focus)
        }
    }

    @Test fun invalidFieldDoesNotFallBackToTheLastSavedNumber() {
        val saved = PomodoroConfig(focusMinutes = 50, shortBreakMinutes = 10, longBreakMinutes = 37)
        val draft = PomodoroDraft.from(saved).copy(focus = "")
        assertNotEquals(PomodoroDraft.from(saved), draft)
        assertNull(draft.toConfigOrNull())
        assertEquals(saved, draft.copy(focus = "50").toConfigOrNull())
    }

    @Test fun validDraftPreservesCustomSettingsAndExclusions() {
        val saved = PomodoroConfig(180, 60, 120, 12, setOf("test.one", "test.two"))
        assertEquals(saved, PomodoroDraft.from(saved).toConfigOrNull())
        assertEquals(saved, PomodoroDraft.from(saved).copy(focus = "0180").toConfigOrNull())
        assertNull(PomodoroDraft(excludedPackages = setOf("invalid package")).toConfigOrNull())
        assertNull(PomodoroDraft(excludedPackages = (0..PomodoroConfig.MAX_EXCLUSIONS).map { "test.app$it" }.toSet()).toConfigOrNull())
    }
}
