package com.liuml.apptimelimiter.xposedstatus

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.liuml.apptimelimiter.diagnostics.DiagnosticsRepository
import com.liuml.apptimelimiter.data.RuleRepository
import com.liuml.apptimelimiter.migration.MigrationStorageGate
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal interface XposedServiceAdapter {
    fun snapshot(): XposedFrameworkSnapshot

    fun requestScope(
        packages: List<String>,
        onApproved: (List<String>) -> Unit,
        onFailure: (String) -> Unit,
    )

    fun removeScope(packages: List<String>)

    fun replaceRemotePreferences(group: String, values: Map<String, *>)
}

private class LibXposedServiceAdapter(
    private val service: XposedService,
) : XposedServiceAdapter {
    override fun snapshot(): XposedFrameworkSnapshot {
        val apiVersion = service.apiVersion
        return XposedFrameworkSnapshot(
            connected = true,
            frameworkName = service.frameworkName,
            frameworkVersion = service.frameworkVersion,
            apiVersion = apiVersion,
            scopePackages = service.scope.toSet(),
            runningTargets = if (apiVersion >= XposedService.API_102) {
                service.runningTargets.map { target ->
                    XposedRunningTarget(
                        processName = target.processName,
                        loadedVersionCode = target.loadedVersionCode,
                        state = runCatching {
                            HookTargetState.valueOf(target.state.name)
                        }.getOrDefault(HookTargetState.UNKNOWN),
                    )
                }
            } else {
                emptyList()
            },
            capturedAtMillis = System.currentTimeMillis(),
        )
    }

    override fun requestScope(
        packages: List<String>,
        onApproved: (List<String>) -> Unit,
        onFailure: (String) -> Unit,
    ) {
        service.requestScope(
            packages,
            object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(approved: List<String>) {
                    onApproved(approved)
                }

                override fun onScopeRequestFailed(message: String) {
                    onFailure(message)
                }
            },
        )
    }

    override fun removeScope(packages: List<String>) {
        service.removeScope(packages)
    }

    override fun replaceRemotePreferences(group: String, values: Map<String, *>) {
        val editor = service.getRemotePreferences(group).edit().clear()
        values.forEach { (key, value) ->
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Float -> editor.putFloat(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                null -> editor.remove(key)
            }
        }
        check(editor.commit()) { "Remote preferences commit failed" }
    }
}

