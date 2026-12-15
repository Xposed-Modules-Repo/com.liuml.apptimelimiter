package com.liuml.apptimelimiter.migration

import org.junit.Assert.*
import org.junit.Test

class RecoveryTransactionTest {
    private class Journal : RecoveryTransaction.Journal {
        var pending: String? = null
        var writeFails = false
        var clearFails = false
        override fun read() = pending
        override fun write(snapshot: String) { check(!writeFails); pending = snapshot }
        override fun clear() { check(!clearFails); pending = null }
    }

    @Test fun journalFailureNeverTouchesAuthority() {
        val journal = Journal().apply { writeFails = true }
        var value = "old"
        assertThrows(IllegalStateException::class.java) {
            RecoveryTransaction(journal).execute("old", { value = it }) { value = "new" }
        }
        assertEquals("old", value)
    }

    @Test fun everyPartialCommitRestoresAllComponentsAndStillReportsFailure() {
        for (failedStep in 0..3) {
            val journal = Journal()
            val stores = MutableList(4) { "old" }
            assertThrows(IllegalStateException::class.java) {
                RecoveryTransaction(journal).execute("old", { old -> stores.indices.forEach { stores[it] = old } }) {
                    stores.indices.forEach { index ->
                        stores[index] = "new" // Includes SharedPreferences' memory-before-false behavior.
                        check(index != failedStep)
                    }
                }
            }
            assertEquals(List(4) { "old" }, stores)
            assertNull(journal.pending)
        }
    }

    @Test fun rollbackFailureRetainsOriginalAndBlocksReplacementUntilRecovered() {
        val journal = Journal()
        var value = "old"
        val transaction = RecoveryTransaction(journal)
        val failure = assertThrows(IllegalStateException::class.java) {
            transaction.execute("old", { error("disk failed") }) { value = "new"; error("apply failed") }
        }
        assertEquals("recovery_required", failure.message)
        assertEquals("old", journal.pending)
        assertThrows(IllegalStateException::class.java) {
            transaction.execute("new", { value = it }) { fail("must not run") }
        }
        transaction.recover { value = it }
        assertEquals("old", value)
        assertNull(journal.pending)
    }

    @Test fun processLossBeforeCompletionIsRecoveredByANewTransaction() {
        val journal = Journal()
        var value = "old"
        assertThrows(LinkageError::class.java) {
            RecoveryTransaction(journal).execute("old", { value = it }) { value = "new"; throw LinkageError("process lost") }
        }
        assertEquals("new", value)
        assertEquals("old", journal.pending)
        RecoveryTransaction(journal).recover { value = it }
        assertEquals("old", value)
        assertNull(journal.pending)
    }

    @Test fun cleanupFailureCannotReportSuccessOrDiscardRollbackImage() {
        val journal = Journal().apply { clearFails = true }
        var value = "old"
        assertThrows(IllegalStateException::class.java) {
            RecoveryTransaction(journal).execute("old", { value = it }) { value = "new" }
        }
        assertEquals("old", value)
        assertEquals("old", journal.pending)
        journal.clearFails = false
        RecoveryTransaction(journal).recover { value = it }
        assertNull(journal.pending)
    }

    @Test fun restoreAttemptsEveryComponentAfterFalseOrException() {
        val calls = mutableListOf<Int>()
        assertThrows(IllegalStateException::class.java) {
            RecoveryTransaction.restoreAll(
                { calls += 1; false }, { calls += 2; error("failed") }, { calls += 3; true },
            )
        }
        assertEquals(listOf(1, 2, 3), calls)
    }

    @Test fun successfulCommitIsNotUndoneBySubsequentRecovery() {
        val journal = Journal()
        assertEquals("new", RecoveryTransaction(journal).execute("old", { fail("unexpected rollback") }) { "new" })
        RecoveryTransaction(journal).recover { fail("unexpected recovery") }
        assertNull(journal.pending)
    }
}
