package com.liuml.apptimelimiter.migration

import android.content.Context
import android.util.AtomicFile
import com.liuml.apptimelimiter.BuildConfig
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import com.liuml.apptimelimiter.security.ChildLockRepository
import com.liuml.apptimelimiter.statistics.UsageStatsRepository
import com.liuml.apptimelimiter.backup.PortableBackupRepository
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

class MigrationCoordinator private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val statePrefs = appContext.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
    private val migrationFile = AtomicFile(
        File(appContext.noBackupFilesDir, "migration/legacy-modern-v1.bin").apply {
            parentFile?.mkdirs()
        },
    )

    @Volatile
    var state: MigrationState = MigrationState.Checking
        private set

    internal fun requireRecovery() { state = MigrationState.Failed("recovery_required") }

    fun initialize(): MigrationState = synchronized(LOCK) {
        state = runCatching {
            // Recovery precedes imported/fresh-install shortcuts, including a crash after a
            // successful data commit but before the pending journal was removed.
            recoverLegacyImport()
            PortableBackupRepository.recoverPendingImport(appContext)
            when {
                BuildConfig.LEGACY_MIGRATION_EXPORT_ENABLED -> prepareLegacyExport()
                BuildConfig.MODERN_XPOSED_ENABLED -> importForModern()
                else -> MigrationState.FreshInstall
            }
        }.getOrElse { MigrationState.Failed(errorSummary(it)) }
        if (canInitializeRepositories()) cleanupConsumedCapsule()
        recordState(state)
        state
    }

    fun refreshLegacyExport(): MigrationState = synchronized(LOCK) {
        if (!BuildConfig.LEGACY_MIGRATION_EXPORT_ENABLED) return@synchronized state
        if (PrivateRecoveryJournal(appContext, PrivateRecoveryJournal.MIGRATION).exists()) {
            return@synchronized initialize()
        }
        prepareLegacyExport().also {
            state = it
            recordState(it)
        }
    }

    fun canInitializeRepositories(): Boolean = when (state) {
        is MigrationState.Imported,
        is MigrationState.DirectLegacyImported,
        is MigrationState.Ready,
        MigrationState.FreshInstall -> true
        MigrationState.Checking,
        is MigrationState.Failed -> false
    }

    private fun prepareLegacyExport(): MigrationState {
        return runCatching {
            val rules = RuleRepository(appContext)
            require(rules.isLegacyMigrationAuthorityConfirmed()) {
                "legacy_authority_unavailable"
            }
            val payload = MigrationPayload(
                createdAtMillis = System.currentTimeMillis(),
                sourceVersionName = BuildConfig.VERSION_NAME,
                sourceVersionCode = BuildConfig.VERSION_CODE,
                rulesetGeneration = rules.rulesetGeneration(),
                rules = rules.exportMigrationSnapshot(),
                childLock = ChildLockRepository(appContext).exportMigrationSnapshot(),
                usageStatistics = UsageStatsRepository(appContext).exportMigrationSnapshot(),
            )
            val encrypted = MigrationCrypto.encrypt(MigrationPayloadCodec.encode(payload))
            writeAtomic(encrypted)
            val verified = MigrationPayloadCodec.decode(
                MigrationCrypto.decrypt(readCapsule()),
            )
            require(verified.rulesetGeneration == payload.rulesetGeneration) {
                "migration_generation_mismatch"
            }
            check(
                statePrefs.edit()
                    .putBoolean(KEY_READY, true)
                    .putLong(KEY_GENERATION, payload.rulesetGeneration)
                    .putLong(KEY_CREATED_AT, payload.createdAtMillis)
                    .remove(KEY_IMPORTED)
                    .remove(MigrationStorageGate.KEY_DIRECT_LEGACY_IMPORTED)
                    .remove(KEY_DELETE_AFTER)
                    .remove(KEY_LAST_ERROR)
                    .commit(),
            ) { "migration_state_commit_failed" }
            MigrationState.Ready(payload.rulesetGeneration, payload.createdAtMillis)
        }.getOrElse { error ->
            statePrefs.edit()
                .putString(KEY_LAST_ERROR, errorSummary(error))
                .commit()
            MigrationState.Failed(errorSummary(error))
        }
    }

    private fun importForModern(): MigrationState {
        if (statePrefs.getBoolean(KEY_IMPORTED, false)) {
            return MigrationState.Imported(
                generation = statePrefs.getLong(KEY_IMPORTED_GENERATION, 0L),
                importedAtMillis = statePrefs.getLong(KEY_IMPORTED_AT, 0L),
            )
        }
        // Direct legacy adoption is also a one-time migration. Do not re-read the legacy
        // authority on every cold start; it may be temporarily unavailable after LSPosed or
        // the provider is restarted even though the Modern store is already valid.
        if (statePrefs.getBoolean(MigrationStorageGate.KEY_DIRECT_LEGACY_IMPORTED, false)) {
            return MigrationState.DirectLegacyImported(
                generation = statePrefs.getLong(KEY_IMPORTED_GENERATION, 0L),
                importedAtMillis = statePrefs.getLong(KEY_IMPORTED_AT, 0L),
            )
        }
        if (!migrationFile.baseFile.exists()) {
            return if (RuleRepository.hadPriorRuleStorage(appContext)) {
                directLegacyImport()
            } else if (isFreshInstall()) {
                if (
                    statePrefs.edit()
                        .putBoolean(MigrationStorageGate.KEY_FRESH_INSTALL, true)
                        .remove(KEY_LAST_ERROR)
                        .commit()
                ) {
                    MigrationState.FreshInstall
                } else {
                    MigrationState.Failed("migration_fresh_install_state_commit_failed")
                }
            } else {
                MigrationState.Failed("migration_capsule_missing")
            }
        }
        return runCatching {
            val payload = MigrationPayloadCodec.decode(
                MigrationCrypto.decrypt(readCapsule()),
            )
            val rules = RuleRepository(appContext)
            val childLock = ChildLockRepository(appContext)
            val statistics = UsageStatsRepository(appContext)
            rules.withAuthoritativeWriteLock {
                val snapshot = JSONObject().put("schema", 1)
                    .put("rules", PreferenceMapCodec.encode(rules.rawAuthoritativeSnapshot()))
                    .put("childLock", PreferenceMapCodec.encode(childLock.exportMigrationSnapshot()))
                    .put("statistics", PreferenceMapCodec.encode(statistics.rawMigrationStorageSnapshot()))
                    .put("state", PreferenceMapCodec.encode(statePrefs.all)).toString()
                val verified = JSONObject(snapshot)
                listOf("rules", "childLock", "statistics", "state").forEach {
                    PreferenceMapCodec.decode(verified.getJSONObject(it))
                }
                RecoveryTransaction(PrivateRecoveryJournal(appContext, PrivateRecoveryJournal.MIGRATION))
                    .execute(snapshot, { restoreLegacyImport(rules, it) }) {
                        val importedRules = RollbackIdentityPolicy.restore(payload.rules, rules.rawAuthoritativeSnapshot())
                        check(
                            rules.replaceRawAuthoritativeSnapshot(importedRules) &&
                                childLock.importMigrationSnapshot(payload.childLock) &&
                                statistics.importMigrationSnapshot(payload.usageStatistics),
                        ) { "migration_import_commit_failed" }
                        check(rules.synchronizeAuthoritativeMirrorForMigration()) {
                            "migration_remote_preferences_sync_failed"
                        }
                        val importedAt = System.currentTimeMillis()
                        val importedGeneration = rules.rulesetGeneration()
                        check(
                            statePrefs.edit()
                                .putBoolean(KEY_IMPORTED, true)
                                .putLong(KEY_IMPORTED_GENERATION, importedGeneration)
                                .putLong(KEY_IMPORTED_AT, importedAt)
                                .putLong(KEY_DELETE_AFTER, importedAt + RETENTION_MILLIS)
                                .remove(KEY_LAST_ERROR)
                                .commit(),
                        ) { "migration_import_state_commit_failed" }
                        MigrationState.Imported(importedGeneration, importedAt)
                    }
            }
        }.getOrElse { error ->
            statePrefs.edit().putString(KEY_LAST_ERROR, errorSummary(error)).commit()
            MigrationState.Failed(errorSummary(error))
        }
    }

    private fun recoverLegacyImport() {
        val journal = PrivateRecoveryJournal(appContext, PrivateRecoveryJournal.MIGRATION)
        if (!journal.exists()) return
        val rules = RuleRepository(appContext)
        rules.withAuthoritativeWriteLock {
            RecoveryTransaction(journal).recover { restoreLegacyImport(rules, it) }
        }
    }

    private fun restoreLegacyImport(rules: RuleRepository, snapshot: String) {
        val value = JSONObject(snapshot)
        check(value.getInt("schema") == 1) { "invalid_recovery_schema" }
        // Parse every component before touching any store. PIN data stays in the encrypted journal.
        val oldRules = PreferenceMapCodec.decode(value.getJSONObject("rules"))
        val oldChildLock = PreferenceMapCodec.decode(value.getJSONObject("childLock"))
        val oldStatistics = PreferenceMapCodec.decode(value.getJSONObject("statistics"))
        val oldState = PreferenceMapCodec.decode(value.getJSONObject("state"))
        val restoredRules = RollbackIdentityPolicy.restore(oldRules, rules.rawAuthoritativeSnapshot())
        // Attempt all components, even when one fails; retain the journal until all verify.
        RecoveryTransaction.restoreAll(
            { rules.replaceRawAuthoritativeSnapshot(restoredRules) },
            { ChildLockRepository(appContext).importMigrationSnapshot(oldChildLock) },
            { UsageStatsRepository(appContext).importMigrationSnapshot(oldStatistics) },
            { replaceMigrationState(oldState) },
            { rules.synchronizeAuthoritativeMirrorForMigration() },
        )
    }

    private fun replaceMigrationState(snapshot: Map<String, *>): Boolean {
        val editor = statePrefs.edit().clear()
        snapshot.forEach { (key, value) ->
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        return editor.commit() && statePrefs.all == snapshot
    }

    /**
     * Supports users who install Modern directly over a legacy build without first installing
     * the transition APK. RuleRepository has already adopted the confirmed legacy store; this
     * marker only opens the Modern mirror gate and makes the one-time path observable.
     */
    private fun directLegacyImport(): MigrationState {
        return runCatching {
            val rules = RuleRepository(appContext)
            require(rules.isLegacyMigrationAuthorityConfirmed()) {
                "direct_legacy_authority_unavailable"
            }
            val generation = rules.rulesetGeneration()
            val importedAt = System.currentTimeMillis()
            check(rules.synchronizeAuthoritativeMirrorForMigration()) {
                "direct_legacy_remote_preferences_sync_failed"
            }
            check(
                statePrefs.edit()
                    .putBoolean(MigrationStorageGate.KEY_DIRECT_LEGACY_IMPORTED, true)
                    .putLong(KEY_IMPORTED_GENERATION, generation)
                    .putLong(KEY_IMPORTED_AT, importedAt)
                    .remove(KEY_LAST_ERROR)
                    .commit(),
            ) { "direct_legacy_state_commit_failed" }
            MigrationState.DirectLegacyImported(generation, importedAt)
        }.getOrElse { error ->
            statePrefs.edit().putString(KEY_LAST_ERROR, errorSummary(error)).commit()
            MigrationState.Failed(errorSummary(error))
        }
    }

    private fun isFreshInstall(): Boolean = runCatching {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        kotlin.math.abs(info.lastUpdateTime - info.firstInstallTime) < FRESH_INSTALL_TOLERANCE_MILLIS
    }.getOrDefault(false)

    private fun writeAtomic(bytes: ByteArray) {
        var stream: java.io.FileOutputStream? = null
        try {
            stream = migrationFile.startWrite()
            stream.write(bytes)
            stream.fd.sync()
            migrationFile.finishWrite(stream)
        } catch (error: Throwable) {
            stream?.let(migrationFile::failWrite)
            throw error
        }
    }

    private fun readCapsule(): ByteArray = migrationFile.openRead().use { stream ->
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            check(output.size().toLong() + count <= 6 * 1024 * 1024) { "migration_envelope_too_large" }
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }

    private fun cleanupConsumedCapsule() {
        val deleteAfter = statePrefs.getLong(KEY_DELETE_AFTER, Long.MAX_VALUE)
        if (statePrefs.getBoolean(KEY_IMPORTED, false) && System.currentTimeMillis() >= deleteAfter) {
            migrationFile.delete()
            statePrefs.edit().remove(KEY_DELETE_AFTER).commit()
        }
    }

    private fun errorSummary(error: Throwable): String = error.message.orEmpty().takeIf {
        it in setOf("recovery_required", "backup_recovery_conflict", "migration_import_commit_failed",
            "migration_remote_preferences_sync_failed", "migration_import_state_commit_failed", "migration_capsule_missing",
            "migration_payload_too_large", "migration_envelope_too_large", "migration_key_too_long",
            "migration_value_too_long", "migration_set_too_large", "unsupported_migration_schema",
            "legacy_authority_unavailable", "direct_legacy_authority_unavailable", "invalid_migration_version_code",
            "migration_state_commit_failed", "migration_generation_mismatch", "recovery_restore_failed")
    } ?: "migration_operation_failed"

    private fun recordState(value: MigrationState) {
        val event = when (value) {
            is MigrationState.Ready -> "LEGACY_MIGRATION_READY"
            is MigrationState.Imported -> "MODERN_MIGRATION_IMPORTED"
            is MigrationState.DirectLegacyImported -> "MODERN_DIRECT_LEGACY_IMPORTED"
            is MigrationState.Failed -> "MIGRATION_FAILED"
            MigrationState.FreshInstall -> "MIGRATION_FRESH_INSTALL"
            MigrationState.Checking -> "MIGRATION_CHECKING"
        }
        runCatching {
            DiagnosticsRepository(appContext).appendRateLimited(
                level = if (value is MigrationState.Failed) "ERROR" else "INFO",
                packageName = appContext.packageName,
                event = event,
                stateSignature = value.toString(),
                message = when (value) {
                    is MigrationState.Ready -> "generation=${value.generation}"
                    is MigrationState.Imported -> "generation=${value.generation}"
                    is MigrationState.DirectLegacyImported -> "generation=${value.generation}"
                    is MigrationState.Failed -> "reason=${value.reason}"
                    else -> "state=$value"
                },
            )
        }
    }

    companion object {
        private const val STATE_PREFS = MigrationStorageGate.STATE_PREFS
        private const val KEY_READY = "ready"
        private const val KEY_GENERATION = "generation"
        private const val KEY_CREATED_AT = "created_at"
        private const val KEY_IMPORTED = "imported"
        private const val KEY_IMPORTED_GENERATION = "imported_generation"
        private const val KEY_IMPORTED_AT = "imported_at"
        private const val KEY_DELETE_AFTER = "delete_after"
        private const val KEY_LAST_ERROR = "last_error"
        private val RETENTION_MILLIS = TimeUnit.DAYS.toMillis(30)
        private const val FRESH_INSTALL_TOLERANCE_MILLIS = 5_000L
        private val LOCK = Any()

        @Volatile
        private var instance: MigrationCoordinator? = null

        fun get(context: Context): MigrationCoordinator = instance ?: synchronized(this) {
            instance ?: MigrationCoordinator(context).also { instance = it }
        }
    }
}
