package com.liuml.apptimelimiter.backup

import android.content.Context
import android.net.Uri
import com.liuml.apptimelimiter.BuildConfig
import com.liuml.apptimelimiter.data.InstalledAppsRepository
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import com.liuml.apptimelimiter.migration.MigrationCoordinator
import com.liuml.apptimelimiter.migration.PreferenceMapCodec
import com.liuml.apptimelimiter.migration.PrivateRecoveryJournal
import com.liuml.apptimelimiter.migration.RecoveryTransaction
import com.liuml.apptimelimiter.migration.RollbackIdentityPolicy
import org.json.JSONObject
import java.io.ByteArrayOutputStream

sealed interface PortableBackupOperationResult {
    data class Success(val message: String) : PortableBackupOperationResult
    data class Failure(val reason: String) : PortableBackupOperationResult
}

class PortableBackupRepository(context: Context) {
    private val appContext = context.applicationContext
    private val rules by lazy { RuleRepository(appContext) }
    private val diagnostics by lazy { DiagnosticsRepository(appContext) }
    private val journal by lazy { PrivateRecoveryJournal(appContext, PrivateRecoveryJournal.PORTABLE) }

    fun export(uri: Uri): PortableBackupOperationResult = runCatching {
        val backup = rules.withAuthoritativeWriteLock {
            recoverLocked()
            rules.exportPortableBackup(
                sourceVersionName = BuildConfig.VERSION_NAME,
                sourceVersionCode = BuildConfig.VERSION_CODE,
            )
        }
        val encoded = PortableBackupCodec.encode(backup)
        appContext.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use { writer ->
            writer.write(encoded)
            writer.flush()
        } ?: error("open_output_failed")
        diagnostics.append(
            "INFO",
            appContext.packageName,
            "PORTABLE_BACKUP_EXPORTED",
            "rules=${backup.rules.size}, groups=${backup.groups.size}",
        )
        PortableBackupOperationResult.Success("exported")
    }.getOrElse { error ->
        diagnostics.append(
            "ERROR",
            appContext.packageName,
            "PORTABLE_BACKUP_EXPORT_FAILED",
            errorSummary(error),
        )
        PortableBackupOperationResult.Failure(errorSummary(error))
    }

    fun preview(uri: Uri): Result<PortableBackupPreview> = runCatching {
        preview(PortableBackupCodec.decode(readBounded(uri))).getOrThrow()
    }

    fun preview(backup: PortableBackupV1): Result<PortableBackupPreview> = runCatching {
        when (val validation = PortableBackupPolicy.validateForImport(backup, appContext.packageName)) {
            is PortableBackupValidationResult.Invalid -> error(validation.reason)
            is PortableBackupValidationResult.Valid -> Unit
        }
        val target = PortableBackupPolicy.normalize(backup)
        PortableBackupCodec.encode(target) // Same byte budget for URI and in-memory previews.
        val installed = InstalledAppsRepository(appContext).loadLaunchableApps()
            .mapTo(mutableSetOf()) { it.packageName }
        val packages = (target.rules.map { it.packageName } +
            target.groups.flatMap { it.packageNames }).toSet()
        val current = rules.withAuthoritativeWriteLock {
            recoverLocked()
            currentConfiguration()
        }
        PortableBackupPreview(
            backup = target,
            installedRuleCount = packages.count(installed::contains),
            missingRulePackages = packages - installed,
            existingRuleCount = current.rules.size,
            existingGroupCount = current.groups.size,
            currentFingerprint = PortableBackupDiffPolicy.fingerprint(current),
            diff = PortableBackupDiffPolicy.compare(current, target),
        )
    }

