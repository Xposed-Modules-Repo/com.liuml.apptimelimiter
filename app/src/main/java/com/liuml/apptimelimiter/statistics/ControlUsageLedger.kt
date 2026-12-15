package com.liuml.apptimelimiter.statistics

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import kotlin.math.abs

/** Half-open wall-clock interval [startWall, endWall). Contains no session credentials. */
data class ControlUsageInterval(val startWall: Long, val endWall: Long)

/**
 * Manager-private accounting, deliberately separate from rule mirrors and portable backups.
 * Call on a worker thread. The Provider must authenticate package/session ownership before
 * reporting and supply its own elapsedRealtime, currentTimeMillis and BOOT_COUNT samples.
 * Report true only after the full control panel is visible, renew every 2 s, and report false
 * when it hides. A missing hide can exclude at most 5 s after the last accepted heartbeat.
 *
 * Reboot closes leases at their last confirmed heartbeat, preserving confirmed history.
 * Clock rollback/discontinuity clears ambiguous wall-clock history. A fresh true report may
 * start a new interval immediately. Unknown boot/invalid clocks disable exclusions.
 * Reads and reports prune to the latest 7 days and 4096 rows, dropping oldest evidence first.
 * Storage errors propagate; the system-usage reader falls back to counting without exclusions.
 */
class ControlUsageLedger(context: Context) {
    private val appContext = context.applicationContext

    fun report(
        packageName: String,
        sessionId: String,
        visible: Boolean,
        nowElapsed: Long,
        nowWall: Long,
        boot: Int,
    ) {
        require(packageName.isNotBlank() && packageName.length <= MAX_ID_LENGTH)
        require(sessionId.isNotBlank() && sessionId.length <= MAX_ID_LENGTH)
        transaction { db ->
            val clock = ControlUsageClock(nowElapsed, nowWall, boot)
            if (!prepare(db, clock)) return@transaction
            if (visible) {
                db.execSQL(
                    "UPDATE intervals SET end_wall=?, last_elapsed=? " +
                        "WHERE package_name=? AND session_id=? AND active=1",
                    arrayOf(nowWall, nowElapsed, packageName, sessionId),
                )
                db.execSQL(
                    "INSERT INTO intervals(package_name,session_id,start_wall,end_wall,last_elapsed,active) " +
                        "SELECT ?,?,?,?,?,1 WHERE NOT EXISTS " +
                        "(SELECT 1 FROM intervals WHERE package_name=? AND session_id=? AND active=1)",
                    arrayOf(packageName, sessionId, nowWall, nowWall, nowElapsed, packageName, sessionId),
                )
            } else {
                // A late hide for a different session must not close the current panel.
                db.execSQL(
                    "UPDATE intervals SET end_wall=?, active=0 " +
                        "WHERE package_name=? AND session_id=? AND active=1",
                    arrayOf(nowWall, packageName, sessionId),
                )
            }
            trim(db, clock.wall)
        }
    }

    /** Returns merged, query-clipped intervals. Even an empty query performs expiry/cleanup. */
    fun intervals(
        packages: Set<String>,
        fromWall: Long,
        toWall: Long,
        nowElapsed: Long,
        nowWall: Long,
        boot: Int,
    ): Map<String, List<ControlUsageInterval>> = transaction { db ->
        val clock = ControlUsageClock(nowElapsed, nowWall, boot)
        if (!prepare(db, clock)) return@transaction emptyMap()
        trim(db, nowWall)
        val from = maxOf(fromWall, (nowWall - ControlUsageLedgerPolicy.RETENTION_MS).coerceAtLeast(0L))
        val to = minOf(toWall, nowWall)
        if (packages.isEmpty() || to <= from) return@transaction emptyMap()
        val result = mutableMapOf<String, MutableList<ControlUsageInterval>>()
        // The table itself is bounded. Filtering packages in Kotlin avoids SQLite bind limits
        // when the manager asks for every installed application.
        db.rawQuery(
            "SELECT package_name,start_wall,end_wall,last_elapsed,active FROM intervals " +
                "WHERE start_wall < ? AND (end_wall > ? OR active=1) ORDER BY start_wall,end_wall",
            arrayOf(to.toString(), from.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val packageName = cursor.getString(0)
                if (packageName !in packages) continue
                val start = maxOf(cursor.getLong(1), from)
                val end = minOf(
                    if (cursor.getInt(4) == 1) {
                        ControlUsageLedgerPolicy.leaseEndWall(cursor.getLong(2), cursor.getLong(3), clock)
                    } else {
                        cursor.getLong(2)
                    },
                    to,
                )
                if (end <= start) continue
                val list = result.getOrPut(packageName) { mutableListOf() }
                val previous = list.lastOrNull()
                if (previous != null && start <= previous.endWall) {
                    list[list.lastIndex] = previous.copy(endWall = maxOf(previous.endWall, end))
                } else {
                    list.add(ControlUsageInterval(start, end))
                }
            }
        }
        result
    }

