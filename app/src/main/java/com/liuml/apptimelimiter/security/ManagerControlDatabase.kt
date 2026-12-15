package com.liuml.apptimelimiter.security

import android.content.Context
import android.util.Log
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.time.LocalDate
import com.liuml.apptimelimiter.core.DailyLaunchQuotaPolicy
import com.liuml.apptimelimiter.core.DailyGateCountPolicy
import com.liuml.apptimelimiter.core.ControlActionResult
import com.liuml.apptimelimiter.ipc.PreOpenGateStorageCodec
import com.liuml.apptimelimiter.core.PreOpenDecisionGatePolicy
import com.liuml.apptimelimiter.core.PreOpenGateTransactionPolicy as GatePolicy

data class RuntimeDiagnosticEvent(val id: Long, val eventKey: String, val packageName: String,
    val incidentId: String, val stage: String, val result: String, val reason: String, val wallMillis: Long)

enum class RuntimeDiagnosticStage { CLAIM, TRANSITION, PIN_ISSUED, PIN_CONSUMED, PIN_COMPLETED,
    PIN_WAITING_AD, PIN_REWARDED, PIN_TIMEOUT, PIN_ACTIVATED, PIN_REVOKED, PIN_CLEARED,
    EVALUATING, LIMIT_CLAIMED, WAITING_PARENT_AUTH, WAITING_AD, OVERRIDE_PENDING, OVERRIDE_ACTIVE,
    EXECUTING_RESTRICTION, RESTRICTION_VISIBLE, COOLDOWN_ACTIVE, CANCELLED }
enum class RuntimeDiagnosticResult { ACCEPTED, DENIED }
enum class RuntimeDiagnosticReason { NONE, EXPIRED, CANCELLED }

