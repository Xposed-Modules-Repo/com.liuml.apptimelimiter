package com.liuml.apptimelimiter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotaIncidentPolicyTest {
    @Test
    fun `group daily incident is shared across members and processes`() {
        val first = incident(
            packageName = "app.a",
            processSession = "process-a",
            kinds = setOf(QuotaKind.GROUP_DAILY),
        )
        val second = incident(
            packageName = "app.b",
            processSession = "process-b",
            kinds = setOf(QuotaKind.GROUP_DAILY),
        )

        assertEquals(first, second)
    }

    @Test
    fun `group daily incident changes after midnight`() {
        val first = incident(day = "2026-07-24", kinds = setOf(QuotaKind.GROUP_DAILY))
        val second = incident(day = "2026-07-25", kinds = setOf(QuotaKind.GROUP_DAILY))

        assertFalse(first == second)
    }

    @Test
    fun `group per launch incident is shared by members in one group session`() {
        val first = incident(
            packageName = "app.a",
            processSession = "session-1",
            kinds = setOf(QuotaKind.GROUP_PER_LAUNCH),
        )
        val sameSession = incident(
            packageName = "app.b",
            processSession = "session-1",
            kinds = setOf(QuotaKind.GROUP_PER_LAUNCH),
        )
        val nextSession = incident(
            packageName = "app.a",
            processSession = "session-2",
            kinds = setOf(QuotaKind.GROUP_PER_LAUNCH),
        )

        assertEquals(first, sameSession)
        assertFalse(first == nextSession)
    }

    @Test
    fun `same incident never restarts expired cooldown`() {
        val first = SharedCooldownPolicy.claim(
            existingRecord = SharedCooldownRecord(),
            handledIncidentIds = emptyList(),
            incidentId = "daily",
            sourcePackage = "app.a",
            occurredAtMillis = 1_000L,
            durationMillis = 60_000L,
            nowMillis = 1_000L,
        )
        val duplicate = SharedCooldownPolicy.claim(
            existingRecord = first.record,
            handledIncidentIds = first.handledIncidentIds,
            incidentId = "daily",
            sourcePackage = "app.a",
            occurredAtMillis = 1_000L,
            durationMillis = 60_000L,
            nowMillis = 70_000L,
        )

        assertTrue(first.cooldownStarted)
        assertEquals(61_000L, first.record.endsAtMillis)
        assertFalse(duplicate.isNewIncident)
        assertFalse(duplicate.cooldownStarted)
        assertEquals(61_000L, duplicate.record.endsAtMillis)
    }

    @Test
    fun `simultaneous second incident is absorbed without refreshing end`() {
        val first = SharedCooldownPolicy.claim(
            existingRecord = SharedCooldownRecord(),
            handledIncidentIds = emptyList(),
            incidentId = "member-a",
            sourcePackage = "app.a",
            occurredAtMillis = 10_000L,
            durationMillis = 60_000L,
            nowMillis = 10_000L,
        )
        val second = SharedCooldownPolicy.claim(
            existingRecord = first.record,
            handledIncidentIds = first.handledIncidentIds,
            incidentId = "member-b",
            sourcePackage = "app.b",
            occurredAtMillis = 12_000L,
            durationMillis = 60_000L,
            nowMillis = 12_000L,
        )

        assertEquals(SharedCooldownClaimStatus.ABSORBED_BY_ACTIVE, second.status)
        assertEquals(first.record.endsAtMillis, second.record.endsAtMillis)
        assertTrue(second.isNewIncident)
        assertFalse(second.cooldownStarted)
        assertTrue("member-b" in second.handledIncidentIds)
    }

    @Test
    fun `new incident after expiry starts from occurrence without resetting on retry`() {
        val claim = SharedCooldownPolicy.claim(
            existingRecord = SharedCooldownRecord(),
            handledIncidentIds = listOf("old"),
            incidentId = "new",
            sourcePackage = "app.a",
            occurredAtMillis = 100_000L,
            durationMillis = 60_000L,
            nowMillis = 110_000L,
        )

        assertTrue(claim.cooldownStarted)
        assertEquals(160_000L, claim.record.endsAtMillis)
    }

    @Test
    fun `legacy versioned daily incident does not start a second cooldown`() {
        val handled = listOf("app-daily|app.a|1794984562805|2026-11-18")

        val duplicate = SharedCooldownPolicy.claim(
            existingRecord = SharedCooldownRecord(),
            handledIncidentIds = handled,
            incidentId = "app-daily|app.a|2026-11-18",
            sourcePackage = "app.a",
            occurredAtMillis = 100_000L,
            durationMillis = 60_000L,
            nowMillis = 100_000L,
        )

        assertEquals(SharedCooldownClaimStatus.ALREADY_HANDLED, duplicate.status)
        assertFalse(duplicate.cooldownStarted)
        assertEquals(0L, duplicate.record.endsAtMillis)
    }

    @Test
    fun `daily incident does not change with rule or group edits`() {
        val personal = incident(kinds = setOf(QuotaKind.APP_DAILY))
        val group = incident(kinds = setOf(QuotaKind.GROUP_DAILY))

        assertEquals("app-daily|app.a|2026-07-24", personal)
        assertEquals("group-daily|group|2026-07-24", group)
    }

    @Test
    fun `unknown boot identity decays the wall deadline instead of restarting it`() {
        val end = 1_000_000L
        val record = SharedCooldownRecord(
            startedAtMillis = end - 300_000L,
            endsAtMillis = end,
            incidentId = "incident",
            sourcePackage = "app.a",
        )

        assertEquals(100_000L, SharedCooldownPolicy.remainingMillisDual(record, end - 100_000L, 5L, -1))
        assertEquals(200_000L, SharedCooldownPolicy.remainingMillisDual(record, end - 200_000L, 5L, -1))
        assertEquals(0L, SharedCooldownPolicy.remainingMillisDual(record, end + 1L, 5L, -1))
    }

    @Test
    fun `unknown boot identity keeps the deadline and never re-anchors a fresh window`() {
        val end = 1_000_000L
        val record = SharedCooldownRecord(
            startedAtMillis = end - 300_000L,
            endsAtMillis = end,
            incidentId = "incident",
            sourcePackage = "app.a",
        )

        val rebased = SharedCooldownPolicy.rebase(record, end - 100_000L, 7L, -1)

        assertEquals(end, rebased.endsAtMillis)
        assertEquals(record.startedAtMillis, rebased.startedAtMillis)
        assertEquals(0L, rebased.startedAtElapsedMillis)
        assertEquals(-1, rebased.validatedBootCount)
    }

    private fun incident(
        packageName: String = "app.a",
        processSession: String = "session",
        day: String = "2026-07-24",
        kinds: Set<QuotaKind>,
    ): String? = QuotaIncidentPolicy.incidentId(
        packageName = packageName,
        groupId = "group",
        dayToken = day,
        processSessionId = processSession,
        reachedKinds = kinds,
    )
}
