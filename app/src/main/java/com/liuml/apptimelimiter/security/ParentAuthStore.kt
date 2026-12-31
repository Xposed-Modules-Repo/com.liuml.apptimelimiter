package com.liuml.apptimelimiter.security

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import com.liuml.apptimelimiter.core.TemporaryOverrideIdentity
import com.liuml.apptimelimiter.core.TemporaryParentOverride
import com.liuml.apptimelimiter.core.TemporaryParentOverridePolicy
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

enum class ParentAuthStatus {
    WAITING,
    VERIFIED_WAITING_AD,
    AD_REWARDED,
    GRANTED,
    DENIED,
    TIMED_OUT,
    INVALID,
}

data class ParentAuthChallenge(
    val token: String,
    val identity: TemporaryOverrideIdentity,
    val incidentId: String,
    val reason: String,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
    val uiConsumed: Boolean = false,
    val status: ParentAuthStatus = ParentAuthStatus.WAITING,
    val createdAtElapsedMillis: Long = 0L,
    val expiresAtElapsedMillis: Long = 0L,
    internal val taskCallerUid: Int? = null,
)

data class ParentAuthCompletion(
    val challenge: ParentAuthChallenge,
    val parentOverride: TemporaryParentOverride?,
)

/** Process-private authority shared by RuleProvider and Time Stop's secure PIN activity. */
object ParentAuthStore {
    const val CHALLENGE_LIFETIME_MILLIS = 30_000L
    private const val ACTIVATION_LIFETIME_MILLIS = 2 * 60_000L
    private const val MAX_RECORDS = 64
    private const val PREFS_NAME = "parent_auth_runtime"
    private const val KEY_OVERRIDES = "temporary_overrides_v1"
    private const val KEY_REQUEST_DAYS = "unlock_requests_by_day"
    private const val KEY_REQUEST_START_DAY = "unlock_requests_started_day"
    private const val KEY_STORAGE_PROBE = "storage_probe_millis"
    private const val JSON_ITEMS = "items"
    private const val JSON_SAVED_WALL_MILLIS = "saved_wall_millis"
    private const val JSON_SAVED_ELAPSED_MILLIS = "saved_elapsed_millis"
    private const val MAX_CLOCK_DELTA_MILLIS = 15_000L
    private val challenges = linkedMapOf<String, ParentAuthChallenge>()
    private val overrides = linkedMapOf<String, TemporaryParentOverride>()
    private var persistentPrefs: SharedPreferences? = null
    private var database: ManagerControlDatabase? = null
    private var storageHealthy = true
    private var dailyDay = ""
    private var dailyCount = 0
    private val quotaByDay = linkedMapOf<String, Int>()
    // 账本只读统计：申请/批准的按日计数，与配额语义互不影响（见 ParentAuthLedgerPolicy）。
    private val requestsByDay = linkedMapOf<String, Int>()
    private var requestsStartDay = ""
    private var bootCount = -1
    private val completedReceipts = linkedSetOf<String>()

