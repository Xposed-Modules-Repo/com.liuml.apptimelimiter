package com.liuml.apptimelimiter.xposedstatus

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.TimeUnit
import com.liuml.apptimelimiter.BuildConfig
import com.liuml.apptimelimiter.core.DesiredScopePolicy
import com.liuml.apptimelimiter.core.ScopeReconciliationPolicy
import com.liuml.apptimelimiter.core.ScopeApprovalPolicy
import com.liuml.apptimelimiter.core.ScopeTargetGenerationPolicy
import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.data.InstalledAppsRepository
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import com.liuml.apptimelimiter.migration.MigrationCoordinator
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class ScopeSyncCoordinator private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val ruleRepository = RuleRepository(appContext)
    private val diagnosticsRepository = DiagnosticsRepository(appContext)
    private val statusRepository = XposedStatusRepository.instance
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val executor = java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
        java.util.concurrent.LinkedBlockingQueue()) { runnable ->
        Thread(runnable, "scope-sync").apply { isDaemon = true }
    }
    private val initialized = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _snapshot = MutableStateFlow(ScopeSyncSnapshot())
    private var snapshotRequestId = 0L // Accessed only by the scope worker.
    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeoutExecutor = Executors.newSingleThreadScheduledExecutor { Thread(it, "scope-timeout").apply { isDaemon = true } }
    private val scheduler = ScopeSyncScheduler(
        execute = { work -> executor.execute { work() } },
        scheduleTimeout = { work ->
            val future = timeoutExecutor.schedule({ work() }, 90L, TimeUnit.SECONDS)
            val cancel: () -> Unit = { future.cancel(false); Unit }
            cancel
        },
        dispatch = { work -> check(mainHandler.post { work() }) { "scope_callback_dispatch_failed" } },
        perform = ::performReconciliation,
        settled = { ticket, result ->
            executor.execute {
                if (snapshotRequestId == ticket.id) {
                    snapshotRequestId = 0L
                    _snapshot.value = _snapshot.value.copy(syncing = false, lastError = result.errorMessage,
                        updatedAtMillis = System.currentTimeMillis())
                }
            }
        },
    )

    val snapshot: StateFlow<ScopeSyncSnapshot> = _snapshot.asStateFlow()

    fun initialize() {
        if (!BuildConfig.MODERN_XPOSED_ENABLED) return
        statusRepository.initialize(appContext)
        if (!initialized.compareAndSet(false, true)) return
        appendDiagnostic("SCOPE_SYNC_COORDINATOR_INITIALIZED", "application=true")
        scope.launch {
            statusRepository.snapshot.collectLatest { framework ->
                executor.execute {
                    if (statusRepository.snapshot.value.revision != framework.revision) return@execute
                    runCatching {
                        if (!framework.connected || framework.stale) scheduler.invalidate("scope_service_unavailable")
                        publishFrameworkState(framework)
                        if (framework.connected && !framework.stale) reconcile(automatic = true)
                    }.onFailure { scheduler.invalidate("scope_state_refresh_failed") }
                }
            }
        }
        statusRepository.refresh()
    }

    fun notifyConfigurationChanged() {
        // This API is called from Compose too. Enumeration, migration and commits stay here.
        executor.execute {
            runCatching {
                scheduler.invalidate("scope_configuration_changed")
                if (!BuildConfig.MODERN_XPOSED_ENABLED) {
                    if (BuildConfig.LEGACY_MIGRATION_EXPORT_ENABLED) MigrationCoordinator.get(appContext).refreshLegacyExport()
                } else {
                    val desired = desiredPackages()
                    targetGeneration(desired, ruleRepository.getGlobalSettings().protectionModeGeneration)
                    statusRepository.syncRulePreferences()
                    reconcile(automatic = true)
                }
            }.onFailure { scheduler.invalidate("scope_configuration_failed") }
        }
    }

    fun syncNow(callback: (ScopeSyncResult) -> Unit = {}) {
        if (!BuildConfig.MODERN_XPOSED_ENABLED) {
            callback(ScopeSyncResult(emptySet(), emptySet(), "Modern Xposed is not enabled"))
            return
        }
        reconcile(automatic = false, callback = callback)
    }

    private fun reconcile(
        automatic: Boolean,
        callback: ((ScopeSyncResult) -> Unit)? = null,
    ) {
        initialize()
        scheduler.request(automatic, callback)
    }

    private fun performReconciliation(ticket: ScopeSyncScheduler.Ticket) {
        snapshotRequestId = ticket.id
        val automatic = ticket.automatic
        statusRepository.syncRulePreferences()
        val desired = desiredPackages()
        val settings = ruleRepository.getGlobalSettings()
        val generation = targetGeneration(
            packages = desired,
            protectionModeGeneration = settings.protectionModeGeneration,
        )
        val framework = statusRepository.snapshot.value
        val actual = framework.scopePackages
        scheduler.ifCurrent(ticket) {
        val persistedFailed = readFailedPackages()
        val remainingFailed = persistedFailed - actual
        if (persistedFailed != remainingFailed) {
            preferences.edit()
                .putStringSet(KEY_FAILED_PACKAGES, remainingFailed)
                .apply {
                    if (remainingFailed.isEmpty()) remove(KEY_LAST_ERROR)
                }
                .commit()
        }
        val managed = preferences.getStringSet(KEY_MANAGED_PACKAGES, emptySet()).orEmpty() +
            desired.intersect(actual)
        persistManagedPackages(managed)

        if (!framework.connected || framework.stale) {
            _snapshot.value = ScopeSyncSnapshot(
                connected = false,
                stale = framework.stale,
                desiredPackages = desired,
                actualPackages = actual,
                pendingPackages = desired - actual,
                failedPackages = remainingFailed.intersect(desired),
                lastError = framework.errorMessage ?: "Xposed service unavailable",
                requestState = requestStateFor(
                    pending = desired - actual,
                    failed = remainingFailed.intersect(desired),
                    error = null,
                ),
                targetGeneration = generation,
                updatedAtMillis = System.currentTimeMillis(),
            )
            appendDiagnostic(
                event = "XPOSED_SCOPE_RECONCILE_DEFERRED",
                level = "WARN",
                signature = "${framework.stale}:$generation",
                message = "connected=${framework.connected} stale=${framework.stale} desired=${desired.size}",
            )
            finish(ticket, ScopeSyncResult(emptySet(), desired - actual, framework.errorMessage))
            return@ifCurrent
        }

        val plan = ScopeReconciliationPolicy.resolve(
            desiredPackages = desired,
            actualPackages = actual,
            managedPackages = managed,
            protectionMode = settings.protectionMode,
            frameworkReadable = true,
        )
        // T-SCOPE：自动同步要跳过的情况有两种——
        // 1) 本代次已经“全部批准”过（正常跳过）；
        // 2) 刚刚发过申请、还在等用户点通知（避免每次快照刷新都重复弹 LSPosed 通知）。
        // 只有 1) 是持久的；2) 是限时退避，超过冷却窗口后自动同步会重试，保证能自愈。
        val requestingInFlight = ScopeAutoRequestPolicy.isInRetryWindow(
            generation,
            preferences.getString(KEY_LAST_REQUEST_GENERATION, null),
            preferences.getLong(KEY_LAST_REQUEST_AT_MILLIS, 0L),
            System.currentTimeMillis(),
        )
        val autoAlreadyAttempted = automatic && (
            preferences.getString(KEY_LAST_AUTO_REQUEST_GENERATION, null) == generation ||
                requestingInFlight
            )
        val requestPackages = if (autoAlreadyAttempted) emptySet() else plan.requestPackages

        _snapshot.value = ScopeSyncSnapshot(
            connected = true,
            syncing = plan.removePackages.isNotEmpty() || requestPackages.isNotEmpty(),
            desiredPackages = desired,
            actualPackages = actual,
            pendingPackages = desired - actual,
            failedPackages = remainingFailed.intersect(desired),
            requestState = requestStateFor(
                pending = desired - actual,
                failed = remainingFailed.intersect(desired),
                error = null,
            ),
            targetGeneration = generation,
            updatedAtMillis = System.currentTimeMillis(),
        )
        appendDiagnostic(
            event = "XPOSED_SCOPE_RECONCILE_DIFF",
            signature = "$generation:${plan.requestPackages.size}:${plan.removePackages.size}:$autoAlreadyAttempted",
            message = "mode=${settings.protectionMode} desired=${desired.size} actual=${actual.size} request=${plan.requestPackages.sorted().take(MAX_DIAGNOSTIC_PACKAGES).joinToString(",")} remove=${plan.removePackages.sorted().take(MAX_DIAGNOSTIC_PACKAGES).joinToString(",")} autoSkipped=$autoAlreadyAttempted",
        )

        val afterRemoval: (String?) -> Unit = afterRemoval@{ removeError ->
            if (!scheduler.isCurrent(ticket)) return@afterRemoval
            val latestFramework = statusRepository.snapshot.value
            val latestDesired = desiredPackages()
            val latestGeneration = targetGeneration(latestDesired, ruleRepository.getGlobalSettings().protectionModeGeneration)
            if (!latestFramework.connected || latestFramework.stale || latestGeneration != generation) {
                publishFrameworkState(latestFramework)
                finish(ticket, ScopeSyncResult(emptySet(), latestDesired - latestFramework.scopePackages, "scope_request_superseded"))
                return@afterRemoval
            }
            if (removeError != null) {
                publishFailure(desired, actual, generation, plan.removePackages, removeError)
                finish(ticket, ScopeSyncResult(emptySet(), desired - actual, removeError))
            } else {
                val retainedManaged = managed - plan.removePackages - (managed - desired - actual)
                persistManagedPackages(retainedManaged)
                if (requestPackages.isEmpty()) {
                    val error = if (
                        settings.protectionMode == ProtectionMode.XPOSED &&
                        plan.requestPackages.isNotEmpty() && autoAlreadyAttempted
                    ) {
                        preferences.getString(KEY_LAST_ERROR, null)
                    } else {
                        null
                    }
                    publishCompleted(
                        desired = desired,
                        actual = actual - plan.removePackages,
                        generation = generation,
                        error = error,
                    )
                    finish(ticket, ScopeSyncResult(emptySet(), desired - actual, error))
                } else {
                    // T-SCOPE：代次只在批准成功后落盘（见 requestScopeInternal 的回调）。
                    // 提前记录会把“用户没点 LSPosed 通知”变成永久跳过自动申请。
                    requestScopeInternal(
                        ticket = ticket,
                        packages = requestPackages,
                        automatic = automatic,
                        generation = generation,
                        desired = desired,
                        actual = actual - plan.removePackages,
                        callback = { finish(ticket, it) },
                    )
                }
            }
        }

        if (plan.removePackages.isEmpty()) {
            afterRemoval(null)
        } else {
            statusRepository.removeScope(plan.removePackages) { error -> continueRequest(ticket) { afterRemoval(error) } }
        }
        }
    }

    private fun requestScopeInternal(
        ticket: ScopeSyncScheduler.Ticket,
        packages: Set<String>,
        automatic: Boolean,
        generation: String? = null,
        desired: Set<String>? = null,
        actual: Set<String>? = null,
        callback: (ScopeSyncResult) -> Unit,
    ) {
        val resolvedDesired = desired ?: desiredPackages()
        val settings = ruleRepository.getGlobalSettings()
        val resolvedGeneration = generation ?: targetGeneration(
            resolvedDesired,
            settings.protectionModeGeneration,
        )
        val resolvedActual = actual ?: statusRepository.snapshot.value.scopePackages
        if (!statusRepository.snapshot.value.connected) {
            callback(ScopeSyncResult(emptySet(), packages, "当前框架暂不可读"))
            return
        }
        // 由出票时的同步请求写入。审批回调只更新批准结果，不覆盖新请求的退避时间。
        preferences.edit()
            .putString(KEY_LAST_REQUEST_GENERATION, resolvedGeneration)
            .putLong(KEY_LAST_REQUEST_AT_MILLIS, System.currentTimeMillis())
            .apply()
        statusRepository.requestScope(packages) { approved, error ->
            continueRequest(ticket) {
            val live = statusRepository.snapshot.value
            val currentDesired = desiredPackages()
            val currentGeneration = targetGeneration(currentDesired, ruleRepository.getGlobalSettings().protectionModeGeneration)
            if (!live.connected || live.stale || currentGeneration != resolvedGeneration) {
                publishFrameworkState(live)
                callback(ScopeSyncResult(emptySet(), currentDesired - live.scopePackages, "scope_request_superseded"))
                return@continueRequest
            }
            val approval = ScopeApprovalPolicy.resolve(packages, approved)
            val accepted = approval.approvedPackages
            val remaining = approval.pendingPackages
            val managed = preferences.getStringSet(KEY_MANAGED_PACKAGES, emptySet()).orEmpty() +
                accepted
            persistManagedPackages(managed)
            // T-SCOPE：只有全部批准且无错误才把本代次记为“已自动申请过”；
            // 未批准 / 只批了一部分 / 报错都清掉该键，下一次自动同步因此仍会重试。
            if (ScopeAutoRequestPolicy.shouldConsumeGeneration(automatic, accepted.size, remaining.size, error)) {
                preferences.edit()
                    .putString(KEY_LAST_AUTO_REQUEST_GENERATION, resolvedGeneration)
                    .apply()
            } else if (preferences.getString(KEY_LAST_AUTO_REQUEST_GENERATION, null) != null) {
                preferences.edit()
                    .remove(KEY_LAST_AUTO_REQUEST_GENERATION)
                    .apply()
            }
            if (remaining.isEmpty() && error == null) {
                preferences.edit()
                    .remove(KEY_FAILED_PACKAGES)
                    .remove(KEY_LAST_ERROR)
                    .commit()
            } else {
                preferences.edit()
                    .putStringSet(KEY_FAILED_PACKAGES, remaining)
                    .putString(KEY_LAST_ERROR, error ?: "部分应用未批准")
                    .commit()
            }
            _snapshot.value = ScopeSyncSnapshot(
                connected = true,
                syncing = false,
                desiredPackages = resolvedDesired,
                actualPackages = resolvedActual + accepted,
                pendingPackages = resolvedDesired - (resolvedActual + accepted),
                failedPackages = remaining,
                lastError = error ?: if (remaining.isNotEmpty()) "部分应用未批准" else null,
                requestState = requestStateFor(
                    pending = resolvedDesired - (resolvedActual + accepted),
                    failed = remaining,
                    error = error,
                ),
                targetGeneration = resolvedGeneration,
                updatedAtMillis = System.currentTimeMillis(),
            )
            appendDiagnostic(
                event = if (error == null && remaining.isEmpty()) {
                    "XPOSED_SCOPE_RECONCILE_COMPLETED"
                } else {
                    "XPOSED_SCOPE_RECONCILE_FAILED"
                },
                level = if (error == null && remaining.isEmpty()) "INFO" else "WARN",
                signature = "$resolvedGeneration:${accepted.size}:${remaining.size}:${error.orEmpty()}",
                message = "requested=${packages.size} approved=${accepted.size} pending=${remaining.sorted().take(MAX_DIAGNOSTIC_PACKAGES).joinToString(",")} error=${error.orEmpty().take(300)}",
            )
            callback(ScopeSyncResult(accepted, remaining, error))
            }
        }
    }

    private fun publishFrameworkState(framework: XposedFrameworkSnapshot) {
        val desired = desiredPackages()
        val settings = ruleRepository.getGlobalSettings()
        _snapshot.value = _snapshot.value.copy(
            connected = framework.connected,
            stale = framework.stale,
            desiredPackages = desired,
            actualPackages = framework.scopePackages,
            pendingPackages = desired - framework.scopePackages,
            targetGeneration = targetGeneration(
                desired,
                settings.protectionModeGeneration,
            ),
            updatedAtMillis = System.currentTimeMillis(),
        )
    }

    private fun publishCompleted(
        desired: Set<String>,
        actual: Set<String>,
        generation: String,
        error: String?,
    ) {
        _snapshot.value = ScopeSyncSnapshot(
            connected = true,
            syncing = false,
            desiredPackages = desired,
            actualPackages = actual,
            pendingPackages = desired - actual,
            failedPackages = (readFailedPackages() - actual).intersect(desired),
            lastError = error,
            requestState = requestStateFor(
                pending = desired - actual,
                failed = (readFailedPackages() - actual).intersect(desired),
                error = error,
            ),
            targetGeneration = generation,
            updatedAtMillis = System.currentTimeMillis(),
        )
    }

    private fun desiredPackages(): Set<String> {
        val configured = ruleRepository.configuredPackages()
        if (configured.isEmpty()) return emptySet()
        val installed = InstalledAppsRepository(appContext)
            .loadLaunchableApps()
            .mapTo(mutableSetOf()) { it.packageName }
        return configured.intersect(installed)
    }

    private fun publishFailure(
        desired: Set<String>,
        actual: Set<String>,
        generation: String,
        failed: Set<String>,
        error: String,
    ) {
        preferences.edit()
            .putStringSet(KEY_FAILED_PACKAGES, failed)
            .putString(KEY_LAST_ERROR, error.take(500))
            .commit()
        _snapshot.value = ScopeSyncSnapshot(
            connected = true,
            syncing = false,
            desiredPackages = desired,
            actualPackages = actual,
            pendingPackages = desired - actual,
            failedPackages = failed,
            lastError = error,
            requestState = requestStateFor(
                pending = desired - actual,
                failed = failed,
                error = error,
            ),
            targetGeneration = generation,
            updatedAtMillis = System.currentTimeMillis(),
        )
        appendDiagnostic(
            event = "XPOSED_SCOPE_RECONCILE_FAILED",
            level = "ERROR",
            signature = "$generation:${failed.sorted().joinToString(",")}:$error",
            message = "failed=${failed.sorted().take(MAX_DIAGNOSTIC_PACKAGES).joinToString(",")} error=${error.take(300)}",
        )
    }

    private fun finish(ticket: ScopeSyncScheduler.Ticket, result: ScopeSyncResult) = scheduler.complete(ticket, result)

    private fun continueRequest(ticket: ScopeSyncScheduler.Ticket, work: () -> Unit) {
        try {
            executor.execute {
                try { scheduler.ifCurrent(ticket, work) }
                catch (error: Exception) { finish(ticket, ScopeSyncResult(emptySet(), emptySet(), error.message ?: "scope_callback_failed")) }
            }
        } catch (error: Exception) { finish(ticket, ScopeSyncResult(emptySet(), emptySet(), "scope_dispatch_failed")) }
    }

    /**
     * T-SCOPE：人工“重新申请作用域”。
     *
     * 先丢掉本代次的“已自动申请过”记录，再以手动方式对账——这是自动申请被跳过时唯一的人工出口，
     * 界面上的“重新同步作用域 / 请求加入作用域”都走这里。
     */
    fun retryScopeRequests(callback: (ScopeSyncResult) -> Unit = {}) {
        executor.execute {
            preferences.edit().remove(KEY_LAST_AUTO_REQUEST_GENERATION).apply()
        }
        reconcile(automatic = false, callback = callback)
    }

    private fun requestStateFor(
        pending: Set<String>,
        failed: Set<String>,
        error: String?,
    ): ScopeRequestState? = ScopeRequestStatePolicy.resolve(
        pendingCount = pending.size,
        failedCount = failed.size,
        lastError = error,
        lastRequestAtMillis = preferences.getLong(KEY_LAST_REQUEST_AT_MILLIS, 0L),
    )

    private fun persistManagedPackages(packages: Set<String>) {
        preferences.edit().putStringSet(KEY_MANAGED_PACKAGES, packages).commit()
    }

    private fun readFailedPackages(): Set<String> =
        preferences.getStringSet(KEY_FAILED_PACKAGES, emptySet()).orEmpty()

    private fun targetGeneration(
        packages: Set<String>,
        protectionModeGeneration: Long,
    ): String = synchronized(TARGET_GENERATION_LOCK) {
        val fingerprint = DesiredScopePolicy.generation(packages, protectionModeGeneration)
        val previousFingerprint = preferences.getString(KEY_TARGET_FINGERPRINT, null)
        val previousCounter = preferences.getLong(KEY_TARGET_GENERATION_COUNTER, 0L)
        val generation = ScopeTargetGenerationPolicy.resolve(
            previousFingerprint = previousFingerprint,
            previousCounter = previousCounter,
            currentFingerprint = fingerprint,
        )
        if (previousFingerprint != generation.fingerprint || previousCounter != generation.counter) {
            preferences.edit()
                .putString(KEY_TARGET_FINGERPRINT, generation.fingerprint)
                .putLong(KEY_TARGET_GENERATION_COUNTER, generation.counter)
                .commit()
        }
        "${generation.counter}:${generation.fingerprint}"
    }

    private fun appendDiagnostic(
        event: String,
        message: String,
        level: String = "INFO",
        signature: String = message,
    ) {
        diagnosticsRepository.appendRateLimited(
            level = level,
            packageName = appContext.packageName,
            event = event,
            stateSignature = signature.take(500),
            message = message.take(1_500),
        )
    }

    companion object {
        internal fun initializedWorkIdle(): Boolean = instance?.let {
            it.executor.activeCount == 0 && it.executor.queue.isEmpty() && !it.snapshot.value.syncing
        } ?: !BuildConfig.MODERN_XPOSED_ENABLED
        private const val PREFERENCES_NAME = "scope_sync"
        private const val KEY_MANAGED_PACKAGES = "managed_packages"
        private const val KEY_FAILED_PACKAGES = "failed_packages"
        private const val KEY_LAST_ERROR = "last_error"
        private const val KEY_LAST_AUTO_REQUEST_GENERATION = "last_auto_request_generation"
        private const val KEY_LAST_REQUEST_AT_MILLIS = "last_request_at_millis"

        private const val KEY_LAST_REQUEST_GENERATION = "last_request_generation"
        private const val KEY_TARGET_FINGERPRINT = "target_fingerprint"
        private const val KEY_TARGET_GENERATION_COUNTER = "target_generation_counter"
        private const val MAX_DIAGNOSTIC_PACKAGES = 20
        private val TARGET_GENERATION_LOCK = Any()

        @Volatile
        private var instance: ScopeSyncCoordinator? = null

        fun get(context: Context): ScopeSyncCoordinator =
            instance ?: synchronized(this) {
                instance ?: ScopeSyncCoordinator(context).also { instance = it }
            }
    }
}
