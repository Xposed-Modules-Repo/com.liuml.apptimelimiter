package com.liuml.apptimelimiter.security

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import com.liuml.apptimelimiter.core.PinAttemptClock
import java.util.UUID
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ChildLockRepositoryClockInstrumentedTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val storeName = "test_pin_clock_${UUID.randomUUID()}"
    private val prefs = base.getSharedPreferences(storeName, Context.MODE_PRIVATE)
    private var rejectCommit = false
    private var afterCommit: (() -> Unit)? = null
    private val context = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            check(name == "child_lock_private")
            check(mode == Context.MODE_PRIVATE)
            return object : SharedPreferences by prefs {
                override fun edit(): SharedPreferences.Editor {
                    val editor = prefs.edit()
                    return object : SharedPreferences.Editor by editor {
                        override fun putInt(key: String, value: Int): SharedPreferences.Editor {
                            editor.putInt(key, value)
                            return this
                        }
                        override fun putLong(key: String, value: Long): SharedPreferences.Editor {
                            editor.putLong(key, value)
                            return this
                        }
                        override fun commit(): Boolean {
                            if (rejectCommit || !editor.commit()) return false
                            afterCommit?.invoke()
                            return true
                        }
                    }
                }
            }
        }
    }
    private var now = PinAttemptClock(10_000, 1_000_000, 1)
    private fun repository() = ChildLockRepository(context) { now }

    @After fun cleanup() {
        base.deleteSharedPreferences(storeName)
    }

    @Test fun recreationKeepsElapsedLockoutAndLeavesCredentialsInTheSameStore() {
        val first = repository()
        assertTrue(first.enable("2468"))
        val credentials = prefs.all.filterKeys { it in setOf("salt", "verifier", "iterations") }
        assertTrue(prefs.edit().putInt("failed_attempts", 4).commit())
        assertEquals(PinVerificationResult.Locked(30_000, 40_000), first.verify("1357"))
        assertEquals(40_000L, prefs.getLong("lockout_until_elapsed", -1))
        assertEquals(1, prefs.getInt("lockout_boot", -1))

        now = PinAttemptClock(10_001, 2_000_000, 1)
        val recreated = repository()
        assertEquals(now.wallMillis + 29_999, recreated.snapshot().lockoutUntilMillis)
        assertEquals(40_000L, recreated.snapshot().lockoutUntilElapsedMillis)
        assertEquals(PinVerificationResult.Locked(29_999, 40_000), recreated.verify("2468"))
        assertEquals(5, prefs.getInt("failed_attempts", 0))
        assertEquals(credentials, prefs.all.filterKeys { it in credentials.keys })

        now = PinAttemptClock(40_000, 10, 1)
        assertEquals(PinVerificationResult.Success, repository().verify("2468"))
        assertEquals(0L, repository().snapshot().lockoutUntilElapsedMillis)
        assertEquals(0L, prefs.getLong("lockout_until", -1))
        assertEquals(-1L, prefs.getLong("lockout_until_elapsed", 0))
        assertEquals(credentials, prefs.all.filterKeys { it in credentials.keys })
    }

    @Test fun oldWallOnlyLockoutPersistsRebaseBeforeAnotherAttempt() {
        val repo = repository()
        assertTrue(repo.enable("2468"))
        assertTrue(prefs.edit().putInt("failed_attempts", 5).putLong("lockout_until", 1_030_000).commit())
        now = PinAttemptClock(100, 1_010_000, 2)
        assertEquals(PinVerificationResult.Locked(20_000, 20_100), repo.verify("2468"))
        assertEquals(2, prefs.getInt("lockout_boot", -1))
        assertEquals(20_100L, prefs.getLong("lockout_until_elapsed", -1))
        assertEquals(20_100L, repo.snapshot().lockoutUntilElapsedMillis)

        now = PinAttemptClock(101, 5_000_000, 2)
        assertEquals(PinVerificationResult.Locked(19_999, 20_100), repository().verify("1357"))
        assertEquals(5, prefs.getInt("failed_attempts", 0))
    }

    @Test fun rebootRollbackRebasesOnceAndKeepsTheOriginalPenalty() {
        val repo = repository()
        assertTrue(repo.enable("2468"))
        assertTrue(prefs.edit().putInt("failed_attempts", 4).commit())
        assertEquals(PinVerificationResult.Locked(30_000, 40_000), repo.verify("1357"))
        now = PinAttemptClock(100_000, 500_000, 2)
        assertEquals(PinVerificationResult.Locked(30_000, 130_000), repository().verify("2468"))
        assertEquals(130_000L, prefs.getLong("lockout_until_elapsed", -1))
        now = PinAttemptClock(120_000, 400_000, 2)
        assertEquals(PinVerificationResult.Locked(10_000, 130_000), repository().verify("2468"))
        now = now.copy(elapsedMillis = 130_000)
        assertEquals(PinVerificationResult.Success, repository().verify("2468"))
    }

    @Test fun fifthFailureReturnsOriginalDeadlineAfterPersistenceAndDeliveryDelays() {
        val repo = repository()
        assertTrue(repo.enable("2468"))
        assertTrue(prefs.edit().putInt("failed_attempts", 4).commit())
        afterCommit = { now = now.copy(elapsedMillis = 11_250, wallMillis = 1_001_250) }

        val locked = repo.verify("1357") as PinVerificationResult.Locked
        afterCommit = null
        assertEquals(11_250L, now.elapsedMillis)
        assertEquals(40_000L, locked.lockoutUntilElapsedMillis)
        assertEquals(40_000L, prefs.getLong("lockout_until_elapsed", -1))

        now = now.copy(elapsedMillis = 13_500, wallMillis = 1_003_500)
        assertEquals(repo.snapshot().lockoutUntilElapsedMillis, locked.lockoutUntilElapsedMillis)
        assertEquals(PinVerificationResult.Locked(26_500, 40_000), repo.verify("2468"))
        assertEquals(5, repo.snapshot().failedAttempts)
        now = now.copy(elapsedMillis = 40_000, wallMillis = 1_030_000)
        assertEquals(PinVerificationResult.Success, repo.verify("2468"))
        assertEquals(0, repo.snapshot().failedAttempts)
    }

    @Test fun failedRebaseCommitDoesNotProceedWithPinVerification() {
        val repo = repository()
        assertTrue(repo.enable("2468"))
        assertTrue(prefs.edit().putInt("failed_attempts", 5).putLong("lockout_until", 1_030_000).commit())
        now = PinAttemptClock(100, 1_010_000, 2)
        rejectCommit = true
        assertEquals(PinVerificationResult.Error("state_persist_failed"), repo.verify("2468"))
        assertEquals(5, prefs.getInt("failed_attempts", 0))
        assertFalse(prefs.contains("lockout_boot"))
        rejectCommit = false
        assertEquals(PinVerificationResult.Locked(20_000, 20_100), repo.verify("2468"))
    }
}
