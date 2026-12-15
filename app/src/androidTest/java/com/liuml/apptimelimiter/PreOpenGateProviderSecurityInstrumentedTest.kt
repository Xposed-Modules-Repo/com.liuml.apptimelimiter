package com.liuml.apptimelimiter

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.liuml.apptimelimiter.ipc.reportAuthenticatedControlSurface
import com.liuml.apptimelimiter.security.ControlResumeEvidence
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Exercises the Provider's report guard with isolated evidence, never the production ledger. */
class PreOpenGateProviderSecurityInstrumentedTest {
    /**
     * The test APK owns a different UID, so its own data directory cannot be written from the
     * instrumentation process; the isolated preference name keeps production data untouched.
     */
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "test_surface_evidence_${UUID.randomUUID()}"
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val evidence = ControlResumeEvidence(prefs, 9) { true }
    private val pkg = "test.gate"
    private val session = "process-session"

    @After fun cleanup() { context.deleteSharedPreferences(name) }

    @Test fun wrongPackageSessionUidPidOrCapabilityCannotReachTheLedger() {
        val cap = evidence.register(session, pkg, 12345, 678, 1000L)!!
        var writes = 0
        fun report(p: String = pkg, s: String = session, uid: Int = 12345, pid: Int = 678, c: String = cap) =
            reportAuthenticatedControlSurface(evidence, p, s, uid, pid, c) { writes++ }
        assertFalse(report(p = "test.other"))
        assertFalse(report(s = "forged-session"))
        assertFalse(report(uid = 12346))
        assertFalse(report(pid = 679))
        assertFalse(report(c = ""))
        assertFalse(report(c = "x".repeat(500_000)))
        assertEquals(0, writes)
        assertTrue(report())
        assertEquals(1, writes)
    }

    @Test fun replacementRegistrationAndRebootFenceOldReports() {
        val old = evidence.register(session, pkg, 12345, 678, 1000L)!!
        val next = evidence.register("next-session", pkg, 12345, 679, 2000L)!!
        assertFalse(reportAuthenticatedControlSurface(evidence, pkg, session, 12345, 678, old) { fail("stale report") })
        assertTrue(reportAuthenticatedControlSurface(evidence, pkg, "next-session", 12345, 679, next) {})
        val rebooted = ControlResumeEvidence(prefs, 10) { true }
        assertFalse(reportAuthenticatedControlSurface(rebooted, pkg, "next-session", 12345, 679, next) { fail("old boot") })
    }

    @Test fun ledgerFailureCannotProduceASuccessfulReport() {
        val cap = evidence.register(session, pkg, 12345, 678, 1000L)!!
        try {
            reportAuthenticatedControlSurface(evidence, pkg, session, 12345, 678, cap) { error("injected persistence failure") }
            fail("Exception must reach Provider's denial boundary")
        } catch (_: IllegalStateException) { }
    }
}
