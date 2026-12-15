package com.liuml.apptimelimiter.security

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ParentAuthRecoveryInstrumentedTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "test_parent_recovery_${UUID.randomUUID()}"
    private val names = mutableSetOf<String>()
    private val context = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolated = "${prefix}_$name"
            names += isolated
            return base.getSharedPreferences(isolated, Context.MODE_PRIVATE)
        }
    }
    private val db = ManagerControlDatabase(context, "$prefix.db") { false }

    @After fun cleanup() {
        ParentAuthStore.resetForTests()
        db.closeForTests()
        base.deleteDatabase("$prefix.db")
        names.forEach(base::deleteSharedPreferences)
    }

    @Test fun corruptQuotaFailsClosedLeavesDiskUntouchedAndCanBeRetried() {
        val prefs = db.preferences("parent_auth_runtime")
        val day = java.time.LocalDate.now().toString()
        db.transaction {
            check(prefs.edit().putString("quota_day", day).putInt("quota_count", 2)
                .putString("quota_by_day", "{").commit())
        }
        repeat(2) {
            assertThrows(IllegalStateException::class.java) { ParentAuthStore.initializeForTests(db, 7) }
            assertTrue(ParentAuthStore.quotaExhausted(System.currentTimeMillis(), SystemClock.elapsedRealtime()))
            assertEquals("{", prefs.getString("quota_by_day", null))
            val field = ParentAuthStore::class.java.getDeclaredField("persistentPrefs").apply { isAccessible = true }
            assertNull("Failed restore cannot short-circuit the next initialize", field.get(ParentAuthStore))
        }
        db.transaction { check(prefs.edit().putString("quota_by_day", "{\"$day\":2}").commit()) }
        ParentAuthStore.initializeForTests(db, 7)
        assertEquals(2, ParentAuthStore.usedToday(System.currentTimeMillis()))
        assertFalse(ParentAuthStore.quotaExhausted(System.currentTimeMillis(), SystemClock.elapsedRealtime()))
    }
}
