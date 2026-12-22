package com.liuml.apptimelimiter.update

import java.util.concurrent.RejectedExecutionException
import org.junit.Assert.*
import org.junit.Test

class UpdateFailureRecoveryTest {
    @Test fun preparationFailureCompletesSubscribersAndAllowsRetry() {
        val tasks = mutableListOf<() -> Unit>()
        val results = mutableListOf<String>()
        val runner = UpdateCheckRunner<String>({ tasks += it }, { it() }, { "error:${it.message}" })
        runner.check({ error("settings_unreadable") }, results::add)
        runner.check({ error("must_join_first_request") }, results::add)
        tasks.removeAt(0)()
        assertEquals(listOf("error:settings_unreadable", "error:settings_unreadable"), results)
        assertFalse(runner.isRunning())
        runner.check({ "retry_ok" }, results::add)
        tasks.removeAt(0)()
        assertEquals("retry_ok", results.last())
    }

    @Test fun executorRejectionDoesNotPoisonNextCheck() {
        var reject = true
        val results = mutableListOf<String>()
        val runner = UpdateCheckRunner<String>({ if (reject) throw RejectedExecutionException() else it() }, { it() }, { "error" })
        runner.check({ "first" }, results::add)
        assertFalse(runner.isRunning())
        reject = false
        runner.check({ "second" }, results::add)
        assertEquals(listOf("error", "second"), results)
    }

    @Test fun dispatcherFailureAndLateDuplicateDeliveryCannotConsumeReentrantRetry() {
        val deliveries = mutableListOf<() -> Unit>()
        val results = mutableListOf<String>()
        val runner = UpdateCheckRunner<String>({ it() }, { deliveries += it; throw RejectedExecutionException() }, { "error" })
        runner.check({ "first" }) {
            results += it
            runner.check({ "retry" }, results::add)
        }
        deliveries.forEach { it() }
        assertEquals(listOf("first", "retry"), results)
        assertFalse(runner.isRunning())
    }

}
