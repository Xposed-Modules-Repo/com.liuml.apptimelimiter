package com.liuml.apptimelimiter.core

import org.junit.Assert.*
import org.junit.Test

class ExtensionPreviewTest {
    @Test fun previewShowsAvailableCountWithoutConsumingIt() {
        val state = ExtensionQuotaState("2026-11-17", 4, 4, "session", 0)
        val preview = ExtensionQuotaPolicy.preview(state, "2026-11-17", "session", 10, 3)
        val claim = ExtensionQuotaPolicy.claimFree(state, "2026-11-17", "session", 10, 3, 10)
        assertEquals(6, preview.remainingCount)
        assertEquals(1, preview.remainingSessionCount)
        assertEquals(preview.remainingCount - 1, claim.remainingCount)
        assertEquals(4, state.dailyUsedCount)
    }
    @Test fun dayAndSessionResetFollowConsumptionPolicy() {
        val state = ExtensionQuotaState("2026-11-16", 10, 10, "old", 3)
        assertEquals(10, ExtensionQuotaPolicy.preview(state, "2026-11-17", "new", 10, 3).remainingCount)
        assertEquals(1, ExtensionQuotaPolicy.preview(state, "2026-11-17", "new", 10, 3).remainingSessionCount)
        assertFalse(ExtensionQuotaPolicy.preview(state, "2026-11-16", "old", 10, 3).allowed)
    }
    @Test fun previewDoesNotPromiseFreshQuotaOnRollback() {
        val state = ExtensionQuotaState("2026-11-17", 10, 10, "same", 3)
        val preview = ExtensionQuotaPolicy.preview(state, "2026-11-16", "same", 10, 3)
        assertFalse(preview.allowed)
        assertEquals(0, preview.remainingCount)
        assertEquals(0, preview.remainingSessionCount)
    }
}