class XposedStatusRepository private constructor() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "xposed-status").apply { isDaemon = true }
    }
    private val registered = AtomicBoolean(false)
    private val _snapshot = MutableStateFlow(XposedFrameworkSnapshot())
    @Volatile
    private var serviceAdapter: XposedServiceAdapter? = null
    @Volatile
    private var boundService: XposedService? = null
    private val serviceSession = XposedServiceSession { _snapshot.value = it }
    private val bindingLock = Any()
    @Volatile
    private var diagnosticsRepository: DiagnosticsRepository? = null
    @Volatile
    private var appContext: Context? = null

    val snapshot: StateFlow<XposedFrameworkSnapshot> = _snapshot.asStateFlow()

    fun initialize(context: Context? = null) {
        context?.applicationContext?.let { appContext ->
            this.appContext = appContext
            if (diagnosticsRepository == null) {
                diagnosticsRepository = DiagnosticsRepository(appContext)
            }
        }
        if (!registered.compareAndSet(false, true)) return
        runCatching {
            appendDiagnostic(
                event = "XPOSED_SERVICE_LISTENER_REGISTERED",
                message = "thread=${Thread.currentThread().name}",
            )
            XposedServiceHelper.registerListener(
                object : XposedServiceHelper.OnServiceListener {
                    override fun onServiceBind(service: XposedService) {
                        synchronized(bindingLock) {
                            boundService = service
                            serviceAdapter = LibXposedServiceAdapter(service).also(serviceSession::bind)
                        }
                        appendDiagnostic(event = "XPOSED_SERVICE_BOUND", message = "service_bound")
                        syncRulePreferences()
                        refresh()
                    }

                    override fun onServiceDied(service: XposedService) {
                        synchronized(bindingLock) {
                            if (boundService !== service) return
                            boundService = null
                            serviceAdapter?.let(serviceSession::disconnect)
                            serviceAdapter = null
                        }
                        appendDiagnostic(level = "WARN", event = "XPOSED_SERVICE_DIED", message = "service_disconnected")
                    }
                },
            )
        }.onFailure { error ->
            registered.set(false)
            appendDiagnostic(
                level = "ERROR",
                event = "XPOSED_SERVICE_LISTENER_REGISTRATION_FAILED",
                message = errorSummary(error),
            )
            _snapshot.value = XposedFrameworkSnapshot(stale = true, errorMessage = errorSummary(error))
        }
    }

    fun refresh() {
        val adapter = serviceAdapter ?: return
        serviceExecutor.execute {
            if (!serviceSession.isCurrent(adapter)) return@execute
            runCatching(adapter::snapshot).onSuccess { refreshed ->
                serviceSession.accept(adapter, refreshed)
            }.onFailure { error -> serviceSession.fail(adapter, errorSummary(error)) }
        }
    }

    fun syncRulePreferences() {
        val adapter = serviceAdapter ?: return
        val context = appContext ?: return
        serviceExecutor.execute {
            if (!serviceSession.isCurrent(adapter)) return@execute
            runCatching {
                if (!MigrationStorageGate.maySynchronizeMirror(context)) return@runCatching
                val values = RuleRepository(context).hookRuleSnapshot()
                if (!serviceSession.isCurrent(adapter)) return@runCatching
                adapter.replaceRemotePreferences(RuleRepository.PREFS_NAME, values)
                appendDiagnostic(event = "XPOSED_REMOTE_RULES_SYNCED",
                    stateSignature = "${values.size}:${values[RuleRepository.KEY_RULESET_GENERATION]}", message = "entries=${values.size}")
            }.onFailure { error ->
                appendDiagnostic(level = "ERROR", event = "XPOSED_REMOTE_RULES_SYNC_FAILED", message = errorSummary(error))
            }
        }
    }

    fun requestScope(packages: Collection<String>, callback: (approved: Set<String>, errorMessage: String?) -> Unit) {
        val requested = packages.filter(String::isNotBlank).distinct()
        val adapter = serviceAdapter
        val completed = AtomicBoolean()
        fun finish(approved: Set<String>, error: String?) {
            if (!completed.compareAndSet(false, true)) return
            mainHandler.post {
                if (adapter == null || !serviceSession.isCurrent(adapter)) callback(emptySet(), "Xposed service changed")
                else {
                    refresh()
                    callback(approved.intersect(requested.toSet()), error)
                }
            }
        }
        if (adapter == null || requested.isEmpty()) {
            finish(emptySet(), "当前框架不支持直接申请作用域")
            return
        }
        try {
            serviceExecutor.execute {
                if (!serviceSession.isCurrent(adapter)) { finish(emptySet(), "Xposed service changed"); return@execute }
                runCatching {
                    adapter.requestScope(requested, onApproved = { finish(it.toSet(), null) }, onFailure = { finish(emptySet(), it.ifBlank { "作用域申请失败" }) })
                }.onFailure { finish(emptySet(), errorSummary(it)) }
            }
        } catch (error: Exception) { finish(emptySet(), errorSummary(error)) }
    }

    fun removeScope(packages: Collection<String>, callback: (errorMessage: String?) -> Unit) {
        val requested = packages.filter(String::isNotBlank).distinct()
        val adapter = serviceAdapter
        fun finish(error: String?) {
            mainHandler.post {
                if (adapter == null || !serviceSession.isCurrent(adapter)) callback("Xposed service changed")
                else { refresh(); callback(error) }
            }
        }
        if (requested.isEmpty()) { mainHandler.post { callback(null) }; return }
        if (adapter == null) { finish("当前框架不支持直接移除作用域"); return }
        try {
            serviceExecutor.execute {
                if (!serviceSession.isCurrent(adapter)) { finish("Xposed service changed"); return@execute }
                finish(runCatching { adapter.removeScope(requested) }.exceptionOrNull()?.let(::errorSummary))
            }
        } catch (error: Exception) { finish(errorSummary(error)) }
    }

    private fun appendDiagnostic(
        level: String = "INFO",
        event: String,
        stateSignature: String = event,
        message: String,
    ) {
        diagnosticsRepository?.appendRateLimited(
            level = level,
            packageName = MODULE_PACKAGE_NAME,
            event = event,
            stateSignature = stateSignature.take(500),
            message = message.take(1_000),
        )
    }

    private fun errorSummary(error: Throwable): String =
        "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(500)

    companion object {
        private const val MODULE_PACKAGE_NAME = "com.liuml.apptimelimiter"
        private const val MAX_DIAGNOSTIC_PACKAGES = 20

        val instance: XposedStatusRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
            XposedStatusRepository()
        }
    }
}