    private fun prepare(db: SQLiteDatabase, clock: ControlUsageClock): Boolean {
        if (!ControlUsageLedgerPolicy.validClock(clock)) {
            db.delete("intervals", null, null)
            db.delete("clock", null, null)
            return false
        }
        var anchor = clock
        db.rawQuery("SELECT elapsed,wall,boot,anchor_elapsed,anchor_wall FROM clock WHERE id=1", null).use { cursor ->
            if (cursor.moveToFirst()) {
                val previous = ControlUsageClock(cursor.getLong(0), cursor.getLong(1), cursor.getInt(2))
                val oldAnchor = ControlUsageClock(cursor.getLong(3), cursor.getLong(4), previous.boot)
                if (ControlUsageLedgerPolicy.clockDiscontinuity(previous, oldAnchor, clock)) {
                    // Old wall times could now overlap unrelated new usage; never reuse them.
                    db.delete("intervals", null, null)
                } else if (previous.boot != clock.boot) {
                    // elapsedRealtime cannot be compared across boots. Discard only lease tails.
                    db.execSQL("UPDATE intervals SET active=0 WHERE active=1")
                } else {
                    anchor = oldAnchor
                }
            }
        }
        db.execSQL(
            "INSERT OR REPLACE INTO clock(id,elapsed,wall,boot,anchor_elapsed,anchor_wall) VALUES(1,?,?,?,?,?)",
            arrayOf(clock.elapsed, clock.wall, clock.boot, anchor.elapsed, anchor.wall),
        )
        // Expired rows become immutable; a later heartbeat starts a new row, leaving a gap.
        db.execSQL(
            "UPDATE intervals SET active=0,end_wall=MIN(end_wall+?,?) WHERE active=1 AND last_elapsed < ?",
            arrayOf(ControlUsageLedgerPolicy.LEASE_MS, clock.wall, clock.elapsed - ControlUsageLedgerPolicy.LEASE_MS),
        )
        return true
    }

    private fun trim(db: SQLiteDatabase, nowWall: Long) {
        val cutoff = (nowWall - ControlUsageLedgerPolicy.RETENTION_MS).coerceAtLeast(0L)
        db.delete("intervals", "active=0 AND end_wall<=?", arrayOf(cutoff.toString()))
        db.execSQL("UPDATE intervals SET start_wall=? WHERE start_wall<?", arrayOf(cutoff, cutoff))
        // Overflow drops the oldest evidence, so it can only reduce the granted exclusion.
        db.execSQL(
            "DELETE FROM intervals WHERE id IN " +
                "(SELECT id FROM intervals ORDER BY end_wall DESC,id DESC LIMIT -1 OFFSET ?)",
            arrayOf(ControlUsageLedgerPolicy.MAX_INTERVALS),
        )
    }

    private fun <T> transaction(block: (SQLiteDatabase) -> T): T = synchronized(LOCK) {
        val helper = LedgerDatabase(appContext)
        try {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                val result = block(db)
                db.setTransactionSuccessful()
                result
            } finally {
                db.endTransaction()
            }
        } finally {
            helper.close()
        }
    }

    private class LedgerDatabase(context: Context) : SQLiteOpenHelper(
        context, File(context.noBackupFilesDir, "control_usage_v1.db").absolutePath, null, 1,
    ) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE intervals(id INTEGER PRIMARY KEY,package_name TEXT NOT NULL," +
                    "session_id TEXT NOT NULL,start_wall INTEGER NOT NULL,end_wall INTEGER NOT NULL," +
                    "last_elapsed INTEGER NOT NULL,active INTEGER NOT NULL)",
            )
            db.execSQL("CREATE UNIQUE INDEX active_session ON intervals(package_name,session_id) WHERE active=1")
            db.execSQL("CREATE INDEX interval_end ON intervals(end_wall)")
            db.execSQL(
                "CREATE TABLE clock(id INTEGER PRIMARY KEY CHECK(id=1),elapsed INTEGER NOT NULL," +
                    "wall INTEGER NOT NULL,boot INTEGER NOT NULL,anchor_elapsed INTEGER NOT NULL," +
                    "anchor_wall INTEGER NOT NULL)",
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            error("Unsupported control usage schema: $oldVersion -> $newVersion")
        }
    }

    private companion object {
        val LOCK = Any()
        const val MAX_ID_LENGTH = 256
    }
}

internal data class ControlUsageClock(val elapsed: Long, val wall: Long, val boot: Int)

/** Pure clock arithmetic shared by persistence and JVM boundary tests. */
internal object ControlUsageLedgerPolicy {
    const val LEASE_MS = 5_000L
    const val RETENTION_MS = 7L * 24L * 60L * 60L * 1_000L
    const val MAX_INTERVALS = 4_096
    // Account for separately sampled clocks; compare against an anchor to prevent slow drift
    // from repeatedly passing a per-heartbeat tolerance and stretching the wall-clock lease.
    private const val CLOCK_TOLERANCE_MS = 1_000L

    fun validClock(clock: ControlUsageClock): Boolean =
        clock.boot >= 0 && clock.elapsed >= 0L && clock.wall in 0L..(Long.MAX_VALUE - LEASE_MS)

    fun clockDiscontinuity(previous: ControlUsageClock, anchor: ControlUsageClock, now: ControlUsageClock): Boolean {
        if (now.wall < previous.wall) return true
        if (now.boot != previous.boot) return false
        if (now.elapsed < previous.elapsed) return true
        return abs((now.wall - anchor.wall) - (now.elapsed - anchor.elapsed)) > CLOCK_TOLERANCE_MS
    }

    fun leaseEndWall(lastWall: Long, lastElapsed: Long, now: ControlUsageClock): Long =
        minOf(now.wall, lastWall + (now.elapsed - lastElapsed).coerceIn(0L, LEASE_MS))
}
