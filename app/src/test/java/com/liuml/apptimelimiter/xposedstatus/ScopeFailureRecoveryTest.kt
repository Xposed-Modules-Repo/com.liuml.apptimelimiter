package com.liuml.apptimelimiter.xposedstatus

import org.junit.Assert.*
import org.junit.Test

class ScopeFailureRecoveryTest {
    @Test fun timeoutSettlesVisibleStatusOnceBeforeRetryIsPerformed() {
        val actions = mutableListOf<() -> Unit>()
        val timeouts = mutableListOf<() -> Unit>()
        val order = mutableListOf<String>()
        val scheduler = ScopeSyncScheduler({ actions += it }, { timeouts += it; {} }, { it() },
            { order += "start:${it.id}" }, { ticket, result -> order += "settled:${ticket.id}:${result.errorMessage}" })
        scheduler.request(true)
        actions.removeAt(0)()
        scheduler.request(false) {}
        timeouts.first()()
        timeouts.first()()
        actions.removeAt(0)()
        assertEquals(listOf("start:1", "settled:1:scope_sync_timeout", "start:2"), order)
    }

    private class Harness {
        val work = mutableListOf<() -> Unit>()
        val timeouts = mutableListOf<() -> Unit>()
        val started = mutableListOf<ScopeSyncScheduler.Ticket>()
        var preparation: (ScopeSyncScheduler.Ticket) -> Unit = { started += it }
        val scheduler = ScopeSyncScheduler({ work += it }, { timeout ->
            var cancelled = false
            timeouts += { if (!cancelled) timeout() }
            val cancel: () -> Unit = { cancelled = true }
            cancel
        }, { it() }, { preparation(it) })
        fun runNext() = work.removeAt(0)()
    }

    @Test fun missingFrameworkCallbackTimesOutAndQueuedManualRequestStarts() {
        val h = Harness()
        val first = mutableListOf<ScopeSyncResult>()
        val second = mutableListOf<ScopeSyncResult>()
        h.scheduler.request(false, first::add); h.runNext()
        val old = h.started.single()
        h.scheduler.request(false, second::add)
        h.timeouts.first()()
        assertEquals("scope_sync_timeout", first.single().errorMessage)
        h.runNext()
        val retry = h.started.last()
        assertNotEquals(old, retry)
        h.scheduler.complete(old, ScopeSyncResult(setOf("old"), emptySet(), null))
        assertTrue(second.isEmpty())
        assertTrue(h.scheduler.isCurrent(retry))
        h.scheduler.complete(retry, ScopeSyncResult(setOf("new"), emptySet(), null))
        assertEquals(setOf("new"), second.single().approvedPackages)
    }

    @Test fun preparationExceptionReleasesRequestAndReportsFailureOnce() {
        val h = Harness()
        val results = mutableListOf<ScopeSyncResult>()
        h.preparation = { error("package_query_failed") }
        h.scheduler.request(false, results::add); h.runNext()
        h.timeouts.first()()
        assertEquals("package_query_failed", results.single().errorMessage)
        h.preparation = { h.started += it }
        h.scheduler.request(false, results::add); h.runNext()
        assertEquals(1, h.started.size)
    }

    @Test fun configurationInvalidationPreventsOldCallbackSideEffects() {
        val h = Harness()
        h.scheduler.request(true); h.runNext()
        val old = h.started.single()
        h.scheduler.invalidate("scope_configuration_changed")
        h.scheduler.request(false) {}; h.runNext()
        var writes = 0
        h.scheduler.ifCurrent(old) { writes++ }
        h.scheduler.complete(old, ScopeSyncResult(emptySet(), emptySet(), null))
        assertEquals(0, writes)
        assertTrue(h.scheduler.isCurrent(h.started.last()))
    }

    @Test fun manualRequestDuringAutomaticRequestReceivesItsOwnResult() {
        val h = Harness()
        h.scheduler.request(true); h.runNext()
        val result = mutableListOf<ScopeSyncResult>()
        h.scheduler.request(false, result::add)
        h.scheduler.complete(h.started.single(), ScopeSyncResult(setOf("A"), emptySet(), null))
        assertTrue(result.isEmpty())
        h.runNext()
        assertFalse(h.started.last().automatic)
        h.scheduler.complete(h.started.last(), ScopeSyncResult(setOf("B"), emptySet(), null))
        assertEquals(setOf("B"), result.single().approvedPackages)
    }

    @Test fun onlyExplicitReauthorizationTicketsMayRequestPreviouslyGrantedPackages() {
        val h = Harness()
        h.scheduler.request(false) {}
        h.runNext()
        val refresh = h.started.single()
        assertFalse(refresh.allowRevoked)
        h.scheduler.requestReauthorization {}
        h.scheduler.complete(refresh, ScopeSyncResult(emptySet(), setOf("revoked"), null))
        h.runNext()
        assertTrue(h.started.last().allowRevoked)
        assertFalse(h.started.last().automatic)
    }

    @Test fun serviceReplacementRejectsOldSuccessAndOldFallbackCache() {
        val published = mutableListOf<XposedFrameworkSnapshot>()
        val session = XposedServiceSession(published::add)
        val old = Any(); val current = Any()
        session.bind(old)
        session.accept(old, XposedFrameworkSnapshot(connected = true, scopePackages = setOf("old")))
        session.bind(current)
        session.accept(old, XposedFrameworkSnapshot(connected = true, scopePackages = setOf("late")))
        session.fail(current, "new_service_error")
        assertTrue(published.last().scopePackages.isEmpty())
        session.accept(current, XposedFrameworkSnapshot(connected = true, scopePackages = setOf("current")))
        session.disconnect(old)
        assertTrue(published.last().connected)
        session.disconnect(current)
        assertFalse(published.last().connected)
        assertEquals(setOf("current"), published.last().scopePackages)
        assertTrue(published.zipWithNext().all { (a, b) -> b.revision > a.revision })
    }

    @Test fun freshSnapshotRevisionAdvancesEvenWhenWallClockMovesBack() {
        val published = mutableListOf<XposedFrameworkSnapshot>()
        val session = XposedServiceSession(published::add)
        val service = Any()
        session.bind(service)
        session.accept(service, XposedFrameworkSnapshot(connected = true, capturedAtMillis = 100L))
        val before = published.last().revision
        session.accept(service, XposedFrameworkSnapshot(connected = true, capturedAtMillis = 1L))
        assertTrue(published.last().revision > before)
    }
}
