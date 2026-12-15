package com.liuml.apptimelimiter.security

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import com.liuml.apptimelimiter.core.CooldownClock
import com.liuml.apptimelimiter.core.PinAttemptClock
import com.liuml.apptimelimiter.core.PinAttemptDecision
import com.liuml.apptimelimiter.core.PinAttemptPolicy
import com.liuml.apptimelimiter.core.PinAttemptState
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class ChildLockSnapshot(
    val enabled: Boolean,
    val biometricRecoveryEnabled: Boolean,
    val failedAttempts: Int,
    val lockoutUntilMillis: Long,
    /** UI deadline sampled on this boot; never persist or reuse it across a reboot. */
    val lockoutUntilElapsedMillis: Long = 0L,
)

sealed interface PinVerificationResult {
    data object Success : PinVerificationResult
    data class Rejected(val remainingMillis: Long) : PinVerificationResult
    data class Locked(val remainingMillis: Long) : PinVerificationResult
    data object NotConfigured : PinVerificationResult
    data class Error(val cause: String) : PinVerificationResult
}

/** Private credential store. Nothing in this class is mirrored to XSharedPreferences. */
class ChildLockRepository(context: Context, private val clockSource: (() -> PinAttemptClock)? = null) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val random = SecureRandom()

    fun snapshot(): ChildLockSnapshot = synchronized(STORE_LOCK) {
        // Project the monotonic remainder onto wall time for the existing UI contract.
        // Snapshot is read-only; verify persists any boot/legacy rebase before hashing.
        val now = clock()
        val state = PinAttemptPolicy.normalize(readAttemptState(), now)
        val remaining = PinAttemptPolicy.remainingMillis(state, now)
        ChildLockSnapshot(
            enabled = isEnabled(),
            biometricRecoveryEnabled = prefs.getBoolean(KEY_BIOMETRIC_RECOVERY, false),
            failedAttempts = state.failedAttempts,
            lockoutUntilMillis = state.lockoutUntilMillis,
            lockoutUntilElapsedMillis = if (remaining > 0L) {
                now.elapsedMillis + remaining.coerceAtMost(Long.MAX_VALUE - now.elapsedMillis)
            } else 0L,
        )
    }

    fun isEnabled(): Boolean =
        prefs.getBoolean(KEY_ENABLED, false) &&
            prefs.contains(KEY_SALT) && prefs.contains(KEY_VERIFIER)

    fun isValidPinFormat(pin: String): Boolean =
        pin.length in MIN_PIN_LENGTH..MAX_PIN_LENGTH && pin.all(Char::isDigit)

    fun enable(pin: String): Boolean = synchronized(STORE_LOCK) {
        require(isValidPinFormat(pin)) { "PIN must contain 4-8 digits" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val verifier = runCatching { derive(pin, salt, ITERATIONS) }
            .getOrElse { return@synchronized false }
        prefs.edit()
            .putBoolean(KEY_ENABLED, true)
            .putString(KEY_SALT, encode(salt))
            .putString(KEY_VERIFIER, encode(verifier))
            .putInt(KEY_ITERATIONS, ITERATIONS)
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL, 0L)
            .remove(KEY_LOCKOUT_STARTED_WALL)
            .remove(KEY_LOCKOUT_STARTED_ELAPSED)
            .remove(KEY_LOCKOUT_UNTIL_ELAPSED)
            .remove(KEY_LOCKOUT_BOOT)
            .commit()
    }

    fun verify(pin: String): PinVerificationResult = verify(pin, clock())

    /** Retain the former test/caller wall-clock argument without discarding boot evidence. */
    fun verify(pin: String, nowMillis: Long): PinVerificationResult = verify(pin, clock().copy(wallMillis = nowMillis))

    private fun verify(pin: String, clock: PinAttemptClock): PinVerificationResult = synchronized(STORE_LOCK) {
        if (!isEnabled()) return@synchronized PinVerificationResult.NotConfigured
        if (!isValidPinFormat(pin)) return@synchronized PinVerificationResult.Rejected(0L)
        val storedState = readAttemptState()
        val state = PinAttemptPolicy.normalize(storedState, clock)
        if (state != storedState) {
            if (!persistState(state)) {
                return@synchronized PinVerificationResult.Error("state_persist_failed")
            }
        }
        val remaining = PinAttemptPolicy.remainingMillis(state, clock)
        if (remaining > 0L) {
            return@synchronized PinVerificationResult.Locked(
                remaining,
            )
        }
        val salt = decode(prefs.getString(KEY_SALT, null))
            ?: return@synchronized PinVerificationResult.NotConfigured
        val expected = decode(prefs.getString(KEY_VERIFIER, null))
            ?: return@synchronized PinVerificationResult.NotConfigured
        val iterations = prefs.getInt(KEY_ITERATIONS, ITERATIONS).coerceIn(50_000, ITERATIONS)
        val actual = runCatching { derive(pin, salt, iterations) }.getOrElse { error ->
            return@synchronized PinVerificationResult.Error(
                error.javaClass.simpleName.take(80),
            )
        }
        val decision = PinAttemptPolicy.evaluate(
            state = state,
            pinMatches = MessageDigest.isEqual(expected, actual),
            clock = clock,
        )
        if (!persistAttempt(decision)) {
            return@synchronized PinVerificationResult.Error("attempt_persist_failed")
        }
        when {
            decision.accepted -> PinVerificationResult.Success
            decision.locked -> PinVerificationResult.Locked(decision.remainingMillis)
            else -> PinVerificationResult.Rejected(decision.remainingMillis)
        }
    }

    fun replacePinAfterAuthentication(newPin: String): Boolean = enable(newPin)

    fun disableAfterAuthentication(): Boolean = synchronized(STORE_LOCK) {
        prefs.edit().clear().commit()
    }

    fun setBiometricRecoveryEnabledAfterAuthentication(enabled: Boolean): Boolean =
        synchronized(STORE_LOCK) {
            prefs.edit().putBoolean(KEY_BIOMETRIC_RECOVERY, enabled).commit()
        }

    /** Private upgrade-only snapshot. It must never be exposed through user backups or logs. */
    internal fun exportMigrationSnapshot(): Map<String, *> = synchronized(STORE_LOCK) {
        prefs.all.toMap()
    }

    internal fun importMigrationSnapshot(values: Map<String, *>): Boolean = synchronized(STORE_LOCK) {
        val editor = prefs.edit().clear()
        values.forEach { (key, value) ->
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is String -> editor.putString(key, value)
            }
        }
        if (!editor.commit()) return@synchronized false
        !values.containsKey(KEY_ENABLED) || !values[KEY_ENABLED].let { it == true } || isEnabled()
    }

    private fun persistAttempt(decision: PinAttemptDecision): Boolean =
        persistState(decision.state)

    private fun clock(): PinAttemptClock = clockSource?.invoke() ?: PinAttemptClock(
        SystemClock.elapsedRealtime(), System.currentTimeMillis(), CooldownClock.bootCount(appContext),
    )

    private fun readAttemptState() = PinAttemptState(
        failedAttempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0).coerceAtLeast(0),
        lockoutUntilMillis = prefs.getLong(KEY_LOCKOUT_UNTIL, 0L).coerceAtLeast(0L),
        lockoutStartedWallMillis = prefs.getLong(KEY_LOCKOUT_STARTED_WALL, 0L).coerceAtLeast(0L),
        lockoutStartedElapsedMillis = prefs.getLong(KEY_LOCKOUT_STARTED_ELAPSED, -1L),
        lockoutUntilElapsedMillis = prefs.getLong(KEY_LOCKOUT_UNTIL_ELAPSED, -1L),
        lockoutBootCount = prefs.getInt(KEY_LOCKOUT_BOOT, -1),
    )

    private fun persistState(state: PinAttemptState): Boolean =
        prefs.edit()
            .putInt(KEY_FAILED_ATTEMPTS, state.failedAttempts)
            .putLong(KEY_LOCKOUT_UNTIL, state.lockoutUntilMillis)
            .putLong(KEY_LOCKOUT_STARTED_WALL, state.lockoutStartedWallMillis)
            .putLong(KEY_LOCKOUT_STARTED_ELAPSED, state.lockoutStartedElapsedMillis)
            .putLong(KEY_LOCKOUT_UNTIL_ELAPSED, state.lockoutUntilElapsedMillis)
            .putInt(KEY_LOCKOUT_BOOT, state.lockoutBootCount)
            .commit()

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun encode(value: ByteArray): String = Base64.encodeToString(value, Base64.NO_WRAP)

    private fun decode(value: String?): ByteArray? = value?.let {
        runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull()
    }

    companion object {
        const val MIN_PIN_LENGTH = 4
        const val MAX_PIN_LENGTH = 8
        private const val PREFS_NAME = "child_lock_private"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_SALT = "salt"
        private const val KEY_VERIFIER = "verifier"
        private const val KEY_ITERATIONS = "iterations"
        private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        private const val KEY_LOCKOUT_UNTIL = "lockout_until"
        private const val KEY_LOCKOUT_STARTED_WALL = "lockout_started_wall"
        private const val KEY_LOCKOUT_STARTED_ELAPSED = "lockout_started_elapsed"
        private const val KEY_LOCKOUT_UNTIL_ELAPSED = "lockout_until_elapsed"
        private const val KEY_LOCKOUT_BOOT = "lockout_boot"
        private const val KEY_BIOMETRIC_RECOVERY = "biometric_recovery"
        private const val SALT_BYTES = 24
        private const val KEY_BITS = 256
        private const val ITERATIONS = 210_000
        private val STORE_LOCK = Any()
    }
}
