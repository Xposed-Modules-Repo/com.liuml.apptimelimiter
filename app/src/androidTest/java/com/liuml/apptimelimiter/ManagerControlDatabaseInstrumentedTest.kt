package com.liuml.apptimelimiter

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.liuml.apptimelimiter.core.ControlRuntimeState
import com.liuml.apptimelimiter.core.ControlSessionToken
import com.liuml.apptimelimiter.core.TemporaryOverrideIdentity
import com.liuml.apptimelimiter.core.PomodoroConfig
import com.liuml.apptimelimiter.security.PomodoroRuntimeRepository
import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.security.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Actual production SQLite implementation, isolated from the installed app's authority and PIN. */
class ManagerControlDatabaseInstrumentedTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "test_control_sql_${UUID.randomUUID()}"
    private val preferenceNames = mutableSetOf<String>()
    private val context = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        // Database reconciliation may publish a phase. Do not replace the user's real alarm
        // or notification while exercising the isolated database.
        override fun getSystemService(name: String): Any? =
            if (name == Context.ALARM_SERVICE || name == Context.NOTIFICATION_SERVICE) null
            else super.getSystemService(name)
        override fun sendBroadcast(intent: android.content.Intent) = Unit
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolated = "${prefix}_$name"
            preferenceNames.add(isolated)
            return base.getSharedPreferences(isolated, mode)
        }
    }
    private var enabled = true
    private var db = ManagerControlDatabase(context, "$prefix.db") { enabled }
    private val token = ControlSessionToken("test.app", "group", "session", 1, 2, ProtectionMode.XPOSED, 3, 0)
    private val identity = TemporaryOverrideIdentity("test.app", "session", 1, 2, 3)
    private val runtime get() = ControlRuntimeStore(db, 7)
    private fun now() = SystemClock.elapsedRealtime()
    private fun wall() = System.currentTimeMillis()
    private fun <T> atomic(block: () -> T): T = ParentAuthStore.atomicOperation({ true }, block)

    private fun prepare() {
        ParentAuthStore.initializeForTests(db, 7)
        ParentAuthStore.setDailyLimit(1)
        atomic {
            assertNotNull(runtime.claim(token, "incident", now()))
            assertTrue(runtime.transition(token, "incident", ControlRuntimeState.WAITING_PARENT_AUTH, now()))
            ParentAuthStore.issue("private-token", identity, "incident", "QUOTA", wall())
            assertNotNull(ParentAuthStore.consumeForUi("private-token", wall()))
        }
    }

    private fun complete() = atomic {
        ParentAuthStore.complete("private-token", true, 60_000L, wall(), now(),
            deferActivation = true, isIdentityCurrent = {
                runtime.transition(token, "incident", ControlRuntimeState.OVERRIDE_PENDING, now())
            })
    }

    @After fun cleanup() {
        ParentAuthStore.resetForTests()
        db.closeForTests()
        base.deleteDatabase("$prefix.db")
        preferenceNames.forEach { base.deleteSharedPreferences(it) }
        // resetForTests() drops the shared authority singleton; other test classes run in this
        // same process and every atomic Provider method would then fail with an uninitialized
        // store. Rebuild the real authority from the installed app's own storage.
        AuthorityStartup.retry(base)
        assertTrue("authority did not recover", AuthorityStartup.awaitReady(base))
    }

    @Test fun finalCommitFailureRollsBackStatePinReceiptQuotaAndOutbox() {
        prepare()
        val before = db.pendingDiagnostics()
        db.beforeCommitForTests = { throw IllegalStateException("injected final commit failure") }
        try { complete(); fail("Must not publish success") } catch (_: IllegalStateException) { }
        db.beforeCommitForTests = null
        assertEquals(ControlRuntimeState.WAITING_PARENT_AUTH, runtime.read(token, now())?.state)
        assertEquals(ParentAuthStatus.WAITING, ParentAuthStore.challenge("private-token")?.status)
        assertNull(ParentAuthStore.pendingOverride(identity, now()))
        assertFalse(ParentAuthStore.quotaExhausted(wall(), now()))
        assertEquals(before, db.pendingDiagnostics())
        assertNotNull("Receipt must also have rolled back", complete())
    }

    @Test fun deniedProviderResultRollsBackBothAuthorities() {
        prepare()
        val result = ParentAuthStore.atomicOperation({ it }) {
            assertTrue(runtime.transition(token, "incident", ControlRuntimeState.OVERRIDE_PENDING, now()))
            ParentAuthStore.complete("private-token", true, 60_000, wall(), now(), deferActivation = true)
            false
        }
        assertFalse(result)
        assertEquals(ControlRuntimeState.WAITING_PARENT_AUTH, runtime.read(token, now())?.state)
        assertEquals(ParentAuthStatus.WAITING, ParentAuthStore.challenge("private-token")?.status)
    }

    @Test fun consumedChallengeAndPendingGrantSurviveDatabaseReopen() {
        prepare()
        db.closeForTests()
        db = ManagerControlDatabase(context, "$prefix.db") { enabled }
        ParentAuthStore.initializeForTests(db, 7)
        assertTrue(ParentAuthStore.challenge("private-token")!!.uiConsumed)
        assertNull(ParentAuthStore.consumeForUi("private-token", wall()))
        val granted = complete()!!
        db.closeForTests()
        db = ManagerControlDatabase(context, "$prefix.db") { enabled }
        ParentAuthStore.initializeForTests(db, 7)
        assertEquals(granted.parentOverride, complete()?.parentOverride)
        assertEquals(granted.parentOverride, ParentAuthStore.pendingOverride(identity, now()))
    }

    @Test fun hookPinEntryBindingAndConsumptionSurviveDatabaseReopen() {
        val caller = ParentAuthTaskEntryPolicy.Caller(identity.packageName, 10123)
        ParentAuthStore.initializeForTests(db, 7)
        val issued = ParentAuthStore.issue("task-pin-ticket", identity, "incident", "QUOTA", wall(),
            taskCallerUid = caller.uid)
        db.closeForTests()
        db = ManagerControlDatabase(context, "$prefix.db") { enabled }
        ParentAuthStore.initializeForTests(db, 7)
        assertNull(ParentAuthStore.consumeForUi(issued.token, wall()))
        assertNull(ParentAuthStore.consumeForUi(issued.token, wall(), caller.copy(uid = 10124)) { true })
        val consumed = ParentAuthStore.consumeForUi(issued.token, wall(), caller) { true }!!
        assertEquals(issued.expiresAtElapsedMillis, consumed.expiresAtElapsedMillis)
        db.closeForTests()
        db = ManagerControlDatabase(context, "$prefix.db") { enabled }
        ParentAuthStore.initializeForTests(db, 7)
        assertTrue(ParentAuthStore.challenge(issued.token)!!.uiConsumed)
        assertNull(ParentAuthStore.consumeForUi(issued.token, wall(), caller) { true })
    }

    @Test fun pomodoroRuntimeSurvivesDatabaseReopenAndStopIsGenerationBound() {
        val runtime = PomodoroRuntimeRepository(context, db)
        val result = runtime.tryStart(PomodoroConfig(focusMinutes = 180))
        assertFalse(result.alreadyRunning)
        val started = result.state
        assertTrue(started.active)
        assertEquals(started, runtime.state())
        val duplicate = runtime.tryStart(PomodoroConfig())
        assertTrue(duplicate.alreadyRunning)
        assertEquals(started, duplicate.state)
        assertEquals("The compatibility entry point must also be idempotent", started, runtime.start(PomodoroConfig()))

        db.closeForTests()
        db = ManagerControlDatabase(context, "$prefix.db") { enabled }
        val reopened = PomodoroRuntimeRepository(context, db)
        assertEquals(started, reopened.state())
        val reopenedDuplicate = reopened.tryStart(PomodoroConfig(focusMinutes = 50))
        assertTrue(reopenedDuplicate.alreadyRunning)
        assertEquals(started, reopenedDuplicate.state)
        assertNull(reopened.stop(started.generation + 1))
        val stopped = reopened.stop(started.generation)!!
        assertFalse(stopped.active)
        assertEquals(started.generation + 1, stopped.generation)
        val restarted = reopened.tryStart(PomodoroConfig(focusMinutes = 50))
        assertFalse(restarted.alreadyRunning)
        assertEquals(stopped.generation + 1, restarted.state.generation)
        assertNotEquals(started.runId, restarted.state.runId)
    }

    @Test fun pomodoroDuplicateStartPreservesEveryPhaseWithoutWritesOrDraftValidation() {
        val runtime = PomodoroRuntimeRepository(context, db)
        runtime.start(PomodoroConfig())
        val prefs = db.preferences("pomodoro_runtime_v1")
        com.liuml.apptimelimiter.core.PomodoroPhase.entries.forEachIndexed { index, phase ->
            // An overdue phase must be reconciled by normal reads/alarms, never by tryStart.
            val persisted = org.json.JSONObject(prefs.getString("state", null)!!)
                .put("phase", phase.name).put("generation", 100L + index)
                .put("startElapsed", 0L).put("endElapsed", 1L)
            assertTrue(prefs.edit().putString("state", persisted.toString()).commit())
            val before = prefs.all.toMap()
            var writes = 0
            db.beforeStateWriteForTests = { writes++ }
            try {
                repeat(10) {
                    val result = runtime.tryStart(PomodoroConfig(focusMinutes = 0))
                    assertTrue(result.alreadyRunning)
                    assertEquals(phase, result.state.phase)
                    assertEquals(persisted.getString("runId"), result.state.runId)
                    assertEquals(100L + index, result.state.generation)
                    assertEquals(1L, result.state.phaseEndElapsed)
                    assertEquals(PomodoroConfig(), result.state.config)
                }
                assertEquals(0, writes)
                assertEquals(before, prefs.all)
            } finally {
                db.beforeStateWriteForTests = null
            }
        }
    }

    @Test fun pomodoroConcurrentStartsCreateOnlyOneRun() {
        val executor = java.util.concurrent.Executors.newFixedThreadPool(4)
        val ready = java.util.concurrent.CountDownLatch(4)
        val release = java.util.concurrent.CountDownLatch(1)
        try {
            val requests = (1..4).map { index ->
                executor.submit(java.util.concurrent.Callable {
                    ready.countDown()
                    check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    PomodoroRuntimeRepository(context, db).tryStart(PomodoroConfig(focusMinutes = index))
                })
            }
            assertTrue(ready.await(5, java.util.concurrent.TimeUnit.SECONDS))
            release.countDown()
            val results = requests.map { it.get(10, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(1, results.count { !it.alreadyRunning })
            assertEquals(1, results.map { it.state }.distinct().size)
            assertEquals(1L, results.first().state.generation)
        } finally {
            release.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS))
        }
    }

    @Test fun pomodoroInvalidOrFailedStartLeavesNoRunAndCanBeRetried() {
        val runtime = PomodoroRuntimeRepository(context, db)
        val prefs = db.preferences("pomodoro_runtime_v1")
        try {
            runtime.tryStart(PomodoroConfig(focusMinutes = 0))
            fail("Invalid new configuration must be rejected")
        } catch (_: IllegalArgumentException) { }
        assertTrue(prefs.all.isEmpty())
        db.beforeCommitForTests = { throw IllegalStateException("injected Pomodoro commit failure") }
        try {
            runtime.tryStart(PomodoroConfig())
            fail("A failed commit must not publish a run")
        } catch (_: IllegalStateException) {
        } finally {
            db.beforeCommitForTests = null
        }
        assertTrue(prefs.all.isEmpty())
        val retry = runtime.tryStart(PomodoroConfig())
        assertFalse(retry.alreadyRunning)
        assertEquals(1L, retry.state.generation)
    }

    @Test fun activationFailureRestoresReservationAndRetryKeepsFixedDeadline() {
        prepare(); assertNotNull(complete())
        val pending = ParentAuthStore.pendingOverride(identity, now())!!
        val outbox = db.pendingDiagnostics()
        db.beforeCommitForTests = { throw IllegalStateException("injected") }
        try {
            atomic {
                assertTrue(runtime.transition(token, "incident", ControlRuntimeState.OVERRIDE_ACTIVE, now()))
                assertNotNull(ParentAuthStore.activateOverride(identity, true, now(), true))
            }
            fail("Must fail closed")
        } catch (_: IllegalStateException) { }
        db.beforeCommitForTests = null
        assertEquals(ControlRuntimeState.OVERRIDE_PENDING, runtime.read(token, now())?.state)
        assertEquals(pending, ParentAuthStore.pendingOverride(identity, now()))
        assertEquals(outbox, db.pendingDiagnostics())
        val activated = atomic {
            assertTrue(runtime.transition(token, "incident", ControlRuntimeState.OVERRIDE_ACTIVE, now()))
            ParentAuthStore.activateOverride(identity, true, now(), true)!!
        }
        assertEquals(activated, ParentAuthStore.activateOverride(identity, true, now() + 1_000, true))
        assertEquals(1, db.preferences("parent_auth_runtime").getInt("quota_count", 0))
        assertTrue(ParentAuthStore.quotaExhausted(wall(), now()))
    }

    @Test fun foregroundAndPendingDeadlineAreStillMandatory() {
        prepare(); complete()
        val pending = ParentAuthStore.pendingOverride(identity, now())!!
        assertNull(ParentAuthStore.activateOverride(identity, true, now(), false))
        assertNull(ParentAuthStore.activateOverride(identity.copy(processSessionId = "stale"), true, now(), true))
        assertNull(ParentAuthStore.activateOverride(identity, true, pending.expiresAtElapsedMillis, true))
        assertEquals(0, db.preferences("parent_auth_runtime").getInt("quota_count", 0))
    }

    @Test fun outboxIsPrivateBoundedAcknowledgedAndDisabledWithDiagnostics() {
        prepare()
        val rows = db.pendingDiagnostics()
        assertTrue(rows.isNotEmpty())
        assertTrue(rows.all { it.incidentId != "incident" && !it.toString().contains("private-token") })
        assertEquals(rows, db.pendingDiagnostics())
        db.acknowledgeDiagnostics(rows.map { it.id })
        db.acknowledgeDiagnostics(rows.map { it.id })
        assertTrue(db.pendingDiagnostics().isEmpty())
        enabled = false
        db.refreshDiagnosticsSetting()
        complete()
        assertTrue(db.pendingDiagnostics().isEmpty())
        enabled = true
        db.refreshDiagnosticsSetting()
        db.emit("test.app", "incident", RuntimeDiagnosticStage.PIN_ACTIVATED)
        db.discardDiagnostics()
        assertTrue(db.pendingDiagnostics().isEmpty())
    }

    @Test fun rebootInvalidatesPersistedChallengeAndAllowance() {
        prepare(); complete()
        ParentAuthStore.initializeForTests(db, 8)
        assertNull(ParentAuthStore.challenge("private-token"))
        assertNull(ParentAuthStore.pendingOverride(identity, now()))
        assertNull(ControlRuntimeStore(db, 8).read(token, now()))
    }

    @Test fun parallelRuntimeClaimsAndParentTransactionsCannotReverseLockOrder() {
        prepare()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val tasks = (1..32).map { index -> java.util.concurrent.Callable {
                if (index % 2 == 0) atomic { runtime.read(token, now())?.incident }
                else runtime.claim(token, "contender-$index", now())?.incident
            } }
            val results = pool.invokeAll(tasks, 10, java.util.concurrent.TimeUnit.SECONDS)
            assertTrue("No lock inversion or starvation", results.none { it.isCancelled })
            assertTrue(results.all { it.get() == "incident" })
        } finally { pool.shutdownNow() }
    }

    @Test fun queuedCallerTimestampCannotExpireOrReplaceTheCurrentOwner() {
        var clock = 100L
        val store = ControlRuntimeStore(db, 7) { clock }
        assertNotNull(store.claim(token, "owner", 100L))
        clock = 200L
        assertTrue(store.transition(token, "owner", ControlRuntimeState.WAITING_PARENT_AUTH, 200L))
        // A queued caller sampled 150 before the writer at 200 acquired the lock first.
        clock = 250L
        assertEquals("owner", store.read(token, 150L)?.incident)
        val claimed = store.claim(token, "contender", 150L)
        assertEquals("owner", claimed?.incident)
        assertEquals(ControlRuntimeState.WAITING_PARENT_AUTH, claimed?.state)
        assertTrue(store.transition(token, "owner", ControlRuntimeState.WAITING_AD, 150L))
        val persisted = org.json.JSONObject(db.preferences(ControlRuntimeStore.PREFS_NAME).getString(token.packageName, null)!!)
        assertEquals(250L, persisted.getLong("saved"))
        assertEquals(250L + ControlRuntimeStore.LEASE_MILLIS, persisted.getLong("expires"))
        clock = persisted.getLong("expires")
        assertNull("A genuinely expired lease must still be rejected", store.read(token, 150L))
        clock = 249L
        assertNull("Actual monotonic clock rollback must still fail closed", store.read(token, 150L))
    }

    @Test fun modernDatabaseLeavesRetiredPreferenceFilesUntouched() {
        val retired = setOf(ControlRuntimeStore.PREFS_NAME, "parent_auth_runtime")
        retired.forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().putInt("probe", 17).commit() }
        val guarded = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                check(name !in retired) { "Retired file read" }
                return super.getSharedPreferences(name, mode)
            }
            override fun deleteSharedPreferences(name: String): Boolean {
                check(name !in retired) { "Retired file deleted" }
                return super.deleteSharedPreferences(name)
            }
        }
        val freshName = "${prefix}_modern.db"
        try {
            val modern = ManagerControlDatabase(guarded, freshName, authorityReady = { true }, diagnosticsEnabled = { false })
            try {
                retired.forEach {
                    assertTrue(modern.preferences(it).all.isEmpty())
                    assertEquals(17, context.getSharedPreferences(it, Context.MODE_PRIVATE).getInt("probe", -1))
                }
            } finally { modern.closeForTests() }
        } finally { base.deleteDatabase(freshName) }
    }

    @Test fun closedAuthorityGateDoesNotReadRepositoryOrOpenDatabase() {
        val blockedName = "${prefix}_blocked.db"
        var callbackRead = false
        val before = preferenceNames.toSet()
        try {
            ManagerControlDatabase(context, blockedName, authorityReady = { false },
                diagnosticsEnabled = { callbackRead = true; true })
            fail("Authority gate must fail closed")
        } catch (_: IllegalStateException) { }
        assertFalse(callbackRead)
        assertEquals(before, preferenceNames)
        assertFalse(base.getDatabasePath(blockedName).exists())
    }

    @Test fun brokenOutboxSchemaDoesNotRollbackValidPinAuthority() {
        prepare()
        android.database.sqlite.SQLiteDatabase.openDatabase(base.getDatabasePath("$prefix.db").path,
            null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use { broken ->
            broken.execSQL("DROP TABLE diagnostic_outbox")
        }
        assertNotNull(complete())
        assertEquals(ControlRuntimeState.OVERRIDE_PENDING, runtime.read(token, now())?.state)
        val pending = ParentAuthStore.pendingOverride(identity, now())
        assertNotNull(pending)
        ParentAuthStore.initializeForTests(db, 7)
        assertEquals(pending, ParentAuthStore.pendingOverride(identity, now()))
    }

    @Test fun readOnlyPollingDoesNotWriteAuthorityButRealMutationStillPersists() {
        prepare()
        val prefs = db.preferences("parent_auth_runtime")
        val before = prefs.all.toMap()
        var writes = 0
        db.beforeStateWriteForTests = { writes++ }
        repeat(20) {
            atomic {
                assertEquals(ParentAuthStatus.WAITING,
                    ParentAuthStore.status("private-token", identity.packageName, identity.processSessionId, wall()))
                assertNull(ParentAuthStore.getOverride(identity, true, wall(), now()))
                assertNull(ParentAuthStore.pendingOverride(identity, now()))
                assertNotNull(runtime.read(token, now()))
            }
        }
        assertEquals("Read-only polling must issue no state writes", 0, writes)
        assertEquals(before, prefs.all)
        assertNotNull(complete())
        assertTrue("A real mutation must still persist", writes > 0)
        atomic {
            assertTrue(runtime.transition(token, "incident", ControlRuntimeState.OVERRIDE_ACTIVE, now()))
            assertNotNull(ParentAuthStore.activateOverride(identity, true, now(), true))
        }
        val active = prefs.all.toMap()
        writes = 0
        repeat(20) {
            atomic {
                assertNotNull(ParentAuthStore.getOverride(identity, true, wall(), now()))
                assertNotNull(ParentAuthStore.activateOverride(identity, true, now(), true))
                assertNull(ParentAuthStore.pendingOverride(identity, now()))
            }
        }
        assertEquals("Active queries and idempotent activation must not write", 0, writes)
        assertEquals(active, prefs.all)
    }
    @Test fun noAdMigrationPreservesActiveCancelsPendingAndUsesMaximumKnownCountOnce() {
        prepare()
        ParentAuthStore.setDailyLimit(50)
        assertNotNull(complete())
        val active = ParentAuthStore.activateOverride(identity, true, now(), true)!!
        val other = identity.copy(packageName = "test.second", processSessionId = "second")
        ParentAuthStore.issue("pending-old", other, "old", "QUOTA", wall())
        ParentAuthStore.consumeForUi("pending-old", wall())
        ParentAuthStore.complete("pending-old", true, 60_000, wall(), now(), deferActivation = true)
        ParentAuthStore.migrateNoAds(wall(), 7)
        assertEquals(7, ParentAuthStore.usedToday(wall()))
        assertEquals(active, ParentAuthStore.getOverride(identity, false, wall(), now()))
        assertNull(ParentAuthStore.pendingOverride(other, now()))
        assertNull(ParentAuthStore.challenge("pending-old"))
        ParentAuthStore.migrateNoAds(wall(), 49)
        assertEquals(7, ParentAuthStore.usedToday(wall()))
        ParentAuthStore.initializeForTests(db, 7)
        assertEquals(7, ParentAuthStore.usedToday(wall()))
        assertEquals(active, ParentAuthStore.getOverride(identity, false, wall(), now()))
        assertEquals(50, ParentAuthStore.dailyLimit())
    }

    @Test fun migrationFailureRollsBackMarkerQuotaAndPendingState() {
        prepare()
        val pending = complete()!!.parentOverride
        db.beforeCommitForTests = { throw IllegalStateException("injected migration failure") }
        try { ParentAuthStore.migrateNoAds(wall(), 9); fail("Expected rollback") }
        catch (_: IllegalStateException) {}
        db.beforeCommitForTests = null
        assertFalse(db.preferences("parent_auth_runtime").getBoolean("no_ad_quota_migrated_v1", false))
        assertEquals(0, ParentAuthStore.usedToday(wall()))
        assertEquals(pending, ParentAuthStore.pendingOverride(identity, now()))
        ParentAuthStore.migrateNoAds(wall(), 9)
        assertEquals(9, ParentAuthStore.usedToday(wall()))
    }

    @Test fun limitSaveFailureDoesNotChangePrivateLimitOrSpentCount() {
        prepare()
        assertEquals(1, ParentAuthStore.dailyLimit())
        db.beforeCommitForTests = { throw IllegalStateException("injected settings failure") }
        assertFalse(ParentAuthStore.setDailyLimit(0))
        db.beforeCommitForTests = null
        assertEquals(1, ParentAuthStore.dailyLimit())
        assertTrue(ParentAuthStore.setDailyLimit(0))
        assertNull(complete())
        assertEquals(0, ParentAuthStore.usedToday(wall()))
        assertEquals(ParentAuthStatus.WAITING, ParentAuthStore.challenge("private-token")?.status)
    }

    @Test fun activationOutboxAndQuotaCommitOnceAndSurviveReopen() {
        prepare()
        complete()
        assertTrue(db.preferences("pin_statistics_outbox").all.isEmpty())
        val active = ParentAuthStore.activateOverride(identity, true, now(), true)!!
        assertEquals(1, ParentAuthStore.usedToday(wall()))
        assertEquals(1, db.preferences("pin_statistics_outbox").all.size)
        assertEquals(active, ParentAuthStore.activateOverride(identity, true, now(), true))
        db.closeForTests()
        db = ManagerControlDatabase(context, "$prefix.db") { enabled }
        ParentAuthStore.initializeForTests(db, 7)
        db.drainPinStatistics(context)
        db.drainPinStatistics(context)
        assertTrue(db.preferences("pin_statistics_outbox").all.isEmpty())
        assertEquals(1, com.liuml.apptimelimiter.statistics.UsageStatsRepository(context)
            .allParentUnlocksForDay(java.time.LocalDate.now()))
        assertEquals(1, ParentAuthStore.usedToday(wall()))
    }

}
