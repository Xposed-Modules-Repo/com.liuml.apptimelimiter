package com.liuml.apptimelimiter.data

import android.content.Context
import com.liuml.apptimelimiter.core.SharedExtensionIdentity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A user departure stays terminal while either durable path is unavailable. */
internal object SharedExtensionDepartures {
    // A shared chooser can outlive a window, never the manager process that authorized it.
    val authorityLifetime: String = java.util.UUID.randomUUID().toString()
    private data class Pending(val round: String, val mode: Long, val authorityKey: String)
    private val pending = ConcurrentHashMap.newKeySet<Pending>()
    private val retryWorker = Executors.newSingleThreadScheduledExecutor { work ->
        Thread(work, "TimeStop-SharedExtensionDeparture").apply { isDaemon = true }
    }

    private fun pendingOf(page: SharedExtensionIdentity, mode: Long) =
        Pending(page.round, mode, authorityKey(page.packageName, page.authorityIdentity))

    fun authorityKey(packageName: String, authorityIdentity: String): String = "$packageName|$authorityIdentity"

    fun begin(page: SharedExtensionIdentity, mode: Long) { pending.add(pendingOf(page, mode)) }

    fun authorityKeys(round: String, mode: Long): Sequence<String> =
        pending.asSequence().filter { it.round == round && it.mode == mode }.map { it.authorityKey }

    fun persisted(page: SharedExtensionIdentity, mode: Long) { pending.remove(pendingOf(page, mode)) }

    fun persist(app: Context, page: SharedExtensionIdentity, mode: Long): Boolean =
        runCatching { persistOnce(app, page, mode) }.getOrElse {
            retry(app, page, mode)
            false
        }

    fun retry(app: Context, page: SharedExtensionIdentity, mode: Long, delay: Long = 2L) {
        retryWorker.schedule({
            if (pendingOf(page, mode) in pending) {
                runCatching { persistOnce(app, page, mode) }.onFailure {
                    // Leave the in-process guard in force while the transient failure is retried.
                    if (delay < 30L) retry(app, page, mode, minOf(30L, delay * 2L))
                }
            }
        }, delay, TimeUnit.SECONDS)
    }

    private fun persistOnce(app: Context, page: SharedExtensionIdentity, mode: Long): Boolean {
        val saved = RuleRepository(app).persistSharedExtensionDeparture(page, mode)
        // A stale scope cannot be reused. An exception, by contrast, retains the guard.
        persisted(page, mode)
        return saved
    }
}