/** Manager-private authority. No PIN material and no writes to legacy preferences after migration. */
class ManagerControlDatabase internal constructor(context: Context, name: String = "manager_control_v1.db",
    migrationReady: () -> Boolean = {
        !com.liuml.apptimelimiter.BuildConfig.MODERN_XPOSED_ENABLED ||
            com.liuml.apptimelimiter.migration.MigrationCoordinator.get(context).canInitializeRepositories()
    },
    private val diagnosticsEnabled: () -> Boolean = {
        runCatching { com.liuml.apptimelimiter.data.RuleRepository(context).getGlobalSettings().diagnosticsEnabled }.getOrDefault(false)
    }) {
    // Must precede both repository-backed callbacks and opening/migrating the SQLite file.
    init { check(migrationReady()) { "Control database migration gate is closed" } }
    private val appContext = context.applicationContext
    // Created on the first corrupt read only: never opens the diagnostics file during construction.
    private val diagnostics by lazy { com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository(appContext) }
    /** 迁移来源的两个 namespace；顺序决定回收顺序（先可丢的租约，后含配额的授权）。 */
    private val legacyNamespaces = listOf(ControlRuntimeStore.PREFS_NAME, "parent_auth_runtime")
    private val helper = object : SQLiteOpenHelper(context, name, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE state (namespace TEXT NOT NULL, key TEXT NOT NULL, value TEXT NOT NULL, PRIMARY KEY(namespace,key))")
            db.execSQL("CREATE TABLE metadata (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("CREATE TABLE diagnostic_outbox (id INTEGER PRIMARY KEY AUTOINCREMENT, event_key TEXT NOT NULL UNIQUE, package_name TEXT NOT NULL, incident_id TEXT NOT NULL, stage TEXT NOT NULL, result TEXT NOT NULL, reason TEXT NOT NULL, wall_ms INTEGER NOT NULL)")
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = error("Unsupported control schema")
    }
    private val db get() = helper.writableDatabase
    @Volatile private var diagnosticsAllowed = diagnosticsEnabled()
    internal var beforeCommitForTests: (() -> Unit)? = null
    internal var beforeStateWriteForTests: ((String) -> Unit)? = null

    init {
        // Repository reads stay outside the SQLite lock, and only after the gate above.
        val legacyDay = java.time.LocalDate.now().toString()
        val legacyQuotaUsed = com.liuml.apptimelimiter.data.RuleRepository(context).legacyParentUnlockCount(legacyDay)
        var migratedNow = false
        transaction {
            val migrated = db.rawQuery("SELECT value FROM metadata WHERE key='legacy_import_v1'", null).use { it.moveToFirst() }
            if (!migrated) {
                listOf(ControlRuntimeStore.PREFS_NAME, "parent_auth_runtime").forEach { namespace ->
                    val editor = preferences(namespace).edit()
                    context.getSharedPreferences(namespace, Context.MODE_PRIVATE).all.forEach { (key, value) ->
                        when (value) {
                            is String -> editor.putString(key, value)
                            is Int -> editor.putInt(key, value)
                            is Long -> editor.putLong(key, value)
                            is Boolean -> editor.putBoolean(key, value)
                            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                        }
                    }
                    check(editor.commit())
                }
                val auth = preferences("parent_auth_runtime")
                if (auth.getString("quota_day", "").isNullOrBlank()) {
                    check(auth.edit().putString("quota_day", legacyDay).putInt("quota_count", legacyQuotaUsed).commit())
                }
                db.execSQL("INSERT INTO metadata VALUES('legacy_import_v1','1')")
                recordLegacyImportDigests()
                migratedNow = true
            }
        }
        // A4 §7.2：回收放在事务外执行——事务里删 SP 会把失败面放大到整个迁移。
        // 只在这两种情况下进入：
        // 1) 本次真的做过迁移（旧 SP 刚被灌进 DB，必须清掉，否则降级安装会被回填）；
        // 2) 指纹记录还没写过（升级上来的老用户：迁移早已完成但从未清理）。
        // 已经清干净的用户下次构造只多一条 metadata 查询，不会再打开两个 SP 文件。
        if (migratedNow || !legacyDigestRecorded()) {
            runCatching { reclaimLegacyPreferences() }
        }
    }

    /** 指纹记录是否存在：存在即说明清理已经跑过一轮，不必每次都打开旧 SP。 */
    private fun legacyDigestRecorded(): Boolean = runCatching {
        db.rawQuery("SELECT 1 FROM metadata WHERE key='legacy_import_v1_digest'", null).use { it.moveToFirst() }
    }.getOrDefault(false)


    private fun legacyDigests(): JSONObject = runCatching {
        db.rawQuery("SELECT value FROM metadata WHERE key='legacy_import_v1_digest'", null).use { c ->
            if (c.moveToFirst()) JSONObject(c.getString(0)) else JSONObject()
        }
    }.getOrDefault(JSONObject())

    /** 迁移事务内记录源指纹：清理时用它证明“迁走的字节确实进了 DB”。 */
    private fun recordLegacyImportDigests() {
        val out = JSONObject()
        legacyNamespaces.forEach { namespace ->
            val values = appContext.getSharedPreferences(namespace, Context.MODE_PRIVATE).all
            if (values.isNotEmpty()) out.put(namespace, LegacyPreferenceReclaimPolicy.digest(values))
        }
        db.execSQL("INSERT OR REPLACE INTO metadata(key,value) VALUES('legacy_import_v1_digest',?)", arrayOf<Any>(out.toString()))
    }

    /**
     * A4 §7.2：迁移完成后删除已迁走的旧 SP。
     *
     * 幂等、可重入：SP 已删或已空时直接跳过；指纹/内容任一不一致都保留文件并诊断。
     */
    private fun reclaimLegacyPreferences() {
        val digests = legacyDigests()
        legacyNamespaces.forEach { namespace ->
            runCatching { reclaimLegacyNamespace(namespace, digests) }
                .onFailure { error ->
                    reportLegacyCleanupFailure(namespace, "exception:" + error.javaClass.simpleName)
                }
        }
        // 两个命名空间都已经空了（或从未存在）时也要留一条记录，
        // 否则下一轮构造会重复进来做同样的空转检查。
        if (!legacyDigestRecorded()) {
            runCatching {
                db.execSQL("INSERT OR REPLACE INTO metadata(key,value) VALUES('legacy_import_v1_digest',?)", arrayOf<Any>("{}"))
            }
        }
    }

    private fun reclaimLegacyNamespace(namespace: String, digests: JSONObject) {
        val legacyPrefs = appContext.getSharedPreferences(namespace, Context.MODE_PRIVATE)
        val legacy = legacyPrefs.all
        if (legacy.isEmpty()) return
        val database = preferences(namespace).all
        val currentDigest = LegacyPreferenceReclaimPolicy.digest(legacy)
        val decision = LegacyPreferenceReclaimPolicy.decide(
            storedDigest = digests.optString(namespace, "").takeIf { it.isNotBlank() },
            currentDigest = currentDigest,
            legacyEmpty = false,
            databaseEmpty = database.isEmpty(),
            contentMatches = LegacyPreferenceReclaimPolicy.contentMatches(database, legacy),
        )
        when (decision) {
            LegacyPreferenceReclaimPolicy.Decision.NOTHING_TO_DO -> Unit
            LegacyPreferenceReclaimPolicy.Decision.RECLAIM -> {
                if (!legacyPrefs.edit().clear().commit()) {
                    reportLegacyCleanupFailure(namespace, "clear_failed")
                    return
                }
                if (!appContext.deleteSharedPreferences(namespace)) {
                    reportLegacyCleanupFailure(namespace, "delete_failed")
                    return
                }
                reportLegacyEvent(LegacyPreferenceReclaimPolicy.EVENT_RECLAIMED, "INFO", namespace, "reclaimed")
            }
            LegacyPreferenceReclaimPolicy.Decision.DIGEST_MISSING -> {
                // 旧版本升上来没有指纹：补写一份，本次不删，下次启动再校验一次。
                digests.put(namespace, currentDigest)
                db.execSQL("INSERT OR REPLACE INTO metadata(key,value) VALUES('legacy_import_v1_digest',?)", arrayOf<Any>(digests.toString()))
                reportLegacyEvent(LegacyPreferenceReclaimPolicy.EVENT_MIGRATION_INCOMPLETE, "WARN", namespace, "digest_backfilled")
            }
            LegacyPreferenceReclaimPolicy.Decision.DIGEST_MISMATCH ->
                reportLegacyEvent(LegacyPreferenceReclaimPolicy.EVENT_MIGRATION_INCOMPLETE, "WARN", namespace, "content_mismatch")
            LegacyPreferenceReclaimPolicy.Decision.DATABASE_EMPTY ->
                reportLegacyEvent(LegacyPreferenceReclaimPolicy.EVENT_MIGRATION_INCOMPLETE, "WARN", namespace, "database_empty")
        }
    }

    private fun reportLegacyCleanupFailure(namespace: String, reason: String) {
        reportLegacyEvent(LegacyPreferenceReclaimPolicy.EVENT_CLEANUP_FAILED, "WARN", namespace, reason)
    }

    private fun reportLegacyEvent(event: String, level: String, namespace: String, reason: String) {
        if (!diagnosticsAllowed) return
        runCatching {
            diagnostics.appendRateLimited(
                level = level,
                packageName = appContext.packageName,
                event = event,
                stateSignature = namespace,
                message = LegacyPreferenceReclaimPolicy.diagnosticMessage(namespace, reason),
            )
        }
    }

    /** Nested callers join the owner's transaction. Never publish success before endTransaction. */
    @Synchronized internal fun <T> transaction(block: () -> T): T {
        if (db.inTransaction()) return block()
        db.beginTransaction()
        try {
            val result = block()
            beforeCommitForTests?.invoke()
            db.setTransactionSuccessful()
            return result
        } finally { db.endTransaction() }
    }

    internal fun emit(packageName: String, incidentId: String, stage: RuntimeDiagnosticStage,
        result: RuntimeDiagnosticResult = RuntimeDiagnosticResult.ACCEPTED,
        reason: RuntimeDiagnosticReason = RuntimeDiagnosticReason.NONE) = transaction {
        if (!diagnosticsAllowed) return@transaction
        val incidentKey = com.liuml.apptimelimiter.diagnostics.DiagnosticTimelinePolicy.incidentKey(packageName, incidentId)
            ?: return@transaction
        var savepointCreated = false
        try {
            db.execSQL("SAVEPOINT diagnostic_write")
            savepointCreated = true
            // Bounded diagnostics, not authority: a local outbox fault must not deny a valid PIN.
            db.execSQL("DELETE FROM diagnostic_outbox WHERE id <= (SELECT MAX(id)-4095 FROM diagnostic_outbox)")
            db.execSQL("INSERT INTO diagnostic_outbox(event_key,package_name,incident_id,stage,result,reason,wall_ms) VALUES(?,?,?,?,?,?,?)",
                arrayOf<Any>(UUID.randomUUID().toString(), packageName, incidentKey, stage.name,
                    result.name, reason.name, System.currentTimeMillis()))
            db.execSQL("RELEASE SAVEPOINT diagnostic_write")
        } catch (error: android.database.SQLException) {
            if (savepointCreated) {
                // If rollback itself fails, propagate: the owner transaction can no longer be trusted.
                db.execSQL("ROLLBACK TO SAVEPOINT diagnostic_write")
                db.execSQL("RELEASE SAVEPOINT diagnostic_write")
            }
            android.util.Log.w("ManagerControlDatabase", "diagnostic_outbox_write_failed:${error.javaClass.simpleName}")
        }
    }

    /** Resolve repository settings BEFORE taking the SQLite monitor (never from emit). */
    fun refreshDiagnosticsSetting() { diagnosticsAllowed = diagnosticsEnabled() }

    fun pendingDiagnostics(limit: Int = 100): List<RuntimeDiagnosticEvent> {
        refreshDiagnosticsSetting()
        return transaction {
            if (!diagnosticsAllowed) {
                db.delete("diagnostic_outbox", null, null)
                return@transaction emptyList()
            }
            db.rawQuery("SELECT id,event_key,package_name,incident_id,stage,result,reason,wall_ms FROM diagnostic_outbox ORDER BY id LIMIT ?",
                arrayOf(limit.coerceIn(1, 500).toString())).use { c -> buildList {
                    while (c.moveToNext()) add(RuntimeDiagnosticEvent(c.getLong(0), c.getString(1), c.getString(2),
                        c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getLong(7)))
                } }
        }
    }

    /** Call only after the timeline consumer has committed eventKey-deduplicated rows. */
    fun acknowledgeDiagnostics(ids: List<Long>) = transaction {
        ids.distinct().forEach { db.delete("diagnostic_outbox", "id=?", arrayOf(it.toString())) }
    }

    /** Clear under the consumer's drain lock before clearing its timeline, preventing replay. */
    fun discardDiagnostics() = transaction { db.delete("diagnostic_outbox", null, null); Unit }

    internal fun enqueuePinStatistic(packageName: String, receipt: String, day: String) {
        check(hasTransaction())
        val prefs = preferences("pin_statistics_outbox")
        check(prefs.edit().putString(receipt, JSONObject().put("package", packageName).put("day", day).toString()).commit())
    }

    data class DailyLaunchResult(val accepted: Boolean, val used: Int, val limit: Int, val reason: String = "")

    fun reserveDailyLaunch(packageName: String, day: LocalDate, nowElapsed: Long, requestId: String, limit: Int): DailyLaunchResult = transaction {
        val key = "app:$packageName"
        val prefs = preferences(DAILY_LAUNCH_NAMESPACE)
        val old = readDailyLaunchState(prefs.getString(key, null)) ?: run {
            if (prefs.contains(key)) return@transaction DailyLaunchResult(false, 0, limit, "state_corrupt")
            null
        }
        when (val decision = DailyLaunchQuotaPolicy.reserve(old, day, nowElapsed, requestId, limit)) {
            is DailyLaunchQuotaPolicy.Decision.Denied -> DailyLaunchResult(false, old?.used ?: 0, limit, decision.reason)
            is DailyLaunchQuotaPolicy.Decision.Reserved -> {
                writeDailyLaunchState(prefs, key, decision.state)
                DailyLaunchResult(true, decision.state.used, limit)
            }
            else -> DailyLaunchResult(false, old?.used ?: 0, limit, "invalid_transition")
        }
    }

    fun commitDailyLaunch(packageName: String, day: LocalDate, nowElapsed: Long, requestId: String, limit: Int): DailyLaunchResult = transaction {
        val key = "app:$packageName"
        val prefs = preferences(DAILY_LAUNCH_NAMESPACE)
        val old = readDailyLaunchState(prefs.getString(key, null))
            ?: return@transaction DailyLaunchResult(false, 0, limit, "state_missing")
        when (val decision = DailyLaunchQuotaPolicy.commit(old, day, nowElapsed, requestId, limit)) {
            is DailyLaunchQuotaPolicy.Decision.Denied -> DailyLaunchResult(false, old.used, limit, decision.reason)
            is DailyLaunchQuotaPolicy.Decision.Committed -> {
                writeDailyLaunchState(prefs, key, decision.state)
                DailyLaunchResult(true, decision.state.used, limit, if (decision.duplicate) "duplicate" else "")
            }
            else -> DailyLaunchResult(false, old.used, limit, "invalid_transition")
        }
    }

    fun recordDailyLaunch(packageName: String, day: LocalDate, nowElapsed: Long, requestId: String, limit: Int): DailyLaunchResult = transaction {
        val key = "app:$packageName"
        val prefs = preferences(DAILY_LAUNCH_NAMESPACE)
        val old = readDailyLaunchState(prefs.getString(key, null)) ?: run {
            if (prefs.contains(key)) return@transaction DailyLaunchResult(false, 0, limit, "state_corrupt")
            null
        }
        // Older Hook processes report the fullscreen token when they consume the v1 result.
        // The gate has already committed that launch inside its completion transaction.
        val completedGate = preOpenGateRecord(requestId)?.takeIf {
            it.protocolVersion < 2 && it.packageName == packageName && it.resultConsumed &&
                it.launchLimit != null && (it.completedAction == "CONFIRM" || it.completedAction == "SKIP")
        }
        if (completedGate != null) {
            val alreadyCounted = old != null && !old.day.isBefore(day) &&
                "${completedGate.token}-launch" in old.committedRequestIds
            return@transaction DailyLaunchResult(alreadyCounted, old?.used ?: 0, limit,
                if (alreadyCounted) "duplicate" else "gate_result_expired")
        }
        val reserved = when (val decision = DailyLaunchQuotaPolicy.reserve(old, day, nowElapsed, requestId, limit)) {
            is DailyLaunchQuotaPolicy.Decision.Reserved -> decision.state
            is DailyLaunchQuotaPolicy.Decision.Denied -> return@transaction DailyLaunchResult(false, old?.used ?: 0, limit, decision.reason)
            else -> return@transaction DailyLaunchResult(false, old?.used ?: 0, limit, "invalid_transition")
        }
        when (val decision = DailyLaunchQuotaPolicy.commit(reserved, day, nowElapsed, requestId, limit)) {
            is DailyLaunchQuotaPolicy.Decision.Committed -> {
                writeDailyLaunchState(prefs, key, decision.state)
                DailyLaunchResult(true, decision.state.used, limit, if (decision.duplicate) "duplicate" else "")
            }
            is DailyLaunchQuotaPolicy.Decision.Denied -> DailyLaunchResult(false, reserved.used, limit, decision.reason)
            else -> DailyLaunchResult(false, reserved.used, limit, "invalid_transition")
        }
    }

    /**
     * Read path: never throws. One corrupt row must not abort `RuleProvider.query` for every rule.
     * Unknown rows return [DailyLaunchCountReadPolicy.UNKNOWN_COUNT] (`-1`) plus a rate-limited
     * `DAILY_LAUNCH_STATE_CORRUPT` diagnostic keyed by package (A-34). Write paths keep failing
     * loudly with `state_corrupt`, so a corrupt row is never silently overwritten.
     */
    fun dailyLaunchCount(packageName: String, day: LocalDate): Int {
        val read = transaction {
            val prefs = preferences(DAILY_LAUNCH_NAMESPACE)
            DailyLaunchCountReadPolicy.evaluate(prefs.getString("app:$packageName", null), day) {
                readDailyLaunchState(it)
            }
        }
        if (read is DailyLaunchCountRead.Unknown) reportDailyLaunchStateCorrupt(packageName, day, read.reason)
        return read.countOrUnknown
    }

    fun hasDailyLaunchAdmission(packageName: String, day: LocalDate, requestId: String): Boolean = transaction {
        val prefs = preferences(DAILY_LAUNCH_NAMESPACE)
        val state = readDailyLaunchState(prefs.getString("app:$packageName", null))
        state != null && state.day == day && requestId in state.committedRequestIds
    }

    /** Diagnostic emission happens outside the SQLite transaction: it must never join it. */
    private fun reportDailyLaunchStateCorrupt(packageName: String, day: LocalDate, reason: String) {
        runCatching {
            diagnostics.appendRateLimited(
                level = "WARN",
                packageName = appContext.packageName,
                event = "DAILY_LAUNCH_STATE_CORRUPT",
                stateSignature = packageName,
                message = "package=$packageName day=$day stage=read reason=$reason result=unknown_count",
            )
        }
    }

    data class PreOpenGateRecord(
        val token: String,
        val packageName: String,
        val sessionId: String,
        val groupId: String,
        val ruleVersion: Long,
        val groupVersion: Long,
        val protectionModeGeneration: Long,
        val waitSeconds: Long,
        val planningEnabled: Boolean,
        val allowSkip: Boolean,
        val maxPlanMillis: Long?,
        val launchLimit: Int?,
        val createdElapsed: Long,
        val completedAction: String? = null,
        val planMillis: Long = 0L,
        val protocolVersion: Int = 1,
        val targetUid: Int = -1,
        val bootCount: Int = -1,
        val protectionMode: String = "XPOSED",
        val ownerGeneration: Long = 0L,
        val expiresElapsed: Long = createdElapsed + GatePolicy.TICKET_TTL_MILLIS,
        val resultConsumed: Boolean = false,
        val requests: List<PreOpenGateReceipt> = emptyList(),
    ) {
        val identity get() = GatePolicy.Identity(packageName, sessionId, ruleVersion, groupId,
            groupVersion, protectionModeGeneration, protectionMode)
    }

    data class PreOpenGateReceipt(val requestId: String, val ownerGeneration: Long, val action: String,
        val durationMillis: Long, val code: ControlActionResult)
    data class PreOpenGateResult(val code: ControlActionResult, val record: PreOpenGateRecord? = null)

    fun dailyGateCount(packageName: String, day: LocalDate = LocalDate.now()): Long = transaction {
        val prefs = preferences(DAILY_GATE_COUNT_NAMESPACE)
        val old = readDailyGateCount(packageName)
        val current = DailyGateCountPolicy.current(old, day.toString())
        if (old != current) writeDailyGateCount(prefs, packageName, current)
        current.count
    }

    fun completedPreOpenGateCount(packageName: String, day: LocalDate): Long = dailyGateCount(packageName, day)

    private fun readDailyGateCount(packageName: String): DailyGateCountPolicy.State? {
        val raw = preferences(DAILY_GATE_COUNT_NAMESPACE).getString(packageName, null) ?: return null
        // A corrupt counter must reset the day bucket, not reject every ticket: this read is on the
        // create_pre_open_gate path and used to surface as JSONException -> ticket_rejected.
        return runCatching {
            val json = JSONObject(raw)
            DailyGateCountPolicy.State(LocalDate.parse(json.getString("day")).toString(), json.getLong("count"))
        }.getOrElse { error ->
            Log.w("ManagerControlDatabase", "DAILY_GATE_COUNT_CORRUPT package=$packageName reason=" +
                error.javaClass.simpleName)
            null
        }
    }

    private fun writeDailyGateCount(prefs: SharedPreferences, packageName: String, state: DailyGateCountPolicy.State) {
        check(prefs.edit().putString(packageName,
            JSONObject().put("day", state.day).put("count", state.count).toString()).commit())
    }

    /** Reservation, wait escalation and the issued ticket belong to the same transaction. */
    fun issuePreOpenGate(record: PreOpenGateRecord, waitConfig: PreOpenDecisionGatePolicy.Config? = null,
        day: LocalDate = LocalDate.now()): Boolean =
        issuePreOpenGateResult(record, waitConfig, day).code == ControlActionResult.SUCCESS

    fun issuePreOpenGateResult(record: PreOpenGateRecord, waitConfig: PreOpenDecisionGatePolicy.Config? = null,
        day: LocalDate = LocalDate.now()): PreOpenGateResult = transaction {
        if (record.token.length !in 32..64 || record.packageName.isBlank() || record.sessionId.isBlank() ||
            (record.protocolVersion >= 2 && (record.targetUid < 0 || record.bootCount < 0)))
            return@transaction PreOpenGateResult(ControlActionResult.UNAVAILABLE)
        val prefs = preferences(PRE_OPEN_GATE_NAMESPACE)
        // Do not evict a live receipt: rejecting a new ticket preserves at-most-once results.
        val savedRecords = prefs.all
        val records = savedRecords.mapNotNull { (token, raw) -> (raw as? String)?.let { decodePreOpenGate(token, it) } }
        if (records.size != savedRecords.size) return@transaction PreOpenGateResult(ControlActionResult.UNAVAILABLE)
        val live = records.filter { gateLive(it, record.createdElapsed, record.bootCount.takeIf { boot -> boot >= 0 }) }
        if (records.any { it.token == record.token } || live.size >= GatePolicy.MAX_TICKETS ||
            live.count { it.packageName == record.packageName } >= GatePolicy.MAX_TICKETS_PER_APP ||
            live.any { it.packageName == record.packageName && it.sessionId == record.sessionId })
            return@transaction PreOpenGateResult(ControlActionResult.STATE_CHANGED)
        val count = DailyGateCountPolicy.current(readDailyGateCount(record.packageName), day.toString()).count
        val issued = record.copy(waitSeconds = waitConfig?.let { PreOpenDecisionGatePolicy.waitSeconds(it, count) }
            ?: record.waitSeconds.coerceIn(0L, 300L))
        val launchLimit = issued.launchLimit
        if (launchLimit != null) {
            val reservation = reserveDailyLaunch(issued.packageName, day, issued.createdElapsed,
                "${issued.token}-launch", launchLimit)
            if (!reservation.accepted) return@transaction PreOpenGateResult(
                if (reservation.reason == "daily_launch_limit") ControlActionResult.QUOTA_EXHAUSTED else ControlActionResult.UNAVAILABLE)
        }
        val editor = prefs.edit()
        records.filter { it !in live }.forEach {
            if (it.completedAction == null) releaseGateLaunch(it, record.createdElapsed, day)
            editor.remove(it.token)
        }
        check(editor.putString(issued.token, encodePreOpenGate(issued)).commit())
        PreOpenGateResult(ControlActionResult.SUCCESS, issued)
    }

    /** No destructive reads. Provider checks caller ownership before exposing the record. */
    fun preOpenGateRecord(token: String): PreOpenGateRecord? = transaction {
        preferences(PRE_OPEN_GATE_NAMESPACE).getString(token, null)?.let { decodePreOpenGate(token, it) }
    }

    fun preOpenGate(token: String, nowElapsed: Long, currentBoot: Int? = null): PreOpenGateRecord? = transaction {
        preOpenGateRecord(token)?.takeIf { gateLive(it, nowElapsed, currentBoot) }
    }

    private fun gateLive(record: PreOpenGateRecord, now: Long, boot: Int?): Boolean =
        if (record.protocolVersion >= 2 || record.bootCount >= 0) {
            GatePolicy.live(record.createdElapsed, record.expiresElapsed, now, record.bootCount, boot ?: record.bootCount)
        } else now >= record.createdElapsed && now < record.expiresElapsed

    private fun gateAccess(record: PreOpenGateRecord, callerUid: Int, manager: Boolean,
        requestedIdentity: GatePolicy.Identity, currentIdentity: GatePolicy.Identity, now: Long,
        boot: Int): ControlActionResult? = when {
        record.protocolVersion < 2 -> ControlActionResult.UNAVAILABLE
        !manager && callerUid != record.targetUid -> ControlActionResult.UNAVAILABLE
        requestedIdentity != record.identity || currentIdentity != record.identity -> ControlActionResult.STATE_CHANGED
        !gateLive(record, now, boot) -> ControlActionResult.EXPIRED
        else -> null
    }

    fun claimPreOpenGate(token: String, callerUid: Int, manager: Boolean,
        requestedIdentity: GatePolicy.Identity, currentIdentity: GatePolicy.Identity,
        now: Long, boot: Int): PreOpenGateResult = transaction {
        val record = preOpenGateRecord(token) ?: return@transaction PreOpenGateResult(ControlActionResult.EXPIRED)
        gateAccess(record, callerUid, manager, requestedIdentity, currentIdentity, now, boot)?.let {
            return@transaction PreOpenGateResult(it)
        }
        if (record.completedAction != null || record.ownerGeneration == Long.MAX_VALUE)
            return@transaction PreOpenGateResult(ControlActionResult.STATE_CHANGED, record)
        val claimed = record.copy(ownerGeneration = record.ownerGeneration + 1L)
        savePreOpenGate(claimed)
        PreOpenGateResult(ControlActionResult.SUCCESS, claimed)
    }

    /** Retry receipts contain outcomes only; a replay never executes a grant or increments a counter. */
    fun submitPreOpenGate(token: String, callerUid: Int, manager: Boolean,
        requestedIdentity: GatePolicy.Identity, currentIdentity: GatePolicy.Identity,
        ownerGeneration: Long, requestId: String, action: String, durationMillis: Long,
        authoritativeMaxPlanMillis: Long?, authorityFailure: ControlActionResult?, now: Long, boot: Int,
        day: LocalDate = LocalDate.now()): PreOpenGateResult = transaction {
        val record = preOpenGateRecord(token) ?: return@transaction PreOpenGateResult(ControlActionResult.EXPIRED)
        gateAccess(record, callerUid, manager, requestedIdentity, currentIdentity, now, boot)?.let {
            return@transaction PreOpenGateResult(it)
        }
        // Reject malformed payloads before receipts; count bounds alone do not bound storage.
        if (!GatePolicy.validRequestId(requestId) || !GatePolicy.validAction(action))
            return@transaction PreOpenGateResult(ControlActionResult.UNAVAILABLE)
        if (ownerGeneration <= 0L || ownerGeneration != record.ownerGeneration)
            return@transaction PreOpenGateResult(ControlActionResult.STATE_CHANGED, record)
        record.requests.firstOrNull { it.requestId == requestId }?.let {
            val matches = it.ownerGeneration == ownerGeneration && it.action == action && it.durationMillis == durationMillis
            return@transaction PreOpenGateResult(if (matches) it.code else ControlActionResult.STATE_CHANGED, record)
        }
        if (record.completedAction != null) return@transaction PreOpenGateResult(ControlActionResult.STATE_CHANGED, record)
        if (record.requests.size >= GatePolicy.MAX_REQUESTS_PER_TICKET)
            return@transaction PreOpenGateResult(ControlActionResult.UNAVAILABLE, record)
        val initial = if (action == "CANCEL") null else authorityFailure
        val validation = initial ?: GatePolicy.actionResult(action, durationMillis, record.planningEnabled,
            record.allowSkip, now - record.createdElapsed >= record.waitSeconds * 1000L,
            authoritativeMaxPlanMillis, record.maxPlanMillis)
        val completed = if (validation == ControlActionResult.SUCCESS) finishPreOpenGate(record,
            if (action == "USE_REMAINDER") "CONFIRM" else action,
            if (action == "USE_REMAINDER") GatePolicy.effectiveCap(authoritativeMaxPlanMillis, record.maxPlanMillis) else durationMillis,
            now, day) else PreOpenGateResult(validation, record)
        val receipt = PreOpenGateReceipt(requestId, ownerGeneration, action, durationMillis, completed.code)
        val saved = (completed.record ?: record).copy(requests = record.requests + receipt)
        savePreOpenGate(saved)
        PreOpenGateResult(completed.code, saved)
    }

    fun queryPreOpenGateResult(token: String, callerUid: Int, manager: Boolean,
        requestedIdentity: GatePolicy.Identity, currentIdentity: GatePolicy.Identity,
        requestId: String, now: Long, boot: Int): PreOpenGateResult = transaction {
        val record = preOpenGateRecord(token) ?: return@transaction PreOpenGateResult(ControlActionResult.EXPIRED)
        gateAccess(record, callerUid, manager, requestedIdentity, currentIdentity, now, boot)?.let {
            return@transaction PreOpenGateResult(it)
        }
        if (requestId.isEmpty()) return@transaction PreOpenGateResult(
            if (record.completedAction != null) ControlActionResult.SUCCESS else ControlActionResult.WAIT_PENDING, record)
        if (!GatePolicy.validRequestId(requestId)) return@transaction PreOpenGateResult(ControlActionResult.UNAVAILABLE)
        val receipt = record.requests.firstOrNull { it.requestId == requestId }
            ?: return@transaction PreOpenGateResult(ControlActionResult.UNAVAILABLE, record)
        if (receipt.ownerGeneration != record.ownerGeneration)
            return@transaction PreOpenGateResult(ControlActionResult.STATE_CHANGED, record)
        PreOpenGateResult(receipt.code, record)
    }

    /** Legacy COMPLETE remains manager-only at the Provider boundary. */
    fun completePreOpenGate(token: String, action: String, planMillis: Long, currentRuleVersion: Long,
        currentGroupId: String, currentGroupVersion: Long, currentModeGeneration: Long,
        nowElapsed: Long, authoritativeMaxPlanMillis: Long? = null, currentBoot: Int? = null,
        day: LocalDate = LocalDate.now()): PreOpenGateRecord? = transaction {
        val record = preOpenGateRecord(token) ?: return@transaction null
        // V2 must claim its container and submit with owner/request identity.
        if (record.protocolVersion >= 2 || record.completedAction != null || !gateLive(record, nowElapsed, currentBoot) ||
            record.ruleVersion != currentRuleVersion || record.groupId != currentGroupId ||
            record.groupVersion != currentGroupVersion || record.protectionModeGeneration != currentModeGeneration)
            return@transaction null
        if (GatePolicy.actionResult(action, planMillis, record.planningEnabled, record.allowSkip,
                nowElapsed - record.createdElapsed >= record.waitSeconds * 1000L,
                authoritativeMaxPlanMillis, record.maxPlanMillis) != ControlActionResult.SUCCESS) return@transaction null
        finishPreOpenGate(record, if (action == "USE_REMAINDER") "CONFIRM" else action,
            if (action == "USE_REMAINDER") GatePolicy.effectiveCap(authoritativeMaxPlanMillis, record.maxPlanMillis) else planMillis,
            nowElapsed, day).takeIf {
            it.code == ControlActionResult.SUCCESS
        }?.record
    }

    private fun finishPreOpenGate(record: PreOpenGateRecord, action: String, duration: Long,
        now: Long, day: LocalDate): PreOpenGateResult {
        if (action == "CANCEL") {
            releaseGateLaunch(record, now, day)
        } else {
            val limit = record.launchLimit
            if (limit != null) {
                val prefs = preferences(DAILY_LAUNCH_NAMESPACE)
                val key = "app:${record.packageName}"
                val raw = prefs.getString(key, null)
                val old = readDailyLaunchState(raw)
                if (raw != null && old == null) return PreOpenGateResult(ControlActionResult.UNAVAILABLE, record)
                val id = "${record.token}-launch"
                // A 300-second wait outlives the 120-second reservation. Re-reserve in memory;
                // only the final committed state is written, so denial leaves no partial launch.
                val reserved = DailyLaunchQuotaPolicy.reserve(old, day, now, id, limit)
                if (reserved !is DailyLaunchQuotaPolicy.Decision.Reserved)
                    return PreOpenGateResult(ControlActionResult.QUOTA_EXHAUSTED, record)
                val committed = DailyLaunchQuotaPolicy.commit(reserved.state, day, now, id, limit)
                if (committed !is DailyLaunchQuotaPolicy.Decision.Committed)
                    return PreOpenGateResult(ControlActionResult.QUOTA_EXHAUSTED, record)
                if (committed.duplicate) return PreOpenGateResult(ControlActionResult.STATE_CHANGED, record)
                writeDailyLaunchState(prefs, key, committed.state)
            }
            val count = DailyGateCountPolicy.completed(readDailyGateCount(record.packageName), day.toString())
            writeDailyGateCount(preferences(DAILY_GATE_COUNT_NAMESPACE), record.packageName, count)
        }
        val completed = record.copy(completedAction = action, planMillis = if (action == "CONFIRM") duration else 0L)
        savePreOpenGate(completed)
        return PreOpenGateResult(ControlActionResult.SUCCESS, completed)
    }

    /** V1 keeps its one-shot consume contract; V2 is queried without consuming its receipt. */
    fun consumePreOpenGateResult(token: String, packageName: String, nowElapsed: Long = android.os.SystemClock.elapsedRealtime(),
        currentBoot: Int? = null): PreOpenGateRecord? = transaction {
        val record = preOpenGateRecord(token) ?: return@transaction null
        if (record.protocolVersion >= 2 || record.packageName != packageName || record.completedAction == null ||
            record.resultConsumed || !gateLive(record, nowElapsed, currentBoot)) return@transaction null
        // Retain a tombstone until expiry so a repeated token/session cannot authorize another entry.
        savePreOpenGate(record.copy(resultConsumed = true))
        record
    }

    fun cancelPreOpenGate(token: String, packageName: String, nowElapsed: Long,
        expectedOwnerGeneration: Long? = null): Boolean = transaction {
        val record = preOpenGateRecord(token) ?: return@transaction true
        if (record.packageName != packageName) return@transaction false
        if (expectedOwnerGeneration != null && expectedOwnerGeneration != record.ownerGeneration) return@transaction false
        if (record.completedAction == null) {
            releaseGateLaunch(record, nowElapsed, LocalDate.now())
            savePreOpenGate(record.copy(completedAction = "CANCEL", planMillis = 0L,
                ownerGeneration = if (record.ownerGeneration < Long.MAX_VALUE) record.ownerGeneration + 1L else Long.MAX_VALUE))
        }
        true
    }

    private fun releaseGateLaunch(record: PreOpenGateRecord, nowElapsed: Long, day: LocalDate) {
        record.launchLimit?.let {
            check(releaseDailyLaunch(record.packageName, day, nowElapsed, "${record.token}-launch"))
        }
    }

    private fun savePreOpenGate(record: PreOpenGateRecord) {
        check(preferences(PRE_OPEN_GATE_NAMESPACE).edit().putString(record.token, encodePreOpenGate(record)).commit())
    }

    private fun decodePreOpenGate(token: String, raw: String): PreOpenGateRecord? = runCatching {
        JSONObject(raw).let { json ->
            val requests = json.optJSONArray("requests") ?: JSONArray()
            PreOpenGateRecord(token, json.getString("package"), json.getString("session"),
                json.optString("groupId", ""), json.getLong("ruleVersion"), json.getLong("groupVersion"),
                json.optLong("modeGeneration", 0L), json.getLong("waitSeconds"),
                json.getBoolean("planning"), json.getBoolean("allowSkip"),
                json.getLong("maxPlanMillis").takeIf { it >= 0L },
                json.getInt("launchLimit").takeIf { it in 1..50 }, json.getLong("createdElapsed"),
                json.getString("action").takeIf(String::isNotBlank), json.getLong("planMillis"),
                protocolVersion = json.optInt("protocol", 1), targetUid = json.optInt("targetUid", -1),
                bootCount = json.optInt("boot", -1), protectionMode = json.optString("mode", "XPOSED"),
                ownerGeneration = json.optLong("owner", 0L),
                expiresElapsed = json.optLong("expires", json.getLong("createdElapsed") + GatePolicy.TICKET_TTL_MILLIS),
                resultConsumed = json.optBoolean("consumed", false),
                requests = (0 until requests.length()).map { index -> requests.getJSONObject(index).let {
                    PreOpenGateReceipt(it.getString("id"), it.getLong("owner"), it.getString("action"),
                        it.getLong("duration"), ControlActionResult.valueOf(it.getString("code")))
                } })
        }
    }.getOrNull()

    private fun encodePreOpenGate(record: PreOpenGateRecord): String = JSONObject()
        .put("package", record.packageName).put("session", record.sessionId)
        .put("groupId", record.groupId).put("ruleVersion", record.ruleVersion)
        .put("groupVersion", record.groupVersion).put("modeGeneration", record.protectionModeGeneration)
        .put("waitSeconds", record.waitSeconds).put("planning", record.planningEnabled)
        .put("allowSkip", record.allowSkip).put("maxPlanMillis", record.maxPlanMillis ?: -1L)
        .put("launchLimit", record.launchLimit ?: 0).put("createdElapsed", record.createdElapsed)
        .put("action", record.completedAction ?: "").put("planMillis", record.planMillis)
        .put("protocol", record.protocolVersion).put("targetUid", record.targetUid).put("boot", record.bootCount)
        .put("mode", record.protectionMode).put("owner", record.ownerGeneration).put("expires", record.expiresElapsed)
        .put("consumed", record.resultConsumed).put("requests", JSONArray(record.requests.map {
            JSONObject().put("id", it.requestId).put("owner", it.ownerGeneration).put("action", it.action)
                .put("duration", it.durationMillis).put("code", it.code.name)
        })).toString()

    fun releaseDailyLaunch(packageName: String, day: LocalDate, nowElapsed: Long, requestId: String): Boolean = transaction {
        val key = "app:$packageName"
        val prefs = preferences(DAILY_LAUNCH_NAMESPACE)
        val raw = prefs.getString(key, null) ?: return@transaction true
        val old = readDailyLaunchState(raw) ?: return@transaction false
        writeDailyLaunchState(prefs, key, DailyLaunchQuotaPolicy.release(old, day, nowElapsed, requestId))
        true
    }

    private fun readDailyLaunchState(raw: String?): DailyLaunchQuotaPolicy.State? = runCatching {
        if (raw == null) return null
        val json = JSONObject(raw)
        val reservationsJson = json.getJSONObject("reservations")
        val reservations = buildMap {
            val keys = reservationsJson.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                put(id, reservationsJson.getLong(id))
            }
        }
        val committedJson = json.getJSONArray("committed")
        DailyLaunchQuotaPolicy.State(LocalDate.parse(json.getString("day")), json.getInt("used"), reservations,
            (0 until committedJson.length()).map { committedJson.getString(it) }.toSet())
    }.getOrNull()

    private fun writeDailyLaunchState(prefs: SharedPreferences, key: String, state: DailyLaunchQuotaPolicy.State) {
        val reservations = JSONObject().also { out -> state.reservations.forEach { (id, at) -> out.put(id, at) } }
        val value = JSONObject().put("day", state.day.toString()).put("used", state.used)
            .put("reservations", reservations).put("committed", JSONArray(state.committedRequestIds.toList())).toString()
        check(prefs.edit().putString(key, value).commit())
    }

    /** Delivered after the authority transaction. Failures remain queued for the next manager call. */
    fun drainPinStatistics(context: Context) {
        val pending = preferences("pin_statistics_outbox").all.toMap()
        pending.forEach { (key, raw) ->
            runCatching {
                val value = JSONObject(raw as String)
                val accepted = com.liuml.apptimelimiter.statistics.UsageStatsRepository(context)
                    .recordParentUnlockEvent(value.getString("package"), java.time.LocalDate.parse(value.getString("day")), key)
                if (accepted) preferences("pin_statistics_outbox").edit().remove(key).commit()
            }
        }
    }

    internal fun preferences(namespace: String): SharedPreferences = SqlPreferences(namespace)
    internal fun hasTransaction(): Boolean = db.inTransaction()
    internal fun closeForTests() = helper.close()

    /** Compatibility codec only: every read is SQLite-backed, never a SharedPreferences memory cache. */
    private inner class SqlPreferences(private val namespace: String) : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = transaction {
            val values = linkedMapOf<String, Any>()
            db.rawQuery("SELECT key,value FROM state WHERE namespace=?", arrayOf(namespace)).use { c ->
                while (c.moveToNext()) {
                    val key = c.getString(0)
                    val raw = c.getString(1)
                    // Rows written before the JSON codec (or by a crashed writer) may hold plain
                    // values. Decoding them must never abort the namespace: one legacy row used to
                    // turn every create_pre_open_gate call into JSONException -> ticket_rejected.
                    val decoded = PreOpenGateStorageCodec.decode(raw)
                    if (decoded.problem != null) {
                        Log.w("ManagerControlDatabase",
                            "STATE_ROW_DECODE namespace=$namespace key=$key problem=${decoded.problem}")
                    }
                    decoded.value?.let { values[key] = it }
                }
            }
            values
        }
        override fun contains(key: String?) = all.containsKey(key)
        override fun getString(key: String?, defValue: String?): String? = all[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (all[key] as? Set<*>)?.filterIsInstance<String>()?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int) = all[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long) = all[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float) = all[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean) = all[key] as? Boolean ?: defValue
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val writes = linkedMapOf<String, String?>()
            private var clearing = false
            private fun put(key: String?, type: String, value: Any?): SharedPreferences.Editor {
                requireNotNull(key)
                writes[key] = value?.let { JSONObject().put("type", type).put("value", it).toString() }
                return this
            }
            override fun putString(key: String?, value: String?) = put(key, "string", value)
            override fun putStringSet(key: String?, values: MutableSet<String>?) = put(key, "set", values?.let { JSONArray(it.toList()) })
            override fun putInt(key: String?, value: Int) = put(key, "int", value)
            override fun putLong(key: String?, value: Long) = put(key, "long", value)
            override fun putFloat(key: String?, value: Float) = put(key, "float", value)
            override fun putBoolean(key: String?, value: Boolean) = put(key, "boolean", value)
            override fun remove(key: String?) = put(key, "string", null)
            override fun clear(): SharedPreferences.Editor { clearing = true; return this }
            override fun apply() { check(commit()) }
            override fun commit(): Boolean = transaction {
                if (clearing || writes.isNotEmpty()) beforeStateWriteForTests?.invoke(namespace)
                if (clearing) db.delete("state", "namespace=?", arrayOf(namespace))
                writes.forEach { (key, value) ->
                    if (value == null) db.delete("state", "namespace=? AND key=?", arrayOf(namespace, key))
                    else db.execSQL("INSERT OR REPLACE INTO state(namespace,key,value) VALUES(?,?,?)", arrayOf(namespace, key, value))
                }
                true
            }
        }
    }

    companion object {
        private const val DAILY_LAUNCH_NAMESPACE = "daily_launch_quota_v1"
        private const val PRE_OPEN_GATE_NAMESPACE = "pre_open_gate_v1"
        private const val DAILY_GATE_COUNT_NAMESPACE = "daily_gate_count_v1"
        @Volatile private var instance: ManagerControlDatabase? = null
        fun get(context: Context): ManagerControlDatabase = instance ?: synchronized(this) {
            instance ?: ManagerControlDatabase(context.applicationContext).also { instance = it }
        }
    }
}
