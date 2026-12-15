package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HookDiagnosticsBufferTest {
    private fun line(event: String, scope: String = "com.example.app", message: String = "m") =
        HookDiagnostic(event = event, level = "WARN", message = message, scope = scope)

    @Test
    fun `same event for the same scope is kept once`() {
        val first = HookDiagnosticsBuffer().offer(line("COOLDOWN_STORE_FAILED"))
        val second = first.buffer.offer(line("COOLDOWN_STORE_FAILED"))

        assertTrue(first.added)
        assertFalse(second.added)
        assertEquals(1, second.pending)
    }

    @Test
    fun `the same event for another target is a separate line`() {
        val buffer = HookDiagnosticsBuffer()
            .offer(line("COOLDOWN_STORE_FAILED"))
            .buffer
            .offer(line("COOLDOWN_STORE_FAILED", scope = "com.other.app"))

        assertEquals(2, buffer.pending)
    }

    @Test
    fun `overflow drops the oldest lines and keeps the newest`() {
        var state = HookDiagnosticsBuffer()
        repeat(HookDiagnosticsBuffer.CAPACITY + 2) { index ->
            state = state.offer(line("EVENT_$index")).buffer
        }

        assertEquals(HookDiagnosticsBuffer.CAPACITY, state.entries.size)
        assertEquals("EVENT_2", state.entries.first().event)
        assertEquals("EVENT_65", state.entries.last().event)
    }

    @Test
    fun `a successful flush clears everything`() {
        val filled = HookDiagnosticsBuffer().offer(line("EVENT_1")).buffer
        assertEquals(0, filled.drained().entries.size)
    }

    @Test
    fun `a failed flush keeps only the undelivered lines`() {
        var state = HookDiagnosticsBuffer()
        repeat(3) { index -> state = state.offer(line("EVENT_$index")).buffer }

        val restored = state.restored(state.entries.drop(1))

        assertEquals(2, restored.entries.size)
        assertEquals("EVENT_1", restored.entries.first().event)
    }

    @Test
    fun `pending is announced on the first line and then once per step`() {
        var state = HookDiagnosticsBuffer()
        val announcements = mutableListOf<Int>()
        repeat(HookDiagnosticsBuffer.ANNOUNCE_STEP * 2) { index ->
            val offered = state.offer(line("EVENT_$index", scope = "pkg$index"))
            state = offered.buffer
            if (offered.announcePending) announcements += offered.pending
        }

        assertEquals(listOf(1, HookDiagnosticsBuffer.ANNOUNCE_STEP, HookDiagnosticsBuffer.ANNOUNCE_STEP * 2), announcements)
    }
}