    fun import(preview: PortableBackupPreview): PortableBackupOperationResult = runCatching {
        when (
            val validation = PortableBackupPolicy.validateForImport(
                preview.backup,
                appContext.packageName,
            )
        ) {
            is PortableBackupValidationResult.Invalid -> error(validation.reason)
            is PortableBackupValidationResult.Valid -> Unit
        }
        PortableBackupCodec.encode(preview.backup) // Reject before touching any authority or output file.
        val installedPackages = InstalledAppsRepository(appContext).loadLaunchableApps()
            .mapTo(mutableSetOf()) { it.packageName }
        val plan = PortableImportPolicy.plan(preview.backup, appContext.packageName, installedPackages)
        rules.withAuthoritativeWriteLock {
            recoverLocked()
            val current = currentConfiguration()
            PortableBackupDiffPolicy.requireCurrent(preview.currentFingerprint, current)
            val expected = PortableImportPolicy.appliedConfiguration(
                preview.backup,
                appContext.packageName,
                installedPackages,
            )
            val snapshot = JSONObject()
                .put("schema", 1)
                .put("before", PortableBackupDiffPolicy.fingerprint(current))
                .put("target", PortableBackupDiffPolicy.fingerprint(PortableBackupPolicy.normalize(preview.backup)))
                .put("beforeConfiguration", PortableImportPolicy.recoveryFingerprint(current))
                .put("targetConfiguration", PortableImportPolicy.recoveryFingerprint(expected))
                .put("rules", PreferenceMapCodec.encode(rules.rawAuthoritativeSnapshot()))
                .toString()
            // Decode before mutation too: the private snapshot must be restorable, even if it
            // contains device/runtime fields that are intentionally absent from portable JSON.
            PreferenceMapCodec.decode(JSONObject(snapshot).getJSONObject("rules"))
            RecoveryTransaction(journal).execute(snapshot, ::restoreRules) {
                check(rules.replacePortableConfiguration(preview.backup, installedPackages)) {
                    "replace_configuration_failed"
                }
                check(PortableImportPolicy.recoveryFingerprint(currentConfiguration()) ==
                    PortableImportPolicy.recoveryFingerprint(expected)) { "backup_configuration_verify_failed" }
                check(rules.synchronizeAuthoritativeMirrorForMigration()) { "backup_mirror_failed" }
                rules.reconcileRuleAccess()
            }
        }
        diagnostics.append(
            "INFO",
            appContext.packageName,
            "PORTABLE_BACKUP_IMPORTED",
            "rules=${preview.backup.rules.size}, groups=${preview.backup.groups.size}, " +
                "missing=${preview.missingRulePackages.size}, " +
                "applied=${plan.appliedPackages.size}, kept=${plan.keptUninstalled.size}, " +
                "skipped=${plan.skipped.size}",
        )
        PortableBackupOperationResult.Success("imported")
    }.getOrElse { error ->
        if (journal.exists()) MigrationCoordinator.get(appContext).requireRecovery()
        diagnostics.append(
            "ERROR",
            appContext.packageName,
            "PORTABLE_BACKUP_IMPORT_FAILED",
            errorSummary(error),
        )
        PortableBackupOperationResult.Failure(errorSummary(error))
    }

    fun missingConfiguredPackages(): Set<String> {
        val installed = InstalledAppsRepository(appContext).loadLaunchableApps()
            .mapTo(mutableSetOf()) { it.packageName }
        return rules.configuredPackages() - installed
    }

    private fun currentConfiguration() = rules.exportPortableBackup(
        sourceVersionName = BuildConfig.VERSION_NAME,
        sourceVersionCode = BuildConfig.VERSION_CODE,
        includeInactiveRules = true,
    )

    private fun readBounded(uri: Uri): String {
        val input = appContext.contentResolver.openInputStream(uri) ?: error("open_input_failed")
        return input.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                require(total <= PortableBackupPolicy.MAX_BACKUP_BYTES) { "backup_too_large" }
                output.write(buffer, 0, read)
            }
            output.toString(Charsets.UTF_8.name())
        }
    }

    private fun recoverPending() {
        rules.withAuthoritativeWriteLock { recoverLocked() }
    }

    private fun recoverLocked() {
        check(!PrivateRecoveryJournal(appContext, PrivateRecoveryJournal.MIGRATION).exists()) { "recovery_required" }
        RecoveryTransaction(journal).recover { snapshot ->
            val record = JSONObject(snapshot)
            val configuration = currentConfiguration()
            val current = if (record.has("beforeConfiguration")) PortableImportPolicy.recoveryFingerprint(configuration)
                else PortableBackupDiffPolicy.fingerprint(configuration)
            // If another editor changed configuration after a failed import, retain both states
            // for recovery instead of overwriting the newer edit with an old rollback image.
            val beforeKey = if (record.has("beforeConfiguration")) "beforeConfiguration" else "before"
            val targetKey = if (record.has("targetConfiguration")) "targetConfiguration" else "target"
            check(current == record.getString(beforeKey) || current == record.getString(targetKey)) {
                "backup_recovery_conflict"
            }
            restoreRules(snapshot)
        }
    }

    private fun restoreRules(snapshot: String) {
        val record = JSONObject(snapshot)
        check(record.getInt("schema") == 1) { "invalid_recovery_schema" }
        val previous = PreferenceMapCodec.decode(record.getJSONObject("rules"))
        val restored = RollbackIdentityPolicy.restore(previous, rules.rawAuthoritativeSnapshot())
        check(rules.replaceRawAuthoritativeSnapshot(restored)) {
            "backup_restore_failed"
        }
        check(rules.synchronizeAuthoritativeMirrorForMigration()) { "backup_restore_mirror_failed" }
        rules.reconcileRuleAccess()
    }

    private fun errorSummary(error: Throwable): String = error.message.orEmpty().takeIf {
        it in setOf(PortableBackupDiffPolicy.STALE_PREVIEW, "backup_too_large", "invalid_rule_schedule",
            "invalid_group_schedule", "recovery_required", "backup_recovery_conflict", "replace_configuration_failed",
            "backup_mirror_failed", "backup_restore_failed", "backup_restore_mirror_failed", "rollback_version_exhausted",
            "backup_configuration_verify_failed",
            "open_output_failed", "open_input_failed", "invalid_recovery_schema")
    } ?: "backup_operation_failed"

    companion object {
        /** Called by the existing startup migration gate, before it allows normal repository use. */
        internal fun recoverPendingImport(context: Context) {
            if (PrivateRecoveryJournal(context, PrivateRecoveryJournal.PORTABLE).exists()) {
                PortableBackupRepository(context).recoverPending()
            }
        }
    }
}
