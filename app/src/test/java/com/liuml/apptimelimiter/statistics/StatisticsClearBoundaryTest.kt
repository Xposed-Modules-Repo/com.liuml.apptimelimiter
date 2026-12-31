package com.liuml.apptimelimiter.statistics

import android.content.SharedPreferences
import com.liuml.apptimelimiter.core.GroupUsagePolicy
import com.liuml.apptimelimiter.core.MirrorUsagePolicy
import com.liuml.apptimelimiter.core.UsageReportingPolicy
import com.liuml.apptimelimiter.data.ProtectionMode
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class StatisticsClearBoundaryTest {
    private val day = LocalDate.of(2026, 12, 15)
    private val app = "dev.timestop.scheduleqa"
    private val other = "dev.timestop.groupqa"
    private val originalTime = 1_800_000_000_000L
    private val usageStream = "c001d00d-abcd-abcd-abcd-112233445566"

    private fun UsageStatsRepository.batch(
        sequence: Long, at: LocalDate = day, stream: String = usageStream, pkg: String = app,
    ) = recordUsageBatch(pkg, at.toString(), stream, sequence, 17_500L, 1, 0, 0)

    @Test fun committedBatchIsCountedOnlyOnceAfterLostReplyAndRepositoryReopen() {
        val store = Store()
        val first = store.repository()
        assertEquals(UsageReportStreamPolicy.Status.APPLIED, first.batch(1).status)
        val cold = store.coldRepository()
        assertEquals(UsageReportStreamPolicy.Status.DUPLICATE, cold.batch(1).status)
        assertEquals(17_500L, cold.summaryToday(app).durationMillis)
        assertEquals(1, cold.summaryToday(app).launchCount)
        assertEquals(UsageReportStreamPolicy.Status.OUT_OF_ORDER, cold.batch(3).status)
        assertEquals(UsageReportStreamPolicy.Status.APPLIED, cold.batch(2).status)
        assertEquals(35_000L, cold.summaryToday(app).durationMillis)
        assertEquals(2, cold.summaryToday(app).launchCount)
    }

    @Test fun ordinaryBatchProgressNeitherUsesNorDependsOnSparseEventCapacity() {
        val store = Store()
        val repo = store.repository()
        val eventsKey = "event_ledger.${day.toEpochDay()}"
        val capacity = StatisticsLedgerPolicy.MAX_EVENTS_PER_DAY
        val almostFull = (1 until capacity).map { "seed-$it" }.toSet()
        assertTrue(store.edit().putStringSet(eventsKey, almostFull).commit())
        repeat(capacity + 1) { i ->
            assertEquals(UsageReportStreamPolicy.Status.APPLIED, repo.batch(i.toLong() + 1L).status)
        }
        assertEquals(almostFull, store.disk[eventsKey])
        assertTrue(repo.recordExtensionEvent(app, day, "occupies-last-available-sparse-entry"))
        assertEquals(capacity, (store.disk[eventsKey] as Set<*>).size)
        assertFalse(repo.recordParentUnlockEvent(app, day, "new-sparse-entry-at-capacity"))
        assertEquals(UsageReportStreamPolicy.Status.APPLIED, repo.batch(capacity.toLong() + 2L).status)
        assertEquals(UsageReportStreamPolicy.Status.DUPLICATE, repo.batch(1).status)
        assertEquals(17_500L * (capacity + 2), repo.summaryToday(app).durationMillis)
    }

    @Test fun senderDrainsIndependentRoutesAndDatesWhenSparseAndOldStreamCapacityAreFull() {
        val store = Store()
        val repo = store.repository()
        val before = day.minusDays(1)
        val eventsKey = "event_ledger.${before.toEpochDay()}"
        val full = (1..StatisticsLedgerPolicy.MAX_EVENTS_PER_DAY).map { "seed-$it" }.toSet()
        assertTrue(store.edit().putStringSet(eventsKey, full).commit())
        repeat(UsageReportStreamPolicy.MAX_STREAMS_PER_PACKAGE_DAY) {
            val stream = "aabbccdd-e031-41ce-8def-${it.toString().padStart(12, '0')}"
            assertEquals(UsageReportStreamPolicy.Status.APPLIED, repo.batch(1, before, stream).status)
        }
        val outbox = UsageReportOutbox()
        val pump = UsageDeliveryPump()
        val incidents = linkedSetOf("old_limit", "today_limit")
        val duration = 17_500L
        outbox.queued[before.toString()] = UsageReportOutbox.Batch(duration)
        for (i in 0..1) {
            if (i == 1) outbox.queued[day.toString()] = UsageReportOutbox.Batch(duration)
            val now = 200L * i
            pump.drain(now, incidents.toList(), outbox, day.toString(), { incident ->
                val eventDay = if (incident == "old_limit") before else day
                repo.record(app, 0L, 0, 1, 0, dayToken = eventDay.toString(), eventId = incident)
                    .also { if (it) incidents.remove(incident) }
            }, { selected ->
                val batch = checkNotNull(outbox.prepare(selected) { true })
                repo.recordUsageBatch(app, batch.day, outbox.stream, batch.sequence, batch.durationMillis,
                    batch.launches, batch.limitHits, batch.reminders).settlesDelivery.also {
                    if (it) assertTrue(outbox.acknowledge(batch))
                }
            })
            assertTrue(outbox.savedDeliveries.containsKey(before.toString()))
            assertEquals(setOf("old_limit"), incidents)
            assertEquals(full, store.disk[eventsKey])
            assertEquals(if (i == 0) 0L else duration, repo.summaryToday(app).durationMillis)
            assertEquals(1, repo.summaryToday(app).limitHitCount)
        }
        assertEquals(800L, pump.nextDelay(200L, incidents, outbox.pendingDays()))
    }

    @Test fun firstMirrorOnlyConnectionReportsLiveHeartbeatWithTheSameThrottleAndProviderChecks() {
        val store = Store()
        val repo = store.repository()
        val sender = HookHeartbeatDelivery(500L)
        var currentGeneration = 32L
        var statsTransport: Any? = null
        val attempts = mutableListOf<Long>()
        fun report(now: Long, generation: Long): Boolean? = sender.sendIfDue(now, generation, statsTransport) {
            attempts.add(generation)
            val accepted = UsageReportStreamPolicy.acceptsLiveHeartbeat(ProtectionMode.XPOSED, currentGeneration, generation) &&
                repo.recordHookHeartbeat(app, 71, generation, preserveNewerGeneration = true)
            HookHeartbeatDelivery.receipt(accepted, 1, generation, generation)
        }

        assertNull(report(100L, 32L))
        assertTrue(attempts.isEmpty())
        assertEquals(0L, repo.summaryToday(app).lastHookEventAtMillis)
        statsTransport = Any()
        assertEquals(true, report(110L, 32L))
        assertEquals(listOf(32L), attempts)
        assertEquals(32L, repo.summaryToday(app).hookModeGeneration)

        store.now += 100L
        assertNull(report(120L, 32L))
        assertEquals(1, attempts.size)
        currentGeneration = 33L
        assertNull(report(130L, 31L))
        repeat(10) { assertNull(report(131L + it, 31L)) }
        assertEquals(32L, repo.summaryToday(app).hookModeGeneration)
        assertEquals(true, report(140L, 33L))
        assertEquals(listOf(32L, 31L, 33L), attempts)
        assertEquals(33L, repo.summaryToday(app).hookModeGeneration)
        assertEquals(71, repo.summaryToday(app).hookVersionCode)
        assertEquals(store.now, repo.summaryToday(app).lastHookEventAtMillis)
    }

    @Test fun connectionCompletionCanCatchUpOnGeneralTransportButIsSilentAfterInactiveOrDegraded() {
        val delivery = HookHeartbeatDelivery(500L)
        var statsClient: Any? = null
        var generalClient: Any? = null
        val calls = mutableListOf<Any>()
        fun report(now: Long, live: Boolean = true, exiting: Boolean = false,
                   degraded: Boolean = false, xposed: Boolean = true): Boolean? {
            if (!HookHeartbeatDelivery.canReportLive(live, exiting, degraded, xposed)) return null
            val connection = statsClient ?: generalClient
            return delivery.sendIfDue(now, 1L, connection) {
                calls.add(checkNotNull(connection))
                HookHeartbeatDelivery.receipt(true, 1, 1L, 1L)
            }
        }

        // A first foreground check found no transport, then the general client won the connection race.
        assertNull(report(100L))
        val general = Any()
        generalClient = general
        assertEquals(true, report(110L))
        assertNull(report(120L))
        assertEquals(listOf(general), calls)

        val stats = Any()
        statsClient = stats
        assertNull(report(620L, live = false)) // task backgrounded before completion
        assertNull(report(630L, exiting = true)) // activity still resumed while closing
        assertNull(report(640L, degraded = true)) // placeholder has the same default generation
        assertNull(report(650L, xposed = false))
        assertEquals(listOf(general), calls)
        assertEquals(false, report(660L))
        assertEquals(listOf(general, stats), calls)
    }

    @Test fun rejectedOrLegacyHeartbeatBacksOffAndCannotAcknowledgeGeneration() {
        val delivery = HookHeartbeatDelivery(500L)
        val first = Any()
        val replacement = Any()
        var calls = 0
        fun submit(now: Long, generation: Long, connection: Any?, receipt: HookHeartbeatDelivery.Receipt): Boolean? =
            delivery.sendIfDue(now, generation, connection) { calls++; receipt }

        val legacy = HookHeartbeatDelivery.receipt(true, null, null, 30L)
        val wrongGeneration = HookHeartbeatDelivery.receipt(true, 1, 29L, 30L)
        assertEquals(HookHeartbeatDelivery.Receipt.UNVERIFIED, legacy)
        assertEquals(HookHeartbeatDelivery.Receipt.UNVERIFIED, wrongGeneration)
        val rejected = HookHeartbeatDelivery.receipt(false, 1, 30L, 30L)
        val verified = HookHeartbeatDelivery.receipt(true, 1, 30L, 30L)
        assertEquals(HookHeartbeatDelivery.Receipt.REJECTED, rejected)
        assertEquals(HookHeartbeatDelivery.Receipt.VERIFIED, verified)
        assertNull(submit(10L, 30L, null, verified))
        assertNull(submit(11L, 30L, first, legacy))
        assertNull(submit(200L, 30L, first, wrongGeneration))
        assertEquals(1, calls)
        assertNull(submit(511L, 30L, first, rejected))
        assertNull(submit(1_510L, 30L, first, rejected))
        assertEquals(2, calls)
        assertEquals(true, submit(1_510L, 30L, replacement, verified))
        assertEquals(3, calls)

        // Another old mirror observation cannot erase the backoff for its original connection.
        assertNull(submit(1_510L, 30L, first, wrongGeneration))
        val freshGeneration = HookHeartbeatDelivery.receipt(true, 1, 31L, 31L)
        assertEquals(true, submit(1_510L, 31L, first, freshGeneration))
        assertEquals(4, calls)
        assertNull(submit(1_511L, 30L, first, rejected))
        assertNull(submit(3_511L, 30L, first, rejected))
        assertNull(submit(7_511L, 30L, first, rejected))
        assertNull(submit(12_510L, 30L, first, rejected))
        assertEquals(7, calls)
        assertNull(submit(12_511L, 30L, first, rejected))
        assertEquals(8, calls)
    }

    @Test fun persistedOrReplayedOldBatchDoesNotChangeHealthAndStaleGenerationCannotReplaceNewer() {
        val store = Store()
        val repo = store.repository()
        assertTrue(UsageReportStreamPolicy.acceptsLiveHeartbeat(ProtectionMode.XPOSED, 33L, 33L))
        assertFalse(UsageReportStreamPolicy.acceptsLiveHeartbeat(ProtectionMode.XPOSED, 33L, 32L))
        val nonHook = ProtectionMode.values().first { it != ProtectionMode.XPOSED }
        assertFalse(UsageReportStreamPolicy.acceptsLiveHeartbeat(nonHook, 33L, 33L))
        assertTrue(repo.recordHookHeartbeat(app, 71, 33L, preserveNewerGeneration = true))
        val initialBeat = repo.summaryToday(app).lastHookEventAtMillis
        store.now += 25_000L
        assertEquals(UsageReportStreamPolicy.Status.APPLIED, repo.batch(1, day.minusDays(1)).status)
        val cold = store.coldRepository()
        assertEquals(UsageReportStreamPolicy.Status.DUPLICATE, cold.batch(1, day.minusDays(1)).status)
        assertFalse(cold.recordHookHeartbeat(app, 70, 32L, preserveNewerGeneration = true))
        val current = cold.summaryToday(app)
        assertEquals(initialBeat, current.lastHookEventAtMillis)
        assertEquals(71, current.hookVersionCode)
        assertEquals(33L, current.hookModeGeneration)
        assertEquals(17_500L, cold.summaryForDay(app, day.minusDays(1)).durationMillis)
    }

    @Test fun watermarkAndUsageCommitTogetherAndTheRetrySurvivesDiskFailure() {
        for (appliedOnDisk in listOf(false, true)) {
            val store = Store()
            val repo = store.repository()
            store.ordinaryApplyFailure = appliedOnDisk
            assertEquals(UsageReportStreamPolicy.Status.RETRY, repo.batch(1).status)
            assertEquals(UsageReportStreamPolicy.Status.RETRY, repo.batch(1).status)
            store.ordinaryApplyFailure = null
            val cold = store.coldRepository()
            assertEquals(if (appliedOnDisk) UsageReportStreamPolicy.Status.DUPLICATE
                else UsageReportStreamPolicy.Status.APPLIED, cold.batch(1).status)
            assertEquals(17_500L, cold.summaryToday(app).durationMillis)
        }
    }

    @Test fun streamsAreIndependentAndResourceBoundsDoNotEvictActiveWatermarks() {
        val store = Store()
        val repo = store.repository()
        assertEquals(UsageReportStreamPolicy.Status.APPLIED, repo.batch(1).status)
        fun privateStream(index: Int) = "aabbccdd-e031-41ce-8def-${index.toString().padStart(12, '0')}"
        repeat(UsageReportStreamPolicy.MAX_STREAMS_PER_PACKAGE_DAY - 1) {
            assertEquals(UsageReportStreamPolicy.Status.APPLIED, repo.batch(1, stream = privateStream(it)).status)
        }
        assertEquals(UsageReportStreamPolicy.Status.STREAM_CAPACITY,
            repo.batch(1, stream = privateStream(1000)).status)
        assertEquals(UsageReportStreamPolicy.Status.DUPLICATE, repo.batch(1).status)
        assertEquals(UsageReportStreamPolicy.Status.APPLIED, repo.batch(2).status)
        assertEquals(UsageReportStreamPolicy.Status.APPLIED, repo.batch(1, pkg = other).status)
    }

    @Test fun usageDisplayClearAndClockRollbackCannotForgetStillAdmissibleBatches() {
        val store = Store()
        val repo = store.repository()
        assertEquals(UsageReportStreamPolicy.Status.APPLIED, repo.batch(1).status)
        repo.clearDisplayHistory()
        assertEquals(UsageReportStreamPolicy.Status.DUPLICATE, repo.batch(1).status)
        assertEquals(0L, repo.summaryToday(app).durationMillis)
        store.date = day.plusDays(1)
        assertEquals(UsageReportStreamPolicy.Status.APPLIED, repo.batch(1, at = store.date).status)
        assertEquals(UsageReportStreamPolicy.Status.DUPLICATE, repo.batch(1).status)
        store.date = day.plusDays(32)
        assertEquals(UsageReportStreamPolicy.Status.EXPIRED, repo.batch(1).status)
        store.date = day
        assertEquals(UsageReportStreamPolicy.Status.EXPIRED, repo.batch(2).status)
    }

    @Test fun clearsAllDisplayFieldsButKeepsOrdinaryAndHookEvidence() {
        val store = Store()
        val repo = store.repository()
        assertTrue(repo.record(app, 60000L, 1, 1, 70, 9, day.toString(), "before", 1, 1, 1))
        assertTrue(repo.record(app, 500L, 1, 1, 0, dayToken = day.minusDays(1).toString(), eventId = "old"))
        assertTrue(repo.record(other, 1500L, 1, 0, 0, dayToken = day.toString(), eventId = "ordinary"))
        store.edit().putString("$day.$app.future_field", "keep").commit()
        store.now += 60000L

        repo.clearDisplayHistory()
        val cold = store.coldRepository()
        val today = cold.summaryToday(app)
        assertEquals(listOf(0, 0, 0, 0, 0), listOf(today.launchCount, today.limitHitCount,
            today.reminderCount, today.parentUnlockCount, today.extensionCount))
        assertEquals(0L, today.durationMillis)
        assertEquals(0L, today.lastUsedAtMillis)
        assertEquals(0L, cold.summaryForDay(app, day.minusDays(1)).durationMillis)
        assertEquals("keep", store.disk["$day.$app.future_field"])
        assertEquals(originalTime, today.lastHookEventAtMillis)
        assertEquals(70, today.hookVersionCode)
        assertEquals(9L, today.hookModeGeneration)
        assertEquals(1, cold.allParentUnlocksForDay(day))
        assertEquals(ControlUsageMeasurement(60000L, originalTime, 1), cold.controlUsageForDay(app, day))
        assertEquals(mapOf(app to 60000L, other to 1500L), cold.controlDurationsToday(setOf(app, other)))
        val group = GroupUsagePolicy.coverage(setOf(app, other), mapOf(other to 1000L),
            cold.recordedDurationsForDay(setOf(app, other), day))
        assertEquals(61500L, group.lowerBoundMillis)
        assertFalse(group.complete)
        assertEquals(0L, group.remainingMillis(61000L))
        assertTrue(cold.record(app, 60000L, 1, 1, 70, eventId = "before"))
        assertEquals(0L, cold.summaryToday(app).durationMillis)
        assertEquals(60000L, cold.controlUsageForDay(app, day).durationMillis)
    }

    @Test fun ordinaryQuotaHitDoesNotRefreshClearedMeasurementDirectlyOrAfterReplay() {
        for (recover in listOf(false, true)) {
            val store = Store()
            val repo = store.repository()
            assertTrue(repo.record(app, 4000L, 1, 0, 0, eventId = "real-measurement"))
            repo.clearDisplayHistory()
            val before = repo.controlUsageForDay(app, day)
            store.now += MirrorUsagePolicy.MAX_AGE_MILLIS + 1L
            assertNull(repo.controlUsageMirrorEntry(app, day, store.now))
            store.pendingApplyFails = recover
            val hit = repo.recordOrdinaryQuotaHit(app, day, "app-launch|$app|round", emptySet())
            assertEquals(if (recover) OrdinaryQuotaHitResult.FAILED else OrdinaryQuotaHitResult.RECORDED, hit)
            store.pendingApplyFails = false
            val cold = store.coldRepository()
            assertEquals(1, cold.summaryToday(app).limitHitCount)
            assertEquals(0L, cold.summaryToday(app).lastUsedAtMillis)
            assertEquals(before, cold.controlUsageForDay(app, day))
            assertNull(cold.controlUsageMirrorEntry(app, day, store.now))
            cold.clearDisplayHistory()
            assertEquals(before, cold.controlUsageForDay(app, day))
        }
    }

    @Test fun clearedLegacyGroupHitWithFormerMemberStaysDeduplicated() {
        for (carryRoundOverMidnight in listOf(false, true)) {
            val store = Store()
            val repo = store.repository()
            val incident = if (carryRoundOverMidnight) "group-launch|g|old-round" else "group-daily|g|$day"
            assertTrue(repo.record(app, 0L, 0, 1, 0, dayToken = day.toString(),
                eventId = "nonroot-limit:$app:$incident"))
            if (carryRoundOverMidnight) store.date = day.plusDays(1)
            repo.clearDisplayHistory()
            repo.clearDisplayHistory()
            val cold = store.coldRepository()
            assertEquals(0, cold.summaryForDay(app, day).limitHitCount)
            val owners = store.disk["legacy_limit_owners.$day"]
            assertEquals(setOf(app), owners)
            assertEquals(OrdinaryQuotaHitResult.ALREADY_RECORDED,
                cold.recordOrdinaryQuotaHit(other, store.date, incident, setOf(other)))
            assertEquals(0, cold.summaryToday(other).limitHitCount)
            // A retained package name alone cannot suppress a new group incident.
            val unrelated = "group-launch|g|new-round"
            assertEquals(OrdinaryQuotaHitResult.RECORDED,
                cold.recordOrdinaryQuotaHit(other, store.date, unrelated, setOf(other)))
            assertEquals(1, cold.summaryToday(other).limitHitCount)
            store.date = day.plusDays(2)
            store.coldRepository()
            assertFalse(store.disk.containsKey("legacy_limit_owners.$day"))
        }
    }

    @Test fun repeatClearAndLaterRealRecordPreserveControlFreshnessAndNewDayIsolated() {
        val store = Store()
        val repo = store.repository()
        assertTrue(repo.record(app, 400L, 1, 0, 0, eventId = "first", parentUnlockIncrement = 1))
        store.now += 300000L
        val before = repo.controlUsageForDay(app, day)
        repo.clearDisplayHistory()
        repo.clearDisplayHistory()
        assertEquals(before, repo.controlUsageForDay(app, day))
        assertTrue(repo.record(app, 700L, 1, 0, 0, parentUnlockIncrement = 1))
        assertEquals(700L, repo.summaryToday(app).durationMillis)
        assertEquals(ControlUsageMeasurement(1100L, store.now, 2), repo.controlUsageForDay(app, day))
        repo.clearDisplayHistory()
        assertEquals(2, repo.allParentUnlocksForDay(day))
        assertEquals(ControlUsageMeasurement(1100L, store.now, 2), repo.controlUsageForDay(app, day))
        store.date = day.plusDays(1)
        val next = store.coldRepository()
        assertTrue(next.recordedDurationsForDay(setOf(app), store.date).isEmpty())
        assertEquals(0L, next.controlDurationsToday(setOf(app))[app])
        assertEquals(0, next.allParentUnlocksForDay(store.date))
        store.date = day.plusDays(32)
        assertEquals(0, next.allParentUnlocksForDay(day))
        assertEquals(0L, next.controlUsageForDay(app, day).durationMillis)
    }

    @Test fun providerMaximumAndMirrorRebuildReadTheSameValuesAndTimestampAfterClear() {
        val store = Store()
        val original = store.repository()
        assertTrue(original.record(app, 4000L, 1, 0, 70, eventId = "mirror"))
        val probeTime = originalTime + MirrorUsagePolicy.MAX_AGE_MILLIS
        assertEquals(4000L, original.authoritativePersonalDurationForDay(app, day, 3000L))
        assertEquals(5000L, original.authoritativePersonalDurationForDay(app, day, 5000L))
        val originalMirror = original.controlUsageMirrorEntry(app, day, probeTime)
        assertEquals(ControlUsageMeasurement(4000L, originalTime, 1), originalMirror)
        store.now = probeTime
        original.clearDisplayHistory()

        // A cold repository over committed data is what the next provider and mirror rebuild see.
        val cold = store.coldRepository()
        assertEquals(0L, cold.summaryToday(app).durationMillis)
        assertEquals(4000L, cold.authoritativePersonalDurationForDay(app, day, 3000L))
        assertEquals(5000L, cold.authoritativePersonalDurationForDay(app, day, 5000L))
        assertEquals(originalMirror, cold.controlUsageMirrorEntry(app, day, probeTime))
        assertNull(cold.controlUsageMirrorEntry(app, day, probeTime + 1))
        assertNull(cold.controlUsageMirrorEntry(app, day.plusDays(1), probeTime))
    }

    @Test fun aFutureDatedArrivalKeepsItsOwnBucketAcrossClear() {
        val store = Store()
        val repo = store.repository()
        val tomorrow = day.plusDays(1)
        assertTrue(repo.record(app, 200L, 1, 0, 0, dayToken = tomorrow.toString(), eventId = "future"))
        repo.clearDisplayHistory()
        assertEquals(0L, repo.controlUsageForDay(app, day).durationMillis)
        store.date = tomorrow
        val cold = store.coldRepository()
        assertEquals(0L, cold.summaryToday(app).durationMillis)
        assertEquals(ControlUsageMeasurement(200L, originalTime, 1), cold.controlUsageForDay(app, tomorrow))
    }

    @Test fun pendingBeforeClearIsRecoveredAndMilestoneReservationSurvives() {
        val store = Store()
        val repo = store.repository()
        assertTrue(repo.reserveUsageMilestone(app, day, 1, "owner", "reserve", 0))
        assertTrue(repo.reserveUsageMilestone(app, day, 1, "owner", "cancel", 0))
        store.stage("staged")
        repo.clearDisplayHistory()
        val cold = store.coldRepository()
        assertEquals(false, store.disk["provider_outbox_pending"])
        assertEquals(200L, cold.controlUsageForDay(app, day).durationMillis)
        assertEquals(0L, cold.summaryToday(app).durationMillis)
        assertFalse(cold.reserveUsageMilestone(app, day, 1, "new-owner", "reserve", 0))
        assertFalse(cold.claimUsageMilestoneReminder(app, day, 1))
        assertTrue(cold.reserveUsageMilestone(app, day, 1, "owner", "confirm", 0))
        assertEquals(1, cold.summaryToday(app).reminderCount)
        assertTrue(cold.record(app, 200L, 0, 0, 0, eventId = "staged"))
        assertEquals(200L, cold.controlUsageForDay(app, day).durationMillis)
        assertEquals(0L, cold.summaryToday(app).durationMillis)
    }

    @Test fun clearWaitsForTheSameWriteLockAsProviderStageAndApply() {
        val store = Store()
        val repo = store.repository()
        val staged = CountDownLatch(1)
        val release = CountDownLatch(1)
        val clearerStarted = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            store.atCommit = { updates ->
                if (updates["provider_outbox_pending"] == true) {
                    staged.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
            }
            val record = pool.submit<Boolean> { repo.record(app, 200L, 1, 0, 0, eventId = "parallel") }
            assertTrue(staged.await(5, TimeUnit.SECONDS))
            val clear = pool.submit {
                clearerStarted.countDown()
                repo.clearDisplayHistory()
            }
            assertTrue(clearerStarted.await(5, TimeUnit.SECONDS))
            release.countDown()
            assertTrue(record.get(5, TimeUnit.SECONDS))
            clear.get(5, TimeUnit.SECONDS)
            assertEquals(0L, repo.summaryToday(app).durationMillis)
            assertEquals(200L, repo.controlUsageForDay(app, day).durationMillis)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun failedClearDoesNotAcknowledgeMemoryAndColdReadReflectsDisk() {
        for (persisted in listOf(false, true)) {
            val store = Store()
            val repo = store.repository()
            assertTrue(repo.record(app, 999L, 1, 1, 70, eventId = "record"))
            store.clearFailure = persisted
            assertThrows(IllegalStateException::class.java) { repo.clearDisplayHistory() }
            assertThrows(IllegalStateException::class.java) { store.repository().summaryToday(app) }
            assertThrows(IllegalStateException::class.java) { store.repository().clearDisplayHistory() }
            store.clearFailure = null
            val cold = store.coldRepository()
            assertEquals(if (persisted) 0L else 999L, cold.summaryToday(app).durationMillis)
            assertEquals(999L, cold.controlUsageForDay(app, day).durationMillis)
            cold.clearDisplayHistory()
            assertEquals(0L, cold.summaryToday(app).durationMillis)
            assertEquals(999L, cold.controlUsageForDay(app, day).durationMillis)
        }
    }

    @Test fun failedPendingRecoveryCannotAcknowledgeClearAndColdRetryKeepsTheMeasurement() {
        val store = Store()
        val repo = store.repository()
        store.stage("pending")
        store.pendingApplyFails = true
        assertThrows(IllegalStateException::class.java) { repo.clearDisplayHistory() }
        assertEquals(true, store.disk["provider_outbox_pending"])
        assertFalse(store.disk.keys.any { it.startsWith("control_usage.") })
        store.pendingApplyFails = false
        val cold = store.coldRepository()
        cold.clearDisplayHistory()
        assertEquals(false, store.disk["provider_outbox_pending"])
        assertEquals(200L, cold.controlUsageForDay(app, day).durationMillis)
        assertEquals(0L, cold.summaryToday(app).durationMillis)
    }

    @Test fun statsOffDoesNotDropAlreadyReportedGroupEvidenceOrCountNewDisplayDurationsByItself() {
        val store = Store()
        val repo = store.repository()
        assertFalse(UsageReportingPolicy.shouldReportDuration(usageStatsEnabled = false, groupDailyEnabled = false))
        assertTrue(UsageReportingPolicy.shouldReportDuration(usageStatsEnabled = false, groupDailyEnabled = true))
        assertTrue(repo.record(app, 1200L, 0, 0, 0, eventId = "control-duration"))
        repo.clearDisplayHistory()
        // Ordinary and Hook individual readers still receive control evidence. Group readers
        // continue to gate use of that evidence by their own existing user setting.
        assertEquals(1200L, repo.controlUsageForDay(app, day).durationMillis)
        assertEquals(mapOf(app to 1200L), repo.recordedDurationsForDay(setOf(app), day))
        assertEquals(0L, repo.summaryToday(app).durationMillis)
    }

    private inner class Store {
        var date = day
        var now = originalTime
        var clearFailure: Boolean? = null
        var pendingApplyFails = false
        var ordinaryApplyFailure: Boolean? = null
        var atCommit: (Map<String, Any?>) -> Unit = {}
        val disk = linkedMapOf<String, Any?>()
        private val prefs = preferences(linkedMapOf())

        fun repository() = UsageStatsRepository(prefs, { date }, { now })
        fun coldRepository() = UsageStatsRepository(preferences(disk.toMutableMap()), { date }, { now })
        fun edit(): SharedPreferences.Editor = prefs.edit()
        fun stage(id: String) {
            assertTrue(edit().putBoolean("provider_outbox_pending", true)
                .putString("provider_outbox_day", date.toString())
                .putString("provider_outbox_package", app)
                .putString("provider_outbox_event_id", id)
                .putLong("provider_outbox_duration", 200L).commit())
        }

        private fun preferences(memory: MutableMap<String, Any?>): SharedPreferences {
            fun newEditor(): SharedPreferences.Editor {
                val updates = linkedMapOf<String, Any?>()
                var reset = false
                return proxy(SharedPreferences.Editor::class.java) { self, name, args ->
                    when (name) {
                        "clear" -> self.also { reset = true }
                        "remove" -> self.also { updates[args[0] as String] = null }
                        "commit" -> {
                            atCommit(updates)
                            if (reset) memory.clear()
                            updates.forEach { (key, value) -> if (value == null) memory.remove(key) else memory[key] = value }
                            val fail = if (updates.any { (key, value) -> key.startsWith("ordinary_usage_watermark.") &&
                                    value != null } && ordinaryApplyFailure != null) ordinaryApplyFailure
                                else if (reset || updates.keys.any { it.startsWith("control_usage.") }) clearFailure
                                else if (pendingApplyFails && updates["provider_outbox_pending"] == false) false else null
                            if (fail != false) {
                                disk.clear()
                                disk.putAll(memory)
                            }
                            fail == null
                        }
                        else -> if (name.startsWith("put")) {
                            updates[args[0] as String] = args[1]
                            self
                        } else error("Unexpected editor call $name")
                    }
                }
            }
            return proxy(SharedPreferences::class.java) { self, name, args ->
                when (name) {
                    "edit" -> newEditor()
                    "getAll" -> memory.toMap()
                    "contains" -> memory.containsKey(args[0])
                    "equals" -> self === args[0]
                    "hashCode" -> System.identityHashCode(self)
                    else -> if (name.startsWith("get")) memory[args[0]] ?: args[1]
                        else error("Unexpected preferences call $name")
                }
            }
        }

        private fun <T> proxy(type: Class<T>, dispatch: (Any, String, Array<out Any?>) -> Any?): T =
            type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { obj, method, args ->
                dispatch(obj, method.name, args ?: emptyArray())
            })!!
    }
}
