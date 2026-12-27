package com.liuml.apptimelimiter.security

import android.content.SharedPreferences
import com.liuml.apptimelimiter.core.ClaimDecision
import com.liuml.apptimelimiter.core.ClaimLease
import com.liuml.apptimelimiter.core.ClaimLeasePolicy
import com.liuml.apptimelimiter.core.ControlRuntimeMachine
import com.liuml.apptimelimiter.core.ControlRuntimeState
import com.liuml.apptimelimiter.core.ControlSessionToken
import com.liuml.apptimelimiter.core.ControlSessionTokenPolicy
import org.json.JSONObject

/** Provider-only authority. One durable owner per package; no in-memory success before commit. */
class ControlRuntimeStore(private val prefs: SharedPreferences, private val bootCount: Int,
    private val database: ManagerControlDatabase? = null,
    private val elapsedClock: (() -> Long)? = if (database != null) ({ android.os.SystemClock.elapsedRealtime() }) else null) {
    constructor(database: ManagerControlDatabase, bootCount: Int,
        elapsedClock: () -> Long = { android.os.SystemClock.elapsedRealtime() }) :
        this(database.preferences(PREFS_NAME), bootCount, database, elapsedClock)
    data class Record(val token: ControlSessionToken, val incident: String, val state: ControlRuntimeState)

    private data class Lease(val pid: Int, val savedAtMillis: Long, val expiresAtMillis: Long) {
        fun ageMillis(now: Long): Long = (now - savedAtMillis).coerceAtLeast(0L)
        fun expired(now: Long): Boolean = now >= expiresAtMillis
    }

    /**
     * Lease view without the token: used by takeover decisions and by `claim_lease_state`
     * diagnostics, so a stuck slot can be identified from logcat alone.
     */
    private fun leaseInfo(packageName: String, now: Long): Lease? = runCatching {
        val json = JSONObject(prefs.getString(packageName, null) ?: return null)
        if (bootCount < 0 || json.getInt("boot") != bootCount) return null
        Lease(json.optInt("pid", -1), json.getLong("saved"), json.getLong("expires"))
    }.getOrNull()

    fun leaseState(packageName: String, now: Long): String {
        val lease = leaseInfo(packageName, now) ?: return "slot=$packageName state=absent"
        return "slot=$packageName state=held holder_pid=${lease.pid} " +
            "age_ms=${lease.ageMillis(now)} expired=${lease.expired(now)}"
    }

    // Production never acquires the legacy preferences monitor while holding/awaiting SQLite.
    // The complete read/modify/write operation belongs to one DB transaction, including pruning.
    private inline fun <T> authority(crossinline block: () -> T): T =
        if (database != null) database.transaction { block() } else synchronized(lock) { block() }

    fun read(token: ControlSessionToken, now: Long): Record? = authority {
        // A caller's timestamp can predate another writer while this call waits for the DB lock.
        // Sample the authority clock only after serialization; retain explicit time for SP compatibility.
        val transactionNow = elapsedClock?.invoke() ?: now
        readCurrent(token.packageName, transactionNow)?.takeIf { it.token == token }
    }

    fun claim(token: ControlSessionToken, incident: String, now: Long, replaceSession: Boolean = false): Record? = authority {
        val transactionNow = elapsedClock?.invoke() ?: now
        if (database == null && prefs in poisoned) return@authority null
        if (!ControlSessionTokenPolicy.isStructurallyValid(token) || incident.isBlank() || incident.length > 240 || bootCount < 0) return@authority null
        val old = readCurrent(token.packageName, transactionNow)
        if (old != null && old.state != ControlRuntimeState.CANCELLED) {
            // An existing event owns this session, including PIN and ad handoffs.
            if (old.token == token) return@authority if (save(old, transactionNow)) old else null
            if (old.token.ruleVersion == token.ruleVersion && old.token.groupVersion == token.groupVersion &&
                old.token.groupId == token.groupId && old.token.modeGeneration == token.modeGeneration &&
                old.token.protectionMode == token.protectionMode && !replaceSession) {
                // The owner may be gone without releasing: the manager process was force-stopped
                // while its page held the lease, and the restart produces a new pid. A fresh
                // session of the same restriction must be able to take over, otherwise the target
                // app is silently closed on every reopen until the ten-minute lease runs out.
                val lease = leaseInfo(token.packageName, transactionNow)
                val decision = ClaimLeasePolicy.decide(
                    lease = lease?.let { ClaimLease(it.pid, it.savedAtMillis, bootCount) },
                    currentPid = android.os.Process.myPid(),
                    nowElapsedMillis = transactionNow,
                    currentBootCount = bootCount,
                )
                if (decision == ClaimDecision.Suppress) return@authority null
                android.util.Log.w(
                    "ControlRuntimeStore",
                    "claim_takeover slot=${token.packageName} previous_pid=${lease?.pid ?: -1} " +
                        "age_ms=${lease?.ageMillis(transactionNow) ?: -1} expired=${lease?.expired(transactionNow) ?: true}",
                )
            }
        }
        if (!prefs.contains(token.packageName) && prefs.all.size >= 128) {
            val editor = prefs.edit()
            prefs.all.keys.filter { readCurrent(it, transactionNow) == null }.forEach(editor::remove)
            if (!editor.commit()) { poisoned.add(prefs); return@authority null }
            if (prefs.all.size >= 128) return@authority null
        }
        val machine = ControlRuntimeMachine(incident, token)
        if (!machine.transition(ControlRuntimeState.LIMIT_CLAIMED, token)) return@authority null
        val record = Record(token, incident, machine.state())
        if (save(record, transactionNow)) record else null
    }

    fun adoptSessionForIncident(token: ControlSessionToken, incident: String, now: Long): Record? = authority {
        val transactionNow = elapsedClock?.invoke() ?: now
        if (database == null && prefs in poisoned) return@authority null
        if (!ControlSessionTokenPolicy.isStructurallyValid(token) || incident.isBlank() ||
            incident.length > 240 || bootCount < 0) return@authority null
        val old = readCurrent(token.packageName, transactionNow) ?: return@authority null
        if (old.state == ControlRuntimeState.CANCELLED ||
            !ControlSessionTokenPolicy.canAdoptSessionForIncident(
                old.token,
                old.incident,
                token,
                incident,
            )
        ) return@authority null
        val adopted = old.copy(token = token)
        if (save(adopted, transactionNow)) adopted else null
    }

    fun transition(token: ControlSessionToken, incident: String, next: ControlRuntimeState, now: Long): Boolean = authority {
        val transactionNow = elapsedClock?.invoke() ?: now
        val old = readCurrent(token.packageName, transactionNow)?.takeIf { it.token == token } ?: return@authority false
        if (old.incident != incident) return@authority false
        val machine = ControlRuntimeMachine(incident, token, old.state)
        if (!machine.transition(next, token)) return@authority false
        if (old.state == next) return@authority true
        save(old.copy(state = machine.state()), transactionNow)
    }

    /** Re-enter the restriction only for its exact owner after authority confirms no live allowance. */
    fun reenterRestrictionAfterOverride(
        token: ControlSessionToken,
        incident: String,
        now: Long,
        allowanceExists: Boolean?,
    ): Boolean = authority {
        if (allowanceExists != false) return@authority false
        val current = read(token, now) ?: return@authority false
        if (current.incident != incident || current.state != ControlRuntimeState.OVERRIDE_ACTIVE)
            return@authority false
        transition(token, incident, ControlRuntimeState.EXECUTING_RESTRICTION, now)
    }

    private fun readCurrent(pkg: String, now: Long): Record? = runCatching {
        if (database == null && prefs in poisoned) return null
        val json = JSONObject(prefs.getString(pkg, null) ?: return null)
        if (bootCount < 0 || json.getInt("boot") != bootCount || now < json.getLong("saved") || now >= json.getLong("expires")) return null
        val token = ControlSessionToken(pkg, json.getString("group"), json.getString("session"),
            json.getLong("rule"), json.getLong("groupVersion"),
            com.liuml.apptimelimiter.data.ProtectionMode.valueOf(json.getString("mode")),
            json.getLong("generation"), json.getLong("foregroundGeneration"))
        Record(token, json.getString("incident"), ControlRuntimeState.valueOf(json.getString("state")))
    }.getOrElse { if (database != null) throw it else null }

    private fun save(record: Record, now: Long): Boolean = runCatching {
        val t = record.token
        val json = JSONObject().put("boot", bootCount).put("saved", now).put("expires", now + LEASE_MILLIS)
            .put("pid", android.os.Process.myPid())
            .put("group", t.groupId).put("session", t.sessionId).put("rule", t.ruleVersion)
            .put("groupVersion", t.groupVersion).put("mode", t.protectionMode.name).put("generation", t.modeGeneration)
            .put("foregroundGeneration", t.foregroundGeneration)
            .put("incident", record.incident).put("state", record.state.name)
        val previous = prefs.getString(t.packageName, null)
        if (database != null) return database.transaction {
            check(prefs.edit().putString(t.packageName, json.toString()).commit())
            if (previous == null || JSONObject(previous).optString("state") != record.state.name ||
                JSONObject(previous).optString("incident") != record.incident) {
                database.emit(t.packageName, record.incident,
                    RuntimeDiagnosticStage.valueOf(record.state.name))
            }
            true
        }
        if (prefs.edit().putString(t.packageName, json.toString()).commit()) true else {
            poisoned.add(prefs)
            // SharedPreferences changes its memory map even when disk commit returns false.
            runCatching { prefs.edit().putString(t.packageName, previous).commit() }
            false
        }
    }.getOrElse { if (database != null) throw it else { poisoned.add(prefs); false } }

    companion object {
        const val PREFS_NAME = "control_runtime_private_v1"
        // UI ownership lease is distinct from the two-minute PIN reservation deadline.
        const val LEASE_MILLIS = 600_000L
        private val lock = Any()
        private val poisoned = java.util.Collections.newSetFromMap(java.util.WeakHashMap<SharedPreferences, Boolean>())
    }
}
