package com.liuml.apptimelimiter.migration

/** The caller serializes all authoritative writers while this transaction is running. */
internal class RecoveryTransaction(private val journal: Journal) {
    interface Journal {
        fun read(): String?
        fun write(snapshot: String)
        /** Must throw if the durable pending record still exists. */
        fun clear()
    }

    fun recover(restore: (String) -> Unit) {
        val pending = journal.read() ?: return
        try {
            restore(pending)
            journal.clear()
        } catch (failure: Exception) {
            throw IllegalStateException("recovery_required", failure)
        }
    }

    fun <T> execute(snapshot: String, restore: (String) -> Unit, apply: () -> T): T {
        check(journal.read() == null) { "recovery_required" }
        // Never change authority until the rollback image is durably written and verified.
        journal.write(snapshot)
        try {
            val result = apply()
            journal.clear()
            return result
        } catch (failure: Exception) {
            try {
                restore(snapshot)
                journal.clear()
            } catch (rollback: Exception) {
                throw IllegalStateException("recovery_required", rollback).also { it.addSuppressed(failure) }
            }
            throw failure
        }
    }

    companion object {
        fun restoreAll(vararg steps: () -> Boolean) {
            val outcomes = steps.map { step -> runCatching(step).getOrDefault(false) }
            check(outcomes.all { it }) { "recovery_restore_failed" }
        }
    }
}
