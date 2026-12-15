package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Test

class BreakPageSnapshotPolicyTest {
    @Test
    fun `snapshot keeps the longest cooldown after an edit`() {
        val end = BreakPageSnapshotPolicy.effectiveCooldownEndMillis(
            configuredCooldown = true,
            incomingEndMillis = 1_000L,
            sharedEndMillis = 2_000L,
            snapshotEndMillis = 9_000L,
        )

        assertEquals(9_000L, end)
    }

    @Test
    fun `incoming deadline is not used when the rule no longer configures a cooldown`() {
        val end = BreakPageSnapshotPolicy.effectiveCooldownEndMillis(
            configuredCooldown = false,
            incomingEndMillis = 9_000L,
            sharedEndMillis = 2_000L,
            snapshotEndMillis = 0L,
        )

        assertEquals(2_000L, end)
    }

    @Test
    fun `negative deadlines never become a closed cooldown`() {
        val end = BreakPageSnapshotPolicy.effectiveCooldownEndMillis(
            configuredCooldown = true,
            incomingEndMillis = -5L,
            sharedEndMillis = -1L,
            snapshotEndMillis = 0L,
        )

        assertEquals(0L, end)
    }

    @Test
    fun `persisted incident keeps the reached quota visible to the page`() {
        val merged = BreakPageSnapshotPolicy.mergeReachedKinds(
            incoming = setOf(QuotaKind.APP_PER_LAUNCH),
            snapshot = setOf(QuotaKind.APP_DAILY),
        )

        assertEquals(setOf(QuotaKind.APP_PER_LAUNCH, QuotaKind.APP_DAILY), merged)
    }

    @Test
    fun `launch facts survive when the snapshot cannot be read`() {
        val incoming = setOf(QuotaKind.GROUP_DAILY)
        assertEquals(incoming, BreakPageSnapshotPolicy.mergeReachedKinds(incoming, emptySet()))
    }

    @Test
    fun `runtime revision falls back to the edit counter for old bundles`() {
        assertEquals(
            42L,
            BreakPageSnapshotPolicy.runtimeRevisionOrVersion(
                runtimeRevision = RuntimeChangePolicy.UNKNOWN_REVISION,
                version = 42L,
            ),
        )
        assertEquals(
            -7L,
            BreakPageSnapshotPolicy.runtimeRevisionOrVersion(runtimeRevision = -7L, version = 42L),
        )
    }

    @Test
    fun `a zero revision is a real revision and does not fall back`() {
        assertEquals(
            0L,
            BreakPageSnapshotPolicy.runtimeRevisionOrVersion(runtimeRevision = 0L, version = 42L),
        )
    }
}
