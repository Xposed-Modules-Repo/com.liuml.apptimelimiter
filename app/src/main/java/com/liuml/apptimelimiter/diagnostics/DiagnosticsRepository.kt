package com.liuml.apptimelimiter.diagnostics

import android.content.Context
import android.os.Build
import com.liuml.apptimelimiter.BuildConfig
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.nonroot.NonRootProtectionStatusRepository
import com.liuml.apptimelimiter.nonroot.ShizukuExecutionRepository
import com.liuml.apptimelimiter.security.ChildLockRepository
import com.liuml.apptimelimiter.statistics.UsageStatsRepository
import com.liuml.apptimelimiter.xposedstatus.XposedStatusRepository
import com.liuml.apptimelimiter.xposedstatus.ScopeSyncCoordinator
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DiagnosticsRepository(context: Context) {
    private val appContext = context.applicationContext
    private val storage = DiagnosticFileStore(
        logFile = { File(appContext.filesDir, FILE_NAME) },
        exportDirectory = { File(appContext.cacheDir, "feedback") },
        enabled = { RuleRepository(appContext).getGlobalSettings().diagnosticsEnabled },
        execute = { work -> WRITER.execute { work() } },
        state = STORAGE_STATE,
    )

    fun append(level: String, packageName: String, event: String, message: String, incidentId: String? = null) {
        if (!incidentId.isNullOrBlank()) recordIncident(packageName, incidentId, event, level)
        val at = System.currentTimeMillis()
        // Bound captured data before queueing; no settings, filesystem or database work here.
        val fields = listOf(clean(level, MAX_LEVEL_LENGTH).ifBlank { "INFO" },
            clean(packageName, MAX_PACKAGE_LENGTH), clean(event, MAX_EVENT_LENGTH), clean(message, MAX_MESSAGE_LENGTH))
        storage.append {
            val timestamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT).format(Date(at))
            "$timestamp\t${fields.joinToString("\t")}\n"
        }
    }

    fun recordIncident(packageName: String, incidentId: String, stage: String, result: String, reason: String = "") {
        // Invalid or oversized records cannot occupy the bounded queue with arbitrary payloads.
        val incident = DiagnosticTimelinePolicy.incidentKey(packageName, incidentId) ?: return
        val safeStage = DiagnosticTimelinePolicy.code(stage)
        val safeResult = DiagnosticTimelinePolicy.code(result)
        val safeReason = if (reason.isBlank()) "" else DiagnosticTimelinePolicy.code(reason)
        val at = System.currentTimeMillis()
        val key = java.util.UUID.randomUUID().toString()
        storage.enqueueAuthorized {
            DiagnosticTimelineRepository(appContext).recordHashed(packageName, incident, safeStage, safeResult, safeReason, key, at)
        }
    }

    fun timeline(): DiagnosticTimelineRepository {
        DiagnosticTimelineDrain.drain(appContext)
        return DiagnosticTimelineRepository(appContext)
    }

    fun appendRateLimited(level: String, packageName: String, event: String, stateSignature: String,
                          message: String, windowMillis: Long = DEFAULT_DEDUPE_WINDOW_MILLIS) {
        val key = "${packageName.take(MAX_PACKAGE_LENGTH)}|${event.take(MAX_EVENT_LENGTH)}|${stateSignature.take(512)}"
        if (EVENT_LIMITER.shouldAccept(key, System.currentTimeMillis(), windowMillis)) append(level, packageName, event, message)
    }

    fun readLatest(limit: Int = 200): List<String> = runCatching { storage.readLatest(limit) }.getOrDefault(emptyList())
    fun clear() = storage.clear { DiagnosticTimelineDrain.clear(appContext) }
    fun exportForFeedback(): File = storage.export {
        exportHeader() to runCatching { timeline().exportText() }.getOrDefault("")
    }

    private fun clean(value: String, maxLength: Int): String =
        value
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace('\t', ' ')
            .take(maxLength)

    private fun exportHeader(): String = buildString {
        val ruleRepository = runCatching { RuleRepository(appContext) }.getOrNull()
        val settings = runCatching { ruleRepository?.getGlobalSettings() }.getOrNull()
        val accessibility = runCatching {
            NonRootProtectionStatusRepository.readAccessibilityRuntimeSnapshot(appContext)
        }.getOrNull()
        val nonRootHealth = runCatching {
            NonRootProtectionStatusRepository.get(appContext).healthSnapshot.value
        }.getOrNull()
        val shizukuState = runCatching {
            ShizukuExecutionRepository.get(appContext).state.value
        }.getOrNull()
        val xposed = runCatching { XposedStatusRepository.instance.snapshot.value }.getOrNull()
        val scopeSync = runCatching {
            ScopeSyncCoordinator.get(appContext).snapshot.value
        }.getOrNull()
        val hookSummaries = runCatching {
            val packages = ruleRepository?.configuredPackages().orEmpty()
            UsageStatsRepository(appContext).summariesToday(packages)
        }.getOrDefault(emptyList())
        val hasCurrentHookHeartbeat = hookSummaries.any {
            it.hookVersionCode >= BuildConfig.VERSION_CODE && it.lastHookEventAtMillis > 0L
        }
        val privateChildLockReady = runCatching {
            ChildLockRepository(appContext).isEnabled()
        }.getOrDefault(false)
        appendLine("# Time Stop diagnostics")
        appendLine(
            "# generated=" +
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.ROOT).format(Date()),
        )
        appendLine(
            "# app=${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME} " +
                "(${BuildConfig.VERSION_CODE}) debug=${BuildConfig.DEBUG} build=${BuildConfig.LOCAL_BUILD_ID}",
        )
        appendLine(
            "# android=${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT} " +
                "device=${clean(Build.MANUFACTURER, 80)}/${clean(Build.MODEL, 120)}",
        )
        appendLine("# locale=${appContext.resources.configuration.locales[0]}")
        appendLine(
            "# protection_mode=${settings?.protectionMode ?: "UNKNOWN"} " +
                "generation=${settings?.protectionModeGeneration ?: -1L} " +
                "child_lock=${settings?.childLockEnabled ?: false} " +
                "child_lock_pin_ready=$privateChildLockReady",
        )
        appendLine(
            "# accessibility=${accessibility?.state ?: "UNKNOWN"} " +
                "configured=${accessibility?.systemConfigured ?: false} " +
                "connected=${accessibility?.serviceConnected ?: false} " +
                "usage_access=${accessibility?.usageAccessGranted ?: false}",
        )
        appendLine("# shizuku=${shizukuState ?: "UNKNOWN"}")
        appendLine(
            "# xposed_source=${when {
                xposed?.connected == true -> "SERVICE"
                hasCurrentHookHeartbeat -> "HEARTBEAT_FALLBACK"
                else -> "UNAVAILABLE"
            }} " +
                "connected=${xposed?.connected ?: false} stale=${xposed?.stale ?: false} " +
                "snapshot_age_ms=${xposed?.capturedAtMillis?.takeIf { it > 0L }?.let { captured ->
                    (System.currentTimeMillis() - captured).coerceAtLeast(0L)
                } ?: -1L}",
        )
        appendLine(
            "# hook_versions=" + hookSummaries
                .filter { it.hookVersionCode > 0 }
                .sortedBy { it.packageName }
                .joinToString(",") {
                    "${clean(it.packageName, 120)}:${it.hookVersionCode}"
                }
                .ifBlank { "NONE" },
        )
        appendLine(
            "# scope_sync_connected=${scopeSync?.connected ?: false} " +
                "stale=${scopeSync?.stale ?: false} syncing=${scopeSync?.syncing ?: false} " +
                "desired=${scopeSync?.desiredPackages?.size ?: 0} " +
                "actual=${scopeSync?.actualPackages?.size ?: 0} " +
                "pending=${scopeSync?.pendingPackages?.size ?: 0} " +
                "failed=${scopeSync?.failedPackages?.size ?: 0}",
        )
        val breakPage = nonRootHealth?.breakPageCompatibility
        appendLine(
            "# break_page_last_failure_at=${breakPage?.lastFailureAtMillis ?: 0L} " +
                "stage=${breakPage?.lastFailureStage ?: "NONE"} " +
                "manufacturer=${clean(breakPage?.lastFailureManufacturer.orEmpty(), 80)}",
        )
        appendLine("# Times are local wall-clock timestamps; newest events are at the bottom.")
    }

    companion object {
        internal fun writerIdle(): Boolean = WRITER.activeCount == 0 && WRITER.queue.isEmpty()
        const val LOG_TAG = "TimeStopDiagnostics"
        const val FILE_NAME = "diagnostics.log"
        const val MAX_LEVEL_LENGTH = 12
        const val MAX_PACKAGE_LENGTH = 256
        const val MAX_EVENT_LENGTH = 96
        const val MAX_MESSAGE_LENGTH = 2_048
        const val DEFAULT_DEDUPE_WINDOW_MILLIS = 5_000L
        private val STORAGE_STATE = DiagnosticStorageState()
        val EVENT_LIMITER = DiagnosticEventLimiter()
        val WRITER = java.util.concurrent.ThreadPoolExecutor(
            0, 1, 30L, java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.ArrayBlockingQueue(128),
            java.util.concurrent.ThreadFactory { task -> Thread(task, "TimeStopTimeline").apply { isDaemon = true } },
            java.util.concurrent.ThreadPoolExecutor.AbortPolicy(),
        )
    }
}