    private fun receipt(token: String): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(token.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    const val DEFAULT_DAILY_LIMIT = 3
    private const val KEY_DAILY_LIMIT = "daily_unlock_limit"
    private const val KEY_NO_AD_MIGRATION = "no_ad_quota_migrated_v1"
    private var testDailyLimit = DEFAULT_DAILY_LIMIT

    @Synchronized
    fun dailyLimit(): Int = persistentPrefs?.getInt(KEY_DAILY_LIMIT, DEFAULT_DAILY_LIMIT)
        ?.coerceIn(0, 50) ?: testDailyLimit

    @Synchronized
    fun setDailyLimit(value: Int): Boolean {
        if (value !in 0..50 || !storageHealthy) return false
        val prefs = persistentPrefs
        if (prefs == null) return false
        return runCatching { database!!.transaction {
            check(prefs.edit().putInt(KEY_DAILY_LIMIT, value).commit())
            true
        } }.getOrDefault(false)
    }

    @Synchronized
    internal fun setDailyLimitForTests(value: Int): Boolean {
        if (value !in 0..50) return false
        testDailyLimit = value
        return true
    }

    @Synchronized
    fun quotaExhausted(nowMillis: Long, nowElapsedMillis: Long, excluding: String? = null): Boolean {
        if (!storageHealthy) return true
        val day = dayAt(nowMillis)
        val used = quotaByDay[day] ?: if (dailyDay == day) dailyCount else 0
        val reserved = overrides.entries.count { (key, value) ->
            key != excluding && value.pendingQuotaDay == day && value.pendingDurationMillis > 0L &&
                nowElapsedMillis in value.grantedAtElapsedMillis until value.expiresAtElapsedMillis
        }
        return used.toLong() + reserved >= dailyLimit()
    }

    /** Null means the durable authority is unavailable. */
    @Synchronized
    fun quotaAvailableForNewChallenge(nowMillis: Long, nowElapsedMillis: Long): Boolean? =
        if (!storageHealthy || database == null) null else !quotaExhausted(nowMillis, nowElapsedMillis)

    /** Retire the ended attempt before the exact same incident can issue a new challenge. */
    @Synchronized
    fun retireChallengesForEndedOverride(identity: TemporaryOverrideIdentity, incident: String) {
        check(database?.hasTransaction() == true)
        challenges.replaceAll { _, challenge ->
            if (challenge.identity == identity && challenge.incidentId == incident)
                challenge.copy(status = ParentAuthStatus.INVALID)
            else challenge
        }
    }

    @Synchronized
    fun usedToday(nowMillis: Long): Int = quotaByDay[dayAt(nowMillis)]
        ?: if (dailyDay == dayAt(nowMillis)) dailyCount else 0

    /** One transaction preserves active grants, cancels legacy pending work and seeds the quota. */
    @Synchronized
    internal fun migrateNoAds(nowMillis: Long, historicalCount: Int) {
        if (persistentPrefs?.getBoolean(KEY_NO_AD_MIGRATION, false) == true) return
        atomicOperation({ true }) {
            val day = dayAt(nowMillis)
            quotaByDay[day] = maxOf(usedToday(nowMillis), historicalCount.coerceAtLeast(0))
            if (day >= dailyDay) { dailyDay = day; dailyCount = quotaByDay.getValue(day) }
            overrides.entries.removeAll { it.value.pendingDurationMillis > 0L }
            challenges.clear()
            check(persistOverrides())
            check(persistentPrefs!!.edit().putBoolean(KEY_NO_AD_MIGRATION, true).commit())
        }
    }

    private fun countActivatedQuota(day: String) {
        if (day.isBlank()) return
        quotaByDay[day] = ((quotaByDay[day] ?: if (dailyDay == day) dailyCount else 0).toLong() + 1L)
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        while (quotaByDay.size > 400) quotaByDay.remove(quotaByDay.keys.minOrNull())
        if (day < dailyDay) return
        dailyCount = if (dailyDay == day)
            (dailyCount.toLong() + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else 1
        dailyDay = day
    }

    /**
     * 记一次“申请解锁”。只影响只读账本，不参与每日上限。
     * 起点只在第一次写入（或出现更早日期）时前移，用来区分“确实 0 次”与“这份安装没记录过”。
     */
    private fun recordUnlockRequest(day: String) {
        if (day.isBlank()) return
        requestsByDay[day] = ((requestsByDay[day] ?: 0).toLong() + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        while (requestsByDay.size > 400) requestsByDay.remove(requestsByDay.keys.minOrNull() ?: break)
        if (requestsStartDay.isBlank() || day < requestsStartDay) requestsStartDay = day
    }

    private fun dayAt(nowMillis: Long): String = java.time.Instant.ofEpochMilli(nowMillis)
        .atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()

    /** Challenges, consumption, receipts and allowances share the runtime SQLite transaction. */
    @Synchronized
    fun initialize(context: Context) {
        if (persistentPrefs != null) {
            if (!storageHealthy && reprobeStorage()) return
            check(storageHealthy) { "parent_auth_storage_unavailable" }
            return
        }
        try {
            loadAuthority(ManagerControlDatabase.get(context), android.provider.Settings.Global.getInt(
                context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1))
            if (!persistentPrefs!!.getBoolean(KEY_NO_AD_MIGRATION, false)) {
                val history = com.liuml.apptimelimiter.statistics.UsageStatsRepository(context)
                    .allParentUnlocksForDay(java.time.LocalDate.now())
                migrateNoAds(System.currentTimeMillis(), history)
            }
        } catch (failure: Exception) {
            discardFailedRestore()
            throw IllegalStateException("parent_auth_restore_failed", failure)
        }
    }

    @Synchronized internal fun initializeForTests(db: ManagerControlDatabase, boot: Int) {
        resetForTests()
        try { loadAuthority(db, boot) } catch (failure: Exception) {
            discardFailedRestore()
            throw IllegalStateException("parent_auth_restore_failed", failure)
        }
    }

    private fun loadAuthority(db: ManagerControlDatabase, boot: Int) {
        challenges.clear(); overrides.clear(); completedReceipts.clear(); quotaByDay.clear()
        storageHealthy = false
        database = db
        persistentPrefs = db.preferences(PREFS_NAME)
        bootCount = boot
        db.transaction {
            dailyDay = persistentPrefs!!.getString("quota_day", "").orEmpty()
            if (dailyDay.isNotBlank()) check(java.time.LocalDate.parse(dailyDay).toString() == dailyDay) { "invalid_parent_quota_day" }
            dailyCount = persistentPrefs!!.getInt("quota_count", 0)
            check(dailyCount >= 0) { "invalid_parent_quota_count" }
            val receipts = persistentPrefs!!.getStringSet("completed_receipts", emptySet()).orEmpty()
            check(receipts.size <= MAX_RECORDS && receipts.all { it.matches(Regex("[0-9a-f]{64}")) }) { "invalid_parent_receipts" }
            completedReceipts.addAll(receipts)
            restoreOverrides()
        }
        storageHealthy = true
    }

    private fun discardFailedRestore() {
        challenges.clear(); overrides.clear(); completedReceipts.clear(); quotaByDay.clear()
        requestsByDay.clear(); requestsStartDay = ""
        dailyDay = ""; dailyCount = 0
        persistentPrefs = null // A later initialize must retry, never accept a half-loaded store.
        storageHealthy = false
    }

    /**
     * A single failed commit used to disable the authority for the rest of the process: every
     * provider call threw `parent_auth_storage_unavailable` and AuthorityStartup.retry() could
     * never succeed. One probe turns a transient failure (full disk, one rejected commit) back
     * into a working authority without accepting half-written state: memory was rolled back to
     * the last successful commit, so a successful probe proves memory and disk agree again.
     */
    private fun reprobeStorage(): Boolean {
        val prefs = persistentPrefs ?: return false
        val writable = runCatching {
            prefs.edit().putLong(KEY_STORAGE_PROBE, System.currentTimeMillis()).commit()
        }.getOrDefault(false)
        if (!writable) return false
        storageHealthy = true
        return true
    }

    /** Provider operation boundary: reject/exception rolls back both SQLite and working maps. */
    @Synchronized
    internal fun <T> atomicOperation(success: (T) -> Boolean, block: () -> T): T {
        val db = checkNotNull(database) { "Parent auth authority not initialized" }
        val oldChallenges = challenges.toMap()
        val oldOverrides = overrides.toMap()
        val oldReceipts = completedReceipts.toSet()
        val oldDay = dailyDay
        val oldCount = dailyCount
        val oldQuotas = quotaByDay.toMap()
        val oldRequests = requestsByDay.toMap()
        val oldRequestStart = requestsStartDay
        val oldHealthy = storageHealthy
        var rejected: T? = null
        try {
            return db.transaction {
                check(storageHealthy)
                val result = block()
                if (!success(result)) { rejected = result; throw RejectedOperation() }
                check(storageHealthy) { "Parent authority write failed" }
                // Keep queries transaction-consistent without rewriting the full authority JSON.
                // Values are immutable data classes; snapshots also cover pruning and quota rollover.
                if (challenges != oldChallenges || overrides != oldOverrides ||
                    completedReceipts != oldReceipts || quotaByDay != oldQuotas ||
                    requestsByDay != oldRequests || requestsStartDay != oldRequestStart ||
                    dailyDay != oldDay || dailyCount != oldCount) {
                    check(persistOverrides()) { "Parent authority write failed" }
                }
                result
            }
        } catch (failure: Throwable) {
            challenges.clear(); challenges.putAll(oldChallenges)
            overrides.clear(); overrides.putAll(oldOverrides)
            completedReceipts.clear(); completedReceipts.addAll(oldReceipts)
            dailyDay = oldDay; dailyCount = oldCount; storageHealthy = oldHealthy
            quotaByDay.clear(); quotaByDay.putAll(oldQuotas)
            requestsByDay.clear(); requestsByDay.putAll(oldRequests)
            requestsStartDay = oldRequestStart
            if (failure is RejectedOperation) {
                @Suppress("UNCHECKED_CAST")
                return rejected as T
            }
            throw failure
        }
    }

    private class RejectedOperation : RuntimeException()

    private fun event(challenge: ParentAuthChallenge, stage: RuntimeDiagnosticStage) {
        database?.emit(challenge.identity.packageName, challenge.incidentId, stage,
            if (challenge.status == ParentAuthStatus.DENIED) RuntimeDiagnosticResult.DENIED else RuntimeDiagnosticResult.ACCEPTED,
            if (stage == RuntimeDiagnosticStage.PIN_TIMEOUT) RuntimeDiagnosticReason.EXPIRED else RuntimeDiagnosticReason.NONE)
    }

    @Synchronized
    fun issue(
        token: String,
        identity: TemporaryOverrideIdentity,
        incidentId: String,
        reason: String,
        nowMillis: Long,
        taskCallerUid: Int? = null,
    ): ParentAuthChallenge {
        if (database?.hasTransaction() == false) return atomicOperation({ true }) {
            issue(token, identity, incidentId, reason, nowMillis, taskCallerUid)
        }
        prune(nowMillis)
        challenges.entries.toList().forEach { (existingToken, existing) ->
            if (
                existing.status == ParentAuthStatus.WAITING &&
                existing.identity.packageName == identity.packageName &&
                existing.identity.processSessionId == identity.processSessionId
            ) {
                challenges[existingToken] = existing.copy(status = ParentAuthStatus.INVALID)
            }
        }
        val challenge = ParentAuthChallenge(
            token = token,
            identity = identity,
            incidentId = incidentId,
            reason = reason,
            createdAtMillis = nowMillis,
            expiresAtMillis = safeAdd(nowMillis, CHALLENGE_LIFETIME_MILLIS),
            createdAtElapsedMillis = if (database != null) SystemClock.elapsedRealtime() else 0L,
            expiresAtElapsedMillis = if (database != null) safeAdd(SystemClock.elapsedRealtime(), CHALLENGE_LIFETIME_MILLIS) else 0L,
            taskCallerUid = taskCallerUid,
        )
        challenges[token] = challenge
        while (challenges.size > MAX_RECORDS) challenges.remove(challenges.keys.first())
        recordUnlockRequest(dayAt(nowMillis))
        event(challenge, RuntimeDiagnosticStage.PIN_ISSUED)
        return challenge
    }

    @Synchronized
    fun consumeForUi(token: String, nowMillis: Long): ParentAuthChallenge? =
        consumeForUi(token, nowMillis, null)

    @Synchronized
    internal fun consumeForUi(
        token: String,
        nowMillis: Long,
        taskCaller: ParentAuthTaskEntryPolicy.Caller?,
        isTaskIdentityCurrent: (ParentAuthChallenge) -> Boolean = { false },
    ): ParentAuthChallenge? {
        if (database?.hasTransaction() == false) return atomicOperation({ it != null }) {
            consumeForUi(token, nowMillis, taskCaller, isTaskIdentityCurrent)
        }
        prune(nowMillis)
        val existing = challenges[token] ?: return null
        if (existing.uiConsumed || existing.status != ParentAuthStatus.WAITING) return null
        if (!ParentAuthTaskEntryPolicy.permitsConsumption(existing.taskCallerUid, existing.identity.packageName, taskCaller)) return null
        if (taskCaller != null && !isTaskIdentityCurrent(existing)) return null
        val consumed = existing.copy(uiConsumed = true)
        challenges[token] = consumed
        event(consumed, RuntimeDiagnosticStage.PIN_CONSUMED)
        return consumed
    }

    @Synchronized
    fun complete(
        token: String,
        granted: Boolean,
        durationMillis: Long,
        nowMillis: Long,
        nowElapsedMillis: Long,
        deferActivation: Boolean = false,
        isIdentityCurrent: (TemporaryOverrideIdentity) -> Boolean = { true },
    ): ParentAuthCompletion? {
        if (database?.hasTransaction() == false) return atomicOperation({ it != null }) {
            complete(token, granted, durationMillis, nowMillis, nowElapsedMillis, deferActivation, isIdentityCurrent)
        }
        if (!storageHealthy) return null
        prune(nowMillis)
        if (receipt(token) in completedReceipts) {
            val previous = challenges[token] ?: return null
            if (!granted || previous.status != ParentAuthStatus.GRANTED) return null
            val allowance = overrides[overrideKey(previous.identity)] ?: return null
            if (!TemporaryParentOverridePolicy.isValid(allowance, previous.identity, true, nowElapsedMillis)) return null
            if (!isIdentityCurrent(previous.identity)) return null
            return ParentAuthCompletion(previous, allowance)
        }
        val existing = challenges[token] ?: return null
        if (!granted && existing.uiConsumed && existing.status == ParentAuthStatus.DENIED)
            return ParentAuthCompletion(existing, null)
        if (!existing.uiConsumed || !existing.status.allowsCompletion(granted)) return null
        if (granted && quotaExhausted(nowMillis, nowElapsedMillis)) return null
        if (granted && !isIdentityCurrent(existing.identity)) {
            challenges[token] = existing.copy(status = ParentAuthStatus.INVALID)
            return null
        }
        val status = if (granted) ParentAuthStatus.GRANTED else ParentAuthStatus.DENIED
        val completed = existing.copy(status = status)
        challenges[token] = completed
        val parentOverride = if (granted) {
            val previousOverrides = overrides.toMap()
            val previousDay = dailyDay
            val previousCount = dailyCount
            val previousReceipts = completedReceipts.toSet()
            completedReceipts.add(receipt(token))
            while (completedReceipts.size > MAX_RECORDS) completedReceipts.remove(completedReceipts.first())
            if (!deferActivation) countActivatedQuota(dayAt(nowMillis))
            val created = TemporaryParentOverride(
                identity = existing.identity,
                grantedAtElapsedMillis = nowElapsedMillis,
                expiresAtElapsedMillis = safeAdd(nowElapsedMillis,
                    if (deferActivation) ACTIVATION_LIFETIME_MILLIS else durationMillis.coerceAtLeast(1L)),
                pendingDurationMillis = if (deferActivation) durationMillis.coerceIn(1L, 3_600_000L) else 0L,
                pendingQuotaDay = if (deferActivation) dayAt(nowMillis) else "",
                activationBinding = if (deferActivation) java.util.UUID.randomUUID().toString() else "",
            )
            overrides[overrideKey(existing.identity)] = created
            while (overrides.size > MAX_RECORDS) overrides.remove(overrides.keys.first())
            if (!persistOverrides()) {
                overrides.clear()
                overrides.putAll(previousOverrides)
                dailyDay = previousDay
                dailyCount = previousCount
                completedReceipts.clear()
                completedReceipts.addAll(previousReceipts)
                challenges[token] = existing
                return null
            }
            created
        } else {
            null
        }
        event(completed, RuntimeDiagnosticStage.PIN_COMPLETED)
        return ParentAuthCompletion(completed, parentOverride)
    }

    @Synchronized
    fun timeout(token: String, nowMillis: Long): ParentAuthChallenge? {
        if (database?.hasTransaction() == false) return atomicOperation({ it != null }) { timeout(token, nowMillis) }
        val existing = challenges[token] ?: return null
        if (existing.status != ParentAuthStatus.WAITING &&
            existing.status != ParentAuthStatus.VERIFIED_WAITING_AD &&
            existing.status != ParentAuthStatus.AD_REWARDED
        ) return existing
        val timedOut = existing.copy(status = ParentAuthStatus.TIMED_OUT)
        challenges[token] = timedOut
        event(timedOut, RuntimeDiagnosticStage.PIN_TIMEOUT)
        prune(nowMillis)
        return timedOut
    }

    @Synchronized
    fun status(token: String, packageName: String, sessionId: String, nowMillis: Long): ParentAuthStatus {
        if (database?.hasTransaction() == false) return atomicOperation({ true }) { status(token, packageName, sessionId, nowMillis) }
        prune(nowMillis)
        val challenge = challenges[token] ?: return ParentAuthStatus.INVALID
        if (
            challenge.identity.packageName != packageName ||
            challenge.identity.processSessionId != sessionId
        ) return ParentAuthStatus.INVALID
        return challenge.status
    }

    @Synchronized
    fun challenge(token: String): ParentAuthChallenge? = challenges[token]

    @Synchronized
    fun pendingOverride(identity: TemporaryOverrideIdentity, nowElapsedMillis: Long): TemporaryParentOverride? =
        overrides[overrideKey(identity)]?.takeIf {
            storageHealthy && it.pendingDurationMillis > 0L && it.identity.processSessionId == identity.processSessionId &&
                TemporaryParentOverridePolicy.isValid(it, identity, true, nowElapsedMillis)
        }

    /** Read-only: neither a query nor an old Hook's activation hint may spend a reservation. */
    @Synchronized
    fun getOverride(
        identity: TemporaryOverrideIdentity,
        screenInteractive: Boolean,
        nowMillis: Long,
        nowElapsedMillis: Long,
        activate: Boolean = false,
    ): TemporaryParentOverride? {
        if (!storageHealthy) return null
        val granted = overrides[overrideKey(identity)] ?: return null
        val valid = TemporaryParentOverridePolicy.isValid(
            granted,
            identity,
            screenInteractive,
            nowElapsedMillis,
        )
        if (!valid || granted.pendingDurationMillis > 0L) return null
        return granted
    }

    /** Called only after the Provider independently verifies foreground evidence. */
    @Synchronized
    fun activateOverride(
        identity: TemporaryOverrideIdentity,
        screenInteractive: Boolean,
        nowElapsedMillis: Long,
        foregroundVerified: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
    ): TemporaryParentOverride? {
        if (database?.hasTransaction() == false) return atomicOperation({ it != null }) {
            activateOverride(identity, screenInteractive, nowElapsedMillis, foregroundVerified, nowMillis)
        }
        if (!storageHealthy || !foregroundVerified || !screenInteractive) return null
        val granted = overrides[overrideKey(identity)] ?: return null
        if (!TemporaryParentOverridePolicy.isValid(granted, identity, true, nowElapsedMillis)) return null
        if (granted.pendingDurationMillis > 0L) {
            if (granted.identity.processSessionId != identity.processSessionId) return null
            val previousDay = dailyDay
            val previousCount = dailyCount
            if (quotaExhausted(nowMillis, nowElapsedMillis, overrideKey(identity))) return null
            countActivatedQuota(dayAt(nowMillis))
            val challenge = challenges.values.lastOrNull { it.identity == granted.identity && it.status == ParentAuthStatus.GRANTED }
            database?.enqueuePinStatistic(identity.packageName,
                receipt(challenge?.token ?: "${overrideKey(identity)}|${granted.grantedAtElapsedMillis}"), dayAt(nowMillis))
            val activated = granted.copy(grantedAtElapsedMillis = nowElapsedMillis,
                expiresAtElapsedMillis = safeAdd(nowElapsedMillis, granted.pendingDurationMillis),
                pendingDurationMillis = 0L, pendingQuotaDay = "")
            overrides[overrideKey(identity)] = activated
            if (!persistOverrides()) {
                overrides[overrideKey(identity)] = granted
                dailyDay = previousDay
                dailyCount = previousCount
                return null
            }
            database?.emit(identity.packageName, challenges.values.lastOrNull { it.identity == granted.identity }?.incidentId.orEmpty(),
                RuntimeDiagnosticStage.PIN_ACTIVATED)
            return activated
        }
        return granted
    }

    @Synchronized
    fun revoke(packageName: String, sessionId: String): Boolean {
        if (database?.hasTransaction() == false) return atomicOperation({ true }) { revoke(packageName, sessionId) }
        val removed = overrides.entries.removeAll { (_, override) ->
            override.identity.packageName == packageName &&
                override.identity.processSessionId == sessionId
        }
        if (removed) challenges.values.filter { it.identity.packageName == packageName &&
            it.identity.processSessionId == sessionId }.forEach { event(it, RuntimeDiagnosticStage.PIN_REVOKED) }
        return removed && persistOverrides()
    }

    @Synchronized
    fun hasAllowance(identity: TemporaryOverrideIdentity, nowElapsedMillis: Long): Boolean =
        overrides[overrideKey(identity)]?.let {
            storageHealthy && TemporaryParentOverridePolicy.isValid(it, identity, true, nowElapsedMillis)
        } == true

    /** A background observer has no target session. Unknown storage cannot authorize a stop. */
    @Synchronized
    fun hasPackageAllowance(
        packageName: String, rule: Long, group: Long, mode: Long, now: Long,
        requireConfirmedEnd: Boolean = false,
    ): Boolean? {
        if (!storageHealthy || database == null) return null
        var unknown = requireConfirmedEnd && now < 0L
        for (override in overrides.values) {
            val identity = override.identity
            if (identity.packageName != packageName || identity.ruleVersion != rule ||
                identity.groupVersion != group || identity.protectionModeGeneration != mode) continue
            if (TemporaryParentOverridePolicy.isValid(override, identity, true, now)) return true
            // A clock before the saved start cannot establish that a reservation has ended.
            if (requireConfirmedEnd && now < override.grantedAtElapsedMillis) unknown = true
        }
        return if (unknown) null else false
    }

    @Synchronized
    fun revokePackage(packageName: String) {
        if (database?.hasTransaction() == false) return atomicOperation({ true }) { revokePackage(packageName) }
        overrides.keys.filter { it.startsWith("$packageName|") }.forEach(overrides::remove)
        challenges.values.filter { it.identity.packageName == packageName }.forEach { event(it, RuntimeDiagnosticStage.PIN_REVOKED) }
        persistOverrides()
    }

    @Synchronized
    fun clear() {
        if (database == null) { challenges.clear(); overrides.clear(); return }
        atomicOperation({ true }) {
            challenges.values.forEach { event(it, RuntimeDiagnosticStage.PIN_CLEARED) }
            challenges.clear()
            overrides.clear()
            database?.preferences(ControlRuntimeStore.PREFS_NAME)?.edit()?.clear()?.commit()
        }
    }

    /** Isolates the in-memory authority for local JVM tests; never called by runtime code. */
    @Synchronized
    internal fun resetForTests() {
        challenges.clear()
        overrides.clear()
        completedReceipts.clear()
        dailyDay = ""
        dailyCount = 0
        quotaByDay.clear()
        requestsByDay.clear()
        requestsStartDay = ""
        persistentPrefs = null
        database = null
        storageHealthy = true
        bootCount = -1
        testDailyLimit = DEFAULT_DAILY_LIMIT
    }

    private fun prune(nowMillis: Long) {
        val expiredWaiting = challenges.values.filter {
            (it.expiresAtMillis <= nowMillis || nowMillis < it.createdAtMillis ||
                (it.expiresAtElapsedMillis > 0L && (SystemClock.elapsedRealtime() < it.createdAtElapsedMillis ||
                    SystemClock.elapsedRealtime() >= it.expiresAtElapsedMillis))) &&
                (it.status == ParentAuthStatus.WAITING ||
                    it.status == ParentAuthStatus.VERIFIED_WAITING_AD ||
                    it.status == ParentAuthStatus.AD_REWARDED)
        }
        expiredWaiting.forEach {
            challenges[it.token] = it.copy(status = ParentAuthStatus.TIMED_OUT)
            event(it, RuntimeDiagnosticStage.PIN_TIMEOUT)
        }
        challenges.entries.removeAll { (_, value) ->
            value.status != ParentAuthStatus.WAITING &&
                nowMillis - value.expiresAtMillis > CHALLENGE_LIFETIME_MILLIS
        }
    }

    private fun ParentAuthStatus.allowsCompletion(granted: Boolean): Boolean = when {
        !granted -> this == ParentAuthStatus.WAITING || this == ParentAuthStatus.VERIFIED_WAITING_AD
        else -> this == ParentAuthStatus.WAITING
    }

    private fun overrideKey(identity: TemporaryOverrideIdentity): String =
        "${identity.packageName}|${identity.ruleVersion}|${identity.groupVersion}|${identity.protectionModeGeneration}"

    /**
     * 账本是可重算的只读统计：读坏时按“未知”处理，绝不让它把授权存储判成不健康。
     * （`quota_by_day` 坏数据仍按原逻辑 fail-closed；账本不参与放行，容忍度更高。）
     */
    private fun restoreRequestLedger() {
        requestsByDay.clear()
        requestsStartDay = persistentPrefs?.getString(KEY_REQUEST_START_DAY, "").orEmpty()
        val raw = persistentPrefs?.getString(KEY_REQUEST_DAYS, null) ?: return
        if (raw.length > 32 * 1024) return
        runCatching {
            val days = JSONObject(raw)
            days.keys().asSequence().forEach { key ->
                if (ParentAuthLedgerPolicy.parseDay(key) != null) {
                    val count = days.optInt(key, 0)
                    if (count > 0) requestsByDay[key] = count
                }
            }
        }.onFailure { requestsByDay.clear() }
        while (requestsByDay.size > 400) requestsByDay.remove(requestsByDay.keys.minOrNull() ?: break)
    }

    /** 最近 31 天账本（只读、供设置页展示）。不触发额外 I/O：两个计数器都已在内存里。 */
    @Synchronized
    fun ledgerReport(today: java.time.LocalDate = java.time.LocalDate.now()): ParentAuthLedgerPolicy.Report =
        ParentAuthLedgerPolicy.report(today, requestsByDay, requestsStartDay, quotaByDay)

    private fun restoreOverrides() {
        quotaByDay.clear()
        if (dailyDay.isNotBlank()) quotaByDay[dailyDay] = dailyCount
        persistentPrefs?.getString("quota_by_day", null)?.let { raw ->
            quotaByDay.putAll(ParentQuotaRestorePolicy.decode(raw))
        }
        if (dailyDay.isNotBlank()) quotaByDay[dailyDay] = maxOf(dailyCount, quotaByDay[dailyDay] ?: 0)
        check(quotaByDay.size <= 400) { "invalid_parent_quotas" }
        restoreRequestLedger()
        val raw = persistentPrefs?.getString(KEY_OVERRIDES, null).orEmpty()
        if (raw.isBlank()) return
        check(raw.length <= 256 * 1024) { "invalid_parent_overrides" }
        val restored: List<TemporaryParentOverride> = runCatching {
            val root = JSONObject(raw)
            if (bootCount < 0 || root.optInt("boot_count", -2) != bootCount) return@runCatching emptyList<TemporaryParentOverride>()
            val savedWallMillis = root.optLong(JSON_SAVED_WALL_MILLIS, Long.MIN_VALUE)
            val savedElapsedMillis = root.optLong(JSON_SAVED_ELAPSED_MILLIS, Long.MIN_VALUE)
            val wallElapsedDelta = (System.currentTimeMillis() - savedWallMillis) -
                (SystemClock.elapsedRealtime() - savedElapsedMillis)
            if (
                savedWallMillis <= 0L || savedElapsedMillis < 0L ||
                SystemClock.elapsedRealtime() < savedElapsedMillis ||
                (bootCount < 0 && abs(wallElapsedDelta) > MAX_CLOCK_DELTA_MILLIS)
            ) {
                return@runCatching emptyList<TemporaryParentOverride>()
            }
            if (bootCount >= 0) root.optJSONArray("challenges")?.let { entries ->
                check(entries.length() <= MAX_RECORDS) { "invalid_parent_challenges" }
                for (index in 0 until entries.length()) {
                    val c = entries.getJSONObject(index)
                    val identity = TemporaryOverrideIdentity(c.getString("package"), c.getString("session"),
                        c.getLong("rule"), c.getLong("group"), c.getLong("mode"))
                    val challenge = ParentAuthChallenge(c.getString("token"), identity, c.getString("incident"),
                        c.getString("reason"), c.getLong("created"), c.getLong("expires"),
                        c.getBoolean("consumed"), ParentAuthStatus.valueOf(c.getString("status")),
                        c.optLong("created_elapsed", 0L), c.optLong("expires_elapsed", 0L),
                        if (c.has("task_caller_uid")) c.optInt("task_caller_uid", -1) else null)
                    // Wall-clock rollback must not extend a restored challenge.
                    if (System.currentTimeMillis() >= challenge.createdAtMillis &&
                        System.currentTimeMillis() < challenge.expiresAtMillis && abs(wallElapsedDelta) <= MAX_CLOCK_DELTA_MILLIS &&
                        SystemClock.elapsedRealtime() >= challenge.createdAtElapsedMillis &&
                        SystemClock.elapsedRealtime() < challenge.expiresAtElapsedMillis)
                        challenges[challenge.token] = challenge
                }
            }
            root.optJSONArray(JSON_ITEMS)?.let { encoded ->
                check(encoded.length() <= MAX_RECORDS) { "invalid_parent_overrides" }
                buildList<TemporaryParentOverride> {
                    for (index in 0 until encoded.length()) {
                        val value = encoded.optJSONObject(index) ?: continue
                        val identity = TemporaryOverrideIdentity(
                            packageName = value.optString("package"),
                            processSessionId = value.optString("session"),
                            ruleVersion = value.optLong("rule", Long.MIN_VALUE),
                            groupVersion = value.optLong("group", Long.MIN_VALUE),
                            protectionModeGeneration = value.optLong("mode", Long.MIN_VALUE),
                        )
                        val grantedAt = value.optLong("granted", Long.MIN_VALUE)
                        val expiresAt = value.optLong("expires", Long.MIN_VALUE)
                        if (
                            identity.packageName.isNotBlank() &&
                            identity.processSessionId.isNotBlank() &&
                            identity.ruleVersion != Long.MIN_VALUE &&
                            identity.groupVersion != Long.MIN_VALUE &&
                            identity.protectionModeGeneration != Long.MIN_VALUE &&
                            grantedAt >= 0L && expiresAt > grantedAt
                        ) {
                            val pendingDuration = value.optLong("pending_duration", 0L).coerceIn(0L, 3_600_000L)
                            add(TemporaryParentOverride(identity, grantedAt, expiresAt, pendingDuration,
                                value.optString("pending_quota_day", ""),
                                activationBinding = if (pendingDuration > 0L) java.util.UUID.randomUUID().toString() else ""))
                        }
                    }
                }
            } ?: emptyList<TemporaryParentOverride>()
        }.getOrThrow()
        restored.takeLast(MAX_RECORDS).forEach { override ->
            overrides[overrideKey(override.identity)] = override
        }
    }

    private fun persistOverrides(): Boolean = runCatching {
        if (!storageHealthy) return false
        val prefs = persistentPrefs ?: return true
        val encoded = JSONArray()
        overrides.values.toList().takeLast(MAX_RECORDS).forEach { override ->
            encoded.put(
                JSONObject()
                    .put("package", override.identity.packageName)
                    .put("session", override.identity.processSessionId)
                    .put("rule", override.identity.ruleVersion)
                    .put("group", override.identity.groupVersion)
                    .put("mode", override.identity.protectionModeGeneration)
                    .put("granted", override.grantedAtElapsedMillis)
                    .put("expires", override.expiresAtElapsedMillis)
                    .put("pending_duration", override.pendingDurationMillis)
                    .put("pending_quota_day", override.pendingQuotaDay),
            )
        }
        val root = JSONObject().apply {
            put("boot_count", bootCount)
            put(JSON_SAVED_WALL_MILLIS, System.currentTimeMillis())
            put(JSON_SAVED_ELAPSED_MILLIS, SystemClock.elapsedRealtime())
            put(JSON_ITEMS, encoded)
            put("challenges", JSONArray().apply {
                challenges.values.forEach { c -> put(JSONObject()
                    .put("token", c.token).put("package", c.identity.packageName)
                    .put("session", c.identity.processSessionId).put("rule", c.identity.ruleVersion)
                    .put("group", c.identity.groupVersion).put("mode", c.identity.protectionModeGeneration)
                    .put("incident", c.incidentId).put("reason", c.reason)
                    .put("created", c.createdAtMillis).put("expires", c.expiresAtMillis)
                    .put("created_elapsed", c.createdAtElapsedMillis).put("expires_elapsed", c.expiresAtElapsedMillis)
                    .put("task_caller_uid", c.taskCallerUid)
                    .put("consumed", c.uiConsumed).put("status", c.status.name)) }
            })
        }
        val saved = prefs.edit().putString(KEY_OVERRIDES, root.toString())
            .putString("quota_by_day", JSONObject(quotaByDay.toMap()).toString())
            .putString(KEY_REQUEST_DAYS, JSONObject(requestsByDay.toMap()).toString())
            .putString(KEY_REQUEST_START_DAY, requestsStartDay)
            .putStringSet("completed_receipts", completedReceipts.toSet())
            .putString("quota_day", dailyDay).putInt("quota_count", dailyCount).commit()
        if (!saved) storageHealthy = false
        saved
    }.getOrElse { storageHealthy = false; false }

    private fun safeAdd(left: Long, right: Long): Long =
        if (Long.MAX_VALUE - left < right) Long.MAX_VALUE else left + right
}

/** Parse all quota entries before publishing any of them to the authorization authority. */
internal object ParentQuotaRestorePolicy {
    fun decode(raw: String): Map<String, Int> {
        require(raw.length <= 32 * 1024) { "invalid_parent_quotas" }
        val days = JSONObject(raw)
        require(days.length() <= 400) { "invalid_parent_quotas" }
        return days.keys().asSequence().associateWith { day ->
            require(java.time.LocalDate.parse(day).toString() == day) { "invalid_parent_quota_day" }
            val count = days.get(day)
            require(count is Number && count.toLong() in 0..Int.MAX_VALUE.toLong() &&
                count.toDouble() == count.toLong().toDouble()) { "invalid_parent_quota_count" }
            count.toInt()
        }
    }
}
