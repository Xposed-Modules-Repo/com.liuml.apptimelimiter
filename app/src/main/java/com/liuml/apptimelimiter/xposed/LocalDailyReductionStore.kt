package com.liuml.apptimelimiter.xposed

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.liuml.apptimelimiter.core.DailyReductionPlan
import com.liuml.apptimelimiter.core.DailyReductionPolicy
import java.time.LocalDate

/** Target-private, process-shared monotonic progress when Provider is unavailable. */
internal class LocalDailyReductionStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext, "time_stop_reduction_v1.db", null, 1,
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE progress (id TEXT PRIMARY KEY, payload TEXT NOT NULL, version INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE reminder (id TEXT PRIMARY KEY, seconds INTEGER NOT NULL, day TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun advance(source: DailyReductionPlan, ruleVersion: Long, today: LocalDate = LocalDate.now()): DailyReductionPlan {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val prior = db.rawQuery("SELECT payload,version FROM progress WHERE id=?", arrayOf(source.id)).use {
                if (it.moveToFirst() && it.getLong(1) == ruleVersion) DailyReductionPolicy.decode(it.getString(0)) else null
            }
            val seed = prior?.let { DailyReductionPolicy.mergeConfirmedProgress(source, it) } ?: source
            val next = DailyReductionPolicy.advance(seed, today)
            if (next != prior) db.execSQL("INSERT OR REPLACE INTO progress(id,payload,version) VALUES (?,?,?)",
                arrayOf<Any>(next.id, DailyReductionPolicy.encode(next), ruleVersion))
            db.execSQL("DELETE FROM progress WHERE id<>?", arrayOf(next.id))
            db.setTransactionSuccessful()
            return next
        } finally { db.endTransaction() }
    }

    fun claimReminder(p: DailyReductionPlan): Boolean {
        val limit = DailyReductionPolicy.view(p).limitSeconds
        if (!p.notifyChanges || p.elapsedDays < p.intervalDays || limit >= p.startSeconds) return false
        val db = writableDatabase; db.beginTransaction()
        try {
            val previous = db.rawQuery("SELECT seconds,day,id FROM reminder LIMIT 1", null).use {
                if (!it.moveToFirst()) p.startSeconds else {
                    if (it.getString(1) == LocalDate.now().toString()) return false
                    if (it.getString(2) == p.id) it.getLong(0) else p.startSeconds
                }
            }
            if (limit >= previous) return false
            db.execSQL("INSERT OR REPLACE INTO reminder(id,seconds,day) VALUES (?,?,?)", arrayOf<Any>(p.id, limit, LocalDate.now().toString()))
            db.execSQL("DELETE FROM reminder WHERE id<>?", arrayOf(p.id))
            db.setTransactionSuccessful(); return true
        } finally { db.endTransaction() }
    }
}
