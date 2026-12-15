package com.liuml.apptimelimiter.update

import java.util.concurrent.atomic.AtomicBoolean

/** Owns the complete check, including preparation and executor/dispatcher failure. */
internal class UpdateCheckRunner<T>(
    private val launch: (() -> Unit) -> Unit,
    private val dispatch: (() -> Unit) -> Unit,
    private val failure: (Throwable) -> T,
) {
    private val requests = SingleFlightCallbacks<T>()
    fun isRunning(): Boolean = requests.isRunning()

    fun check(operation: () -> T, callback: (T) -> Unit) {
        if (!requests.join(callback)) return
        val completed = AtomicBoolean()
        fun finish(value: T) {
            if (!completed.compareAndSet(false, true)) return
            // Detach this generation before dispatch: a reentrant retry owns a new batch.
            val callbacks = requests.drain()
            val delivered = AtomicBoolean()
            val deliver: () -> Unit = {
                if (delivered.compareAndSet(false, true)) callbacks.forEach { runCatching { it(value) } }
            }
            try { dispatch(deliver) } catch (_: Exception) { deliver() }
        }
        try {
            launch { finish(try { operation() } catch (error: Exception) { failure(error) }) }
        } catch (error: Exception) {
            finish(failure(error))
        }
    }
}
