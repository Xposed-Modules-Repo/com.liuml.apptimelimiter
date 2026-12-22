package com.liuml.apptimelimiter

import android.content.Context
import com.liuml.apptimelimiter.backup.PortableBackupRepository
import com.liuml.apptimelimiter.security.ParentAuthStore
import com.liuml.apptimelimiter.xposedstatus.ScopeSyncCoordinator
import com.liuml.apptimelimiter.xposedstatus.XposedStatusRepository
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** No storage recovery, Keystore or fsync runs on Application/Provider's startup main thread. */
object AuthorityStartup {
    private val ready = MutableStateFlow(false)
    val readiness: StateFlow<Boolean> = ready.asStateFlow()
    val isReady: Boolean get() = ready.value
    @Volatile internal var storageReady: Boolean = false
        private set
    private val started = AtomicBoolean(false)
    internal fun requireRecovery() {
        storageReady = false
        ready.value = false
    }
    private val finished = MutableStateFlow(false)
    @Volatile private var authorityFinished = java.util.concurrent.CountDownLatch(1)
    val state: StateFlow<Boolean> = finished.asStateFlow()
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "TimeStopAuthorityInit").apply { isDaemon = true } }

    @Synchronized fun retry(context: Context) {
        if (!finished.value) return
        ready.value = false
        storageReady = false
        finished.value = false
        authorityFinished = java.util.concurrent.CountDownLatch(1)
        started.set(false)
        ensureStarted(context)
    }

    fun ensureStarted(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        val completion = authorityFinished
        worker.execute {
            try {
                PortableBackupRepository.recoverPendingImport(app)
                val rules = com.liuml.apptimelimiter.data.RuleRepository(app)
                rules.initializeModernStorage()
                rules.getGlobalSettings()
                storageReady = true
                run {
                    ParentAuthStore.initialize(app)
                    rules.retryMirrorSync()
                    ready.value = true
                    completion.countDown()
                    runCatching {
                        com.liuml.apptimelimiter.ipc.RuleAccessStartupReconciliation.reconcile(app)
                    }.onFailure {
                        android.util.Log.w("TimeStop-RuleAccess", "Authority-ready reconciliation failed", it)
                    }
                    com.liuml.apptimelimiter.ipc.XposedRootSchedule.refresh(app)
                    if (BuildConfig.MODERN_XPOSED_ENABLED) {
                        XposedStatusRepository.instance.initialize(app)
                        ScopeSyncCoordinator.get(app).initialize()
                    }
                }
            } catch (error: Exception) {
                if (!ready.value) storageReady = false
                android.util.Log.e("TimeStop", "Authority initialization failed: ${error.javaClass.simpleName}")
            } finally {
                completion.countDown()
                finished.value = true
            }
        }
    }

    /** Only for background receivers/services. Never block Android's main thread. */
    const val READY_TIMEOUT_MILLIS = 8_000L

    fun awaitReady(context: Context, timeoutMillis: Long = READY_TIMEOUT_MILLIS): Boolean {
        if (isReady) return true
        check(android.os.Looper.myLooper() != android.os.Looper.getMainLooper())
        ensureStarted(context)
        return try {
            authorityFinished.await(timeoutMillis.coerceIn(0L, READY_TIMEOUT_MILLIS), java.util.concurrent.TimeUnit.MILLISECONDS) && isReady
        } catch (_: InterruptedException) { Thread.currentThread().interrupt(); false }
    }
}
