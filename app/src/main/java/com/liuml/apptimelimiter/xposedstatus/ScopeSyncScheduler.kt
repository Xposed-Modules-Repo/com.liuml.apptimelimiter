package com.liuml.apptimelimiter.xposedstatus

/** Request ownership used by ScopeSyncCoordinator, including timeout and preparation failure. */
internal class ScopeSyncScheduler(
    private val execute: (() -> Unit) -> Unit,
    private val scheduleTimeout: (() -> Unit) -> (() -> Unit),
    private val dispatch: (() -> Unit) -> Unit,
    private val perform: (Ticket) -> Unit,
    private val settled: (Ticket, ScopeSyncResult) -> Unit = { _, _ -> },
) {
    data class Ticket(val id: Long, val automatic: Boolean, val allowRevoked: Boolean = false)
    private data class Pending(val ticket: Ticket, val callbacks: List<(ScopeSyncResult) -> Unit>, var cancel: (() -> Unit)? = null)
    private val lock = Any()
    private var sequence = 0L
    private var active: Pending? = null
    private var automaticPending = false
    private data class ManualRequest(val callback: (ScopeSyncResult) -> Unit, val allowRevoked: Boolean)
    private val manualPending = mutableListOf<ManualRequest>()

    fun request(automatic: Boolean, callback: ((ScopeSyncResult) -> Unit)? = null) =
        enqueue(automatic, callback, allowRevoked = false)

    fun requestReauthorization(callback: (ScopeSyncResult) -> Unit) =
        enqueue(automatic = false, callback = callback, allowRevoked = true)

    private fun enqueue(automatic: Boolean, callback: ((ScopeSyncResult) -> Unit)?, allowRevoked: Boolean) {
        var rejected = false
        val next = synchronized(lock) {
            if (callback != null) {
                if (manualPending.size >= 128) rejected = true else manualPending += ManualRequest(callback, allowRevoked)
            }
            automaticPending = automaticPending || automatic
            takeNext()
        }
        if (rejected && callback != null) deliver(listOf(callback), failure("scope_queue_full"))
        next?.let(::start)
    }

    private fun takeNext(): Pending? {
        if (active != null || (!automaticPending && manualPending.isEmpty())) return null
        val next = Pending(
            Ticket(++sequence, manualPending.isEmpty(), manualPending.any { it.allowRevoked }),
            manualPending.map { it.callback },
        )
        manualPending.clear()
        automaticPending = false
        active = next
        return next
    }

    private fun start(pending: Pending) {
        try {
            val cancel = scheduleTimeout { complete(pending.ticket, failure("scope_sync_timeout")) }
            synchronized(lock) {
                if (active === pending) pending.cancel = cancel else cancel()
            }
            execute {
                if (isCurrent(pending.ticket)) {
                    try { perform(pending.ticket) }
                    catch (error: Exception) { complete(pending.ticket, failure(error.message ?: "scope_sync_failed")) }
                }
            }
        } catch (error: Exception) { complete(pending.ticket, failure(error.message ?: "scope_dispatch_failed")) }
    }

    fun isCurrent(ticket: Ticket): Boolean = synchronized(lock) { active?.ticket == ticket }
    fun ifCurrent(ticket: Ticket, action: () -> Unit) = synchronized(lock) {
        if (active?.ticket == ticket) action()
    }

    fun invalidate(reason: String) {
        val ticket = synchronized(lock) { active?.ticket }
        if (ticket != null) complete(ticket, failure(reason))
    }

    fun complete(ticket: Ticket, result: ScopeSyncResult) {
        val completed: Pending
        val next: Pending?
        synchronized(lock) {
            completed = active?.takeIf { it.ticket == ticket } ?: return
            active = null
            completed.cancel?.invoke()
            next = takeNext()
        }
        runCatching { settled(ticket, result) }
        deliver(completed.callbacks, result)
        next?.let(::start)
    }

    private fun deliver(callbacks: List<(ScopeSyncResult) -> Unit>, result: ScopeSyncResult) {
        val once = java.util.concurrent.atomic.AtomicBoolean()
        val work: () -> Unit = {
            if (once.compareAndSet(false, true)) callbacks.forEach { runCatching { it(result) } }
        }
        try { dispatch(work) } catch (_: Exception) { work() }
    }

    private fun failure(reason: String) = ScopeSyncResult(emptySet(), emptySet(), reason)
}

data class ScopeSyncResult(
    val approvedPackages: Set<String>,
    val pendingPackages: Set<String>,
    val errorMessage: String?,
)
