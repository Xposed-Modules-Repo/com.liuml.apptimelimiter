package com.liuml.apptimelimiter

import androidx.test.platform.app.InstrumentationRegistry
import com.liuml.apptimelimiter.core.DailyLaunchAdmissionPolicy as Admission
import com.liuml.apptimelimiter.data.ProtectionMode
import com.liuml.apptimelimiter.ipc.DailyLaunchTransportFault
import com.liuml.apptimelimiter.ipc.DailyLaunchTransportScope
import com.liuml.apptimelimiter.security.ManagerControlDatabase
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.util.UUID

/** Uses real SQLite transactions in a separate database. Never changes an installed rule. */
class DailyLaunchTransportDatabaseInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "test_launch_transport_${UUID.randomUUID()}.db"
    private val database = ManagerControlDatabase(context, name, authorityReady = { true }, diagnosticsEnabled = { false })
    private val target = DailyLaunchTransportFault.TARGET
    private val day = LocalDate.of(2026, 12, 16)

    @After fun cleanup() {
        database.closeForTests()
        context.deleteDatabase(name)
    }

    @Test fun beforeDispatchLeavesTheLedgerUntouchedThenSameIdCommits() =
        verifyFault(DailyLaunchTransportFault.Phase.BEFORE_DISPATCH, ProtectionMode.XPOSED)

    @Test fun dropAfterTransactionLeavesDurableReceiptThenSameIdDuplicates() =
        verifyFault(DailyLaunchTransportFault.Phase.AFTER_COMMIT, ProtectionMode.ACCESSIBILITY)

    private fun verifyFault(phase: DailyLaunchTransportFault.Phase, mode: ProtectionMode) {
        val fault = DailyLaunchTransportFault()
        val request = DailyLaunchTransportScope(target, mode, day, 10L, 20L, 30L, "count-request-001", 3_000L)
        val arm = DailyLaunchTransportFault.Arm(phase, mode, day, 10L, 20L, 30L, 9, 50_000L)
        var config: DailyLaunchTransportFault.Arm? = arm
        var authoritativeCalls = 0
        fun record(): Admission.Reply {
            authoritativeCalls++
            val result = database.transaction { database.recordDailyLaunch(target, day, 1_000L, request.requestId, 1) }
            assertFalse(database.hasTransaction())
            return Admission.Reply(result.accepted, result.used, result.limit, result.reason)
        }
        val before = phase == DailyLaunchTransportFault.Phase.BEFORE_DISPATCH
        val first = fault.claim(request, 9, 1_000L, { config }, { config = null; true })
        assertNotNull(first)
        val reply = fault.dispatch(first, ::record, { it.accepted && it.reason.isEmpty() &&
            database.hasDailyLaunchAdmission(target, day, request.requestId) }, { _, _ ->
                assertFalse(database.hasTransaction())
                assertEquals(if (before) 0 else 1, authoritativeCalls)
                assertEquals(if (before) 0 else 1, database.dailyLaunchCount(target, day))
                assertEquals(!before, database.hasDailyLaunchAdmission(target, day, request.requestId))
            })
        assertNull(reply)
        assertNotNull(fault.takeRetry(request, 1_150L))
        val second = fault.claim(request, 9, 1_150L, { config }, { error("Marker was already consumed") })
        val restored = fault.dispatch(second, ::record, { false }, { _, _ -> fail("Second drop") })
        assertEquals(Admission.Decision.Admitted(!before), Admission.decide(restored, 2))
        assertEquals(1, database.dailyLaunchCount(target, day))
        assertTrue(database.hasDailyLaunchAdmission(target, day, request.requestId))
    }
}
