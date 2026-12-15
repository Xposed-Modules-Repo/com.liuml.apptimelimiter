package com.liuml.apptimelimiter.statistics

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every test uses an isolated no-backup directory; production accounting is never touched. */
class ControlUsageLedgerInstrumentedTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(base.noBackupFilesDir, "audit_control_usage_${UUID.randomUUID()}").apply { mkdirs() }
    private val isolated = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getNoBackupFilesDir(): File = folder
    }
    private val app = "video.app"
    private val wall = 1_800_000_000_000L
    private val file get() = File(folder, "control_usage_v1.db")
    private fun ledger() = ControlUsageLedger(isolated)

    private fun report(at: Long, visible: Boolean = true, session: String = "panel-one", pkg: String = app) =
        ledger().report(pkg, session, visible, at, wall + at, 7)

    private fun intervals(at: Long, packages: Set<String> = setOf(app)) =
        ledger().intervals(packages, wall, wall + at, at, wall + at, 7)

    private fun expected(start: Long, end: Long) = ControlUsageInterval(wall + start, wall + end)

    private fun rowCount(): Long = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        db.rawQuery("SELECT COUNT(*) FROM intervals", null).use { cursor -> cursor.moveToFirst(); cursor.getLong(0) }
    }

    @After fun cleanup() {
        check(folder.canonicalFile.parentFile == base.noBackupFilesDir.canonicalFile)
        folder.deleteRecursively()
    }

    @Test fun heartbeatRenewalAndExplicitHideSurviveReopeningWithoutFragmentation() {
        report(0L)
        report(2_000L)
        report(4_000L)
        report(4_500L, visible = false)
        assertEquals(listOf(expected(0L, 4_500L)), intervals(10_000L)[app])
        assertEquals(1L, rowCount())
        assertTrue(file.isFile)
    }

    @Test fun abandonedPanelExpiresEvenWithoutAnotherReport() {
        report(0L)
        assertEquals(listOf(expected(0L, 1_000L)), intervals(1_000L)[app])
        assertEquals(listOf(expected(0L, 5_000L)), intervals(9_000L)[app])
        assertEquals(listOf(expected(0L, 5_000L)), intervals(60_000L)[app])
    }

    @Test fun lateHeartbeatAndLateHideCannotFillUnconfirmedGap() {
        report(0L)
        report(10_000L)
        report(20_000L, visible = false)
        assertEquals(listOf(expected(0L, 5_000L), expected(10_000L, 15_000L)), intervals(21_000L)[app])
    }

    @Test fun heartbeatAtExactLeaseDeadlineContinuesSameInterval() {
        report(0L)
        report(5_000L)
        report(6_000L, visible = false)
        assertEquals(listOf(expected(0L, 6_000L)), intervals(7_000L)[app])
        assertEquals(1L, rowCount())
    }

    @Test fun overlappingSessionsMergeButOldHideCannotCloseAnotherSession() {
        report(0L, session = "old-panel")
        report(1_000L, session = "new-panel")
        report(2_000L, visible = false, session = "old-panel")
        report(2_500L, visible = false, session = "unknown-panel")
        assertEquals(listOf(expected(0L, 3_000L)), intervals(3_000L)[app])
        report(4_000L, visible = false, session = "new-panel")
        assertEquals(listOf(expected(0L, 4_000L)), intervals(10_000L)[app])
    }

    @Test fun packagesAreIsolatedEvenWithSameSessionIdAndLargeQuerySet() {
        report(0L)
        report(1_000L, pkg = "split.app")
        report(2_000L, visible = false)
        val packages = (0..1_200).map { "unused.app$it" }.toSet() + setOf(app, "split.app")
        val result = intervals(3_000L, packages)
        assertEquals(listOf(expected(0L, 2_000L)), result[app])
        assertEquals(listOf(expected(1_000L, 3_000L)), result["split.app"])
        assertEquals(setOf(app, "split.app"), result.keys)
    }

    @Test fun restartPreservesConfirmedHistoryButDropsOldBootLeaseTail() {
        report(0L)
        report(2_000L)
        val afterBoot = ledger().intervals(setOf(app), wall, wall + 100_000L, 100L, wall + 60_000L, 8)
        assertEquals(listOf(expected(0L, 2_000L)), afterBoot[app])
        ledger().report(app, "new-boot", true, 200L, wall + 60_100L, 8)
        val renewed = ledger().intervals(setOf(app), wall, wall + 100_000L, 1_200L, wall + 61_100L, 8)
        assertEquals(listOf(expected(0L, 2_000L), expected(60_100L, 61_100L)), renewed[app])
    }

    @Test fun rollbackClearsAmbiguousHistoryAndFreshReportStartsAtNewClock() {
        report(0L)
        report(2_000L)
        val afterRollback = ledger().intervals(setOf(app), wall, wall + 100_000L, 4_000L, wall + 1_000L, 7)
        assertTrue(afterRollback.isEmpty())
        assertEquals(0L, rowCount())
        ledger().report(app, "new-clock", true, 5_000L, wall + 2_000L, 7)
        assertEquals(listOf(expected(2_000L, 3_000L)),
            ledger().intervals(setOf(app), wall, wall + 100_000L, 6_000L, wall + 3_000L, 7)[app])
    }

    @Test fun elapsedRollbackAndUnknownBootNeverGrantExclusions() {
        report(2_000L)
        assertTrue(ledger().intervals(setOf(app), wall, wall + 10_000L, 1_000L, wall + 3_000L, 7).isEmpty())
        ledger().report(app, "new-panel", true, 2_000L, wall + 4_000L, 7)
        assertTrue(ledger().intervals(setOf(app), wall, wall + 10_000L, 3_000L, wall + 5_000L, -1).isEmpty())
        assertEquals(0L, rowCount())
    }

    @Test fun queryBoundsAreClippedWithoutInventingFutureOrEmptyIntervals() {
        report(0L)
        report(2_000L)
        assertEquals(listOf(expected(1_000L, 2_500L)),
            ledger().intervals(setOf(app), wall + 1_000L, wall + 2_500L, 3_000L, wall + 3_000L, 7)[app])
        assertTrue(ledger().intervals(setOf(app), wall + 3_000L, wall + 2_000L, 3_000L, wall + 3_000L, 7).isEmpty())
        assertTrue(ledger().intervals(setOf(app), wall + 4_000L, wall + 8_000L, 3_000L, wall + 3_000L, 7).isEmpty())
    }

    @Test fun emptyQueryStillPrunesHistoryOlderThanSevenDays() {
        report(0L)
        report(1_000L, visible = false)
        assertTrue(intervals(7L * 24L * 60L * 60L * 1_000L + 2_000L, emptySet()).isEmpty())
        assertEquals(0L, rowCount())
    }

    @Test fun intervalStraddlingRetentionBoundaryIsClippedOnDiskAndInResult() {
        val retention = 7L * 24L * 60L * 60L * 1_000L
        report(0L, visible = false)
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("INSERT INTO intervals(package_name,session_id,start_wall,end_wall,last_elapsed,active) VALUES(?,?,?,?,?,0)",
                arrayOf(app, "long-confirmed", wall, wall + retention + 1_000L, retention + 1_000L))
        }
        assertEquals(listOf(expected(2_000L, retention + 1_000L)), intervals(retention + 2_000L)[app])
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT start_wall FROM intervals", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(wall + 2_000L, cursor.getLong(0))
            }
        }
    }

    @Test fun capacityEvictsOldestEvidenceAndKeepsNewReport() {
        report(0L, visible = false)
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.beginTransaction()
            try {
                // Seed in one transaction to exercise the real production bound without
                // thousands of independent fsyncs in the device test suite.
                repeat(4_096) { index ->
                    db.execSQL("INSERT INTO intervals(package_name,session_id,start_wall,end_wall,last_elapsed,active) VALUES(?,?,?,?,?,0)",
                        arrayOf(app, "closed-$index", wall + index, wall + index + 1L, index.toLong()))
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
        report(5_000L)
        val result = intervals(5_001L).getValue(app)
        assertEquals(4_096L, rowCount())
        assertEquals(listOf(expected(1L, 4_096L), expected(5_000L, 5_001L)), result)
    }

    @Test fun concurrentInstancesDoNotLoseDistinctSessions() {
        val failures = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val workers = (0 until 12).map { index ->
            Thread {
                try { report(0L, pkg = "parallel.app$index") } catch (failure: Throwable) { failures.add(failure) }
            }.apply { start() }
        }
        workers.forEach { it.join() }
        assertTrue(failures.toString(), failures.isEmpty())
        val packages = (0 until 12).map { "parallel.app$it" }.toSet()
        val result = intervals(1_000L, packages)
        assertEquals(packages, result.keys)
        assertTrue(result.values.all { it == listOf(expected(0L, 1_000L)) })
    }
}
